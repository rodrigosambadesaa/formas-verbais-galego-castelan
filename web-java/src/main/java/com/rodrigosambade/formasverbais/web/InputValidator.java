package com.rodrigosambade.formasverbais.web;

import com.rodrigosambade.formasverbais.web.CorpusModels.AlignmentSortField;
import com.rodrigosambade.formasverbais.web.CorpusModels.CorpusDataset;
import com.rodrigosambade.formasverbais.web.CorpusModels.PairSortField;
import com.rodrigosambade.formasverbais.web.CorpusModels.QueryParams;
import com.rodrigosambade.formasverbais.web.CorpusModels.SortDirection;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Validates raw URIs and query parameters against strict bounds and allowlists
 * (OWASP A01 Broken Access Control, A03 Injection, A04 Insecure Design).
 */
public final class InputValidator {

    public static final int MAX_RAW_URI_LENGTH = 2048;
    public static final int MAX_QUERY_PARAMS = 20;
    public static final int MAX_SEARCH_LENGTH = 120;
    public static final int MAX_PAIR_KEY_LENGTH = 160;
    public static final int DEFAULT_LIMIT = 300;
    public static final int MIN_LIMIT = 1;
    public static final int MAX_LIMIT = 300;

    private InputValidator() {
    }

    /**
     * Detects path traversal probes, null bytes, and encoded slash/backslash tricks in the raw URI.
     */
    public static boolean hasSuspiciousPath(String rawPath) {
        if (rawPath == null || rawPath.isEmpty()) {
            return true;
        }
        String lower = rawPath.toLowerCase(Locale.ROOT);
        return lower.contains("..")
                || lower.contains("\\")
                || lower.contains("%2e")
                || lower.contains("%2f")
                || lower.contains("%5c")
                || lower.contains("%00")
                || rawPath.indexOf('\0') >= 0
                || rawPath.indexOf('\r') >= 0
                || rawPath.indexOf('\n') >= 0;
    }

    /**
     * Parses a raw URL query string safely with strict parameter count and UTF-8 decoding checks.
     */
    public static Map<String, String> parseQueryString(String rawQuery) {
        if (rawQuery == null || rawQuery.isEmpty()) {
            return Map.of();
        }
        if (rawQuery.length() > MAX_RAW_URI_LENGTH) {
            throw new ValidationException(414, "Query string exceeds maximum allowed length");
        }
        String[] pairs = rawQuery.split("&", MAX_QUERY_PARAMS + 2);
        if (pairs.length > MAX_QUERY_PARAMS) {
            throw new ValidationException(400, "Too many query parameters");
        }
        Map<String, String> map = new HashMap<>();
        for (String pair : pairs) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            String rawKey = eq >= 0 ? pair.substring(0, eq) : pair;
            String rawVal = eq >= 0 ? pair.substring(eq + 1) : "";
            String key = decodeSafely(rawKey);
            String value = decodeSafely(rawVal);
            if (!key.isEmpty()) {
                map.putIfAbsent(key, value);
            }
        }
        return map;
    }

    public static QueryParams validateQueryParams(Map<String, String> rawParams, CorpusDataset dataset) {
        String pairSearch = truncateAndSanitize(rawParams.get("pairSearch"), MAX_SEARCH_LENGTH);
        String alignmentSearch = truncateAndSanitize(rawParams.get("alignmentSearch"), MAX_SEARCH_LENGTH);
        String selectedPairKey = truncateAndSanitize(rawParams.get("selectedPair"), MAX_PAIR_KEY_LENGTH);

        String requestedTense = truncateAndSanitize(rawParams.get("tense"), 40);
        String tense = "ALL";
        if (!requestedTense.isEmpty() && !"ALL".equals(requestedTense)
                && dataset != null && dataset.validTenses().contains(requestedTense)) {
            tense = requestedTense;
        }

        String requestedPerson = truncateAndSanitize(rawParams.get("person"), 40);
        String person = "ALL";
        if (!requestedPerson.isEmpty() && !"ALL".equals(requestedPerson)
                && dataset != null && dataset.validPersons().contains(requestedPerson)) {
            person = requestedPerson;
        }

        PairSortField pairSortField = PairSortField.fromParam(rawParams.get("pairSortField"));
        SortDirection pairSortDirection = SortDirection.fromParam(rawParams.get("pairSortDirection"));
        AlignmentSortField alignmentSortField = AlignmentSortField.fromParam(rawParams.get("alignmentSortField"));
        SortDirection alignmentSortDirection = SortDirection.fromParam(rawParams.get("alignmentSortDirection"));

        int limit = DEFAULT_LIMIT;
        String rawLimit = rawParams.get("limit");
        if (rawLimit != null && !rawLimit.isBlank()) {
            try {
                int parsed = Integer.parseInt(rawLimit.trim());
                limit = Math.max(MIN_LIMIT, Math.min(MAX_LIMIT, parsed));
            } catch (NumberFormatException ignored) {
                limit = DEFAULT_LIMIT;
            }
        }

        return new QueryParams(
                pairSearch,
                alignmentSearch,
                tense,
                person,
                selectedPairKey,
                pairSortField,
                pairSortDirection,
                alignmentSortField,
                alignmentSortDirection,
                limit
        );
    }

    private static String truncateAndSanitize(String raw, int maxLen) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        String clean = TextNormalizer.stripControlChars(raw);
        if (clean.length() > maxLen) {
            return clean.substring(0, maxLen).trim();
        }
        return clean;
    }

    private static String decodeSafely(String encoded) {
        try {
            return URLDecoder.decode(encoded, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            throw new ValidationException(400, "Malformed URL encoding in query parameter");
        }
    }

    public static final class ValidationException extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final int statusCode;

        public ValidationException(int statusCode, String message) {
            super(message);
            this.statusCode = statusCode;
        }

        public int statusCode() {
            return statusCode;
        }
    }
}
