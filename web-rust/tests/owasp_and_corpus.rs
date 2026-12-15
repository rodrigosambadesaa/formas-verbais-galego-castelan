#![forbid(unsafe_code)]

use std::collections::HashMap;
use std::fs;
use std::io::{Read, Write};
use std::net::TcpStream;
use std::path::PathBuf;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};
use web_rust::escaper::{escape_html, format_es_number, json_string, log_safe};
use web_rust::models::{AlignmentSortField, SortDirection};
use web_rust::normalize::{build_pair_key, normalize_text};
use web_rust::query::execute_query;
use web_rust::repository::{load_dataset, ALIGNMENTS_FILENAME, PAIRS_FILENAME};
use web_rust::security::{
    build_security_headers, validate_query_params, RateLimiter, ResponseKind, MAX_RAW_URI_LENGTH,
};
use web_rust::server::{CorpusHttpServer, ServerConfig};

fn make_temp_dir(label: &str) -> PathBuf {
    let nanos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default()
        .as_nanos();
    let dir = std::env::temp_dir().join(format!(
        "web-rust-test-{label}-{}-{nanos}",
        std::process::id()
    ));
    fs::create_dir_all(&dir).expect("create temp dir");
    dir
}

fn send_raw_http(port: u16, raw_request: &str) -> String {
    let mut stream = TcpStream::connect(("127.0.0.1", port)).expect("connect test server");
    stream
        .set_read_timeout(Some(Duration::from_secs(5)))
        .expect("set read timeout");
    stream
        .write_all(raw_request.as_bytes())
        .expect("write request");
    stream.flush().expect("flush request");
    let mut response = String::new();
    stream.read_to_string(&mut response).expect("read response");
    response
}

fn assert_security_headers(response: &str, expect_no_store: bool) {
    let lower = response.to_ascii_lowercase();
    assert!(
        lower.contains("\r\nx-content-type-options: nosniff\r\n"),
        "missing X-Content-Type-Options: {response}"
    );
    assert!(
        lower.contains("\r\nx-frame-options: deny\r\n"),
        "missing X-Frame-Options"
    );
    assert!(
        lower.contains("\r\nreferrer-policy: no-referrer\r\n"),
        "missing Referrer-Policy"
    );
    assert!(
        lower.contains("\r\ncross-origin-resource-policy: same-origin\r\n"),
        "missing CORP"
    );
    assert!(
        lower.contains("\r\ncross-origin-opener-policy: same-origin\r\n"),
        "missing COOP"
    );
    assert!(
        lower.contains("\r\nx-permitted-cross-domain-policies: none\r\n"),
        "missing X-Permitted-Cross-Domain-Policies"
    );
    assert!(
        lower.contains("\r\npermissions-policy:"),
        "missing Permissions-Policy"
    );
    assert!(
        lower.contains("\r\ncontent-security-policy:"),
        "missing CSP"
    );
    assert!(
        !lower.contains("\r\nserver:"),
        "must not leak Server banner"
    );
    if expect_no_store {
        assert!(
            lower.contains("\r\ncache-control: no-store"),
            "missing Cache-Control: no-store"
        );
    }
}

#[test]
fn normalizer_and_escapers_prevent_injection() {
    assert_eq!("hablo falar", normalize_text("  Habló\t\nFálar  "));
    assert_eq!("hablo", normalize_text("hablo\u{0301}")); // NFD combining accent
    assert_eq!("amar|amar", build_pair_key("Amar", "ámar"));
    assert_eq!(
        "&lt;script&gt;alert(&#x27;x&#x27;)&lt;&#x2F;script&gt;",
        escape_html("<script>alert('x')</script>")
    );
    assert_eq!(
        "\"a\\u003cb\\u003ec\\u0026d\\\"e\\\\f\\ng\"",
        json_string("a<b>c&d\"e\\f\ng")
    );
    assert_eq!("GET _injected_line", log_safe("GET \rinjected\nline", 64));
    assert_eq!("332.752", format_es_number(332_752));

    let html_headers = build_security_headers(ResponseKind::Html, false, false);
    assert!(html_headers
        .iter()
        .any(|(k, v)| *k == "Content-Security-Policy" && v.contains("script-src 'none'")));
}

