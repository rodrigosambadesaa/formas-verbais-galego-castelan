package com.rodrigosambade.formasverbais.web;

import java.util.List;
import java.util.Set;

/**
 * Immutable data models for the verb corpus and query results.
 */
public final class CorpusModels {

    private CorpusModels() {
    }

    public record VerbPair(
            String key,
            String es,
            String gl,
            String esNorm,
            String glNorm,
            int alignmentCount,
            String searchBlob
    ) {
    }

    public record AlignmentRow(
            String es,
            String gl,
            String tense,
            String person,
            String pairEs,
            String pairGl,
            String esNorm,
            String glNorm,
            String tenseNorm,
            String personNorm,
            String pairEsNorm,
            String pairGlNorm,
            String pairKey,
            String searchBlob
    ) {
    }

    public record CorpusDataset(
            List<VerbPair> pairs,
            List<AlignmentRow> alignments,
            List<String> tenseOptions,
            List<String> personOptions,
            Set<String> validTenses,
            Set<String> validPersons,
            boolean missingAlignments
    ) {
    }

    public enum PairSortField {
        ES("es"),
        GL("gl"),
        ALIGNMENT_COUNT("alignmentCount");

        private final String paramValue;

        PairSortField(String paramValue) {
            this.paramValue = paramValue;
        }

        public String paramValue() {
            return paramValue;
        }

        public static PairSortField fromParam(String raw) {
            if (raw == null) {
                return ES;
            }
            return switch (raw) {
                case "gl" -> GL;
                case "alignmentCount" -> ALIGNMENT_COUNT;
                default -> ES;
            };
        }
    }

    public enum AlignmentSortField {
        PAIR_ES("pairEs"),
        PAIR_GL("pairGl"),
        ES("es"),
        GL("gl"),
        TENSE("tense"),
        PERSON("person");

        private final String paramValue;

        AlignmentSortField(String paramValue) {
            this.paramValue = paramValue;
        }

        public String paramValue() {
            return paramValue;
        }

        public static AlignmentSortField fromParam(String raw) {
            if (raw == null) {
                return PAIR_ES;
            }
            return switch (raw) {
                case "pairGl" -> PAIR_GL;
                case "es" -> ES;
                case "gl" -> GL;
                case "tense" -> TENSE;
                case "person" -> PERSON;
                default -> PAIR_ES;
            };
        }
    }

    public enum SortDirection {
        ASC("asc"),
        DESC("desc");

        private final String paramValue;

        SortDirection(String paramValue) {
            this.paramValue = paramValue;
        }

        public String paramValue() {
            return paramValue;
        }

        public static SortDirection fromParam(String raw) {
            return "desc".equals(raw) ? DESC : ASC;
        }
    }

    public record QueryParams(
            String pairSearch,
            String alignmentSearch,
            String tense,
            String person,
            String selectedPairKey,
            PairSortField pairSortField,
            SortDirection pairSortDirection,
            AlignmentSortField alignmentSortField,
            SortDirection alignmentSortDirection,
            int limit
    ) {
    }

    public record QueryResult(
            int totalPairsInCorpus,
            int totalAlignmentsInCorpus,
            int totalMatchingPairs,
            List<VerbPair> visiblePairs,
            int hiddenPairCount,
            VerbPair selectedPair,
            int totalMatchingAlignments,
            List<AlignmentRow> visibleAlignments,
            int hiddenAlignmentCount,
            List<String> tenseOptions,
            List<String> personOptions,
            boolean missingAlignments
    ) {
    }
}
