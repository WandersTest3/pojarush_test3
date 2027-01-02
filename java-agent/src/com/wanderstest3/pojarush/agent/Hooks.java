package com.wanderstest3.pojarush.agent;

import java.lang.instrument.Instrumentation;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** What the game's changed methods call. Whatever goes wrong here, the game goes on with what it had. */
final class Hooks {
    /** Letters nobody uses, which the launcher's font for the game draws as the icons. */
    private static final String POJARUSH = "\uE9A1", PHONE = "\uE9A2", PC = "\uE9A3";
    /** Of the byte of the skin's parts: the bit Cryogenic Launcher marks its players with, and the cape's. */
    private static final int MARK = 0x80, CAPE = 1;
    private static final String KEY = "\"pojarush\":\"";

    private final Instrumentation instrumentation;
    private final Players players;
    private final boolean icons, verbose;
    /** The class, the function and its description that make a component of a text. */
    volatile String[] text;
    /** What each player's last look said: the time and the icon. */
    private final Map<Object, Object[]> seen = Collections.synchronizedMap(new java.util.WeakHashMap<Object, Object[]>());
    /** Those with Cryogenic, for the list of players, by name. */
    private final Map<String, String> cryogenic = new ConcurrentHashMap<String, String>();
    private final Set<String> failed = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());

    Hooks(String file, Instrumentation instrumentation) throws java.io.IOException {
        Properties settings = Agent.read(file);
        this.instrumentation = instrumentation;
        icons = "true".equals(settings.getProperty("icons"));
        verbose = "true".equals(settings.getProperty("verbose"));
        players = new Players(file, settings, this);
    }

    void log(String line) {
        if (verbose) System.out.println("Pojarush agent: " + line);
    }

    private void fail(String what, Throwable e) {
        if (failed.add(what)) System.err.println("Pojarush: " + what + ": " + e);
    }

    // ---------------------------------------------------------------- the skins

    /** Until 1.20.1: a profile's textures, by their kind. */
    Object textures(Object given, Object profile) {
        try {
            if (given == null || !((Map<?, ?>) given).isEmpty()) return given;
            Who who = who(profile);
            if (who == null) return given;
            // The game asks on its drawing thread only for what it has already.
            Players.Look look = drawing() ? players.known(who) : players.await(who);
            if (look == null || look.skin.isEmpty() && look.cape.isEmpty()) return given;
            ClassLoader loader = profile.getClass().getClassLoader();
            Class<?> kind = Class.forName("com.mojang.authlib.minecraft.MinecraftProfileTexture$Type", false, loader);
            Map<Object, Object> out = new HashMap<Object, Object>();
            for (Object type : kind.getEnumConstants()) {
                String hash = type.toString().equals("SKIN") ? look.skin : type.toString().equals("CAPE") ? look.cape : "";
                if (!hash.isEmpty()) out.put(type, texture(loader, hash, look.slim && hash.equals(look.skin)));
            }
            return out;
        } catch (Throwable e) {
            fail("a skin", e);
            return given;
        }
    }

    private static boolean drawing() {
        String thread = Thread.currentThread().getName();
        return thread.equals("Render thread") || thread.equals("Client thread") || thread.equals("main");
    }

    private Object texture(ClassLoader loader, String hash, boolean slim) throws Exception {
        Class<?> type = Class.forName("com.mojang.authlib.minecraft.MinecraftProfileTexture", false, loader);
        String url = players.textureUrl(hash);
        try {
            return type.getConstructor(String.class, Map.class).newInstance(url, slim ? Collections.singletonMap("model", "slim") : null);
        } catch (NoSuchMethodException e) {
            return type.getConstructor(String.class).newInstance(url);
        }
    }

    /** From 1.20.2: a profile's textures as the server sent them. For a player without any, a note of who it is, which is unpacked below. */
    Object packed(Object given, Object profile) {
        try {
            if (given != null) return given;
            Who who = who(profile);
            if (who == null) return null;
            String note = "{\"timestamp\":0,\"profileId\":\"" + who.uuid + "\",\"profileName\":\"" + who.name + "\"," + KEY + who.name + ":" + who.uuid + "\",\"textures\":{}}";
            Class<?> type = Class.forName("com.mojang.authlib.properties.Property", false, profile.getClass().getClassLoader());
            return type.getConstructor(String.class, String.class).newInstance("textures", Base64.getEncoder().encodeToString(note.getBytes(StandardCharsets.UTF_8)));
        } catch (Throwable e) {
            fail("a skin", e);
            return given;
        }
    }

    Object unpacked(Object given, Object property) {
        try {
            Who who = noted(property);
            if (who == null) return given;
            Players.Look look = players.await(who);
            if (look == null || look.skin.isEmpty() && look.cape.isEmpty()) return given;
            ClassLoader loader = property.getClass().getClassLoader();
            Object skin = look.skin.isEmpty() ? null : texture(loader, look.skin, look.slim), cape = look.cape.isEmpty() ? null : texture(loader, look.cape, false);
            Class<?> signature = Class.forName("com.mojang.authlib.SignatureState", false, loader);
            Object signed = null;
            for (Object one : signature.getEnumConstants()) if (one.toString().equals("SIGNED")) signed = one;
            for (Constructor<?> c : Class.forName("com.mojang.authlib.minecraft.MinecraftProfileTextures", false, loader).getConstructors())
                if (c.getParameterCount() == 4) return c.newInstance(skin, cape, null, signed);
            return given;
        } catch (Throwable e) {
            fail("a skin", e);
            return given;
        }
    }

    private Who noted(Object property) throws Exception {
        if (property == null) return null;
        String value = (String) call(property, "value", "getValue");
        // Every note starts the same, so most properties are told apart without reading them.
        if (value == null || !value.startsWith("eyJ0aW1lc3RhbXAiOjAs")) return null;
        String text = new String(Base64.getDecoder().decode(value), StandardCharsets.UTF_8);
        int at = text.indexOf(KEY);
        if (at < 0) return null;
        String[] both = text.substring(at + KEY.length(), text.indexOf('"', at + KEY.length())).split(":", 2);
        return new Who(both[0], both[1]);
    }

    // ---------------------------------------------------------------- the icons

    static final class Who {
        final String name, uuid;

        Who(String name, String uuid) {
            this.name = name;
            this.uuid = uuid;
        }

        /** One that signed in at Mojang or at a server's own service, and not one a server made from the name. */
        boolean online() {
            return uuid.length() == 32 && uuid.charAt(12) == '4';
        }
    }

    private static final java.util.regex.Pattern NAME = java.util.regex.Pattern.compile("[A-Za-z0-9_]{2,16}");

    /** Who a profile is of, or null for what isn't a player, such as a server's characters. */
    private static Who who(Object profile) throws Exception {
        if (profile == null) return null;
        String name = (String) call(profile, "name", "getName");
        Object id = call(profile, "id", "getId");
        if (name == null || !NAME.matcher(name).matches()) return null;
        if (id instanceof UUID && ((UUID) id).version() == 2) return null;
        return new Who(name, id == null ? "" : id.toString().replace("-", ""));
    }

    /** The first of these methods without arguments that there is: authlib's own names change, but aren't hidden. */
    private static Object call(Object on, String... names) throws Exception {
        for (String name : names) {
            try {
                return on.getClass().getMethod(name).invoke(on);
            } catch (NoSuchMethodException e) {
                // The other one.
            }
        }
        return null;
    }

    private static final long LOOK_MS = 1000;

    /** The name over a player's head. */
    Object name(Object given, Object player) {
        if (!icons || given == null || !drawing()) return given;
        try {
            long now = System.currentTimeMillis();
            Object[] last = seen.get(player);
            if (last == null || now - (Long) last[0] > LOOK_MS) {
                last = new Object[] {now, icon(player)};
                seen.put(player, last);
            }
            return last[1] == null ? given : before((String) last[1], given);
        } catch (Throwable e) {
            fail("an icon", e);
            return given;
        }
    }

    private String icon(Object player) throws Exception {
        Who who = who(profileOf(player));
        if (who == null) return null;
        Players.Look look = players.known(who);
        if (look != null && look.playing) return POJARUSH;
        int parts = partsOf(player);
        // A server's characters often show every part there could be.
        if ((parts & MARK) == 0 || (parts & 255) == 255 && who.uuid.length() == 32 && !who.online() && who.uuid.charAt(12) != '3') {
            cryogenic.remove(who.name);
            return null;
        }
        String icon = (parts & CAPE) == 0 ? PC : PHONE;
        cryogenic.put(who.name, icon);
        return icon;
    }

    /** A line of the list of players. */
    Object list(Object given, Object entry) {
        if (!icons || given == null) return given;
        try {
            Who who = who(profileOf(entry));
            if (who == null) return given;
            Players.Look look = players.known(who);
            String icon = look != null && look.playing ? POJARUSH : cryogenic.get(who.name);
            return icon == null ? given : before(icon, given);
        } catch (Throwable e) {
            fail("an icon", e);
            return given;
        }
    }

    private volatile Object[] maker;

    /** [icon] in front of [name], white whatever the name's color is. */
    private Object before(String icon, Object name) throws Exception {
        if (name instanceof String) return "\u00A7f" + icon + " \u00A7r" + name;
        Object[] by = maker;
        if (by == null) maker = by = maker(name);
        Object made = by[0] instanceof Constructor ? ((Constructor<?>) by[0]).newInstance("\u00A7f" + icon + " ") : ((Method) by[0]).invoke(null, "\u00A7f" + icon + " ");
        Object whole = ((Method) by[1]).invoke(made, name);
        return whole == null ? made : whole;
    }

    /** What makes a component of a text, and what puts another behind it. */
    private Object[] maker(Object name) throws Exception {
        String[] from = text;
        Class<?> owner = Class.forName(from[0].replace('/', '.'), true, name.getClass().getClassLoader());
        open(owner);
        Object make;
        if (from[1].equals("<init>")) make = owner.getConstructor(String.class);
        else {
            Method found = null;
            for (Method m : owner.getDeclaredMethods())
                if (m.getName().equals(from[1]) && Modifier.isStatic(m.getModifiers()) && m.getParameterCount() == 1 && m.getParameterTypes()[0] == String.class && from[2].endsWith(")L" + m.getReturnType().getName().replace('.', '/') + ";")) found = m;
            if (found == null) throw new NoSuchMethodException(from[0] + "." + from[1] + from[2]);
            make = found;
        }
        Object example = make instanceof Constructor ? ((Constructor<?>) make).newInstance("") : ((Method) make).invoke(null, "");
        open(example.getClass());
        for (Method m : example.getClass().getMethods()) {
            Class<?> type = m.getParameterCount() == 1 ? m.getParameterTypes()[0] : null;
            if (type == null || type == Object.class || Modifier.isStatic(m.getModifiers()) || type.getName().startsWith("java.")) continue;
            if (type.isInstance(name) && type.isInstance(example) && m.getReturnType().isInstance(example)) {
                try {
                    m.setAccessible(true);
                } catch (RuntimeException e) {
                    // It is public.
                }
                return new Object[] {make, m};
            }
        }
        throw new NoSuchMethodException("append of " + example.getClass().getName());
    }

    private final Map<Class<?>, Object> profiles = new ConcurrentHashMap<Class<?>, Object>();

    /** The profile of a player, or of an entry of the list: from the method that gives it. */
    private Object profileOf(Object holder) throws Exception {
        Object found = profiles.get(holder.getClass());
        if (found == null) {
            found = "";
            search:
            for (Class<?> c = holder.getClass(); c != null && c != Object.class; c = c.getSuperclass()) for (Method m : c.getDeclaredMethods())
                if (m.getParameterCount() == 0 && !Modifier.isStatic(m.getModifiers()) && m.getReturnType().getName().equals("com.mojang.authlib.GameProfile")) {
                    open(c);
                    m.setAccessible(true);
                    found = m;
                    break search;
                }
            profiles.put(holder.getClass(), found);
        }
        return found instanceof Method ? ((Method) found).invoke(holder) : null;
    }

    private final Map<Class<?>, Object> parts = new ConcurrentHashMap<Class<?>, Object>();

    private int partsOf(Object player) throws Exception {
        Object found = parts.get(player.getClass());
        if (found == null) {
            found = "";
            for (Class<?> c = player.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                try {
                    Method m = c.getDeclaredMethod(Agent.PARTS);
                    open(c);
                    m.setAccessible(true);
                    found = m;
                    break;
                } catch (NoSuchMethodException e) {
                    // One of its parents' then.
                }
            }
            parts.put(player.getClass(), found);
        }
        return found instanceof Method ? (Integer) ((Method) found).invoke(player) : 0;
    }

    private final Set<String> opened = Collections.newSetFromMap(new ConcurrentHashMap<String, Boolean>());

    /** From Java 9 a loader may keep the game's packages to themselves. */
    private void open(Class<?> type) {
        String name = type.getName();
        String folder = name.lastIndexOf('.') < 0 ? "" : name.substring(0, name.lastIndexOf('.'));
        if (!opened.add(folder)) return;
        try {
            Method moduleOf = Class.class.getMethod("getModule");
            Object module = moduleOf.invoke(type), ours = moduleOf.invoke(Hooks.class);
            Class<?> kind = Class.forName("java.lang.Module");
            if (!(Boolean) kind.getMethod("isNamed").invoke(module) || (Boolean) kind.getMethod("isOpen", String.class, kind).invoke(module, folder, ours)) return;
            Instrumentation.class.getMethod("redefineModule", kind, Set.class, Map.class, Map.class, Set.class, Map.class)
                .invoke(instrumentation, module, Collections.emptySet(), Collections.emptyMap(), Collections.singletonMap(folder, Collections.singleton(ours)), Collections.emptySet(), Collections.emptyMap());
        } catch (Throwable e) {
            log(folder + " stays closed: " + e);
        }
    }

    // ---------------------------------------------------------------- the letters until 1.12

    /** Gives the icons' letters a width: from the first to the last of the sixteen columns of a letter. */
    void widths(Object font) {
        try {
            for (Class<?> c = font.getClass(); c != null && c != Object.class; c = c.getSuperclass()) for (Field f : c.getDeclaredFields()) {
                if (f.getType() != byte[].class || Modifier.isStatic(f.getModifiers())) continue;
                f.setAccessible(true);
                byte[] widths = (byte[]) f.get(font);
                if (widths != null && widths.length == 65536) for (String icon : new String[] {POJARUSH, PHONE, PC}) widths[icon.charAt(0)] = 0x0F;
            }
        } catch (Throwable e) {
            fail("the icons' letters", e);
        }
    }

}
