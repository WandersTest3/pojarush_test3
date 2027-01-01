package com.wanderstest3.pojarush.agent;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * A class as the loader gets it, to look into and to put a method around another. The code that is there stays as it is:
 * the method gets another name, and one with its name calls it and lets the launcher see what it gave.
 */
final class ClassFile {
    static final int GET_STATIC = 178, INVOKE_VIRTUAL = 182, INVOKE_SPECIAL = 183, INVOKE_STATIC = 184, INVOKE_INTERFACE = 185, LDC = 18, LDC_W = 19;
    private static final int PRIVATE = 2, PUBLIC = 1, PROTECTED = 4, STATIC = 8, SYNCHRONIZED = 32, NATIVE = 256, ABSTRACT = 1024, SYNTHETIC = 4096;

    final class Method {
        final int at;
        final int access;
        final String name, desc;
        int codeAt, codeLength, maxStack, maxLocals;
        private List<Call> calls;

        Method(int at, int access, String name, String desc) {
            this.at = at;
            this.access = access;
            this.name = name;
            this.desc = desc;
        }

        boolean isStatic() {
            return (access & STATIC) != 0;
        }

        /** What it calls and the texts and fields it reads, in the order of the code. */
        List<Call> calls() {
            if (calls == null) calls = read(this);
            return calls;
        }
    }

    /** An instruction that names something: a member of a class, or a text (then only {@link #name}). */
    static final class Call {
        final int at, code;
        final String owner, name, desc;

        Call(int at, int code, String owner, String name, String desc) {
            this.at = at;
            this.code = code;
            this.owner = owner;
            this.name = name;
            this.desc = desc;
        }

        boolean invokes() {
            return code >= INVOKE_VIRTUAL && code <= INVOKE_INTERFACE;
        }
    }

    final byte[] bytes;
    final String name, parent;
    final List<Method> methods = new ArrayList<Method>();
    private final int[] constants;
    private final int count, bodyAt, methodsAt, methodsEnd;

    private final ByteArrayOutputStream added = new ByteArrayOutputStream();
    private final DataOutputStream more = new DataOutputStream(added);
    private int next;
    private final ByteArrayOutputStream newMethods = new ByteArrayOutputStream();
    private int newMethodCount;
    private final List<int[]> changes = new ArrayList<int[]>();

    ClassFile(byte[] bytes) {
        this.bytes = bytes;
        count = u2(8);
        next = count;
        constants = new int[count];
        int p = 10;
        for (int i = 1; i < count; i++) {
            constants[i] = p;
            switch (bytes[p]) {
                case 1: p += 3 + u2(p + 1); break;
                case 3: case 4: case 9: case 10: case 11: case 12: case 17: case 18: p += 5; break;
                case 5: case 6: p += 9; i++; break;
                case 7: case 8: case 16: case 19: case 20: p += 3; break;
                case 15: p += 4; break;
                default: throw new IllegalArgumentException("constant " + bytes[p]);
            }
        }
        bodyAt = p;
        name = classAt(u2(p + 2));
        parent = u2(p + 4) == 0 ? "" : classAt(u2(p + 4));
        p += 8 + 2 * u2(p + 6);
        int fields = u2(p);
        p += 2;
        for (int i = 0; i < fields; i++) p = attributes(p + 6, null);
        methodsAt = p;
        int all = u2(p);
        p += 2;
        for (int i = 0; i < all; i++) {
            Method m = new Method(p, u2(p), text(u2(p + 2)), text(u2(p + 4)));
            p = attributes(p + 6, m);
            methods.add(m);
        }
        methodsEnd = p;
    }

    private int attributes(int p, Method method) {
        int all = u2(p);
        p += 2;
        for (int i = 0; i < all; i++) {
            if (method != null && "Code".equals(text(u2(p)))) {
                method.maxStack = u2(p + 6);
                method.maxLocals = u2(p + 8);
                method.codeLength = u4(p + 10);
                method.codeAt = p + 14;
            }
            p += 6 + u4(p + 2);
        }
        return p;
    }

    int u2(int at) {
        return (bytes[at] & 255) << 8 | bytes[at + 1] & 255;
    }

    private int u4(int at) {
        return u2(at) << 16 | u2(at + 2);
    }

    private String text(int index) {
        int at = constants[index];
        return new String(bytes, at + 3, u2(at + 1), StandardCharsets.UTF_8);
    }

    private String classAt(int index) {
        return text(u2(constants[index] + 1));
    }

    private Call member(int at, int code, int index) {
        int c = constants[index];
        int kind = bytes[c];
        if (kind == 8) return new Call(at, code, null, text(u2(c + 1)), null);
        if (kind < 9 || kind > 11) return null;
        int type = constants[u2(c + 3)];
        return new Call(at, code, classAt(u2(c + 1)), text(u2(type + 1)), text(u2(type + 3)));
    }

