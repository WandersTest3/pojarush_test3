package com.wanderstest3.pojarush.agent;

import java.io.File;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;

/** What the launchers told of their players: asked for many at once, and kept for a while. */
final class Players {
    static final class Look {
        final boolean playing, slim;
        final String skin, cape;
        final long at = System.currentTimeMillis();

        Look(boolean playing, String skin, String cape, boolean slim) {
            this.playing = playing;
            this.skin = skin;
            this.cape = cape;
            this.slim = slim;
        }
    }

    private static final long KEPT = 5 * 60_000, GATHER = 250, REST = 60_000, WAIT = 8_000;
    private static final int AT_ONCE = 100;

    private final String api, me;
    /** The launcher's own player, whose skin the game finds without the internet, and the file that says it. */
    private volatile Look mine;
    private final File file;
    private volatile long written;
    private final Hooks hooks;
    private final Map<String, Look> known = new ConcurrentHashMap<String, Look>();
    private final Map<String, Hooks.Who> wanted = new LinkedHashMap<String, Hooks.Who>();
    private long quietUntil;
    private boolean running;

    Players(String file, Properties settings, Hooks hooks) {
        this.file = new File(file);
        written = this.file.lastModified();
        this.hooks = hooks;
        api = settings.getProperty("api", "");
        me = settings.getProperty("me", "");
        mine = look(settings);
    }

    private static Look look(Properties settings) {
        return new Look(true, settings.getProperty("skin", ""), settings.getProperty("cape", ""), "true".equals(settings.getProperty("slim")));
    }

    /** The launcher writes the file again when the skin is changed in the floating menu. */
    private Look mine() {
        long now = file.lastModified();
        if (now != 0 && now != written) {
            written = now;
            try {
                mine = look(Agent.read(file.getPath()));
            } catch (java.io.IOException e) {
                hooks.log("the skin: " + e);
            }
        }
        return mine;
    }

    String textureUrl(String hash) {
        return (api.isEmpty() ? "http://127.0.0.1" : api) + "/textures/" + hash + ".png";
    }

    private static String key(Hooks.Who who) {
        return who.online() ? who.name + ":" + who.uuid : who.name;
    }

    /** What is known already; the rest is asked for meanwhile. */
    Look known(Hooks.Who who) {
        if (who.name.equals(me)) return mine();
        Look look = known.get(key(who));
        if (look == null || System.currentTimeMillis() - look.at > KEPT) ask(who);
        return look;
    }

    /** The same, and waits for the answer. */
    Look await(Hooks.Who who) throws InterruptedException {
        Look look = known(who);
        if (look != null || api.isEmpty()) return look;
        long end = System.currentTimeMillis() + WAIT;
        synchronized (wanted) {
            while (true) {
                look = known.get(key(who));
                long left = end - System.currentTimeMillis();
                if (look != null || left <= 0 || !wanted.containsKey(key(who))) return look;
                wanted.wait(left);
            }
        }
    }

    private void ask(Hooks.Who who) {
        if (api.isEmpty()) return;
        synchronized (wanted) {
            if (System.currentTimeMillis() < quietUntil || wanted.size() >= 2000) return;
            wanted.put(key(who), who);
            if (running) return;
            running = true;
        }
        Thread thread = new Thread(this::work, "Pojarush players");
        thread.setDaemon(true);
        thread.start();
    }

    private void work() {
        while (true) {
            try {
                Thread.sleep(GATHER);
            } catch (InterruptedException e) {
                return;
            }
            List<Hooks.Who> now = new ArrayList<Hooks.Who>();
            synchronized (wanted) {
                for (Hooks.Who who : wanted.values()) if (now.size() < AT_ONCE) now.add(who);
                if (now.isEmpty()) {
                    running = false;
                    return;
                }
            }
            boolean right = true;
            try {
                fetch(now);
            } catch (Throwable e) {
                right = false;
                hooks.log("players: " + e);
            }
            synchronized (wanted) {
                if (right) for (Hooks.Who who : now) wanted.remove(key(who));
                else {
                    quietUntil = System.currentTimeMillis() + REST;
                    wanted.clear();
                }
                wanted.notifyAll();
            }
        }
    }

    private void fetch(List<Hooks.Who> names) throws Exception {
        StringBuilder body = new StringBuilder("{\"text\":true,\"names\":[");
        for (Hooks.Who who : names) body.append(body.charAt(body.length() - 1) == '[' ? "" : ",").append("[\"").append(who.name).append("\",\"").append(who.uuid).append("\"]");
        body.append("]}");
        HttpURLConnection http = (HttpURLConnection) new URL(api + "/players").openConnection();
        http.setConnectTimeout(6000);
        http.setReadTimeout(6000);
        http.setRequestMethod("POST");
        http.setDoOutput(true);
        http.setRequestProperty("Content-Type", "application/json");
        http.setRequestProperty("User-Agent", "Pojarush");
        OutputStream out = http.getOutputStream();
        out.write(body.toString().getBytes(StandardCharsets.UTF_8));
        out.close();
        if (http.getResponseCode() != 200) throw new java.io.IOException("HTTP " + http.getResponseCode());
        Map<String, Look> found = new LinkedHashMap<String, Look>();
        BufferedReader in = new BufferedReader(new InputStreamReader(http.getInputStream(), StandardCharsets.UTF_8));
        try {
            for (String line; (line = in.readLine()) != null; ) {
                String[] one = line.split("\t", -1);
                if (one.length >= 5) found.put(one[0], new Look(one[1].equals("1"), one[2], one[3], one[4].equals("1")));
            }
        } finally {
            in.close();
        }
        for (Hooks.Who who : names) {
            Look look = found.get(who.name);
            known.put(key(who), look != null ? look : new Look(false, "", "", false));
        }
        hooks.log("players: " + found.size() + " of " + names.size());
    }
}
