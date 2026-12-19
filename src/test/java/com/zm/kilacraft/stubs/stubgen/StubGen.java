package com.zm.kilacraft.stubs.stubgen;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/**
 * 编译桩生成工具：读取第三方插件的真实 jar，产出只含签名的 Java 源码桩，供主工程以 provided 方式编译。
 *
 * <p>从 {@code --full} 指定的类出发计算类型闭包：完整类及其嵌套类保留全部非私有成员，用于需要继承、实现或
 * 调用其成员的类型；其余被签名引用到的 jar 内类型自动产出为不透明桩（只有类头）。签名里出现、且既不在 JDK /
 * 允许的外部包又不在参考 jar 内的类型视为不可解析：所在成员被跳过，完整类里的抽象成员与类头则直接报错——
 * 桩里少一个抽象方法，继承它的业务类在运行时就会因未实现而无法实例化。</p>
 *
 * <p>用法：{@code StubGen --out <输出目录> --jar <真实jar>... --full <类名>... [--external <内部包前缀>...]}</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-15
 */
public final class StubGen {

    private StubGen() {
    }

    /** 引用类型的归类。 */
    enum Kind { JDK, STUB, EXTERNAL, UNRESOLVED }

    /** javac 为枚举合成、无需也不应写进源码的成员。 */
    private static final Set<String> ENUM_SYNTHETIC = Set.of("values", "valueOf", "$values", "$VALUES");

    private static final String STUB_BODY = "throw new UnsupportedOperationException(\"compile-time stub\");";

    /** 待输出的方法（或构造器）及其源码级签名。 */
    record OutMethod(ClassFile.Member member, Sig.Method sig) {
    }

    /** jar 中类文件的索引：二进制名 → 所在 jar，并缓存已读取的类文件。 */
    static final class JarIndex {
        private final Map<String, Path> entries = new TreeMap<>();
        private final Map<String, ClassFile> cache = new HashMap<>();

        JarIndex(List<Path> jars) throws IOException {
            for (Path jar : jars) {
                try (JarFile file = new JarFile(jar.toFile())) {
                    Stream<JarEntry> stream = file.stream();
                    try (stream) {
                        for (JarEntry entry : stream.filter(e -> e.getName().endsWith(".class")).toList()) {
                            String name = entry.getName();
                            entries.put(name.substring(0, name.length() - 6), jar);
                        }
                    }
                }
            }
        }

        boolean has(String binary) {
            return entries.containsKey(binary);
        }

        /** 读取类文件；不在索引内返回 null。 */
        ClassFile load(String binary) throws IOException {
            ClassFile hit = cache.get(binary);
            if (hit != null) {
                return hit;
            }
            Path jar = entries.get(binary);
            if (jar == null) {
                return null;
            }
            try (JarFile file = new JarFile(jar.toFile())) {
                try (var in = file.getInputStream(file.getJarEntry(binary + ".class"))) {
                    ClassFile cf = ClassFile.read(in.readAllBytes());
                    cache.put(binary, cf);
                    return cf;
                }
            }
        }
    }

    /** 一个类的产出计划。 */
    static final class Plan {
        final String binary;
        final ClassFile cf;
        final boolean full;
        List<String> typeParams = List.of();
        String superType;
        List<String> interfaces = new ArrayList<>();
        final List<ClassFile.Member> fields = new ArrayList<>();
        final List<OutMethod> constructors = new ArrayList<>();
        final List<OutMethod> methods = new ArrayList<>();
        final List<String> enumConstants = new ArrayList<>();
        String retention;
        String target;
        final List<Plan> nested = new ArrayList<>();

        Plan(String binary, ClassFile cf, boolean full) {
            this.binary = binary;
            this.cf = cf;
            this.full = full;
        }

        boolean isNested() {
            return binary.indexOf('$') >= 0;
        }

        boolean isInterface() {
            return cf.is(ClassFile.INTERFACE);
        }

        boolean isAnnotation() {
            return cf.is(ClassFile.ANNOTATION);
        }