#[test]
fn corpus_parses_both_4_and_6_column_formats() {
    let tmp = make_temp_dir("parse");
    fs::write(
        tmp.join(PAIRS_FILENAME),
        "hablar\tfalar\tV\nser\tser\tV\nir\tir\tV\nhablar\tfalar\tV\n",
    )
    .unwrap();
    fs::write(
        tmp.join(ALIGNMENTS_FILENAME),
        "hablo\tfalo\tPI-PI\t1S\nhablar\tfalar\tFN-FN\tInf\nfui\tfun\tEI-EI\t1S\tser\tser\nfui\tfun\tEI-EI\t1S\tir\tir\n",
    )
    .unwrap();

    let ds = load_dataset(&tmp, None).expect("load dataset");
    let _ = fs::remove_dir_all(&tmp);

    assert_eq!(3, ds.pairs.len());
    assert_eq!(4, ds.alignments.len());
    assert!(!ds.missing_alignments);

    assert_eq!(
        1,
        ds.alignments.iter().filter(|a| a.pair_key == "ser|ser").count()
    );
    assert_eq!(
        1,
        ds.alignments.iter().filter(|a| a.pair_key == "ir|ir").count()
    );
    assert_eq!(
        2,
        ds.alignments
            .iter()
            .filter(|a| a.pair_key == "hablar|falar")
            .count()
    );
}

#[test]
fn top_k_query_filters_and_sorts_accurately() {
    let tmp = make_temp_dir("topk");
    let mut pairs_buf = String::new();
    let mut align_buf = String::new();
    for i in (1..=350).rev() {
        pairs_buf.push_str(&format!("verbo{i:03}\tvgl{i:03}\n"));
        align_buf.push_str(&format!(
            "forma{i:03}\tfgl{i:03}\tPI-PI\t1S\tverbo{i:03}\tvgl{i:03}\n"
        ));
    }
    fs::write(tmp.join(PAIRS_FILENAME), pairs_buf).unwrap();
    fs::write(tmp.join(ALIGNMENTS_FILENAME), align_buf).unwrap();

    let ds = load_dataset(&tmp, None).expect("load dataset");
    let _ = fs::remove_dir_all(&tmp);

    let mut params = validate_query_params(&HashMap::new(), Some(&ds));
    let res_asc = execute_query(&ds, &params);
    assert_eq!(350, res_asc.total_matching_alignments);
    assert_eq!(300, res_asc.visible_alignments.len());
    assert_eq!(50, res_asc.hidden_alignment_count);
    assert_eq!(50, res_asc.hidden_pair_count);
    assert_eq!("verbo001", res_asc.visible_alignments[0].pair_es);
    assert_eq!("verbo300", res_asc.visible_alignments[299].pair_es);

    params.alignment_sort_field = AlignmentSortField::PairEs;
    params.alignment_sort_direction = SortDirection::Desc;
    let res_desc = execute_query(&ds, &params);
    assert_eq!("verbo350", res_desc.visible_alignments[0].pair_es);
    assert_eq!("verbo051", res_desc.visible_alignments[299].pair_es);

    // Invalid tense & person are safely allowlisted back to ALL
    let mut bad = HashMap::new();
    bad.insert("tense".to_string(), "<script>bad</script>".to_string());
    bad.insert("person".to_string(), "DROP TABLE".to_string());
    let validated = validate_query_params(&bad, Some(&ds));
    assert_eq!("ALL", validated.tense);
    assert_eq!("ALL", validated.person);
}

#[test]
fn rate_limiter_enforces_window_and_isolates_clients() {
    let limiter = RateLimiter::new(2, Duration::from_secs(60));
    let t0 = Instant::now();
    assert!(limiter.allow_at("10.0.0.1", t0).allowed);
    assert!(limiter.allow_at("10.0.0.1", t0).allowed);
    let blocked = limiter.allow_at("10.0.0.1", t0);
    assert!(!blocked.allowed);
    assert!(blocked.retry_after_secs >= 1);
    assert!(limiter.allow_at("10.0.0.2", t0).allowed);

    let t1 = t0 + Duration::from_secs(61);
    assert!(limiter.allow_at("10.0.0.1", t1).allowed);
}

