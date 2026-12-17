package com.zm.kilacraft.stubs.stubgen;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 编译桩的守护测试：桩与参考 jar 的契约校验，以及桩不进发布包的配置核对。
 *
 * <p>桩只用于编译，运行时生效的是服务器上的真实插件，桩与真实 API 的任何偏差都只会在运行时暴露为
 * {@code NoSuchMethodError} 一类错误，契约校验是唯一的拦截点。完整桩必须与真实类逐项一致，不透明桩只约束类头。
 * 找不到参考 jar 时契约校验整组跳过：真实 jar 不入库，贡献者的构建不应因此失败。</p>
 *
 * @author Zm_Mmm
 * @since 2026-12-15
 */
class StubContractTest {

    private static final Path MANIFEST = Path.of("compat-stubs/src/main/stubgen.manifest");
    private static final int MEMBER_ACCESS = ClassFile.PUBLIC | ClassFile.PROTECTED | ClassFile.PRIVATE
            | ClassFile.STATIC | ClassFile.ABSTRACT | ClassFile.FINAL | ClassFile.VARARGS;
    private static final Set<String> ENUM_GENERATED = Set.of("values", "valueOf", "$values", "$VALUES");

    /** 桩参与主工程编译，会出现在编译输出里；每个桩所在的包都必须被排除规则覆盖，否则会随发布包分发。 */
    @Test
    void packagingExcludesEveryStubPackage() throws Exception {
        String pom = Files.readString(rootDir().resolve("pom.xml"));
        List<String> shade = excludes(pluginBlock(pom, "maven-shade-plugin"), "/**");
        List<String> jacoco = excludes(pluginBlock(pom, "jacoco-maven-plugin"), "/*");
        Set<String> binaries = manifest(Files.readString(rootDir().resolve(MANIFEST))).keySet();
        assertFalse(binaries.isEmpty(), "桩清单为空");
        for (String binary : binaries) {
            String pkg = binary.substring(0, Math.max(0, binary.lastIndexOf('/')));
            assertTrue(covered(pkg, shade), () -> "shade 过滤器没有覆盖桩所在的包 " + pkg + "，桩会进发布包");
            assertTrue(covered(pkg, jacoco), () -> "JaCoCo 排除没有覆盖桩所在的包 " + pkg + "，桩不是被测代码");
        }
    }

    /** 取某插件配置段里以指定后缀写出的排除规则，返回去掉后缀的包路径。 */
    private static List<String> excludes(String block, String suffix) {
        List<String> patterns = new ArrayList<>();
        for (String part : block.split("<exclude>")) {
            int end = part.indexOf("</exclude>");
            if (end > suffix.length()) {
                patterns.add(part.substring(0, end - suffix.length()));
            }
        }
        return patterns;
    }

    private static boolean covered(String pkg, List<String> patterns) {
        return pkg.isEmpty() || patterns.stream().anyMatch(p -> pkg.equals(p) || pkg.startsWith(p + "/"));
    }

    @Test
    void stubsMatchReferenceJars() throws Exception {
        Path rootDir = rootDir();
        List<Path> jars = referenceJars(rootDir);
        Assumptions.assumeTrue(!jars.isEmpty(), "未找到参考 jar，跳过契约校验");
        String manifestText = Files.readString(rootDir.resolve(MANIFEST));
        Map<String, Boolean> full = manifest(manifestText);
        Map<String, ClassFile> stubs = stubClasses(rootDir, full.keySet());
        Set<String> generatedFrom = generatedFrom(manifestText);
        Usage usage = usedMembers(rootDir, full.keySet());

        for (Path jar : jars) {
            StubGen.JarIndex index = new StubGen.JarIndex(List.of(jar));
            boolean isSource = generatedFrom.contains(jar.getFileName().toString());
            List<String> failures = new ArrayList<>();
            for (Map.Entry<String, ClassFile> entry : stubs.entrySet()) {
                // 其他版本里，业务代码从未引用的桩类型无需存在
                if (!isSource && !usage.types().contains(entry.getKey())) {
                    continue;
                }
                ClassFile real = index.load(entry.getKey());
                if (real == null) {
                    failures.add(Sig.sourceName(entry.getKey()) + ": 参考 jar 中不存在该类");
                } else if (isSource) {
                    compare(entry.getKey(), entry.getValue(), real, Boolean.TRUE.equals(full.get(entry.getKey())), failures);
                } else {
                    compareUsed(entry.getKey(), entry.getValue(), real, index, usage.members(), failures);
                }
            }
            String scope = isSource ? "生成桩所用版本，全量严格比对" : "其他版本，仅比对业务代码引用的成员";
            assertTrue(failures.isEmpty(),
                    () -> jar.getFileName() + "（" + scope + "）与桩不一致，共 " + failures.size() + " 处:\n"
                            + String.join("\n", failures));
        }
        System.out.println("[stub-contract] 桩类型 " + stubs.size() + " 个，业务代码引用的桩类型 " + usage.types().size()
                + " 个、桩成员 " + usage.members().size() + " 个，参考 jar " + jars.size() + " 个");
    }

