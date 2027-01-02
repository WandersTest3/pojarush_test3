package com.wanderstest3.pojarush.agent;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** What the game's shaders do that a phone's OpenGL ES doesn't take. */
final class Shaders {
    /**
     * From 26.3 the ones for what is seen through write to several pictures in a loop, and in OpenGL ES the number of a
     * picture can't be a variable: {@code coeff[attachmentIndex][i] = ...} becomes one line for each of them. There are never
     * more than four.
     */
    private static final Pattern WRITES = Pattern.compile("(?m)^([ \\t]*)(\\w+)\\[(\\w+)\\]((?:\\[\\w+\\])?)\\s*=\\s*([^;]+);");
    private static final Pattern PICTURES = Pattern.compile("layout\\s*\\(\\s*location\\s*=\\s*\\d+\\s*\\)\\s*out\\s+\\w+\\s+(\\w+)\\s*\\[\\s*(\\w+)\\s*\\]\\s*;");
    private static final int MOST = 4;

    private Shaders() {}

    static Object phone(Object source) {
        try {
            return source == null ? null : constant((String) source);
        } catch (RuntimeException e) {
            return source;
        }
    }

    static String constant(String source) {
        Matcher pictures = PICTURES.matcher(source);
        String out = source;
        while (pictures.find()) out = constant(out, pictures.group(1), pictures.group(2));
        return out;
    }

    private static String constant(String source, String name, String count) {
        Matcher m = WRITES.matcher(source);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String index = m.group(3);
            if (!m.group(2).equals(name) || Character.isDigit(index.charAt(0))) continue;
            StringBuilder lines = new StringBuilder();
            for (int i = 0; i < MOST; i++) {
                lines.append("\n#if ").append(count).append(" > ").append(i).append('\n').append(m.group(1)).append("if (").append(index).append(" == ").append(i).append(") ")
                    .append(name).append('[').append(i).append(']').append(m.group(4)).append(" = ").append(m.group(5)).append(";\n#endif");
            }
            m.appendReplacement(out, Matcher.quoteReplacement(lines.append('\n').toString()));
        }
        return m.appendTail(out).toString();
    }
}
