package com.zm.kilacraft.stubs.stubgen;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 类文件的最小结构读取：只取访问标志、继承关系、泛型签名、成员描述符，以及契约比对所需的少数属性。
 * 直接解析字节而不加载类，因此不依赖目标 jar 的传递依赖是否齐备。
 *
 * @author Zm_Mmm
 * @since 2026-12-15
 */
public final class ClassFile {

    private ClassFile() {
    }

    /** 类与成员的访问标志（JVM 规范定义的 ACC_* 值）。 */
    public static final int PUBLIC = 0x0001, PRIVATE = 0x0002, PROTECTED = 0x0004, STATIC = 0x0008, FINAL = 0x0010,
            NATIVE = 0x0100, INTERFACE = 0x0200, ABSTRACT = 0x0400, BRIDGE = 0x0040, VARARGS = 0x0080,
            SYNTHETIC = 0x1000, ANNOTATION = 0x2000, ENUM = 0x4000;

    /** 字段或方法。 */
    public static final class Member {
        public int access;
        public String name;
        public String desc;
        public String signature;
        public List<String> exceptions = List.of();
        public int constantIndex;
        public byte[] annotationDefault;

        public boolean is(int flag) {
            return (access & flag) != 0;
        }
    }

    /** InnerClasses 属性中的一行。 */
    public record Inner(String inner, String outer, String simple, int access) {
    }

    public int access;
    public int selfAccess = -1;
    public String name;
    public String superName;
    public List<String> interfaces = List.of();
    public String signature;
    public List<Member> fields = new ArrayList<>();
    public List<Member> methods = new ArrayList<>();
    public Map<String, Inner> inners = new LinkedHashMap<>();
    public byte[] annotations;
    /** 该类常量池里的字段 / 方法 / 接口方法引用：{所属类内部名, 名字, 描述符}。 */
    public final List<String[]> refs = new ArrayList<>();
    private final List<int[]> pendingRefs = new ArrayList<>();
    private String[] utf8;
    private int[] intCp;
    private int[] classCp;
    private int[] ntName;
    private int[] ntDesc;
    private long[] longCp;
    private float[] floatCp;
    private double[] doubleCp;

    public boolean is(int flag) {
        return (access & flag) != 0;
    }

    public boolean isRecord() {
        return "java/lang/Record".equals(superName);
    }

    /** 源码层面的访问修饰符：嵌套类的 static 等信息只记录在 InnerClasses 属性里。 */
    public int sourceAccess() {
        return selfAccess >= 0 ? selfAccess : access;
    }

    /** 常量值的 Java 字面量。 */
    public String constant(int index, String desc) {
        return switch (desc) {
            case "Z" -> intCp[index] != 0 ? "true" : "false";
            case "B", "S", "I" -> Integer.toString(intCp[index]);
            case "C" -> "(char) " + intCp[index];
            case "J" -> longCp[index] + "L";
            case "F" -> floatCp[index] + "F";
            case "D" -> Double.toString(doubleCp[index]);
            default -> quote(utf8[index]);
        };
    }

    public String utf8(int index) {
        return utf8[index];
    }

    /** CONSTANT_Class 常量 → 内部名。 */
    private String className(int classIndex) {
        return utf8[classCp[classIndex]];
    }

    /** 读取一个 element_value，返回可表达为 Java 字面量的内容；无法表达时读尽字节并返回 null。 */
    public String elementValue(DataInputStream in) throws IOException {
        int tag = in.readUnsignedByte();
        switch (tag) {
            case 'Z':
                return intCp[in.readUnsignedShort()] != 0 ? "true" : "false";
            case 'B', 'S', 'I':
                return Integer.toString(intCp[in.readUnsignedShort()]);
            case 'C':
                return "(char) " + intCp[in.readUnsignedShort()];
            case 'J':
                return longCp[in.readUnsignedShort()] + "L";
            case 'F':
                return floatCp[in.readUnsignedShort()] + "F";
            case 'D':
                return Double.toString(doubleCp[in.readUnsignedShort()]);
            case 's':
                return quote(utf8[in.readUnsignedShort()]);
            case 'e':
                String type = className(utf8[in.readUnsignedShort()]);
                return Sig.sourceName(type) + "." + utf8[in.readUnsignedShort()];
            case 'c':
                return classLiteral(utf8[in.readUnsignedShort()]);
            case '@':
                in.readUnsignedShort();
                skipAnnotation(in);
                return null;
            case '[':
                List<String> items = new ArrayList<>();
                for (int n = in.readUnsignedShort(); n > 0; n--) {
                    String item = elementValue(in);
                    if (item != null) {
                        items.add(item);
                    }
                }
                return "{" + String.join(", ", items) + "}";
            default:
                throw new IOException("unknown element_value tag " + (char) tag);
        }
    }

    private void skipAnnotation(DataInputStream in) throws IOException {
        for (int n = in.readUnsignedShort(); n > 0; n--) {
            in.readUnsignedShort();
            elementValue(in);
        }
    }

    /** "Lx/Y;" 形态的类描述符 → 内部名。 */
    private static String className(String descriptor) {
        return descriptor.substring(1, descriptor.length() - 1);
    }

    private String classLiteral(String descriptor) {
        if (descriptor.startsWith("L")) {
            return Sig.sourceName(className(descriptor)) + ".class";
        }
        return descriptor.equals("V") ? "void.class" : Sig.sourceName(descriptor) + ".class";
    }

