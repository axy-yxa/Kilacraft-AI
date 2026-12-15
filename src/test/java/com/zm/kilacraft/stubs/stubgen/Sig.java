package com.zm.kilacraft.stubs.stubgen;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 描述符与泛型签名（Signature 属性）的解析：两者共用同一套文法入口，产出 Java 源码形态的类型串，
 * 并把引用到的类（内部名）逐个报给调用方，供生成器判定哪些类型需要产出桩、哪些无法解析。
 *
 * @author Zm_Mmm
 * @since 2026-12-15
 */
public final class Sig {

    private final String s;
    private int p;
    private Consumer<String> refs;

    /** 嵌套类信息：某个类是否存在于参考 jar、是否为非静态内部类、声明了几个类型参数。 */
    public interface Nesting {
        boolean exists(String binary);

        boolean isInner(String binary);

        int typeParamCount(String binary);
    }

    private static Nesting nesting = new Nesting() {
        @Override
        public boolean exists(String binary) {
            return false;
        }

        @Override
        public boolean isInner(String binary) {
            return false;
        }

        @Override
        public int typeParamCount(String binary) {
            return 0;
        }
    };

    /** 由生成器注入；生成结束后无需复位（单次进程只做一次生成）。 */
    static void nesting(Nesting lookup) {
        nesting = lookup;
    }

    private Sig(String text, Consumer<String> refs) {
        this.s = text;
        this.refs = refs;
    }

    /** 方法的源码级签名拆解。 */
    public record Method(List<String> typeParams, List<String> params, String ret, List<String> thrown) {
    }

    /**
     * 类头的源码级签名拆解，并带上各部分引用到的类（内部名）：不透明桩遇到无法解析的类型时按部分取舍，
     * 因此需要知道每个上界、每个父类型各自引用了什么。
     */
    public record Header(List<String> typeParams, String superType, List<String> interfaces,
                         List<String> typeParamRefs, List<String> superRefs, List<List<String>> interfaceRefs) {
    }

    /** 内部名 → 源码名，嵌套类的 {@code $} 换成 {@code .}。 */
    static String sourceName(String internal) {
        return internal.replace('/', '.').replace('$', '.');
    }

    /** 解析字段或数组元素的类型签名 / 描述符。 */
    static String type(String text, Consumer<String> refs) {
        return new Sig(text, refs).type();
    }

    /** 解析方法签名 / 描述符。 */
    static Method method(String text, Consumer<String> refs) {
        Sig sig = new Sig(text, refs);
        return new Method(sig.typeParams(), sig.params(), sig.returnType(), sig.thrown());
    }

    /** 解析类头：有泛型签名时按签名取（含类型实参），否则按描述符取擦除后的直接父类型。 */
    static Header header(String signature, String superName, List<String> interfaces) {
        if (signature == null) {
            List<String> superRefs = superName == null ? List.of() : List.of(superName);
            return new Header(List.of(), superName == null ? null : sourceName(superName),
                    interfaces.stream().map(Sig::sourceName).toList(), List.of(), superRefs,
                    interfaces.stream().map(List::of).toList());
        }
        Sig sig = new Sig(signature, n -> {
        });
        List<String> typeParamRefs = new ArrayList<>();
        sig.refs = typeParamRefs::add;
        List<String> typeParams = sig.typeParams();
        List<String> superRefs = new ArrayList<>();
        sig.refs = superRefs::add;
        String superType = sig.classType();
        List<String> ifaces = new ArrayList<>();
        List<List<String>> ifaceRefs = new ArrayList<>();
        while (sig.hasMore()) {
            List<String> refs = new ArrayList<>();
            sig.refs = refs::add;
            ifaces.add(sig.classType());
            ifaceRefs.add(refs);
        }
        return new Header(typeParams, superType, ifaces, typeParamRefs, superRefs, ifaceRefs);
    }

    /** 只取类型参数名（不透明桩不保留上界时使用）。 */
    static List<String> typeParamNames(String signature) {
        if (signature == null) {
            return List.of();
        }
        return new Sig(signature, n -> {
        }).typeParams().stream().map(text -> text.split(" ")[0]).toList();
    }

    private boolean hasMore() {
        return p < s.length();
    }

