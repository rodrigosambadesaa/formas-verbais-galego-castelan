package com.rodrigosambade.formasverbais.web;

import com.rodrigosambade.formasverbais.web.CorpusModels.AlignmentRow;
import com.rodrigosambade.formasverbais.web.CorpusModels.QueryResult;
import com.rodrigosambade.formasverbais.web.CorpusModels.VerbPair;
import java.util.List;

/**
 * Dependency-free strict JSON serializer for /api/alignments and /health endpoints.
 */
public final class JsonRenderer {

    public String renderHealth(boolean ok, int pairs, int alignments) {
        return "{\"status\":" + OutputEscaper.jsonString(ok ? "ok" : "error")
                + ",\"pairs\":" + pairs
                + ",\"alignments\":" + alignments
                + "}";
    }

    public String renderError(int statusCode, String message) {
        return "{\"error\":" + OutputEscaper.jsonString(message)
                + ",\"status\":" + statusCode
                + "}";
    }

    public String renderQueryResult(QueryResult result) {
        StringBuilder sb = new StringBuilder(4096);
        sb.append('{');
        sb.append("\"totalPairs\":").append(result.totalPairsInCorpus()).append(',');
        sb.append("\"totalAlignments\":").append(result.totalAlignmentsInCorpus()).append(',');
        sb.append("\"matchingPairs\":").append(result.totalMatchingPairs()).append(',');
        sb.append("\"hiddenPairs\":").append(result.hiddenPairCount()).append(',');
        sb.append("\"matchingAlignments\":").append(result.totalMatchingAlignments()).append(',');
        sb.append("\"hiddenAlignments\":").append(result.hiddenAlignmentCount()).append(',');
        sb.append("\"missingAlignments\":").append(result.missingAlignments()).append(',');

        sb.append("\"selectedPair\":");
        if (result.selectedPair() == null) {
            sb.append("null");
        } else {
            appendPair(sb, result.selectedPair());
        }
        sb.append(',');

        sb.append("\"pairs\":[");
        List<VerbPair> pairs = result.visiblePairs();
        for (int i = 0; i < pairs.size(); i++) {
            if (i > 0) sb.append(',');
            appendPair(sb, pairs.get(i));
        }
        sb.append("],");

        sb.append("\"alignments\":[");
        List<AlignmentRow> rows = result.visibleAlignments();
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) sb.append(',');
            appendAlignment(sb, rows.get(i));
        }
        sb.append("]}");
        return sb.toString();
    }

    private static void appendPair(StringBuilder sb, VerbPair pair) {
        sb.append("{\"key\":").append(OutputEscaper.jsonString(pair.key()))
                .append(",\"es\":").append(OutputEscaper.jsonString(pair.es()))
                .append(",\"gl\":").append(OutputEscaper.jsonString(pair.gl()))
                .append(",\"alignmentCount\":").append(pair.alignmentCount())
                .append('}');
    }

    private static void appendAlignment(StringBuilder sb, AlignmentRow row) {
        sb.append("{\"pairEs\":").append(OutputEscaper.jsonString(row.pairEs()))
                .append(",\"pairGl\":").append(OutputEscaper.jsonString(row.pairGl()))
                .append(",\"es\":").append(OutputEscaper.jsonString(row.es()))
                .append(",\"gl\":").append(OutputEscaper.jsonString(row.gl()))
                .append(",\"tense\":").append(OutputEscaper.jsonString(row.tense()))
                .append(",\"person\":").append(OutputEscaper.jsonString(row.person()))
                .append('}');
    }
}