#[test]
fn http_server_functional_and_owasp_top_10() {
    let tmp = make_temp_dir("http");
    fs::write(tmp.join(PAIRS_FILENAME), "hablar\tfalar\ncomer\tcomer\n").unwrap();
    fs::write(
        tmp.join(ALIGNMENTS_FILENAME),
        "hablo\tfalo\tPI-PI\t1S\thablar\tfalar\nhablé\tfalei\tEI-EI\t1S\thablar\tfalar\ncomo\tcomo\tPI-PI\t1S\tcomer\tcomer\n",
    )
    .unwrap();

    let ds = load_dataset(&tmp, None).expect("load dataset");
    let _ = fs::remove_dir_all(&tmp);

    let mut server = CorpusHttpServer::start(
        ServerConfig {
            host: "127.0.0.1".to_string(),
            port: 0,
            enable_hsts: false,
            rate_limit_per_min: 60,
        },
        Some(ds),
        None,
    )
    .expect("start server");
    let port = server.local_addr().port();

    // 1. GET / -> 200 HTML + full OWASP headers
    let home = send_raw_http(port, "GET / HTTP/1.1\r\nHost: localhost\r\n\r\n");
    assert!(home.starts_with("HTTP/1.1 200 OK\r\n"));
    assert!(home.contains("Buscador total de formas verbales en Rust"));
    assert!(home.contains("hablé"));
    assert_security_headers(&home, true);
    assert!(home.contains("script-src 'none'"));
    assert!(!home.to_ascii_lowercase().contains("strict-transport-security:"));

    // 2. X-Forwarded-Proto: https -> HSTS enabled (OWASP A02)
    let health_https = send_raw_http(
        port,
        "GET /health HTTP/1.1\r\nHost: localhost\r\nX-Forwarded-Proto: https\r\n\r\n",
    );
    assert!(health_https.starts_with("HTTP/1.1 200 OK\r\n"));
    assert!(health_https.contains("\"status\":\"ok\""));
    assert!(health_https
        .to_ascii_lowercase()
        .contains("strict-transport-security: max-age=31536000"));

    // 3. GET & HEAD /styles.css
    let css = send_raw_http(port, "GET /styles.css HTTP/1.1\r\nHost: localhost\r\n\r\n");
    assert!(css.starts_with("HTTP/1.1 200 OK\r\n"));
    assert!(css.to_ascii_lowercase().contains("content-type: text/css"));
    assert_security_headers(&css, false);

    let head_css = send_raw_http(port, "HEAD /styles.css HTTP/1.1\r\nHost: localhost\r\n\r\n");
    assert!(head_css.starts_with("HTTP/1.1 200 OK\r\n"));
    assert!(head_css.ends_with("\r\n\r\n"));

    // 4. GET /api/alignments with filter
    let api = send_raw_http(
        port,
        "GET /api/alignments?alignmentSearch=falei&tense=EI-EI HTTP/1.1\r\nHost: localhost\r\n\r\n",
    );
    assert!(api.starts_with("HTTP/1.1 200 OK\r\n"));
    assert!(api.contains("\"matchingAlignments\":1"));
    assert!(api.contains("\"es\":\"hablé\""));
    assert_security_headers(&api, true);

    // 5. OWASP A03 XSS reflection check
    let xss_req = "GET /?pairSearch=%3Cscript%3Ealert(1)%3C%2Fscript%3E&alignmentSearch=%3Cscript%3E HTTP/1.1\r\nHost: localhost\r\n\r\n";
    let xss_resp = send_raw_http(port, xss_req);
    assert!(xss_resp.starts_with("HTTP/1.1 200 OK\r\n"));
    assert!(!xss_resp.contains("<script>"));
    assert!(xss_resp.contains("&lt;script&gt;"));

    // 6. OWASP A01 Method allowlist -> 405 + Allow: GET, HEAD
    for method in ["POST", "PUT", "DELETE", "OPTIONS", "TRACE"] {
        let resp = send_raw_http(port, &format!("{method} / HTTP/1.1\r\nHost: localhost\r\n\r\n"));
        assert!(
            resp.starts_with("HTTP/1.1 405 Method Not Allowed\r\n"),
            "{method} expected 405, got: {resp}"
        );
        assert!(resp.contains("\r\nAllow: GET, HEAD\r\n"));
        assert_security_headers(&resp, true);
    }

    // 7. OWASP A01 Unknown route -> 404
    let not_found = send_raw_http(port, "GET /admin HTTP/1.1\r\nHost: localhost\r\n\r\n");
    assert!(not_found.starts_with("HTTP/1.1 404 Not Found\r\n"));
    assert_security_headers(&not_found, true);

    // 8. OWASP A01/A03 Path traversal -> 400
    for probe in ["/%2e%2e/etc/passwd", "/../etc/passwd", "/styles.css%00.txt"] {
        let resp = send_raw_http(port, &format!("GET {probe} HTTP/1.1\r\nHost: localhost\r\n\r\n"));
        assert!(
            resp.starts_with("HTTP/1.1 400 Bad Request\r\n"),
            "probe {probe} expected 400"
        );
        assert_security_headers(&resp, true);
    }

    // 9. OWASP A04 Oversized URI -> 414
    let huge = "a".repeat(MAX_RAW_URI_LENGTH + 50);
    let too_long = send_raw_http(
        port,
        &format!("GET /?pairSearch={huge} HTTP/1.1\r\nHost: localhost\r\n\r\n"),
    );
    assert!(too_long.starts_with("HTTP/1.1 414 URI Too Long\r\n"));

    // 10. OWASP A03 Malformed URL encoding -> 400
    let bad_enc = send_raw_http(port, "GET /?pairSearch=%ZZ HTTP/1.1\r\nHost: localhost\r\n\r\n");
    assert!(bad_enc.starts_with("HTTP/1.1 400 Bad Request\r\n"));

    // 11. OWASP A04 Body on GET -> 413
    let body_on_get = send_raw_http(
        port,
        "GET / HTTP/1.1\r\nHost: localhost\r\nContent-Length: 5\r\n\r\nhello",
    );
    assert!(body_on_get.starts_with("HTTP/1.1 413 Payload Too Large\r\n"));

    // 12. OWASP A04 Oversized headers -> 431
    let big_hdr = "X-Pad: ".to_string() + &"a".repeat(9000);
    let hdr_too_large = send_raw_http(
        port,
        &format!("GET / HTTP/1.1\r\nHost: localhost\r\n{big_hdr}\r\n\r\n"),
    );
    assert!(hdr_too_large.starts_with("HTTP/1.1 431 Request Header Fields Too Large\r\n"));

    server.stop();
}