    /** 业务代码对桩的使用面：引用到的成员（「源码类名.名字描述符」）与类型（内部名）。 */
    private record Usage(Set<String> members, Set<String> types) {
    }

    /** 业务字节码（编译输出里除桩以外的类）引用到的桩成员与桩类型。 */
    private static Usage usedMembers(Path rootDir, Set<String> stubs) throws IOException {
        Path classes = rootDir.resolve("target/classes");
        Set<String> used = new TreeSet<>();
        Set<String> types = new TreeSet<>();
        try (var walk = Files.walk(classes)) {
            for (Path file : walk.filter(p -> p.toString().endsWith(".class")).toList()) {
                String path = classes.relativize(file).toString().replace('\\', '/');
                String binary = path.substring(0, path.length() - 6);
                if (stubs.contains(binary)) {
                    continue;
                }
                ClassFile cf = ClassFile.read(Files.readAllBytes(file));
                List<String> refs = new ArrayList<>();
                Sig.Header header = Sig.header(cf.signature, cf.superName, cf.interfaces);
                refs.addAll(header.typeParamRefs());
                refs.addAll(header.superRefs());
                header.interfaceRefs().forEach(refs::addAll);
                for (List<ClassFile.Member> members : List.of(cf.fields, cf.methods)) {
                    for (ClassFile.Member member : members) {
                        describe(member.signature != null ? member.signature : member.desc, refs::add);
                        member.exceptions.forEach(refs::add);
                    }
                }
                for (String[] ref : cf.refs) {
                    refs.add(ref[0]);
                    describe(ref[2], refs::add);
                    if (stubs.contains(ref[0])) {
                        used.add(Sig.sourceName(ref[0]) + "." + ref[1] + ref[2]);
                    }
                }
                for (String ref : refs) {
                    if (stubs.contains(ref)) {
                        types.add(ref);
                    }
                }
            }
        }
        return new Usage(used, types);
    }

    /** 解析一个描述符或泛型签名（方法或字段），把它引用到的类报给调用方。 */
    private static void describe(String text, java.util.function.Consumer<String> refs) {
        // 泛型方法的签名以类型参数段「<...>」开头，先去掉再判断是方法还是字段
        String body = text;
        if (text.startsWith("<")) {
            int depth = 0;
            int end = 0;
            for (; end < text.length(); end++) {
                char c = text.charAt(end);
                if (c == '<') {
                    depth++;
                } else if (c == '>' && --depth == 0) {
                    break;
                }
            }
            body = text.substring(end + 1);
        }
        if (body.startsWith("(")) {
            Sig.method(text, refs);
        } else {
            Sig.type(text, refs);
        }
    }

