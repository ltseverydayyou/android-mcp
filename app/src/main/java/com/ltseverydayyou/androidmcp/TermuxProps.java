package com.ltseverydayyou.androidmcp;

import java.io.IOException;
import java.io.StringReader;
import java.util.Properties;
import java.util.regex.Pattern;

final class TermuxProps {
    private static final Pattern KEY = Pattern.compile("^[\\t \\f]*allow-external-apps(?:[\\t \\f]*[=:].*|[\\t \\f]+.*)?$");
    static boolean read(String text) throws IOException {
        Properties props = new Properties(); props.load(new StringReader(text));
        return props.getProperty("allow-external-apps", "false").trim().equalsIgnoreCase("true");
    }
    static String write(String text, boolean enabled) throws IOException {
        String eol = text.contains("\r\n") ? "\r\n" : "\n";
        StringBuilder out = new StringBuilder(); boolean skip = false; boolean inValue = false;
        for (String line : text.split("(?<=\n)", -1)) {
            if (line.isEmpty()) continue;
            String body = line.replaceFirst("[\\r\\n]+$", "");
            boolean comment = !skip && !inValue && (body.trim().startsWith("#") || body.trim().startsWith("!"));
            boolean next = !comment && continued(body);
            if (skip || (!inValue && KEY.matcher(body).matches())) { skip = next; inValue = false; continue; }
            out.append(line); inValue = next;
        }
        if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') out.append(eol);
        if (inValue) out.append(eol);
        out.append("allow-external-apps = ").append(enabled).append(eol);
        String result = out.toString();
        if (read(result) != enabled) throw new IllegalArgumentException("Termux settings could not be updated safely. Use the copy-command option.");
        return result;
    }
    private static boolean continued(String line) {
        int count = 0;
        for (int i = line.length() - 1; i >= 0 && line.charAt(i) == '\\'; i--) count++;
        return count % 2 == 1;
    }
}