        boolean isEnum() {
            return cf.is(ClassFile.ENUM);
        }

        String simpleName() {
            String tail = binary.substring(binary.lastIndexOf('$') + 1);
            return tail.substring(tail.lastIndexOf('/') + 1);
        }

        String packageName() {
            int cut = binary.lastIndexOf('/');
            return cut < 0 ? "" : Sig.sourceName(binary.substring(0, cut));
        }
    }

    /** 计算类型闭包并为每个类建立产出计划。 */
    static final class Gen {
        final JarIndex index;
        final Set<String> full;
        final List<String> external;
        final Map<String, Plan> plans = new TreeMap<>();
        final Deque<String> queue = new ArrayDeque<>();
        final Set<String> queued = new HashSet<>();
        final List<String> warnings = new ArrayList<>();

        private final Map<String, Boolean> fullMemo = new HashMap<>();

        Gen(JarIndex index, Set<String> full, List<String> external) {
            this.index = index;
            this.full = full;
            this.external = external;
            Sig.nesting(new Sig.Nesting() {
                @Override
                public boolean exists(String binary) {
                    return index.has(binary);
                }

                @Override
                public boolean isInner(String binary) {
                    try {
                        ClassFile cf = index.load(binary);
                        return cf != null && cf.selfAccess >= 0 && (cf.selfAccess & ClassFile.STATIC) == 0;
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }

                @Override
                public int typeParamCount(String binary) {
                    try {
                        ClassFile cf = index.load(binary);
                        return cf == null ? 0 : Sig.typeParamNames(cf.signature).size();
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }
            });
        }

        void run() {
            for (String root : full) {
                if (!index.has(root)) {
                    throw new IllegalStateException("--full 指定的类不在参考 jar 内: " + root);
                }
                enqueue(root);
            }
            while (!queue.isEmpty()) {
                step(queue.poll());
            }
        }

        private void enqueue(String binary) {
            if (queued.add(binary)) {
                queue.add(binary);
            }
        }

        /**
         * 完整类的判定：显式指定、完整类的嵌套类，或继承 / 实现了完整类型的类。最后一类必须完整——
         * 不透明桩没有成员，无法实现后者声明的抽象方法。
         */
        private boolean isFull(String binary) {
            Boolean hit = fullMemo.get(binary);
            if (hit != null) {
                return hit;
            }
            boolean result = computeFull(binary);
            fullMemo.put(binary, result);
            return result;
        }

        private boolean computeFull(String binary) {
            if (full.contains(binary)) {
                return true;
            }
            int cut = binary.lastIndexOf('$');
            if (cut > 0 && isFull(binary.substring(0, cut))) {
                return true;
            }
            try {
                ClassFile cf = index.load(binary);
                if (cf == null) {
                    return false;
                }
                // 只看擦除后的直接父类型：泛型签名里的类型实参不算继承关系，且类可能把自己用作类型实参，
                // 按签名遍历会回到自身
                return (cf.superName != null && isFull(cf.superName))
                        || cf.interfaces.stream().anyMatch(this::isFull);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        Kind kind(String internal) {
            if (internal.startsWith("java/") || internal.startsWith("javax/") || internal.startsWith("jdk/")) {
                return Kind.JDK;
            }
            if (!index.has(internal)) {
                return external.stream().anyMatch(internal::startsWith) ? Kind.EXTERNAL : Kind.UNRESOLVED;
            }
            try {
                // protected 的嵌套类型对其子类可见，业务代码继承完整类时会直接用到，因此同样需要产出桩；
                // 包私有的类型跨包不可达，引用它的成员业务代码也无从调用
                return (index.load(internal).sourceAccess() & (ClassFile.PUBLIC | ClassFile.PROTECTED)) != 0
                        ? Kind.STUB : Kind.UNRESOLVED;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        private List<String> unresolved(List<String> refs) {
            return refs.stream().filter(r -> kind(r) == Kind.UNRESOLVED).distinct().toList();
        }

        private void enqueueStubs(List<String> refs) {
            refs.stream().filter(r -> kind(r) == Kind.STUB).forEach(this::enqueue);
        }

        private boolean allStubs(List<String> refs) {
            return refs.stream().allMatch(r -> kind(r) == Kind.STUB);
        }

        private void step(String binary) {
            ClassFile cf;
            try {
                cf = index.load(binary);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            if (cf == null) {
                return;
            }
            Plan plan = new Plan(binary, cf, isFull(binary));
            plans.put(binary, plan);
            if (plan.isNested()) {
                enqueue(binary.substring(0, binary.lastIndexOf('$')));
            }

            Sig.Header header = Sig.header(cf.signature, cf.superName, cf.interfaces);
            if (plan.full) {
                List<String> bad = new ArrayList<>(unresolved(header.typeParamRefs()));
                bad.addAll(unresolved(header.superRefs()));
                header.interfaceRefs().forEach(refs -> bad.addAll(unresolved(refs)));
                if (!bad.isEmpty()) {
                    throw new IllegalStateException("类头引用了无法解析的类型（补 --external 或参考 jar）: "
                            + binary + " -> " + bad);
                }
                plan.typeParams = header.typeParams();
                plan.superType = header.superType();
                plan.interfaces.addAll(header.interfaces());
                // 注解类型在类文件里把 java.lang.annotation.Annotation 记作接口，源码中不可显式写出
                if (plan.isAnnotation()) {
                    plan.interfaces.removeIf("java.lang.annotation.Annotation"::equals);
                }
            } else {
                // 不透明桩只保留同样来自参考 jar 的父类型：它在不透明桩里没有方法可实现外部接口的抽象成员，
                // 而业务代码只把它当不透明句柄传递，从不依赖它对外部类型的可赋值性
                plan.typeParams = Sig.typeParamNames(cf.signature);
                if (header.superType() != null && allStubs(header.superRefs())) {
                    plan.superType = header.superType();
                }
                for (int i = 0; i < header.interfaces().size(); i++) {
                    if (allStubs(header.interfaceRefs().get(i))) {
                        plan.interfaces.add(header.interfaces().get(i));
                    }
                }
            }
            enqueueStubs(header.typeParamRefs());
            enqueueStubs(header.superRefs());
            header.interfaceRefs().forEach(this::enqueueStubs);
            if (plan.isEnum()) {
                // 枚举常量在两类桩里都要保留：业务代码以类型安全的方式引用它们，不透明枚举同样如此
                for (ClassFile.Member m : cf.fields) {
                    if (m.desc.equals("L" + binary + ";") && !m.is(ClassFile.SYNTHETIC)) {
                        plan.enumConstants.add(m.name);
                    }
                }
            }
            if (!plan.full) {
                return;
            }

            for (ClassFile.Member m : cf.fields) {
                if (!printable(m, false, plan.isEnum())) {
                    continue;
                }
                if (plan.isEnum() && m.desc.equals("L" + binary + ";")) {
                    continue;
                }
                List<String> refs = new ArrayList<>();
                Sig.type(m.signature != null ? m.signature : m.desc, refs::add);
                if (!unresolved(refs).isEmpty()) {
                    warnings.add("跳过字段 " + binary + "." + m.name + "，签名引用了无法解析的类型 " + unresolved(refs));
                    continue;
                }
                enqueueStubs(refs);
                plan.fields.add(m);
            }
            for (ClassFile.Member m : cf.methods) {
                if (!printable(m, true, plan.isEnum())) {
                    continue;
                }
                List<String> refs = new ArrayList<>();
                Sig.Method sig = Sig.method(m.signature != null ? m.signature : m.desc, refs::add);
                m.exceptions.forEach(refs::add);
                if (!unresolved(refs).isEmpty()) {
                    if (m.is(ClassFile.ABSTRACT)) {
                        throw new IllegalStateException("抽象成员的签名引用了无法解析的类型（补 --external 或参考 jar）: "
                                + binary + "." + m.name + " -> " + unresolved(refs));
                    }
                    warnings.add("跳过方法 " + binary + "." + m.name + "，签名引用了无法解析的类型 " + unresolved(refs));
                    continue;
                }
                enqueueStubs(refs);
                (m.name.equals("<init>") ? plan.constructors : plan.methods).add(new OutMethod(m, sig));
            }
            if (plan.isAnnotation()) {
                readMetaAnnotations(plan);
            }
        }

        private static boolean printable(ClassFile.Member m, boolean method, boolean ownerEnum) {
            if (m.is(ClassFile.PRIVATE) || m.is(ClassFile.SYNTHETIC) || m.name.equals("<clinit>")) {
                return false;
            }
            if (method && m.is(ClassFile.BRIDGE)) {
                return false;
            }
            return !(ownerEnum && ENUM_SYNTHETIC.contains(m.name));
        }

        /** 注解类型的 Retention / Target 必须原样保留：业务代码在运行时按它读取注解。 */
        private void readMetaAnnotations(Plan plan) {
            ClassFile cf = plan.cf;
            if (cf.annotations == null) {
                return;
            }
            try {
                DataInputStream in = new DataInputStream(new ByteArrayInputStream(cf.annotations));
                for (int i = in.readUnsignedShort(); i > 0; i--) {
                    String type = cf.utf8(in.readUnsignedShort());
                    for (int k = in.readUnsignedShort(); k > 0; k--) {
                        cf.utf8(in.readUnsignedShort());
                        String value = cf.elementValue(in);
                        if (type.equals("Ljava/lang/annotation/Retention;")) {
                            plan.retention = value;
                        } else if (type.equals("Ljava/lang/annotation/Target;")) {
                            plan.target = value;
                        }
                    }
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    /** 把产出计划写成 Java 源码，每个顶层类一个文件，嵌套类写在外层类内部。 */
    static final class Emitter {
        private static final String INDENT = "    ";
        private static Map<String, Plan> plans;
        private static Map<String, String> binaryBySource;

        private Emitter() {
        }

        static void write(Path out, Map<String, Plan> all, String source) throws IOException {
            plans = all;
            binaryBySource = new HashMap<>();
            for (Plan plan : all.values()) {
                binaryBySource.put(Sig.sourceName(plan.binary), plan.binary);
            }
            for (Plan plan : all.values()) {
                if (plan.isNested()) {
                    plans.get(plan.binary.substring(0, plan.binary.lastIndexOf('$'))).nested.add(plan);
                }
            }
            // 先按上次的清单删除旧产物：类型闭包缩小时，不再被引用的桩必须随之消失
            Path manifest = out.resolveSibling("stubgen.manifest");
            if (Files.exists(manifest)) {
            for (String line : Files.readAllLines(manifest, StandardCharsets.UTF_8)) {
                // 清单每行为「F/O 二进制名」：F 为完整桩，O 为不透明桩；# 起首的是说明行
                if (!line.isBlank() && !line.startsWith("#")) {
                    Files.deleteIfExists(out.resolve(line.substring(2).trim() + ".java"));
                }
            }
            }
            List<String> generated = new ArrayList<>();
            for (Plan plan : plans.values()) {
                generated.add((plan.full ? "F " : "O ") + plan.binary);
                if (plan.isNested()) {
                    continue;
                }
                StringBuilder b = new StringBuilder();
                b.append("// 编译桩：由 StubGen 依据 ").append(source)
                        .append(" 生成，只含签名、不含实现，不进发布包。请勿手工修改；重新生成方式见模块说明。\n")
                        .append("package ").append(plan.packageName()).append(";\n\n");
                emit(b, plan, "");
                Path file = out.resolve(plan.binary + ".java");
                Files.createDirectories(file.getParent());
                Files.writeString(file, b.toString(), StandardCharsets.UTF_8);
            }
            List<String> lines = new ArrayList<>();
            // 首行记录生成所用的 jar：契约校验对它全量严格比对，对其他版本只比对业务代码引用到的成员
            lines.add("# source: " + source);
            lines.addAll(generated);
            Files.write(manifest, lines, StandardCharsets.UTF_8);
        }

        private static void emit(StringBuilder b, Plan plan, String indent) {
            ClassFile cf = plan.cf;
            int acc = cf.sourceAccess();
            boolean record = cf.isRecord();
            boolean interfaceLike = plan.isInterface() || plan.isAnnotation();
            b.append(indent).append("/**\n").append(indent).append(" * ")
                    .append(Sig.sourceName(plan.binary)).append(" 的编译桩。\n")
                    .append(indent).append(" *\n").append(indent).append(" * @author Zm_Mmm\n")
                    .append(indent).append(" * @since 2026-12-15\n").append(indent).append(" */\n").append(indent);
            if (plan.isAnnotation()) {
                if (plan.retention != null) {
                    b.append("@java.lang.annotation.Retention(").append(plan.retention).append(")\n").append(indent);
                }
                if (plan.target != null) {
                    b.append("@java.lang.annotation.Target(").append(plan.target).append(")\n").append(indent);
                }
            }
            b.append(plan.isNested() ? visibility(acc) : "public ");
            // record 与枚举隐含 static / final；嵌套 record 必须显式写出 static，否则 javac 会把它当作内部类，
            // 给构造器加上外部类参数，签名随之改变
            if (plan.isNested() && !interfaceLike && !plan.isEnum() && (acc & ClassFile.STATIC) != 0) {
                b.append("static ");
            }
            if (!interfaceLike && !plan.isEnum() && (acc & ClassFile.ABSTRACT) != 0) {
                b.append("abstract ");
            }
            if (!interfaceLike && !plan.isEnum() && (acc & ClassFile.FINAL) != 0) {
                b.append("final ");
            }
            b.append(plan.isAnnotation() ? "@interface " : plan.isInterface() ? "interface "
                    : plan.isEnum() ? "enum " : "class ");
            b.append(plan.simpleName());
            joinTypeParams(b, plan.typeParams);
            if (!plan.isEnum() && !interfaceLike && plan.superType != null
                    && !plan.superType.equals("java.lang.Object") && !record) {
                b.append(" extends ").append(plan.superType);
            }
            if (!plan.interfaces.isEmpty()) {
                b.append(interfaceLike ? " extends " : " implements ").append(String.join(", ", plan.interfaces));
            }
            b.append(" {\n");
            String in = indent + INDENT;
            if (plan.isAnnotation()) {
                for (OutMethod om : plan.methods) {
                    b.append(in).append(om.sig().ret()).append(' ').append(om.member().name).append("()");
                    if (om.member().annotationDefault != null) {
                        String value;
                        try {
                            value = cf.elementValue(new DataInputStream(
                                    new ByteArrayInputStream(om.member().annotationDefault)));
                        } catch (IOException e) {
                            throw new UncheckedIOException(e);
                        }
                        if (value != null) {
                            b.append(" default ").append(value);
                        }
                    }
                    b.append(";\n");
                }
            } else {
                if (plan.isEnum()) {
                    for (int i = 0; i < plan.enumConstants.size(); i++) {
                        b.append(in).append(plan.enumConstants.get(i));
                        b.append(i == plan.enumConstants.size() - 1 ? ";" : ",").append('\n');
                    }
                }
                for (ClassFile.Member m : plan.fields) {
                    emitField(b, plan, m, in);
                }
                for (OutMethod om : plan.constructors) {
                    emitConstructor(b, plan, om, in);
                }
                for (OutMethod om : plan.methods) {
                    emitMethod(b, plan, om, in);
                }
            }
            for (Plan nested : plan.nested) {
                b.append('\n');
                emit(b, nested, in);
            }
            b.append(indent).append("}\n");
        }

        private static void emitField(StringBuilder b, Plan plan, ClassFile.Member m, String in) {
            String type = Sig.type(m.signature != null ? m.signature : m.desc, n -> {
            });
            b.append(in);
            if (!plan.isInterface()) {
                b.append(visibility(m.access));
                if (m.is(ClassFile.STATIC)) {
                    b.append("static ");
                }
                if (m.is(ClassFile.FINAL)) {
                    b.append("final ");
                }
            }
            b.append(type).append(' ').append(m.name);
            String init = null;
            if (m.constantIndex != 0) {
                init = plan.cf.constant(m.constantIndex, m.desc);
            } else if (plan.isInterface() || (m.is(ClassFile.STATIC) && m.is(ClassFile.FINAL))) {
                init = zero(m.desc);
            }
            b.append(init == null ? "" : " = " + init).append(";\n");
        }

        private static void emitConstructor(StringBuilder b, Plan plan, OutMethod om, String in) {
            ClassFile.Member m = om.member();
            b.append(in).append(visibility(m.access));
            joinTypeParams(b, om.sig().typeParams());
            b.append(plan.simpleName()).append('(').append(params(m, om.sig())).append(')')
                    .append(thrown(m)).append(" {\n");
            if (forwardsToSuper(plan, om.sig())) {
                StringBuilder call = new StringBuilder();
                for (int i = 0; i < om.sig().params().size(); i++) {
                    call.append(i == 0 ? "" : ", ").append('p').append(i);
                }
                b.append(in).append(INDENT).append("super(").append(call).append(");\n");
            }
            for (ClassFile.Member f : plan.fields) {
                if (f.is(ClassFile.FINAL) && !f.is(ClassFile.STATIC) && f.constantIndex == 0) {
                    b.append(in).append(INDENT).append("this.").append(f.name).append(" = ").append(zero(f.desc)).append(";\n");
                }
            }
            b.append(in).append(INDENT).append(STUB_BODY).append('\n').append(in).append("}\n");
        }

        /** 父类桩里有能接收同一组参数的构造器时返回 true：业务类经子类构造器调 super，桩必须把参数继续上转。 */
        private static boolean forwardsToSuper(Plan plan, Sig.Method sig) {
            Plan sup = plan.cf.superName == null ? null : plans.get(plan.cf.superName);
            if (sup == null || sup.constructors.isEmpty()) {
                return false;
            }
            for (OutMethod ctor : sup.constructors) {
                List<String> want = ctor.sig().params();
                boolean ok = want.size() == sig.params().size();
                for (int i = 0; ok && i < want.size(); i++) {
                    ok = assignable(sig.params().get(i), want.get(i));
                }
                if (ok) {
                    return true;
                }
            }
            return false;
        }

        /** 源码类型 from 能否赋给 to：只沿桩的继承关系判断；数组、基本类型与类型变量要求完全相同。 */
        private static boolean assignable(String from, String to) {
            if (from.equals(to)) {
                return true;
            }
            String source = binaryBySource.get(erase(from));
            String target = binaryBySource.get(erase(to));
            if (source == null || target == null) {
                return false;
            }
            Deque<String> queue = new ArrayDeque<>();
            Set<String> seen = new HashSet<>();
            queue.add(source);
            while (!queue.isEmpty()) {
                String current = queue.poll();
                if (!seen.add(current)) {
                    continue;
                }
                if (current.equals(target)) {
                    return true;
                }
                Plan plan = plans.get(current);
                if (plan != null) {
                    if (plan.cf.superName != null) {
                        queue.add(plan.cf.superName);
                    }
                    queue.addAll(plan.cf.interfaces);
                }
            }
            return false;
        }

        private static String erase(String type) {
            int cut = type.indexOf('<');
            return cut < 0 ? type : type.substring(0, cut);
        }

        private static void emitMethod(StringBuilder b, Plan plan, OutMethod om, String in) {
            ClassFile.Member m = om.member();
            boolean abstractMethod = m.is(ClassFile.ABSTRACT);
            b.append(in);
            if (plan.isInterface()) {
                if (!abstractMethod) {
                    b.append(m.is(ClassFile.STATIC) ? "static " : "default ");
                }
            } else {
                b.append(visibility(m.access));
                if (m.is(ClassFile.STATIC)) {
                    b.append("static ");
                }
                if (abstractMethod) {
                    b.append("abstract ");
                } else if (m.is(ClassFile.FINAL)) {
                    b.append("final ");
                }
            }
            joinTypeParams(b, om.sig().typeParams());
            b.append(om.sig().ret()).append(' ').append(m.name).append('(').append(params(m, om.sig())).append(')')
                    .append(thrown(m));
            if (abstractMethod || m.is(ClassFile.NATIVE)) {
                b.append(";\n");
            } else {
                b.append(" { ").append(STUB_BODY).append(" }\n");
            }
        }

        private static void joinTypeParams(StringBuilder b, List<String> typeParams) {
            if (!typeParams.isEmpty()) {
                b.append('<').append(String.join(", ", typeParams)).append('>');
            }
        }

        private static String params(ClassFile.Member m, Sig.Method sig) {
            List<String> params = sig.params();
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < params.size(); i++) {
                if (i > 0) {
                    b.append(", ");
                }
                String type = params.get(i);
                boolean varargs = m.is(ClassFile.VARARGS) && i == params.size() - 1 && type.endsWith("[]");
                b.append(varargs ? type.substring(0, type.length() - 2) : type).append(varargs ? "... " : " ").append('p').append(i);
            }
            return b.toString();
        }

        private static String thrown(ClassFile.Member m) {
            return m.exceptions.isEmpty() ? ""
                    : " throws " + String.join(", ", m.exceptions.stream().map(Sig::sourceName).toList());
        }

        private static String visibility(int access) {
            if ((access & ClassFile.PUBLIC) != 0) {
                return "public ";
            }
            return (access & ClassFile.PROTECTED) != 0 ? "protected " : "";
        }

        /** 常量字段缺失常量池值时的占位初值，仅为让源码合法。 */
        private static String zero(String desc) {
            return switch (desc.charAt(0)) {
                case 'Z' -> "false";
                case 'C' -> "'\\0'";
                case 'J' -> "0L";
                case 'F' -> "0F";
                case 'D' -> "0D";
                case 'B', 'S', 'I' -> "0";
                default -> "null";
            };
        }
    }

    public static void main(String[] args) throws IOException {
        List<Path> jars = new ArrayList<>();
        Set<String> full = new LinkedHashSet<>();
        List<String> external = new ArrayList<>();
        Path out = null;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--jar" -> jars.add(Path.of(args[++i]));
                case "--out" -> out = Path.of(args[++i]);
                case "--full" -> full.add(args[++i].replace('.', '/'));
                case "--full-file" -> Files.readAllLines(Path.of(args[++i])).stream()
                        .map(String::trim).filter(line -> !line.isEmpty() && !line.startsWith("#"))
                        .forEach(line -> full.add(line.replace('.', '/')));
                case "--external" -> external.add(args[++i]);
                default -> throw new IllegalArgumentException("unknown option " + args[i]);
            }
        }
        if (out == null || jars.isEmpty() || full.isEmpty()) {
            throw new IllegalArgumentException("--out、--jar、--full 均为必填");
        }
        Gen gen = new Gen(new JarIndex(jars), full, external);
        gen.run();
        Emitter.write(out, gen.plans, String.join(", ", jars.stream().map(p -> p.getFileName().toString()).toList()));
        long fullCount = gen.plans.values().stream().filter(p -> p.full).count();
        System.out.println("已生成 " + gen.plans.values().stream().filter(p -> !p.isNested()).count() + " 个源码文件，类型 "
                + gen.plans.size() + " 个（完整 " + fullCount + "，不透明 " + (gen.plans.size() - fullCount) + "）");
        gen.warnings.forEach(w -> System.out.println("  提示: " + w));
    }
}