    /**
     * 桩不是由这个版本的真实类生成的：第三方插件各版本之间 API 会有出入，桩里多出的成员业务代码并不调用。
     * 这里只保证类型身份与业务代码实际引用到的成员在该版本中可用——它们才是运行时链接的依赖。
     */
    private static void compareUsed(String binary, ClassFile stub, ClassFile real, StubGen.JarIndex index,
                                    Set<String> used, List<String> failures) throws IOException {
        String at = Sig.sourceName(binary);
        int kind = ClassFile.INTERFACE | ClassFile.ANNOTATION | ClassFile.ENUM;
        if ((stub.sourceAccess() & kind) != (real.sourceAccess() & kind)) {
            failures.add(at + ": 类型种类不一致");
        }
        if (!Sig.typeParamNames(stub.signature).equals(Sig.typeParamNames(real.signature))) {
            failures.add(at + ": 类型参数不一致");
        }
        if (!Objects.equals(stub.superName, real.superName) && !"java/lang/Object".equals(stub.superName)) {
            failures.add(at + ": 父类不一致，桩 " + stub.superName + " / 真实 " + real.superName);
        }
        List<String> stubIfaces = new ArrayList<>(stub.interfaces);
        stubIfaces.removeIf("java/lang/annotation/Annotation"::equals);
        List<String> realIfaces = new ArrayList<>(real.interfaces);
        realIfaces.removeIf("java/lang/annotation/Annotation"::equals);
        if (!realIfaces.containsAll(stubIfaces)) {
            failures.add(at + ": 接口不一致，桩 " + stubIfaces);
        }

        for (List<ClassFile.Member> members : List.of(stub.fields, stub.methods)) {
            for (ClassFile.Member member : members) {
                if (member.is(ClassFile.SYNTHETIC) || member.is(ClassFile.BRIDGE) || member.name.equals("<clinit>")) {
                    continue;
                }
                String label = at + "." + member.name + member.desc;
                if (!used.contains(label)) {
                    continue;
                }
                ClassFile.Member actual = findMember(index, binary, member.name, member.desc);
                if (actual == null) {
                    failures.add(label + ": 此版本的真实类及其父类型中不存在");
                } else if (member.is(ClassFile.STATIC) != actual.is(ClassFile.STATIC)) {
                    failures.add(label + ": static 标志不一致，运行时将触发 IncompatibleClassChangeError");
                } else if (member.is(ClassFile.PUBLIC) && !actual.is(ClassFile.PUBLIC)
                        || member.is(ClassFile.PROTECTED) && !actual.is(ClassFile.PUBLIC) && !actual.is(ClassFile.PROTECTED)) {
                    failures.add(label + ": 此版本中的可见性更窄");
                }
            }
        }
    }

    /** 沿真实类的继承关系查找成员；JVM 运行时正是这样解析引用的。 */
    private static ClassFile.Member findMember(StubGen.JarIndex index, String binary, String name, String desc)
            throws IOException {
        java.util.Deque<String> queue = new java.util.ArrayDeque<>(List.of(binary));
        Set<String> seen = new java.util.HashSet<>();
        while (!queue.isEmpty()) {
            String current = queue.poll();
            if (!seen.add(current)) {
                continue;
            }
            ClassFile cf = index.load(current);
            if (cf == null) {
                continue;
            }
            for (List<ClassFile.Member> members : List.of(cf.fields, cf.methods)) {
                for (ClassFile.Member member : members) {
                    if (!member.is(ClassFile.SYNTHETIC) && member.name.equals(name) && member.desc.equals(desc)) {
                        return member;
                    }
                }
            }
            if (cf.superName != null) {
                queue.add(cf.superName);
            }
            queue.addAll(cf.interfaces);
        }
        return null;
    }

    private static Path rootDir() throws Exception {
        return Path.of(StubContractTest.class.getProtectionDomain().getCodeSource().getLocation().toURI())
                .getParent().getParent();
    }

    /** 某个插件在 pom 中的配置段（从 artifactId 起到该 plugin 结束）。 */
    private static String pluginBlock(String pom, String artifactId) {
        int start = pom.indexOf("<artifactId>" + artifactId + "</artifactId>");
        assertTrue(start >= 0, "pom.xml 中找不到插件 " + artifactId);
        return pom.substring(start, pom.indexOf("</plugin>", start));
    }

