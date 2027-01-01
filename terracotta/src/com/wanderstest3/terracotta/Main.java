// Part of terracotta/, a program apart from Pojarush: AGPL-3.0-or-later, as Terracotta itself (terracotta/LICENSE).
package com.wanderstest3.terracotta;

import android.os.ParcelFileDescriptor;
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

/**
 * Terracotta for Android without an app around it: whoever starts it writes a command on each line, and reads an answer
 * that starts with {@code >} for each. It ends when nobody is there to write to it any more.
 *
 * <pre>
 * state                  what it is doing, as Terracotta's own JSON
 * host [TAB player]      looks for a world open to the LAN on this phone and makes a room for it
 * join TAB room [TAB player]   ok, or no when that is no room's code
 * stop                   leaves the room
 * </pre>
 */
public final class Main {
    private static native int start0(String folder, int log);
    private static native String getState0();
    private static native void setWaiting0();
    private static native void setScanning0(String room, String player, String nodes);
    private static native boolean setGuesting0(String room, String player, String nodes);
    private static native int verifyRoomCode0(String room);
    private static native String getMetadata0();
    private static native long prepareExportLogs0();
    private static native void finishExportLogs0(long log);
    private static native void panic0();

    /** Asks for a VPN of Android's. The players reach each other through the ports that Terracotta forwards, so there is none: it asks for ever. */
    private static int onVpnServiceStateChanged(byte a, byte b, byte c, byte d, short length, String routes) throws InterruptedException {
        Thread.sleep(Long.MAX_VALUE);
        return -1;
    }

    /** Terracotta's library, and a folder for what it keeps. */
    public static void main(String[] arguments) throws Exception {
        PrintStream out = new PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true, "UTF-8");
        System.setProperty("net.burningtnt.terracotta.native_location", Main.class.getName().replace('.', '/'));
        System.load(arguments[0]);
        File folder = new File(arguments[1]);
        folder.mkdirs();
        int mode = ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_TRUNCATE | ParcelFileDescriptor.MODE_WRITE_ONLY;
        start0(folder.getAbsolutePath(), ParcelFileDescriptor.open(new File(folder, "terracotta.log"), mode).detachFd());
        out.println(">ready\t" + getMetadata0().replace('\0', '\t'));
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        for (String line = in.readLine(); line != null; line = in.readLine()) {
            String[] words = line.split("\t");
            String answer;
            try {
                answer = run(words);
            } catch (RuntimeException e) {
                answer = "error\t" + String.valueOf(e.getMessage()).replace('\n', ' ');
            }
            out.println(">" + answer);
        }
        Runtime.getRuntime().halt(0);
    }

    private static String run(String[] words) {
        switch (words[0]) {
            case "state":
                return getState0();
            case "host":
                setScanning0(null, words.length > 1 ? words[1] : null, null);
                return "ok";
            case "join":
                return setGuesting0(words[1], words.length > 2 ? words[2] : null, null) ? "ok" : "no";
            case "stop":
                setWaiting0();
                return "ok";
            default:
                return "error\t" + words[0];
        }
    }
}
