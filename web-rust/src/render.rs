use crate::escaper::{encode_url_param, escape_html, format_es_number, json_string};
use crate::models::{
    AlignmentRow, AlignmentSortField, PairSortField, QueryParams, QueryResult, SortDirection,
    VerbPair,
};

pub fn render_health_json(ok: bool, pairs: usize, alignments: usize) -> String {
    format!(
        "{{\"status\":{},\"pairs\":{},\"alignments\":{}}}",
        json_string(if ok { "ok" } else { "error" }),
        pairs,
        alignments
    )
}

pub fn render_error_json(status: u16, message: &str) -> String {
    format!(
        "{{\"error\":{},\"status\":{}}}",
        json_string(message),
        status
    )
}

pub fn render_query_json(result: &QueryResult<'_>) -> String {
    let mut out = String::with_capacity(4096);
    out.push('{');
    out.push_str(&format!(
        "\"totalPairs\":{},\"totalAlignments\":{},\"matchingPairs\":{},\"hiddenPairs\":{},\"matchingAlignments\":{},\"hiddenAlignments\":{},\"missingAlignments\":{},\"selectedPair\":",
        result.total_pairs_in_corpus,
        result.total_alignments_in_corpus,
        result.total_matching_pairs,
        result.hidden_pair_count,
        result.total_matching_alignments,
        result.hidden_alignment_count,
        result.missing_alignments
    ));

    match result.selected_pair {
        Some(pair) => append_pair_json(&mut out, pair),
        None => out.push_str("null"),
    }

    out.push_str(",\"pairs\":[");
    for (idx, pair) in result.visible_pairs.iter().enumerate() {
        if idx > 0 {
            out.push(',');
        }
        append_pair_json(&mut out, pair);
    }

    out.push_str("],\"alignments\":[");
    for (idx, row) in result.visible_alignments.iter().enumerate() {
        if idx > 0 {
            out.push(',');
        }
        append_alignment_json(&mut out, row);
    }
    out.push_str("]}");
    out
}

fn append_pair_json(out: &mut String, pair: &VerbPair) {
    out.push_str("{\"key\":");
    out.push_str(&json_string(&pair.key));
    out.push_str(",\"es\":");
    out.push_str(&json_string(&pair.es));
    out.push_str(",\"gl\":");
    out.push_str(&json_string(&pair.gl));
    out.push_str(&format!(",\"alignmentCount\":{}}}", pair.alignment_count));
}

fn append_alignment_json(out: &mut String, row: &AlignmentRow) {
    out.push_str("{\"pairEs\":");
    out.push_str(&json_string(&row.pair_es));
    out.push_str(",\"pairGl\":");
    out.push_str(&json_string(&row.pair_gl));
    out.push_str(",\"es\":");
    out.push_str(&json_string(&row.es));
    out.push_str(",\"gl\":");
    out.push_str(&json_string(&row.gl));
    out.push_str(",\"tense\":");
    out.push_str(&json_string(&row.tense));
    out.push_str(",\"person\":");
    out.push_str(&json_string(&row.person));
    out.push('}');
}

