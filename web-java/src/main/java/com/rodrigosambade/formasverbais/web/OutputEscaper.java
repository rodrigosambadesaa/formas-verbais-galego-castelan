package com.rodrigosambade.formasverbais.web;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Strict context-aware output escaping for HTML, URL query parameters, JSON strings,
 * and structured audit logs (OWASP A03 Injection & A09 Log Injection prevention).
 */
public final class OutputEscaper {

    private OutputEscaper() {
    }

    /**
     * Escapes all HTML-significant characters for both element text and quoted attribute values.
     */
    public static String html(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(input.length() + 16);
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&#x27;");
                case '/' -> sb.append("&#x2F;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    public static String urlParam(String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        return URLEncoder.encode(input, StandardCharsets.UTF_8);
    }

    /**
     * Escapes a string for safe inclusion inside JSON double quotes, also escaping
     * HTML-sensitive characters (&lt;, &gt;, &amp;) to prevent script breakout if embedded.
     */
    public static String jsonString(String input) {
        if (input == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder(input.length() + 16);
        sb.append('"');
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '<' -> sb.append("\\u003c");
                case '>' -> sb.append("\\u003e");
                case '&' -> sb.append("\\u0026");
                default -> {
                    if (c < 0x20 || c == 0x7F || c == '\u2028' || c == '\u2029') {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    /**
     * Sanitizes arbitrary strings before writing them to logs to prevent CRLF / log forging.
     */
    public static String logSafe(String input, int maxLength) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        int limit = Math.min(input.length(), maxLength);
        StringBuilder sb = new StringBuilder(limit);
        for (int i = 0; i < limit; i++) {
            char c = input.charAt(i);
            if (c < 0x20 || c == 0x7F) {
                sb.append('_');
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