    private List<Call> read(Method m) {
        List<Call> out = new ArrayList<Call>();
        int p = m.codeAt, end = m.codeAt + m.codeLength;
        while (p < end) {
            int code = bytes[p] & 255;
            if (code == LDC) add(out, member(p, code, bytes[p + 1] & 255));
            else if (code == LDC_W || code >= GET_STATIC && code <= INVOKE_INTERFACE) add(out, member(p, code, u2(p + 1)));
            p += length(m, p, code);
        }
        return out;
    }

    private static void add(List<Call> out, Call call) {
        if (call != null) out.add(call);
    }

    /** How long the instruction [code] at [p] is. */
    private int length(Method m, int p, int code) {
        switch (code) {
            case 16: case 18: case 21: case 22: case 23: case 24: case 25: case 54: case 55: case 56: case 57: case 58: case 169: case 188: return 2;
            case 17: case 19: case 20: case 132: case 187: case 189: case 192: case 193: case 198: case 199: return 3;
            case 185: case 186: case 200: case 201: return 5;
            case 197: return 4;
            case 196: return (bytes[p + 1] & 255) == 132 ? 6 : 4;
            case 170: case 171: {
                int at = p + 4 - (p - m.codeAt & 3);
                return code == 170 ? at + 12 + 4 * (u4(at + 8) - u4(at + 4) + 1) - p : at + 8 + 8 * u4(at + 4) - p;
            }
            default:
                if (code >= 153 && code <= 168 || code >= 178 && code <= 184) return 3;
                return 1;
        }
    }

    /** Whether [text] is anywhere in a class, without reading it. */
    static boolean has(byte[] bytes, byte[] text) {
        byte first = text[0];
        outer:
        for (int i = 10, end = bytes.length - text.length; i <= end; i++) {
            if (bytes[i] != first) continue;
            for (int j = 1; j < text.length; j++) if (bytes[i + j] != text[j]) continue outer;
            return true;
        }
        return false;
    }

    private int utf(String value) throws IOException {
        more.writeByte(1);
        more.writeUTF(value);
        return next++;
    }

    private int type(String value) throws IOException {
        int text = utf(value);
        more.writeByte(7);
        more.writeShort(text);
        return next++;
    }

    private int constant(String value) throws IOException {
        int text = utf(value);
        more.writeByte(8);
        more.writeShort(text);
        return next++;
    }

    private int ref(int kind, String owner, String name, String desc) throws IOException {
        int holder = type(owner), called = utf(name), described = utf(desc);
        more.writeByte(12);
        more.writeShort(called);
        more.writeShort(described);
        int both = next++;
        more.writeByte(kind);
        more.writeShort(holder);
        more.writeShort(both);
        return next++;
    }

    /**
     * Puts the function of the system property [hook] around [m]: it gets what the method gave and the method's argument number
     * [subject] (0 is the object itself), and gives what is given in its place. For a method that gives nothing it is only told.
     */
    void wrap(Method m, String hook, int subject) throws IOException {
        String inner = m.name + "$pojarush";
        changes.add(new int[] {m.at, m.access & ~(PUBLIC | PROTECTED) | PRIVATE | SYNTHETIC, utf(inner)});
        ByteArrayOutputStream code = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(code);
        out.writeByte(42);
        int local = 1, stack = 1, end = m.desc.indexOf(')');
        for (int i = 1; i < end; i++) {
            char c = m.desc.charAt(i);
            boolean wide = c == 'J' || c == 'D';
            int load = c == 'J' ? 22 : c == 'F' ? 23 : c == 'D' ? 24 : c == 'L' || c == '[' ? 25 : 21;
            while (m.desc.charAt(i) == '[') i++;
            if (m.desc.charAt(i) == 'L') i = m.desc.indexOf(';', i);
            out.writeByte(load);
            out.writeByte(local);
            local += wide ? 2 : 1;
            stack += wide ? 2 : 1;
        }
        out.writeByte(INVOKE_SPECIAL);
        out.writeShort(ref(10, name, inner, m.desc));
        String given = m.desc.substring(end + 1);
        boolean nothing = given.equals("V");
        if (!nothing) {
            out.writeByte(58);
            out.writeByte(local);
        }
        out.writeByte(INVOKE_STATIC);
        out.writeShort(ref(10, "java/lang/System", "getProperties", "()Ljava/util/Properties;"));
        out.writeByte(LDC_W);
        out.writeShort(constant(hook));
        out.writeByte(INVOKE_VIRTUAL);
        out.writeShort(ref(10, "java/util/Properties", "get", "(Ljava/lang/Object;)Ljava/lang/Object;"));
        out.writeByte(192);
        String function = nothing ? "java/util/function/Consumer" : "java/util/function/BiFunction";
        out.writeShort(type(function));
        if (!nothing) {
            out.writeByte(25);
            out.writeByte(local);
        }
        out.writeByte(25);
        out.writeByte(subject);
        out.writeByte(INVOKE_INTERFACE);
        out.writeShort(nothing ? ref(11, function, "accept", "(Ljava/lang/Object;)V") : ref(11, function, "apply", "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"));
        out.writeByte(nothing ? 2 : 3);
        out.writeByte(0);
        if (nothing) out.writeByte(177);
        else {
            out.writeByte(192);
            out.writeShort(type(given.startsWith("L") ? given.substring(1, given.length() - 1) : given));
            out.writeByte(176);
        }
        method(m.access & ~(SYNCHRONIZED | NATIVE | ABSTRACT), m.name, m.desc, Math.max(stack, 4), local + 1, code.toByteArray());
    }

