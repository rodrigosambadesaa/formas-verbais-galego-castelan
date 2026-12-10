package com.rodrigosambade.formasverbais.web;

import com.rodrigosambade.formasverbais.web.CorpusModels.AlignmentRow;
import com.rodrigosambade.formasverbais.web.CorpusModels.AlignmentSortField;
import com.rodrigosambade.formasverbais.web.CorpusModels.PairSortField;
import com.rodrigosambade.formasverbais.web.CorpusModels.QueryParams;
import com.rodrigosambade.formasverbais.web.CorpusModels.QueryResult;
import com.rodrigosambade.formasverbais.web.CorpusModels.SortDirection;
import com.rodrigosambade.formasverbais.web.CorpusModels.VerbPair;
import java.text.NumberFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Server-side HTML renderer with strict context-aware escaping and zero inline scripts/styles,
 * matching the look and feel of the project's existing web interfaces.
 */
public final class HtmlRenderer {

    private static final Locale ES_LOCALE = Locale.forLanguageTag("es-ES");

    public String render(QueryParams params, QueryResult result, String errorMessage) {
        StringBuilder html = new StringBuilder(16_384);
        String activePairKey = result != null && result.selectedPair() != null
                ? result.selectedPair().key()
                : "";

        html.append("<!doctype html>\n")
                .append("<html lang=\"es\">\n")
                .append("<head>\n")
                .append("    <meta charset=\"utf-8\">\n")
                .append("    <meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n")
                .append("    <title>Buscador ES-GL en Java</title>\n")
                .append("    <link rel=\"stylesheet\" href=\"/styles.css\">\n")
                .append("</head>\n")
                .append("<body>\n")
                .append("<main class=\"page\">\n");

        // Hero section
        int totalPairs = result == null ? 0 : result.totalPairsInCorpus();
        int totalAlignments = result == null ? 0 : result.totalAlignmentsInCorpus();
        int activeResults = result == null ? 0 : result.totalMatchingAlignments();

        html.append("    <section class=\"hero\">\n")
                .append("        <div class=\"hero-badges\">\n")
                .append("            <span class=\"badge\">Corpus ES-GL</span>\n")
                .append("            <span class=\"badge badge--java\">Java 21 SSR · OWASP Top 10</span>\n")
                .append("        </div>\n")
                .append("        <h1>Buscador total de formas verbales en Java</h1>\n")
                .append("        <p>Busca infinitivos o formas conjugadas, filtra por tiempo y persona y ordena los resultados con backend Java puro, sin dependencias externas y endurecido frente a OWASP Top 10.</p>\n")
                .append("        <div class=\"stats\">\n")
                .append("            <article><strong>").append(formatNumber(totalPairs)).append("</strong><div class=\"muted\">Pares de infinitivos</div></article>\n")
                .append("            <article><strong>").append(formatNumber(totalAlignments)).append("</strong><div class=\"muted\">Formas alineadas</div></article>\n")
                .append("            <article><strong>").append(formatNumber(activeResults)).append("</strong><div class=\"muted\">Resultados activos</div></article>\n")
                .append("        </div>\n")
                .append("    </section>\n\n");

        // Layout
        html.append("    <section class=\"layout\">\n");

        // Left panel: Verb pairs
        html.append("        <aside class=\"panel\">\n")
                .append("            <header>\n")
                .append("                <div>\n")
                .append("                    <h2>Pares relacionados</h2>\n")
                .append("                    <small>");
        if (!params.pairSearch().isEmpty() && result != null) {
            html.append(formatNumber(result.totalMatchingPairs())).append(" pares coinciden");
        } else {
            html.append(formatNumber(totalPairs)).append(" pares disponibles");
        }
        html.append("</small>\n")
                .append("                </div>\n");
        if (result != null && result.selectedPair() != null) {
            html.append("                <span class=\"pill\">")
                    .append(OutputEscaper.html(result.selectedPair().es()))
                    .append(" &rarr; ")
                    .append(OutputEscaper.html(result.selectedPair().gl()))
                    .append("</span>\n");
        }
        html.append("            </header>\n\n");

        // Pairs filter form
        html.append("            <form method=\"get\" action=\"/\" class=\"controls\">\n")
                .append(hiddenInput("alignmentSearch", params.alignmentSearch()))
                .append(hiddenInput("tense", params.tense()))
                .append(hiddenInput("person", params.person()))
                .append(hiddenInput("alignmentSortField", params.alignmentSortField().paramValue()))
                .append(hiddenInput("alignmentSortDirection", params.alignmentSortDirection().paramValue()))
                .append("                <input type=\"text\" name=\"pairSearch\" maxlength=\"120\" value=\"")
                .append(OutputEscaper.html(params.pairSearch()))
                .append("\" placeholder=\"Buscar infinitivo o cualquier forma ES/GL\" aria-label=\"Buscar par de verbos\">\n")
                .append("                <div class=\"controls-inline\">\n")
                .append("                    <select name=\"pairSortField\" aria-label=\"Campo de ordenación de pares\">\n")
                .append(option("es", "Ordenar por ES", params.pairSortField() == PairSortField.ES))
                .append(option("gl", "Ordenar por GL", params.pairSortField() == PairSortField.GL))
                .append(option("alignmentCount", "Ordenar por n.º de formas", params.pairSortField() == PairSortField.ALIGNMENT_COUNT))
                .append("                    </select>\n")
                .append("                    <select name=\"pairSortDirection\" aria-label=\"Dirección de ordenación de pares\">\n")
                .append(option("asc", "A-Z", params.pairSortDirection() == SortDirection.ASC))
                .append(option("desc", "Z-A", params.pairSortDirection() == SortDirection.DESC))
                .append("                    </select>\n")
                .append("                    <button type=\"submit\">Aplicar</button>\n")
                .append("                    <a class=\"button-link secondary\" href=\"/")
                .append(OutputEscaper.html(buildQueryString(baseParams(params, null, null, null, true))))
                .append("\">Limpiar selección</a>\n")
                .append("                </div>\n")
                .append("            </form>\n\n");

        if (errorMessage != null && !errorMessage.isEmpty()) {
            html.append("            <p class=\"status error\">")
                    .append(OutputEscaper.html(errorMessage))
                    .append("</p>\n");
        } else if (result != null) {
            html.append("            <div class=\"pair-list\">\n");
            for (VerbPair pair : result.visiblePairs()) {
                boolean active = pair.key().equals(activePairKey);
                String href = "/" + buildQueryString(baseParams(params, pair.key(), null, null, false));
                html.append("                <a href=\"")
                        .append(OutputEscaper.html(href))
                        .append("\"")
                        .append(active ? " class=\"active\"" : "")
                        .append(">\n")
                        .append("                    <span>")
                        .append(OutputEscaper.html(pair.es()))
                        .append(" &rarr; ")
                        .append(OutputEscaper.html(pair.gl()))
                        .append("</span>\n")
                        .append("                    <span class=\"muted\">")
                        .append(formatNumber(pair.alignmentCount()))
                        .append(" formas</span>\n")
                        .append("                </a>\n");
            }
            if (result.visiblePairs().isEmpty()) {
                html.append("                <p class=\"status\">No hay pares que coincidan con la búsqueda actual.</p>\n");
            }
            if (result.hiddenPairCount() > 0) {
                html.append("                <p class=\"status status--info\">Hay ")
                        .append(formatNumber(result.hiddenPairCount()))
                        .append(" pares adicionales. Refina la búsqueda para verlos.</p>\n");
            }
            html.append("            </div>\n");
        }
        html.append("        </aside>\n\n");

        // Right panel: Alignments table
        int shownAlignments = result == null ? 0 : result.visibleAlignments().size();
        html.append("        <section class=\"panel\">\n")
                .append("            <header>\n")
                .append("                <div>\n")
                .append("                    <h2>Formas verbales alineadas</h2>\n")
                .append("                    <small>Mostrando ")
                .append(formatNumber(shownAlignments))
                .append(" de ")
                .append(formatNumber(activeResults))
                .append(" resultados</small>\n")
                .append("                </div>\n")
                .append("                <span class=\"muted\">Orden ")
                .append(params.alignmentSortDirection() == SortDirection.ASC ? "ascendente" : "descendente")
                .append(" por ")
                .append(OutputEscaper.html(params.alignmentSortField().paramValue()))
                .append("</span>\n")
                .append("            </header>\n\n");

        // Alignments filter form
        html.append("            <form method=\"get\" action=\"/\" class=\"grid-controls controls\">\n")
                .append(hiddenInput("selectedPair", activePairKey))
                .append(hiddenInput("pairSearch", params.pairSearch()))
                .append(hiddenInput("pairSortField", params.pairSortField().paramValue()))
                .append(hiddenInput("pairSortDirection", params.pairSortDirection().paramValue()))
                .append(hiddenInput("alignmentSortField", params.alignmentSortField().paramValue()))
                .append(hiddenInput("alignmentSortDirection", params.alignmentSortDirection().paramValue()))
                .append("                <input type=\"text\" name=\"alignmentSearch\" maxlength=\"120\" value=\"")
                .append(OutputEscaper.html(params.alignmentSearch()))
                .append("\" placeholder=\"Buscar forma, tiempo, persona o infinitivo\" aria-label=\"Buscar forma alineada\">\n")
                .append("                <select name=\"tense\" aria-label=\"Filtrar por tiempo verbal\">\n")
                .append("                    <option value=\"ALL\">Todos los tiempos</option>\n");
        if (result != null) {
            for (String tenseOption : result.tenseOptions()) {
                html.append(option(tenseOption, tenseOption, params.tense().equals(tenseOption)));
            }
        }
        html.append("                </select>\n")
                .append("                <select name=\"person\" aria-label=\"Filtrar por persona gramatical\">\n")
                .append("                    <option value=\"ALL\">Todas las personas</option>\n");
        if (result != null) {
            for (String personOption : result.personOptions()) {
                html.append(option(personOption, personOption, params.person().equals(personOption)));
            }
        }
        html.append("                </select>\n")
                .append("                <div class=\"controls-inline\">\n")
                .append("                    <button type=\"submit\">Aplicar</button>\n")
                .append("                    <a class=\"button-link secondary\" href=\"/")
                .append(OutputEscaper.html(buildQueryString(clearAlignmentFiltersParams(params, activePairKey))))
                .append("\">Limpiar filtros</a>\n")
                .append("                </div>\n")
                .append("            </form>\n\n");

        if (result != null) {
            if (result.missingAlignments()) {
                html.append("            <p class=\"status\">No se encontró alineaciones_completas.tsv. La búsqueda completa de formas está deshabilitada.</p>\n");
            } else if (result.totalMatchingAlignments() == 0) {
                html.append("            <p class=\"status\">No hay formas alineadas que coincidan con los filtros seleccionados.</p>\n");
            }
            if (result.hiddenAlignmentCount() > 0) {
                html.append("            <p class=\"status status--info\">Hay ")
                        .append(formatNumber(result.hiddenAlignmentCount()))
                        .append(" resultados adicionales ocultos. Refina la búsqueda para ver una lista más precisa.</p>\n");
            }
        }

        html.append("            <div class=\"table-wrap\">\n")
                .append("                <table>\n")
                .append("                    <thead>\n")
                .append("                    <tr>\n")
                .append("                        <th>").append(sortLink(AlignmentSortField.PAIR_ES, "Infinitivo ES", params, activePairKey)).append("</th>\n")
                .append("                        <th>").append(sortLink(AlignmentSortField.PAIR_GL, "Infinitivo GL", params, activePairKey)).append("</th>\n")
                .append("                        <th>").append(sortLink(AlignmentSortField.ES, "Forma ES", params, activePairKey)).append("</th>\n")
                .append("                        <th>").append(sortLink(AlignmentSortField.GL, "Forma GL", params, activePairKey)).append("</th>\n")
                .append("                        <th>").append(sortLink(AlignmentSortField.TENSE, "Tiempo", params, activePairKey)).append("</th>\n")
                .append("                        <th>").append(sortLink(AlignmentSortField.PERSON, "Persona", params, activePairKey)).append("</th>\n")
                .append("                    </tr>\n")
                .append("                    </thead>\n")
                .append("                    <tbody>\n");

        if (result != null) {
            for (AlignmentRow row : result.visibleAlignments()) {
                html.append("                    <tr>\n")
                        .append("                        <td>").append(OutputEscaper.html(row.pairEs())).append("</td>\n")
                        .append("                        <td>").append(OutputEscaper.html(row.pairGl())).append("</td>\n")
                        .append("                        <td>").append(OutputEscaper.html(row.es())).append("</td>\n")
                        .append("                        <td>").append(OutputEscaper.html(row.gl())).append("</td>\n")
                        .append("                        <td><code>").append(OutputEscaper.html(row.tense())).append("</code></td>\n")
                        .append("                        <td><code>").append(OutputEscaper.html(row.person())).append("</code></td>\n")
                        .append("                    </tr>\n");
            }
        }

        html.append("                    </tbody>\n")
                .append("                </table>\n")
                .append("            </div>\n")
                .append("        </section>\n")
                .append("    </section>\n")
                .append("</main>\n")
                .append("</body>\n")
                .append("</html>\n");

        return html.toString();
    }