#[test]
fn http_server_enforces_rate_limit_and_503_when_corpus_missing() {
    // Rate limit test with /health exempt
    let mut limited_server = CorpusHttpServer::start(
        ServerConfig {
            host: "127.0.0.1".to_string(),
            port: 0,
            enable_hsts: true,
            rate_limit_per_min: 2,
        },
        None,
        Some("NotFound".to_string()),
    )
    .expect("start limited server");
    let port = limited_server.local_addr().port();

    let r1 = send_raw_http(port, "GET / HTTP/1.1\r\nHost: localhost\r\n\r\n");
    assert!(r1.starts_with("HTTP/1.1 503 Service Unavailable\r\n"));
    assert!(!r1.contains("NotFound")); // never leak internal error details
    assert!(r1.to_ascii_lowercase().contains("strict-transport-security:"));

    let r2 = send_raw_http(port, "GET / HTTP/1.1\r\nHost: localhost\r\n\r\n");
    assert!(r2.starts_with("HTTP/1.1 503 Service Unavailable\r\n"));

    let r3 = send_raw_http(port, "GET / HTTP/1.1\r\nHost: localhost\r\n\r\n");
    assert!(r3.starts_with("HTTP/1.1 429 Too Many Requests\r\n"));
    assert!(r3.contains("\r\nRetry-After:"));

    // /health bypasses rate limit even when client is throttled
    let health = send_raw_http(port, "GET /health HTTP/1.1\r\nHost: localhost\r\n\r\n");
    assert!(health.starts_with("HTTP/1.1 503 Service Unavailable\r\n"));
    assert!(health.contains("\"status\":\"error\""));

    limited_server.stop();
}