/// Renders the server-side HTML page with strict escaping and zero inline scripts/styles.
pub fn render_html(
    params: &QueryParams,
    result: Option<&QueryResult<'_>>,
    error_message: Option<&str>,
) -> String {
    let mut html = String::with_capacity(16_384);
    let active_pair_key = result
        .and_then(|r| r.selected_pair)
        .map(|p| p.key.as_str())
        .unwrap_or("");

    let total_pairs = result.map(|r| r.total_pairs_in_corpus).unwrap_or(0);
    let total_alignments = result.map(|r| r.total_alignments_in_corpus).unwrap_or(0);
    let active_results = result.map(|r| r.total_matching_alignments).unwrap_or(0);

    html.push_str("<!doctype html>\n<html lang=\"es\">\n<head>\n");
    html.push_str("    <meta charset=\"utf-8\">\n");
    html.push_str("    <meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n");
    html.push_str("    <title>Buscador ES-GL en Rust</title>\n");
    html.push_str("    <link rel=\"stylesheet\" href=\"/styles.css\">\n");
    html.push_str("</head>\n<body>\n<main class=\"page\">\n");

    // Hero
    html.push_str("    <section class=\"hero\">\n");
    html.push_str("        <div class=\"hero-badges\">\n");
    html.push_str("            <span class=\"badge\">Corpus ES-GL</span>\n");
    html.push_str("            <span class=\"badge badge--rust\">Rust SSR · Zero-Deps · OWASP Top 10</span>\n");
    html.push_str("        </div>\n");
    html.push_str("        <h1>Buscador total de formas verbales en Rust</h1>\n");
    html.push_str("        <p>Busca infinitivos o formas conjugadas, filtra por tiempo y persona y ordena los resultados con backend Rust puro, sin dependencias externas ni código unsafe y endurecido frente a OWASP Top 10.</p>\n");
    html.push_str("        <div class=\"stats\">\n");
    html.push_str(&format!(
        "            <article><strong>{}</strong><div class=\"muted\">Pares de infinitivos</div></article>\n",
        format_es_number(total_pairs)
    ));
    html.push_str(&format!(
        "            <article><strong>{}</strong><div class=\"muted\">Formas alineadas</div></article>\n",
        format_es_number(total_alignments)
    ));
    html.push_str(&format!(
        "            <article><strong>{}</strong><div class=\"muted\">Resultados activos</div></article>\n",
        format_es_number(active_results)
    ));
    html.push_str("        </div>\n    </section>\n\n");

    html.push_str("    <section class=\"layout\">\n");

    // Left panel: Verb pairs
    html.push_str("        <aside class=\"panel\">\n            <header>\n                <div>\n");
    html.push_str("                    <h2>Pares relacionados</h2>\n                    <small>");
    if !params.pair_search.is_empty() {
        let matching_pairs = result.map(|r| r.total_matching_pairs).unwrap_or(0);
        html.push_str(&format!("{} pares coinciden", format_es_number(matching_pairs)));
    } else {
        html.push_str(&format!("{} pares disponibles", format_es_number(total_pairs)));
    }
    html.push_str("</small>\n                </div>\n");

    if let Some(pair) = result.and_then(|r| r.selected_pair) {
        html.push_str(&format!(
            "                <span class=\"pill\">{} &rarr; {}</span>\n",
            escape_html(&pair.es),
            escape_html(&pair.gl)
        ));
    }
    html.push_str("            </header>\n\n");

    html.push_str("            <form method=\"get\" action=\"/\" class=\"controls\">\n");
    push_hidden(&mut html, "alignmentSearch", &params.alignment_search);
    push_hidden(&mut html, "tense", &params.tense);
    push_hidden(&mut html, "person", &params.person);
    push_hidden(
        &mut html,
        "alignmentSortField",
        params.alignment_sort_field.param_value(),
    );
    push_hidden(
        &mut html,
        "alignmentSortDirection",
        params.alignment_sort_direction.param_value(),
    );
    html.push_str(&format!(
        "                <input type=\"text\" name=\"pairSearch\" maxlength=\"120\" value=\"{}\" placeholder=\"Buscar infinitivo o cualquier forma ES/GL\" aria-label=\"Buscar par de verbos\">\n",
        escape_html(&params.pair_search)
    ));
    html.push_str("                <div class=\"controls-inline\">\n");
    html.push_str("                    <select name=\"pairSortField\" aria-label=\"Campo de ordenación de pares\">\n");
    push_option(
        &mut html,
        "es",
        "Ordenar por ES",
        params.pair_sort_field == PairSortField::Es,
    );
    push_option(
        &mut html,
        "gl",
        "Ordenar por GL",
        params.pair_sort_field == PairSortField::Gl,
    );
    push_option(
        &mut html,
        "alignmentCount",
        "Ordenar por n.º de formas",
        params.pair_sort_field == PairSortField::AlignmentCount,
    );
    html.push_str("                    </select>\n");
    html.push_str("                    <select name=\"pairSortDirection\" aria-label=\"Dirección de ordenación de pares\">\n");
    push_option(
        &mut html,
        "asc",
        "A-Z",
        params.pair_sort_direction == SortDirection::Asc,
    );
    push_option(
        &mut html,
        "desc",
        "Z-A",
        params.pair_sort_direction == SortDirection::Desc,
    );
    html.push_str("                    </select>\n");
    html.push_str("                    <button type=\"submit\">Aplicar</button>\n");
    let clear_pair_qs = build_query_string(&base_params(params, None, None, None, true));
    html.push_str(&format!(
        "                    <a class=\"button-link secondary\" href=\"/{}\">Limpiar selección</a>\n",
        escape_html(&clear_pair_qs)
    ));
    html.push_str("                </div>\n            </form>\n\n");

    if let Some(err) = error_message {
        if !err.is_empty() {
            html.push_str(&format!(
                "            <p class=\"status error\">{}</p>\n",
                escape_html(err)
            ));
        }
    } else if let Some(res) = result {
        html.push_str("            <div class=\"pair-list\">\n");
        for pair in &res.visible_pairs {
            let active = pair.key == active_pair_key;
            let href = format!(
                "/{}",
                build_query_string(&base_params(params, Some(&pair.key), None, None, false))
            );
            html.push_str(&format!(
                "                <a href=\"{}\"{}>\n                    <span>{} &rarr; {}</span>\n                    <span class=\"muted\">{} formas</span>\n                </a>\n",
                escape_html(&href),
                if active { " class=\"active\"" } else { "" },
                escape_html(&pair.es),
                escape_html(&pair.gl),
                format_es_number(pair.alignment_count)
            ));
        }
        if res.visible_pairs.is_empty() {
            html.push_str("                <p class=\"status\">No hay pares que coincidan con la búsqueda actual.</p>\n");
        }
        if res.hidden_pair_count > 0 {
            html.push_str(&format!(
                "                <p class=\"status status--info\">Hay {} pares adicionales. Refina la búsqueda para verlos.</p>\n",
                format_es_number(res.hidden_pair_count)
            ));
        }
        html.push_str("            </div>\n");
    }
    html.push_str("        </aside>\n\n");

    // Right panel: Alignments
    let shown_alignments = result.map(|r| r.visible_alignments.len()).unwrap_or(0);
    html.push_str("        <section class=\"panel\">\n            <header>\n                <div>\n");
    html.push_str("                    <h2>Formas verbales alineadas</h2>\n");
    html.push_str(&format!(
        "                    <small>Mostrando {} de {} resultados</small>\n",
        format_es_number(shown_alignments),
        format_es_number(active_results)
    ));
    html.push_str("                </div>\n");
    html.push_str(&format!(
        "                <span class=\"muted\">Orden {} por {}</span>\n",
        if params.alignment_sort_direction == SortDirection::Asc {
            "ascendente"
        } else {
            "descendente"
        },
        escape_html(params.alignment_sort_field.param_value())
    ));
    html.push_str("            </header>\n\n");

    html.push_str("            <form method=\"get\" action=\"/\" class=\"grid-controls controls\">\n");
    push_hidden(&mut html, "selectedPair", active_pair_key);
    push_hidden(&mut html, "pairSearch", &params.pair_search);
    push_hidden(&mut html, "pairSortField", params.pair_sort_field.param_value());
    push_hidden(
        &mut html,
        "pairSortDirection",
        params.pair_sort_direction.param_value(),
    );
    push_hidden(
        &mut html,
        "alignmentSortField",
        params.alignment_sort_field.param_value(),
    );
    push_hidden(
        &mut html,
        "alignmentSortDirection",
        params.alignment_sort_direction.param_value(),
    );
    html.push_str(&format!(
        "                <input type=\"text\" name=\"alignmentSearch\" maxlength=\"120\" value=\"{}\" placeholder=\"Buscar forma, tiempo, persona o infinitivo\" aria-label=\"Buscar forma alineada\">\n",
        escape_html(&params.alignment_search)
    ));
    html.push_str("                <select name=\"tense\" aria-label=\"Filtrar por tiempo verbal\">\n");
    html.push_str("                    <option value=\"ALL\">Todos los tiempos</option>\n");
    if let Some(res) = result {
        for opt in res.tense_options {
            push_option(&mut html, opt, opt, params.tense == *opt);
        }
    }
    html.push_str("                </select>\n");
    html.push_str("                <select name=\"person\" aria-label=\"Filtrar por persona gramatical\">\n");
    html.push_str("                    <option value=\"ALL\">Todas las personas</option>\n");
    if let Some(res) = result {
        for opt in res.person_options {
            push_option(&mut html, opt, opt, params.person == *opt);
        }
    }
    html.push_str("                </select>\n");
    html.push_str("                <div class=\"controls-inline\">\n");
    html.push_str("                    <button type=\"submit\">Aplicar</button>\n");
    let clear_filters_qs = build_query_string(&clear_alignment_filter_params(params, active_pair_key));
    html.push_str(&format!(
        "                    <a class=\"button-link secondary\" href=\"/{}\">Limpiar filtros</a>\n",
        escape_html(&clear_filters_qs)
    ));
    html.push_str("                </div>\n            </form>\n\n");

    if let Some(res) = result {
        if res.missing_alignments {
            html.push_str("            <p class=\"status\">No se encontró alineaciones_completas.tsv. La búsqueda completa de formas está deshabilitada.</p>\n");
        } else if res.total_matching_alignments == 0 {
            html.push_str("            <p class=\"status\">No hay formas alineadas que coincidan con los filtros seleccionados.</p>\n");
        }
        if res.hidden_alignment_count > 0 {
            html.push_str(&format!(
                "            <p class=\"status status--info\">Hay {} resultados adicionales ocultos. Refina la búsqueda para ver una lista más precisa.</p>\n",
                format_es_number(res.hidden_alignment_count)
            ));
        }
    }

    html.push_str("            <div class=\"table-wrap\">\n                <table>\n                    <thead>\n                    <tr>\n");
    html.push_str(&format!(
        "                        <th>{}</th>\n",
        sort_link(AlignmentSortField::PairEs, "Infinitivo ES", params, active_pair_key)
    ));
    html.push_str(&format!(
        "                        <th>{}</th>\n",
        sort_link(AlignmentSortField::PairGl, "Infinitivo GL", params, active_pair_key)
    ));
    html.push_str(&format!(
        "                        <th>{}</th>\n",
        sort_link(AlignmentSortField::Es, "Forma ES", params, active_pair_key)
    ));
    html.push_str(&format!(
        "                        <th>{}</th>\n",
        sort_link(AlignmentSortField::Gl, "Forma GL", params, active_pair_key)
    ));
    html.push_str(&format!(
        "                        <th>{}</th>\n",
        sort_link(AlignmentSortField::Tense, "Tiempo", params, active_pair_key)
    ));
    html.push_str(&format!(
        "                        <th>{}</th>\n",
        sort_link(AlignmentSortField::Person, "Persona", params, active_pair_key)
    ));
    html.push_str("                    </tr>\n                    </thead>\n                    <tbody>\n");

    if let Some(res) = result {
        for row in &res.visible_alignments {
            html.push_str("                    <tr>\n");
            html.push_str(&format!("                        <td>{}</td>\n", escape_html(&row.pair_es)));
            html.push_str(&format!("                        <td>{}</td>\n", escape_html(&row.pair_gl)));
            html.push_str(&format!("                        <td>{}</td>\n", escape_html(&row.es)));
            html.push_str(&format!("                        <td>{}</td>\n", escape_html(&row.gl)));
            html.push_str(&format!("                        <td><code>{}</code></td>\n", escape_html(&row.tense)));
            html.push_str(&format!("                        <td><code>{}</code></td>\n", escape_html(&row.person)));
            html.push_str("                    </tr>\n");
        }
    }

    html.push_str("                    </tbody>\n                </table>\n            </div>\n");
    html.push_str("        </section>\n    </section>\n</main>\n</body>\n</html>\n");
    html
}