    private static String hiddenInput(String name, String value) {
        return "                <input type=\"hidden\" name=\""
                + OutputEscaper.html(name)
                + "\" value=\""
                + OutputEscaper.html(value)
                + "\">\n";
    }

    private static String option(String value, String label, boolean selected) {
        return "                    <option value=\""
                + OutputEscaper.html(value)
                + "\""
                + (selected ? " selected" : "")
                + ">"
                + OutputEscaper.html(label)
                + "</option>\n";
    }

    private static String sortLink(
            AlignmentSortField field,
            String label,
            QueryParams params,
            String activePairKey
    ) {
        boolean isCurrent = params.alignmentSortField() == field;
        SortDirection nextDir = isCurrent && params.alignmentSortDirection() == SortDirection.ASC
                ? SortDirection.DESC
                : SortDirection.ASC;
        String arrow = !isCurrent ? "" : (params.alignmentSortDirection() == SortDirection.ASC ? "&#9650;" : "&#9660;");
        String href = "/" + buildQueryString(baseParams(params, activePairKey, field, nextDir, false));
        return "<a class=\"sort-link\" href=\""
                + OutputEscaper.html(href)
                + "\"><span>"
                + OutputEscaper.html(label)
                + "</span><span>"
                + arrow
                + "</span></a>";
    }

