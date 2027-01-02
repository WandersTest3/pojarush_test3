package com.wanderstest3.pojarush.agent;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.nio.charset.StandardCharsets;
import java.security.ProtectionDomain;
import java.util.List;
import java.util.Properties;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Lets Minecraft Java show the skins and capes of players without an account, and who plays with Pojarush or Cryogenic
 * Launcher, in any version and with any mod loader.
 *
 * <p>The game's names change with each version and loader, so what is looked for is what a method does: the one of the class
 * with a player's profile that puts its team's color on its name, for example. A class that isn't as expected is left alone.
 * What the methods call are the JDK's own functions, kept among the system properties: every class loader sees those.</p>
 */
public final class Agent implements ClassFileTransformer {
    private static final String PROFILE = "com/mojang/authlib/GameProfile";
    private static final byte[] PROFILE_BYTES = PROFILE.getBytes(StandardCharsets.US_ASCII);
    private static final byte[] BYTE_BYTES = "java/lang/Byte".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] WIDTHS_BYTES = "font/glyph_sizes.bin".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] WATCHER_BYTES = "(I)B".getBytes(StandardCharsets.US_ASCII);

    static final String TEXTURES = "pojarush.textures", PACKED = "pojarush.packed", UNPACKED = "pojarush.unpacked", NAME = "pojarush.name", LIST = "pojarush.list", WIDTHS = "pojarush.widths";
    static final String SHADER = "pojarush.shader";
    static final String PARTS = "pojarush$parts";

    private final Hooks hooks;

    private Agent(Hooks hooks) {
        this.hooks = hooks;
    }

    static Properties read(String file) throws IOException {
        Properties settings = new Properties();
        InputStream in = new FileInputStream(file);
        try {
            settings.load(in);
        } finally {
            in.close();
        }
        return settings;
    }

    public static void premain(String file, Instrumentation instrumentation) {
        try {
            Hooks hooks = new Hooks(file, instrumentation);
            Properties shared = System.getProperties();
            shared.put(TEXTURES, (BiFunction<Object, Object, Object>) hooks::textures);
            shared.put(PACKED, (BiFunction<Object, Object, Object>) hooks::packed);
            shared.put(UNPACKED, (BiFunction<Object, Object, Object>) hooks::unpacked);
            shared.put(NAME, (BiFunction<Object, Object, Object>) hooks::name);
            shared.put(LIST, (BiFunction<Object, Object, Object>) hooks::list);
            shared.put(WIDTHS, (Consumer<Object>) hooks::widths);
            shared.put(SHADER, (Function<Object, Object>) Shaders::phone);
            instrumentation.addTransformer(new Agent(hooks));
        } catch (Throwable e) {
            System.err.println("Pojarush: the players' skins and icons are off: " + e);
        }
    }

    @Override
    public byte[] transform(ClassLoader loader, String name, Class<?> before, ProtectionDomain domain, byte[] bytes) {
        if (loader == null || before != null || name == null || name.startsWith("java/") || name.startsWith("com/wanderstest3/")) return null;
        try {
            if (name.startsWith("com/mojang/authlib/")) return name.endsWith("SessionService") ? service(new ClassFile(bytes)) : null;
            if (name.endsWith("/ShaderSource$CachedIncludeSource")) return shader(new ClassFile(bytes));
            boolean profile = ClassFile.has(bytes, PROFILE_BYTES);
            if (!profile && !ClassFile.has(bytes, BYTE_BYTES) && !ClassFile.has(bytes, WIDTHS_BYTES) && !ClassFile.has(bytes, WATCHER_BYTES)) return null;
            return game(new ClassFile(bytes), profile);
        } catch (Throwable e) {
            hooks.log(name + " stays as it is: " + e);
            return null;
        }
    }

    private byte[] service(ClassFile file) throws IOException {
        boolean changed = false;
        for (ClassFile.Method m : file.methods) {
            String hook = m.codeLength == 0 || m.isStatic() ? null
                : m.name.equals("getTextures") && m.desc.equals("(L" + PROFILE + ";Z)Ljava/util/Map;") ? TEXTURES
                : m.name.equals("getPackedTextures") && m.desc.startsWith("(L" + PROFILE + ";)L") ? PACKED
                : m.name.equals("unpackTextures") && m.desc.endsWith(")Lcom/mojang/authlib/minecraft/MinecraftProfileTextures;") ? UNPACKED : null;
            if (hook == null) continue;
            file.wrap(m, hook, 1);
            changed = true;
        }
        if (changed) hooks.log("skins: " + file.name);
        return changed ? file.result() : null;
    }

    /** From 26.3: what the shaders include is kept by a function of its name and its text. */
    private byte[] shader(ClassFile file) throws IOException {
        for (ClassFile.Method m : file.methods) {
            if (!m.isStatic() || m.codeLength == 0 || !m.name.equals("create") || !m.desc.contains(";Ljava/lang/String;)L")) continue;
            file.argument(m, SHADER, 1);
            hooks.log("shaders: " + file.name);
            return file.result();
        }
        return null;
    }

    private byte[] game(ClassFile file, boolean profile) throws IOException {
        if (file.name.startsWith("java") || file.name.startsWith("org/") || file.name.startsWith("com/google/") || file.name.startsWith("io/netty/")) return null;
        boolean changed = !file.parent.equals("java/lang/Object") && parts(file);
        if (profile) changed |= isPlayer(file) ? player(file) : list(file);
        changed |= widths(file);
        return changed ? file.result() : null;
    }

    private static boolean gives(ClassFile.Method m, String type) {
        return !m.isStatic() && m.codeLength > 0 && m.desc.equals("()L" + type + ";");
    }

    /** The class of the players: it is made with a profile, and gives it. */
    private static boolean isPlayer(ClassFile file) {
        if (file.parent.equals("java/lang/Object")) return false;
        boolean made = false, gives = false;
        for (ClassFile.Method m : file.methods) {
            if (m.name.equals("<init>") && m.desc.contains("L" + PROFILE + ";") && m.desc.length() > PROFILE.length() + 5) made = true;
            if (gives(m, PROFILE)) gives = true;
        }
        return made && gives;
    }

    /** Whether a call puts a team's color on a name: it is static, and takes the team and the name. */
    private static boolean colors(ClassFile.Call call) {
        if (call.code != ClassFile.INVOKE_STATIC || !call.desc.startsWith("(L")) return false;
        int second = call.desc.indexOf(';') + 1, end = call.desc.indexOf(')');
        return second < end && call.desc.charAt(second) == 'L' && call.desc.indexOf(';', second) + 1 == end && call.desc.charAt(end + 1) == 'L'
            && (call.desc.startsWith("Ljava/lang/String;)Ljava/lang/String;", second) || !call.desc.startsWith("java/", second + 1) && !call.desc.startsWith("java/", end + 2));
    }

    private static boolean named(ClassFile.Call call) {
        return call.invokes() && call.owner.equals(PROFILE) && call.desc.equals("()Ljava/lang/String;") && (call.name.equals("getName") || call.name.equals("name"));
    }

    private boolean player(ClassFile file) throws IOException {
        ClassFile.Method shown = null;
        ClassFile.Call text = null;
        for (ClassFile.Method m : file.methods) {
            if (m.isStatic() || m.codeLength == 0 || !m.desc.startsWith("()L")) continue;
            boolean colored = false, name = false;
            for (ClassFile.Call call : m.calls()) {
                if (named(call)) name = true;
                if (colors(call)) colored = true;
                // How a text becomes a component of the game's: a class of its own, or a function of theirs.
                boolean makes = call.desc != null && (call.name.equals("<init>") && call.desc.equals("(Ljava/lang/String;)V") || call.code == ClassFile.INVOKE_STATIC && call.desc.startsWith("(Ljava/lang/String;)L"))
                    && !call.owner.startsWith("java/");
                if (makes && (name || colored) && text == null) text = call;
            }
            if (colored && !m.desc.startsWith("()Ljava/") && shown == null) shown = m;
        }
        if (shown == null || text == null) return false;
        hooks.log("names: " + file.name + "." + shown.name + shown.desc + ", texts: " + text.owner + "." + text.name + text.desc);
        hooks.text = new String[] {text.owner, text.name, text.desc};
        file.wrap(shown, NAME, 0);
        return true;
    }

    /** The list of the players, whose method for a line takes who it is of and gives their name with the team's color. */
    private boolean list(ClassFile file) throws IOException {
        for (ClassFile.Method m : file.methods) {
            if (m.isStatic() || m.codeLength == 0 || !m.desc.startsWith("(L") || m.desc.indexOf(';') + 1 != m.desc.indexOf(')')) continue;
            String who = m.desc.substring(2, m.desc.indexOf(';')), given = m.desc.substring(m.desc.indexOf(')') + 1);
            if (!given.startsWith("L") || given.startsWith("Ljava/") && !given.equals("Ljava/lang/String;")) continue;
            boolean asks = false, name = false, colored = false;
            for (ClassFile.Call call : m.calls()) {
                if (call.invokes() && call.owner.equals(who) && call.desc.equals("()L" + PROFILE + ";")) asks = true;
                if (named(call)) name = true;
                if (colors(call)) colored = true;
            }
            if (!asks || !name || !colored) continue;
            file.wrap(m, LIST, 1);
            hooks.log("list: " + file.name + "." + m.name + m.desc);
            return true;
        }
        return false;
    }

    /** Which parts of the skin a player shows is a byte, and the method that asks for one of them starts by reading it. */
    private boolean parts(ClassFile file) throws IOException {
        for (ClassFile.Method m : file.methods) {
            if (m.isStatic() || m.codeLength < 12 || m.codeLength > 60 || !m.desc.startsWith("(L") || !m.desc.endsWith(";)Z") || m.desc.indexOf(';') + 1 != m.desc.indexOf(')')) continue;
            List<ClassFile.Call> calls = m.calls();
            ClassFile.Call read = null;
            int masks = 0;
            String part = m.desc.substring(2, m.desc.indexOf(';'));
            for (ClassFile.Call call : calls) {
                if (call.invokes() && (call.desc.equals("()B") && call.owner.equals("java/lang/Byte") || call.desc.equals("(I)B"))) read = call;
                if (call.invokes() && call.owner.equals(part) && call.desc.equals("()I")) masks++;
            }
            if (read == null || masks != 2) continue;
            int length = read.at + 3 - m.codeAt;
            // The part itself is asked for right after.
            if (file.bytes[m.codeAt] != 42 || file.bytes[m.codeAt + length] != 43) continue;
            file.start(m, length, PARTS);
            hooks.log("parts: " + file.name + "." + m.name + m.desc);
            return true;
        }
        return false;
    }

    /** Until 1.12 the letters outside of the usual ones are as wide as a file says, and it doesn't know ours. */
    private boolean widths(ClassFile file) throws IOException {
        for (ClassFile.Method m : file.methods) {
            if (m.isStatic() || m.codeLength == 0 || !m.desc.equals("()V") || m.name.equals("<init>")) continue;
            for (ClassFile.Call call : m.calls()) if (call.owner == null && call.name.endsWith("font/glyph_sizes.bin")) {
                file.wrap(m, WIDTHS, 0);
                hooks.log("letters: " + file.name + "." + m.name);
                return true;
            }
        }
        return false;
    }
}