fn push_hidden(html: &mut String, name: &str, value: &str) {
    html.push_str(&format!(
        "                <input type=\"hidden\" name=\"{}\" value=\"{}\">\n",
        escape_html(name),
        escape_html(value)
    ));
}

fn push_option(html: &mut String, value: &str, label: &str, selected: bool) {
    html.push_str(&format!(
        "                    <option value=\"{}\"{}>{}</option>\n",
        escape_html(value),
        if selected { " selected" } else { "" },
        escape_html(label)
    ));
}

fn sort_link(
    field: AlignmentSortField,
    label: &str,
    params: &QueryParams,
    active_pair_key: &str,
) -> String {
    let is_current = params.alignment_sort_field == field;
    let next_dir = if is_current && params.alignment_sort_direction == SortDirection::Asc {
        SortDirection::Desc
    } else {
        SortDirection::Asc
    };
    let arrow = if !is_current {
        ""
    } else if params.alignment_sort_direction == SortDirection::Asc {
        "&#9650;"
    } else {
        "&#9660;"
    };
    let href = format!(
        "/{}",
        build_query_string(&base_params(
            params,
            Some(active_pair_key),
            Some(field),
            Some(next_dir),
            false
        ))
    );
    format!(
        "<a class=\"sort-link\" href=\"{}\"><span>{}</span><span>{}</span></a>",
        escape_html(&href),
        escape_html(label),
        arrow
    )
}