    private static Map<String, String> baseParams(
            QueryParams params,
            String overrideSelectedPair,
            AlignmentSortField overrideAlignField,
            SortDirection overrideAlignDir,
            boolean clearSelectionAndPairSearch
    ) {
        Map<String, String> map = new LinkedHashMap<>();
        if (!clearSelectionAndPairSearch) {
            putIfNonEmpty(map, "pairSearch", params.pairSearch());
            putIfNonEmpty(map, "selectedPair", overrideSelectedPair != null ? overrideSelectedPair : params.selectedPairKey());
        }
        putIfNonEmpty(map, "alignmentSearch", params.alignmentSearch());
        if (!"ALL".equals(params.tense())) {
            map.put("tense", params.tense());
        }
        if (!"ALL".equals(params.person())) {
            map.put("person", params.person());
        }
        map.put("pairSortField", params.pairSortField().paramValue());
        map.put("pairSortDirection", params.pairSortDirection().paramValue());
        map.put("alignmentSortField", (overrideAlignField != null ? overrideAlignField : params.alignmentSortField()).paramValue());
        map.put("alignmentSortDirection", (overrideAlignDir != null ? overrideAlignDir : params.alignmentSortDirection()).paramValue());
        return map;
    }

    private static Map<String, String> clearAlignmentFiltersParams(QueryParams params, String activePairKey) {
        Map<String, String> map = new LinkedHashMap<>();
        putIfNonEmpty(map, "selectedPair", activePairKey);
        putIfNonEmpty(map, "pairSearch", params.pairSearch());
        map.put("pairSortField", params.pairSortField().paramValue());
        map.put("pairSortDirection", params.pairSortDirection().paramValue());
        map.put("alignmentSortField", params.alignmentSortField().paramValue());
        map.put("alignmentSortDirection", params.alignmentSortDirection().paramValue());
        return map;
    }

    private static void putIfNonEmpty(Map<String, String> map, String key, String value) {
        if (value != null && !value.isEmpty()) {
            map.put(key, value);
        }
    }

    private static String buildQueryString(Map<String, String> params) {
        if (params.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder("?");
        boolean first = true;
        for (Map.Entry<String, String> entry : params.entrySet()) {
            if (!first) {
                sb.append('&');
            }
            first = false;
            sb.append(OutputEscaper.urlParam(entry.getKey()))
                    .append('=')
                    .append(OutputEscaper.urlParam(entry.getValue()));
        }
        return sb.toString();
    }

    private static String formatNumber(int value) {
        return NumberFormat.getIntegerInstance(ES_LOCALE).format(value);
    }
}