    static String quote(String text) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : text.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> b.append(c < 0x20 ? String.format("\\u%04x", (int) c) : c);
            }
        }
        return b.append('"').toString();
    }

    public static ClassFile read(byte[] data) throws IOException {
        ClassFile cf = new ClassFile();
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(data));
        if (in.readInt() != 0xCAFEBABE) {
            throw new IOException("not a class file");
        }
        in.readUnsignedShort();
        in.readUnsignedShort();
        int n = in.readUnsignedShort();
        cf.utf8 = new String[n];
        cf.intCp = new int[n];
        cf.classCp = new int[n];
        cf.ntName = new int[n];
        cf.ntDesc = new int[n];
        cf.longCp = new long[n];
        cf.floatCp = new float[n];
        cf.doubleCp = new double[n];
        for (int i = 1; i < n; i++) {
            int tag = in.readUnsignedByte();
            switch (tag) {
                case 1 -> {
                    byte[] b = new byte[in.readUnsignedShort()];
                    in.readFully(b);
                    cf.utf8[i] = new String(b, StandardCharsets.UTF_8);
                }
                case 3 -> cf.intCp[i] = in.readInt();
                case 4 -> cf.floatCp[i] = in.readFloat();
                case 5 -> {
                    cf.longCp[i] = in.readLong();
                    i++;
                }
                case 6 -> {
                    cf.doubleCp[i] = in.readDouble();
                    i++;
                }
                case 7 -> cf.classCp[i] = in.readUnsignedShort();
                case 8, 16, 19, 20 -> in.readUnsignedShort();
                case 9, 10, 11 -> {
                    // 字段 / 方法 / 接口方法引用：记下所属类与「名字和描述符」的常量池下标，读完常量池后再解析
                    int owner = in.readUnsignedShort();
                    cf.pendingRefs.add(new int[]{owner, in.readUnsignedShort()});
                }
                case 12 -> {
                    cf.ntName[i] = in.readUnsignedShort();
                    cf.ntDesc[i] = in.readUnsignedShort();
                }
                case 17, 18 -> in.readInt();
                case 15 -> {
                    in.readUnsignedByte();
                    in.readUnsignedShort();
                }
                default -> throw new IOException("unknown constant pool tag " + tag);
            }
        }
        for (int[] ref : cf.pendingRefs) {
            cf.refs.add(new String[]{cf.className(ref[0]), cf.utf8[cf.ntName[ref[1]]], cf.utf8[cf.ntDesc[ref[1]]]});
        }
        cf.access = in.readUnsignedShort();
        cf.name = cf.className(in.readUnsignedShort());
        int superIndex = in.readUnsignedShort();
        cf.superName = superIndex == 0 ? null : cf.className(superIndex);
        List<String> ifaces = new ArrayList<>();
        for (int i = in.readUnsignedShort(); i > 0; i--) {
            ifaces.add(cf.className(in.readUnsignedShort()));
        }
        cf.interfaces = ifaces;
        for (int i = in.readUnsignedShort(); i > 0; i--) {
            cf.fields.add(readMember(in, cf));
        }
        for (int i = in.readUnsignedShort(); i > 0; i--) {
            cf.methods.add(readMember(in, cf));
        }
        for (int i = in.readUnsignedShort(); i > 0; i--) {
            String an = cf.utf8[in.readUnsignedShort()];
            byte[] b = new byte[in.readInt()];
            in.readFully(b);
            DataInputStream a = new DataInputStream(new ByteArrayInputStream(b));
            switch (an) {
                case "Signature" -> cf.signature = cf.utf8[a.readUnsignedShort()];
                case "RuntimeVisibleAnnotations" -> cf.annotations = b;
                case "InnerClasses" -> {
                    for (int k = a.readUnsignedShort(); k > 0; k--) {
                        String inner = cf.className(a.readUnsignedShort());
                        int outer = a.readUnsignedShort();
                        int simple = a.readUnsignedShort();
                        cf.inners.put(inner, new Inner(inner, outer == 0 ? null : cf.className(outer),
                                simple == 0 ? null : cf.utf8[simple], a.readUnsignedShort()));
                    }
                }
                default -> {
                }
            }
        }
        Inner self = cf.inners.get(cf.name);
        if (self != null) {
            cf.selfAccess = self.access();
        }
        return cf;
    }

    private static Member readMember(DataInputStream in, ClassFile cf) throws IOException {
        Member m = new Member();
        m.access = in.readUnsignedShort();
        m.name = cf.utf8[in.readUnsignedShort()];
        m.desc = cf.utf8[in.readUnsignedShort()];
        for (int i = in.readUnsignedShort(); i > 0; i--) {
            String an = cf.utf8[in.readUnsignedShort()];
            byte[] b = new byte[in.readInt()];
            in.readFully(b);
            DataInputStream a = new DataInputStream(new ByteArrayInputStream(b));
            switch (an) {
                case "Signature" -> m.signature = cf.utf8[a.readUnsignedShort()];
                case "ConstantValue" -> m.constantIndex = a.readUnsignedShort();
                case "AnnotationDefault" -> m.annotationDefault = b;
                case "Exceptions" -> {
                    List<String> l = new ArrayList<>();
                    for (int k = a.readUnsignedShort(); k > 0; k--) {
                        l.add(cf.className(a.readUnsignedShort()));
                    }
                    m.exceptions = l;
                }
                default -> {
                }
            }
        }
        return m;
    }
}