fn base_params<'a>(
    params: &'a QueryParams,
    override_selected_pair: Option<&'a str>,
    override_align_field: Option<AlignmentSortField>,
    override_align_dir: Option<SortDirection>,
    clear_selection_and_pair_search: bool,
) -> Vec<(&'static str, &'a str)> {
    let mut out = Vec::with_capacity(9);
    if !clear_selection_and_pair_search {
        if !params.pair_search.is_empty() {
            out.push(("pairSearch", params.pair_search.as_str()));
        }
        let sel = override_selected_pair.unwrap_or(params.selected_pair_key.as_str());
        if !sel.is_empty() {
            out.push(("selectedPair", sel));
        }
    }
    if !params.alignment_search.is_empty() {
        out.push(("alignmentSearch", params.alignment_search.as_str()));
    }
    if params.tense != "ALL" {
        out.push(("tense", params.tense.as_str()));
    }
    if params.person != "ALL" {
        out.push(("person", params.person.as_str()));
    }
    out.push(("pairSortField", params.pair_sort_field.param_value()));
    out.push(("pairSortDirection", params.pair_sort_direction.param_value()));
    out.push((
        "alignmentSortField",
        override_align_field
            .unwrap_or(params.alignment_sort_field)
            .param_value(),
    ));
    out.push((
        "alignmentSortDirection",
        override_align_dir
            .unwrap_or(params.alignment_sort_direction)
            .param_value(),
    ));
    out
}

fn clear_alignment_filter_params<'a>(
    params: &'a QueryParams,
    active_pair_key: &'a str,
) -> Vec<(&'static str, &'a str)> {
    let mut out = Vec::with_capacity(6);
    if !active_pair_key.is_empty() {
        out.push(("selectedPair", active_pair_key));
    }
    if !params.pair_search.is_empty() {
        out.push(("pairSearch", params.pair_search.as_str()));
    }
    out.push(("pairSortField", params.pair_sort_field.param_value()));
    out.push(("pairSortDirection", params.pair_sort_direction.param_value()));
    out.push(("alignmentSortField", params.alignment_sort_field.param_value()));
    out.push((
        "alignmentSortDirection",
        params.alignment_sort_direction.param_value(),
    ));
    out
}

fn build_query_string(params: &[(&str, &str)]) -> String {
    if params.is_empty() {
        return String::new();
    }
    let mut out = String::from("?");
    for (idx, (k, v)) in params.iter().enumerate() {
        if idx > 0 {
            out.push('&');
        }
        out.push_str(&encode_url_param(k));
        out.push('=');
        out.push_str(&encode_url_param(v));
    }
    out
}