    private static void compare(String binary, ClassFile stub, ClassFile real, boolean full,
                                List<String> failures) throws IOException {
        String at = Sig.sourceName(binary);
        // 不透明桩只保证类型身份：它丢弃外部父类型与抽象方法，abstract / final 随之不同，属预期
        int kind = ClassFile.INTERFACE | ClassFile.ANNOTATION | ClassFile.ENUM;
        if ((stub.sourceAccess() & kind) != (real.sourceAccess() & kind)
                || (full && (stub.sourceAccess() & ClassFile.ABSTRACT) != (real.sourceAccess() & ClassFile.ABSTRACT))) {
            failures.add(at + ": 类型种类或 abstract 标志不一致");
        }
        if (full && !real.isRecord() && (stub.sourceAccess() & ClassFile.FINAL) != (real.sourceAccess() & ClassFile.FINAL)) {
            failures.add(at + ": final 标志不一致");
        }
        List<String> stubParams = Sig.typeParamNames(stub.signature);
        if (!stubParams.equals(Sig.typeParamNames(real.signature))) {
            failures.add(at + ": 类型参数不一致，桩 " + stubParams + " / 真实 " + Sig.typeParamNames(real.signature));
        }
        if (full && !Objects.equals(normalize(stub.signature), normalize(real.signature))) {
            failures.add(at + ": 类头泛型签名不一致，桩 " + stub.signature + " / 真实 " + real.signature);
        }
        boolean superOk = Objects.equals(stub.superName, real.superName)
                || ((real.isRecord() || !full) && "java/lang/Object".equals(stub.superName));
        if (!superOk) {
            failures.add(at + ": 父类不一致，桩 " + stub.superName + " / 真实 " + real.superName);
        }
        List<String> stubIfaces = new ArrayList<>(stub.interfaces);
        stubIfaces.removeIf("java/lang/annotation/Annotation"::equals);
        List<String> realIfaces = new ArrayList<>(real.interfaces);
        realIfaces.removeIf("java/lang/annotation/Annotation"::equals);
        if (full ? !stubIfaces.equals(realIfaces) : !realIfaces.containsAll(stubIfaces)) {
            failures.add(at + ": 接口不一致，桩 " + stubIfaces + " / 真实 " + realIfaces);
        }

        for (ClassFile.Member member : stub.fields) {
            // 枚举常量在两类桩里都保留，其顺序由下方 enumConstants 单独比对
            boolean enumConstant = real.is(ClassFile.ENUM) && member.desc.equals("L" + binary + ";");
            if (!enumConstant) {
                compareMember(at, member, real.fields, full, false, stub, real, failures);
            }
        }
        for (ClassFile.Member member : stub.methods) {
            compareMember(at, member, real.methods, full, true, stub, real, failures);
        }
        if (real.is(ClassFile.ENUM)) {
            List<String> stubConstants = enumConstants(stub, binary);
            if (!stubConstants.equals(enumConstants(real, binary))) {
                failures.add(at + ": 枚举常量顺序不一致，桩 " + stubConstants);
            }
        }
        if (real.is(ClassFile.ANNOTATION)) {
            for (String meta : List.of("Ljava/lang/annotation/Retention;", "Ljava/lang/annotation/Target;")) {
                if (!Objects.equals(metaAnnotation(stub, meta), metaAnnotation(real, meta))) {
                    failures.add(at + ": 元注解 " + meta + " 不一致");
                }
            }
        }
    }

    private static void compareMember(String at, ClassFile.Member member, List<ClassFile.Member> realMembers,
                                      boolean full, boolean method, ClassFile stub, ClassFile real, List<String> failures) {
        if (member.is(ClassFile.SYNTHETIC) || member.is(ClassFile.BRIDGE) || member.name.equals("<clinit>")) {
            return;
        }
        boolean constructor = method && member.name.equals("<init>");
        // 枚举的构造器与 values / valueOf 由 javac 隐式生成，形态取决于桩里是否保留常量体，不作比对
        if (real.is(ClassFile.ENUM) && (constructor || ENUM_GENERATED.contains(member.name))) {
            return;
        }
        ClassFile.Member actual = null;
        for (ClassFile.Member candidate : realMembers) {
            if (!candidate.is(ClassFile.SYNTHETIC) && candidate.name.equals(member.name) && candidate.desc.equals(member.desc)) {
                actual = candidate;
            }
        }
        String label = at + "." + member.name + member.desc;
        if (actual == null) {
            // 源码未声明构造器时 javac 生成的默认构造器，无需在真实类中存在
            if (constructor && member.desc.equals("()V") && !full) {
                return;
            }
            failures.add(label + ": 真实类中不存在");
            return;
        }
        if (!full && !constructor) {
            failures.add(label + ": 不透明桩不应带有成员");
        }
        if ((member.access & MEMBER_ACCESS) != (actual.access & MEMBER_ACCESS)) {
            failures.add(label + ": 访问标志不一致，桩 0x" + Integer.toHexString(member.access & MEMBER_ACCESS)
                    + " / 真实 0x" + Integer.toHexString(actual.access & MEMBER_ACCESS));
        }
        if (!Objects.equals(normalize(member.signature), normalize(actual.signature))) {
            failures.add(label + ": 泛型签名不一致，桩 " + member.signature + " / 真实 " + actual.signature);
        }
        if (!new TreeSet<>(member.exceptions).equals(new TreeSet<>(actual.exceptions))) {
            failures.add(label + ": throws 不一致");
        }
        String stubConstant = member.constantIndex == 0 ? null : stub.constant(member.constantIndex, member.desc);
        String realConstant = actual.constantIndex == 0 ? null : real.constant(actual.constantIndex, actual.desc);
        if (!Objects.equals(stubConstant, realConstant)) {
            failures.add(label + ": 常量值不一致，桩 " + stubConstant + " / 真实 " + realConstant);
        }
    }

