package com.rodrigosambade.formasverbais.web;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Normalizes Spanish/Galician text consistently with the Angular, Flutter, PHP, Laravel,
 * and Android Kotlin clients (diacritic folding, ASCII control-char stripping, whitespace collapsing).
 */
public final class TextNormalizer {

    private static final Pattern COMBINING_MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern CONTROL_CHARS = Pattern.compile("[\\x00-\\x1F\\x7F]");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private TextNormalizer() {
    }

    public static String normalize(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        String withoutControls = CONTROL_CHARS.matcher(value).replaceAll(" ");
        String decomposed = Normalizer.normalize(withoutControls, Normalizer.Form.NFD);
        String stripped = COMBINING_MARKS.matcher(decomposed).replaceAll("");
        String collapsed = WHITESPACE.matcher(stripped).replaceAll(" ").trim();
        return collapsed.toLowerCase(Locale.ROOT);
    }

    public static String stripControlChars(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        return CONTROL_CHARS.matcher(value).replaceAll(" ").trim();
    }

    public static String buildPairKey(String es, String gl) {
        return normalize(es) + "|" + normalize(gl);
    }

    public static int compareNormalized(String a, String b) {
        return normalize(a).compareTo(normalize(b));
    }

    public static List<String> searchTerms(String query) {
        String normalized = normalize(query);
        if (normalized.isEmpty()) {
            return List.of();
        }
        String[] parts = normalized.split(" ");
        List<String> terms = new ArrayList<>(parts.length);
        for (String part : parts) {
            if (!part.isEmpty()) {
                terms.add(part);
            }
        }
        return List.copyOf(terms);
    }
}