    /** Puts the function of the system property [hook] before the static [m], which gets what it gives in place of the argument [subject], an object. */
    void argument(Method m, String hook, int subject) throws IOException {
        String inner = m.name + "$pojarush";
        changes.add(new int[] {m.at, m.access & ~(PUBLIC | PROTECTED) | PRIVATE | SYNTHETIC, utf(inner)});
        ByteArrayOutputStream code = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(code);
        int count = 0, end = m.desc.indexOf(')');
        for (int i = 1; i < end; i = m.desc.indexOf(';', i) + 1, count++) {
            if (m.desc.charAt(i) != 'L') throw new IOException("not only objects: " + m.desc);
            if (count == subject) {
                out.writeByte(INVOKE_STATIC);
                out.writeShort(ref(10, "java/lang/System", "getProperties", "()Ljava/util/Properties;"));
                out.writeByte(LDC_W);
                out.writeShort(constant(hook));
                out.writeByte(INVOKE_VIRTUAL);
                out.writeShort(ref(10, "java/util/Properties", "get", "(Ljava/lang/Object;)Ljava/lang/Object;"));
                out.writeByte(192);
                out.writeShort(type("java/util/function/Function"));
            }
            out.writeByte(25);
            out.writeByte(count);
            if (count == subject) {
                out.writeByte(INVOKE_INTERFACE);
                out.writeShort(ref(11, "java/util/function/Function", "apply", "(Ljava/lang/Object;)Ljava/lang/Object;"));
                out.writeByte(2);
                out.writeByte(0);
                out.writeByte(192);
                out.writeShort(type(m.desc.substring(i + 1, m.desc.indexOf(';', i))));
            }
        }
        out.writeByte(INVOKE_STATIC);
        out.writeShort(ref(10, name, inner, m.desc));
        out.writeByte(176);
        method(m.access, m.name, m.desc, count + 2, count, code.toByteArray());
    }

    /** A new method with the first [length] bytes of [m]'s code, which leave a number to give. */
    void start(Method m, int length, String called) throws IOException {
        byte[] code = new byte[length + 1];
        System.arraycopy(bytes, m.codeAt, code, 0, length);
        code[length] = (byte) 172;
        method(PUBLIC | SYNTHETIC, called, "()I", m.maxStack, m.maxLocals, code);
    }

    private void method(int access, String called, String desc, int stack, int locals, byte[] code) throws IOException {
        DataOutputStream out = new DataOutputStream(newMethods);
        out.writeShort(access);
        out.writeShort(utf(called));
        out.writeShort(utf(desc));
        out.writeShort(1);
        out.writeShort(utf("Code"));
        out.writeInt(12 + code.length);
        out.writeShort(stack);
        out.writeShort(locals);
        out.writeInt(code.length);
        out.write(code);
        out.writeShort(0);
        out.writeShort(0);
        newMethodCount++;
    }

    byte[] result() throws IOException {
        byte[] old = bytes.clone();
        for (int[] c : changes) {
            old[c[0]] = (byte) (c[1] >> 8);
            old[c[0] + 1] = (byte) c[1];
            old[c[0] + 2] = (byte) (c[2] >> 8);
            old[c[0] + 3] = (byte) c[2];
        }
        ByteArrayOutputStream whole = new ByteArrayOutputStream(old.length + 2048);
        DataOutputStream out = new DataOutputStream(whole);
        out.write(old, 0, 8);
        out.writeShort(next);
        out.write(old, 10, bodyAt - 10);
        out.write(added.toByteArray());
        out.write(old, bodyAt, methodsAt - bodyAt);
        out.writeShort(u2(methodsAt) + newMethodCount);
        out.write(old, methodsAt + 2, methodsEnd - methodsAt - 2);
        out.write(newMethods.toByteArray());
        out.write(old, methodsEnd, old.length - methodsEnd);
        return whole.toByteArray();
    }
}