    private List<String> typeParams() {
        List<String> out = new ArrayList<>();
        if (!eat('<')) {
            return out;
        }
        while (!eat('>')) {
            String name = ident(":");
            StringBuilder bounds = new StringBuilder();
            eat(':');
            if (p < s.length() && "LT[".indexOf(s.charAt(p)) >= 0) {
                bounds.append(type());
            }
            while (eat(':')) {
                if (bounds.length() > 0) {
                    bounds.append(" & ");
                }
                bounds.append(type());
            }
            out.add(bounds.length() == 0 ? name : name + " extends " + bounds);
        }
        return out;
    }

    private List<String> params() {
        List<String> out = new ArrayList<>();
        eat('(');
        while (!eat(')')) {
            out.add(type());
        }
        return out;
    }

    private String returnType() {
        return eat('V') ? "void" : type();
    }

    private List<String> thrown() {
        List<String> out = new ArrayList<>();
        while (eat('^')) {
            out.add(type());
        }
        return out;
    }

    private String type() {
        char c = s.charAt(p);
        p++;
        switch (c) {
            case 'B':
                return "byte";
            case 'C':
                return "char";
            case 'D':
                return "double";
            case 'F':
                return "float";
            case 'I':
                return "int";
            case 'J':
                return "long";
            case 'S':
                return "short";
            case 'Z':
                return "boolean";
            case 'T':
                String variable = ident(";");
                eat(';');
                return variable;
            case '[':
                return type() + "[]";
            case 'L':
                p--;
                return classType();
            default:
                throw new IllegalArgumentException("unexpected '" + c + "' at " + (p - 1) + " in " + s);
        }
    }

    private String classType() {
        p++;
        StringBuilder internal = new StringBuilder();
        StringBuilder printed = new StringBuilder();
        while (true) {
            String id = ident("/.;<");
            // 签名里嵌套类有两种写法：以 . 逐层后缀，或直接用带 $ 的二进制名。两者在源码里都要写成 Outer.Inner，
            // 且非静态内部类必须带上外部类的类型实参（签名里外部类为原始类型时补 Object——这只影响编译期
            // 类型检查，不改变方法描述符）
            int dollar = id.indexOf('$');
            if (dollar < 0) {
                internal.append(id);
                printed.append(id);
            } else {
                String[] parts = id.split("\\$");
                for (int k = 0; k < parts.length; k++) {
                    if (k > 0) {
                        qualifyInner(printed, internal.toString());
                        internal.append('$');
                        printed.append('.');
                    }
                    internal.append(parts[k]);
                    printed.append(parts[k]);
                }
            }
            boolean typeArgs = false;
            if (s.charAt(p) == '<') {
                printed.append(typeArgs());
                typeArgs = true;
            }
            char c = s.charAt(p);
            p++;
            if (c == ';') {
                break;
            }
            if (c == '.' && !typeArgs) {
                qualifyInner(printed, internal.toString());
            }
            internal.append(c == '/' ? '/' : '$');
            printed.append('.');
        }
        refs.accept(internal.toString());
        return printed.toString();
    }

    /** 给刚写完的外部类补上类型实参；仅当它是参考 jar 里的非静态内部类时才需要。 */
    private void qualifyInner(StringBuilder printed, String level) {
        if (!nesting.exists(level) || !nesting.isInner(level)) {
            return;
        }
        int count = nesting.typeParamCount(level);
        if (count > 0) {
            printed.append("<").append(String.join(", ", java.util.Collections.nCopies(count, "java.lang.Object"))).append('>');
        }
    }

    private String typeArgs() {
        StringBuilder b = new StringBuilder("<");
        p++;
        while (!eat('>')) {
            if (b.length() > 1) {
                b.append(", ");
            }
            if (eat('*')) {
                b.append('?');
            } else if (eat('+')) {
                b.append("? extends ").append(type());
            } else if (eat('-')) {
                b.append("? super ").append(type());
            } else {
                b.append(type());
            }
        }
        return b.append('>').toString();
    }

    private boolean eat(char c) {
        if (p < s.length() && s.charAt(p) == c) {
            p++;
            return true;
        }
        return false;
    }

    private String ident(String stop) {
        int start = p;
        while (p < s.length() && stop.indexOf(s.charAt(p)) < 0) {
            p++;
        }
        return s.substring(start, p);
    }
}