    /**
     * 归一化泛型签名以便比对：去掉非静态内部类所属外部类的类型实参（桩为满足源码语法会补 Object，这不影响
     * 方法描述符），把嵌套类分隔符统一为 {@code $}，record 的父类视为 Object。
     */
    static String normalize(String signature) {
        if (signature == null) {
            return null;
        }
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < signature.length(); i++) {
            char c = signature.charAt(i);
            if (c != '<') {
                b.append(c == '.' ? '$' : c);
                continue;
            }
            int depth = 0;
            int end = i;
            for (; end < signature.length(); end++) {
                char d = signature.charAt(end);
                if (d == '<') {
                    depth++;
                } else if (d == '>' && --depth == 0) {
                    break;
                }
            }
            boolean outerArgs = end + 1 < signature.length() && signature.charAt(end + 1) == '.';
            if (!outerArgs) {
                b.append('<').append(normalize(signature.substring(i + 1, end))).append('>');
            }
            i = end;
        }
        return b.toString().replace("Ljava/lang/Record;", "Ljava/lang/Object;");
    }

    private static List<String> enumConstants(ClassFile cf, String binary) {
        List<String> names = new ArrayList<>();
        for (ClassFile.Member field : cf.fields) {
            if (field.desc.equals("L" + binary + ";") && !field.is(ClassFile.SYNTHETIC)) {
                names.add(field.name);
            }
        }
        return names;
    }

    private static String metaAnnotation(ClassFile cf, String type) throws IOException {
        if (cf.annotations == null) {
            return null;
        }
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(cf.annotations));
        for (int i = in.readUnsignedShort(); i > 0; i--) {
            String annotationType = cf.utf8(in.readUnsignedShort());
            String value = null;
            for (int k = in.readUnsignedShort(); k > 0; k--) {
                cf.utf8(in.readUnsignedShort());
                value = cf.elementValue(in);
            }
            if (annotationType.equals(type)) {
                return value;
            }
        }
        return null;
    }

    /** 清单每行为「F/O 二进制名」：F 为完整桩，O 为不透明桩；# 起首的是说明行。 */
    private static Map<String, Boolean> manifest(String text) {
        Map<String, Boolean> full = new TreeMap<>();
        for (String line : text.split("\n")) {
            if (!line.isBlank() && !line.startsWith("#")) {
                full.put(line.substring(2).trim(), line.charAt(0) == 'F');
            }
        }
        return full;
    }

    /** 清单首行记录的、生成桩所用的 jar 文件名。 */
    private static Set<String> generatedFrom(String manifestText) {
        for (String line : manifestText.split("\n")) {
            if (line.startsWith("# source:")) {
                return Arrays.stream(line.substring("# source:".length()).split(",")).map(String::trim)
                        .filter(s -> !s.isEmpty()).collect(java.util.stream.Collectors.toSet());
            }
        }
        return Set.of();
    }

    /** 按清单读取编译输出中的桩类文件；清单里有的类必须已编译，缺一不可。 */
    private static Map<String, ClassFile> stubClasses(Path rootDir, Set<String> binaries) throws IOException {
        Map<String, ClassFile> stubs = new TreeMap<>();
        for (String binary : binaries) {
            Path file = rootDir.resolve("target/classes/" + binary + ".class");
            assertTrue(Files.exists(file), "清单中的桩未出现在编译输出里: " + binary);
            stubs.put(binary, ClassFile.read(Files.readAllBytes(file)));
        }
        return stubs;
    }

    /** 参考 jar 的查找：系统属性 stub.reference.jars 优先；否则在仓库根的 lib/ 下按 reference-jars.properties 的通配符匹配。 */
    private static List<Path> referenceJars(Path rootDir) throws IOException {
        String explicit = System.getProperty("stub.reference.jars");
        if (explicit != null && !explicit.isBlank()) {
            return Arrays.stream(explicit.split(";")).map(String::trim).filter(s -> !s.isEmpty()).map(Path::of).toList();
        }
        Path dir = Path.of(System.getProperty("stub.reference.dir", rootDir.resolve("lib").toString()));
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        List<Path> jars = new ArrayList<>();
        try (InputStream in = StubContractTest.class.getResourceAsStream("/reference-jars.properties")) {
            if (in == null) {
                return List.of();
            }
            for (String pattern : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\n")) {
                String glob = pattern.trim();
                if (glob.isEmpty() || glob.startsWith("#")) {
                    continue;
                }
                try (DirectoryStream<Path> matches = Files.newDirectoryStream(dir, glob)) {
                    for (Path match : matches) {
                        if (!jars.contains(match)) {
                            jars.add(match);
                        }
                    }
                }
            }
        }
        return jars;
    }
}
