use crate::escaper::{json_string, log_safe, utc_timestamp_now};
use crate::models::CorpusDataset;
use crate::query::execute_query;
use crate::render::{render_error_json, render_health_json, render_html, render_query_json};
use crate::security::{
    build_security_headers, has_suspicious_path, parse_query_string, validate_query_params,
    RateLimiter, ResponseKind, MAX_RAW_URI_LENGTH,
};
use std::collections::HashMap;
use std::io::{self, Read, Write};
use std::net::{SocketAddr, TcpListener, TcpStream};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::mpsc::{self, TrySendError};
use std::sync::{Arc, Mutex};
use std::thread;
use std::time::{Duration, Instant};

const WORKER_THREADS: usize = 16;
const MAX_QUEUED_CONNECTIONS: usize = 128;
const MAX_HEADER_BYTES: usize = 8192;
const MAX_HEADERS_COUNT: usize = 64;
const READ_TIMEOUT: Duration = Duration::from_secs(5);
const WRITE_TIMEOUT: Duration = Duration::from_secs(10);

const STYLES_CSS: &[u8] = include_bytes!("static/styles.css");

pub struct ServerConfig {
    pub host: String,
    pub port: u16,
    pub enable_hsts: bool,
    pub rate_limit_per_min: u32,
}

pub struct ServerState {
    pub dataset: Option<CorpusDataset>,
    pub load_error: Option<String>,
    pub rate_limiter: RateLimiter,
    pub enable_hsts: bool,
}

pub struct CorpusHttpServer {
    local_addr: SocketAddr,
    shutdown: Arc<AtomicBool>,
    accept_handle: Option<thread::JoinHandle<()>>,
}

impl CorpusHttpServer {
    pub fn start(
        config: ServerConfig,
        dataset: Option<CorpusDataset>,
        load_error: Option<String>,
    ) -> io::Result<Self> {
        let listener = TcpListener::bind((config.host.as_str(), config.port))?;
        let local_addr = listener.local_addr()?;
        listener.set_nonblocking(true)?;

        let state = Arc::new(ServerState {
            dataset,
            load_error,
            rate_limiter: RateLimiter::new(config.rate_limit_per_min, Duration::from_secs(60)),
            enable_hsts: config.enable_hsts,
        });

        let shutdown = Arc::new(AtomicBool::new(false));
        let (tx, rx) = mpsc::sync_channel::<TcpStream>(MAX_QUEUED_CONNECTIONS);
        let shared_rx = Arc::new(Mutex::new(rx));

        let mut workers = Vec::with_capacity(WORKER_THREADS);
        for idx in 0..WORKER_THREADS {
            let rx_clone = Arc::clone(&shared_rx);
            let state_clone = Arc::clone(&state);
            let handle = thread::Builder::new()
                .name(format!("http-worker-{idx}"))
                .spawn(move || loop {
                    let stream = {
                        let guard = match rx_clone.lock() {
                            Ok(g) => g,
                            Err(poisoned) => poisoned.into_inner(),
                        };
                        guard.recv()
                    };
                    match stream {
                        Ok(s) => handle_connection(s, &state_clone),
                        Err(_) => break,
                    }
                })?;
            workers.push(handle);
        }

        let shutdown_clone = Arc::clone(&shutdown);
        let state_for_accept = Arc::clone(&state);
        let accept_handle = thread::Builder::new()
            .name("http-accept".to_string())
            .spawn(move || {
                while !shutdown_clone.load(Ordering::Relaxed) {
                    match listener.accept() {
                        Ok((stream, _peer)) => {
                            if let Err(err) = tx.try_send(stream) {
                                match err {
                                    TrySendError::Full(mut rejected) => {
                                        let _ = rejected.set_write_timeout(Some(WRITE_TIMEOUT));
                                        let _ = write_response(
                                            &mut rejected,
                                            503,
                                            "Service Unavailable",
                                            ResponseKind::PlainError,
                                            &[],
                                            b"Service Unavailable\n",
                                            false,
                                            false,
                                            state_for_accept.enable_hsts,
                                        );
                                        log_access("unknown", "-", "-", 503, 0, Some("worker_queue_full"));
                                    }
                                    TrySendError::Disconnected(_) => break,
                                }
                            }
                        }
                        Err(ref e) if e.kind() == io::ErrorKind::WouldBlock => {
                            thread::sleep(Duration::from_millis(10));
                        }
                        Err(_) => {
                            if shutdown_clone.load(Ordering::Relaxed) {
                                break;
                            }
                            thread::sleep(Duration::from_millis(20));
                        }
                    }
                }
                drop(tx);
                for worker in workers {
                    let _ = worker.join();
                }
            })?;

        Ok(Self {
            local_addr,
            shutdown,
            accept_handle: Some(accept_handle),
        })
    }

    pub fn local_addr(&self) -> SocketAddr {
        self.local_addr
    }

    pub fn stop(&mut self) {
        self.shutdown.store(true, Ordering::Relaxed);
        if let Some(handle) = self.accept_handle.take() {
            let _ = handle.join();
        }
    }
}

impl Drop for CorpusHttpServer {
    fn drop(&mut self) {
        self.stop();
    }
}

enum ReadRequestError {
    EmptyOrClosed,
    HeadersTooLarge,
    BadRequest,
}

struct ParsedRequest {
    method: String,
    raw_target: String,
    headers: HashMap<String, String>,
}

fn handle_connection(mut stream: TcpStream, state: &ServerState) {
    let started = Instant::now();
    let _ = stream.set_nonblocking(false);
    let _ = stream.set_read_timeout(Some(READ_TIMEOUT));
    let _ = stream.set_write_timeout(Some(WRITE_TIMEOUT));

    let client_ip = stream
        .peer_addr()
        .map(|a| a.ip().to_string())
        .unwrap_or_else(|_| "unknown".to_string());

    let req = match read_http_request(&mut stream) {
        Ok(r) => r,
        Err(ReadRequestError::EmptyOrClosed) => return,
        Err(ReadRequestError::HeadersTooLarge) => {
            let _ = write_response(
                &mut stream,
                431,
                "Request Header Fields Too Large",
                ResponseKind::PlainError,
                &[],
                b"Request Header Fields Too Large\n",
                false,
                false,
                state.enable_hsts,
            );
            log_access(
                &client_ip,
                "-",
                "-",
                431,
                started.elapsed().as_millis(),
                Some("headers_too_large"),
            );
            return;
        }
        Err(ReadRequestError::BadRequest) => {
            let _ = write_response(
                &mut stream,
                400,
                "Bad Request",
                ResponseKind::PlainError,
                &[],
                b"Bad Request\n",
                false,
                false,
                state.enable_hsts,
            );
            log_access(
                &client_ip,
                "-",
                "-",
                400,
                started.elapsed().as_millis(),
                Some("malformed_http"),
            );
            return;
        }
    };

    let is_https = req
        .headers
        .get("x-forwarded-proto")
        .is_some_and(|v| v.eq_ignore_ascii_case("https"));
    let is_head = req.method == "HEAD";

    let (raw_path, raw_query) = match req.raw_target.find('?') {
        Some(idx) => (&req.raw_target[..idx], &req.raw_target[idx + 1..]),
        None => (req.raw_target.as_str(), ""),
    };

    // 1. URI length guard (OWASP A04)
    if req.raw_target.len() > MAX_RAW_URI_LENGTH {
        let _ = write_response(
            &mut stream,
            414,
            "URI Too Long",
            ResponseKind::PlainError,
            &[],
            b"URI Too Long\n",
            is_head,
            is_https,
            state.enable_hsts,
        );
        log_access(
            &client_ip,
            &req.method,
            raw_path,
            414,
            started.elapsed().as_millis(),
            Some("uri_too_long"),
        );
        return;
    }

    // 2. Method allowlist (OWASP A01, A05)
    if req.method != "GET" && !is_head {
        let _ = write_response(
            &mut stream,
            405,
            "Method Not Allowed",
            ResponseKind::PlainError,
            &[("Allow", "GET, HEAD")],
            b"Method Not Allowed\n",
            false,
            is_https,
            state.enable_hsts,
        );
        log_access(
            &client_ip,
            &req.method,
            raw_path,
            405,
            started.elapsed().as_millis(),
            Some("method_not_allowed"),
        );
        return;
    }

    // 3. Reject unexpected body on GET/HEAD (OWASP A04 / Request Smuggling defense)
    let has_nonzero_cl = req
        .headers
        .get("content-length")
        .is_some_and(|v| v.trim() != "0");
    let has_te = req.headers.contains_key("transfer-encoding");
    if has_nonzero_cl || has_te {
        let _ = write_response(
            &mut stream,
            413,
            "Payload Too Large",
            ResponseKind::PlainError,
            &[],
            b"Payload Too Large\n",
            is_head,
            is_https,
            state.enable_hsts,
        );
        log_access(
            &client_ip,
            &req.method,
            raw_path,
            413,
            started.elapsed().as_millis(),
            Some("unexpected_body_on_get"),
        );
        return;
    }

    // 4. Path traversal & null-byte check (OWASP A01, A03)
    if has_suspicious_path(raw_path) {
        let _ = write_response(
            &mut stream,
            400,
            "Bad Request",
            ResponseKind::PlainError,
            &[],
            b"Bad Request\n",
            is_head,
            is_https,
            state.enable_hsts,
        );
        log_access(
            &client_ip,
            &req.method,
            raw_path,
            400,
            started.elapsed().as_millis(),
            Some("suspicious_path"),
        );
        return;
    }

    // 5. Rate limiting (exempt /health so container probes never lock out) (OWASP A04)
    if raw_path != "/health" {
        let decision = state.rate_limiter.allow(&client_ip);
        if !decision.allowed {
            let retry_after = decision.retry_after_secs.to_string();
            let _ = write_response(
                &mut stream,
                429,
                "Too Many Requests",
                ResponseKind::PlainError,
                &[("Retry-After", retry_after.as_str())],
                b"Too Many Requests\n",
                is_head,
                is_https,
                state.enable_hsts,
            );
            log_access(
                &client_ip,
                &req.method,
                raw_path,
                429,
                started.elapsed().as_millis(),
                Some("rate_limited"),
            );
            return;
        }
    }

    // 6. Strict route allowlist (OWASP A01)
    let (status, security_event) = match raw_path {
        "/health" => {
            let (healthy, pairs, alignments) = match &state.dataset {
                Some(ds) => (true, ds.pairs.len(), ds.alignments.len()),
                None => (false, 0, 0),
            };
            let code = if healthy { 200 } else { 503 };
            let reason = if healthy { "OK" } else { "Service Unavailable" };
            let body = render_health_json(healthy, pairs, alignments);
            let _ = write_response(
                &mut stream,
                code,
                reason,
                ResponseKind::Json,
                &[],
                body.as_bytes(),
                is_head,
                is_https,
                state.enable_hsts,
            );
            (code, None)
        }
        "/styles.css" => {
            let _ = write_response(
                &mut stream,
                200,
                "OK",
                ResponseKind::Css,
                &[],
                STYLES_CSS,
                is_head,
                is_https,
                state.enable_hsts,
            );
            (200, None)
        }
        "/api/alignments" => handle_api_alignments(
            &mut stream,
            state,
            raw_query,
            is_head,
            is_https,
        ),
        "/" | "/index.html" => handle_html_index(
            &mut stream,
            state,
            raw_query,
            is_head,
            is_https,
        ),
        _ => {
            let _ = write_response(
                &mut stream,
                404,
                "Not Found",
                ResponseKind::PlainError,
                &[],
                b"Not Found\n",
                is_head,
                is_https,
                state.enable_hsts,
            );
            (404, None)
        }
    };

    log_access(
        &client_ip,
        &req.method,
        raw_path,
        status,
        started.elapsed().as_millis(),
        security_event,
    );
}

fn handle_html_index(
    stream: &mut TcpStream,
    state: &ServerState,
    raw_query: &str,
    is_head: bool,
    is_https: bool,
) -> (u16, Option<&'static str>) {
    let raw_params = match parse_query_string(raw_query) {
        Ok(p) => p,
        Err(vex) => {
            let reason = reason_phrase(vex.status_code);
            let body = format!("{}\n", vex.message);
            let _ = write_response(
                stream,
                vex.status_code,
                reason,
                ResponseKind::PlainError,
                &[],
                body.as_bytes(),
                is_head,
                is_https,
                state.enable_hsts,
            );
            return (vex.status_code, Some("validation_failed"));
        }
    };

    let params = validate_query_params(&raw_params, state.dataset.as_ref());
    match &state.dataset {
        Some(ds) => {
            let result = execute_query(ds, &params);
            let html = render_html(&params, Some(&result), None);
            let _ = write_response(
                stream,
                200,
                "OK",
                ResponseKind::Html,
                &[],
                html.as_bytes(),
                is_head,
                is_https,
                state.enable_hsts,
            );
            (200, None)
        }
        None => {
            let safe_msg = if state.load_error.is_some() {
                "No se pudo cargar el corpus verbal."
            } else {
                "El corpus verbal no está disponible en este momento."
            };
            let html = render_html(&params, None, Some(safe_msg));
            let _ = write_response(
                stream,
                503,
                "Service Unavailable",
                ResponseKind::Html,
                &[],
                html.as_bytes(),
                is_head,
                is_https,
                state.enable_hsts,
            );
            (503, None)
        }
    }
}

fn handle_api_alignments(
    stream: &mut TcpStream,
    state: &ServerState,
    raw_query: &str,
    is_head: bool,
    is_https: bool,
) -> (u16, Option<&'static str>) {
    let Some(ds) = &state.dataset else {
        let body = render_error_json(503, "Corpus unavailable");
        let _ = write_response(
            stream,
            503,
            "Service Unavailable",
            ResponseKind::Json,
            &[],
            body.as_bytes(),
            is_head,
            is_https,
            state.enable_hsts,
        );
        return (503, None);
    };

    let raw_params = match parse_query_string(raw_query) {
        Ok(p) => p,
        Err(vex) => {
            let body = render_error_json(vex.status_code, vex.message);
            let _ = write_response(
                stream,
                vex.status_code,
                reason_phrase(vex.status_code),
                ResponseKind::Json,
                &[],
                body.as_bytes(),
                is_head,
                is_https,
                state.enable_hsts,
            );
            return (vex.status_code, Some("validation_failed"));
        }
    };

    let params = validate_query_params(&raw_params, Some(ds));
    let result = execute_query(ds, &params);
    let body = render_query_json(&result);
    let _ = write_response(
        stream,
        200,
        "OK",
        ResponseKind::Json,
        &[],
        body.as_bytes(),
        is_head,
        is_https,
        state.enable_hsts,
    );
    (200, None)
}

fn read_http_request(stream: &mut TcpStream) -> Result<ParsedRequest, ReadRequestError> {
    let mut buf = Vec::with_capacity(1024);
    let mut chunk = [0u8; 1024];

    let header_end = loop {
        match stream.read(&mut chunk) {
            Ok(0) => {
                if buf.is_empty() {
                    return Err(ReadRequestError::EmptyOrClosed);
                }
                return Err(ReadRequestError::BadRequest);
            }
            Ok(n) => {
                if buf.len() + n > MAX_HEADER_BYTES {
                    return Err(ReadRequestError::HeadersTooLarge);
                }
                buf.extend_from_slice(&chunk[..n]);
                if let Some(pos) = find_header_end(&buf) {
                    break pos;
                }
            }
            Err(_) => {
                if buf.is_empty() {
                    return Err(ReadRequestError::EmptyOrClosed);
                }
                return Err(ReadRequestError::BadRequest);
            }
        }
    };

    let header_str =
        std::str::from_utf8(&buf[..header_end]).map_err(|_| ReadRequestError::BadRequest)?;
    let mut lines = header_str.split("\r\n");
    let request_line = lines.next().ok_or(ReadRequestError::BadRequest)?;
    let mut parts = request_line.split(' ');
    let method = parts.next().ok_or(ReadRequestError::BadRequest)?;
    let raw_target = parts.next().ok_or(ReadRequestError::BadRequest)?;
    let version = parts.next().ok_or(ReadRequestError::BadRequest)?;
    if parts.next().is_some()
        || method.is_empty()
        || raw_target.is_empty()
        || !(version == "HTTP/1.1" || version == "HTTP/1.0")
    {
        return Err(ReadRequestError::BadRequest);
    }

    let mut headers = HashMap::new();
    let mut count = 0usize;
    for line in lines {
        if line.is_empty() {
            continue;
        }
        count += 1;
        if count > MAX_HEADERS_COUNT {
            return Err(ReadRequestError::HeadersTooLarge);
        }
        let Some((name, val)) = line.split_once(':') else {
            return Err(ReadRequestError::BadRequest);
        };
        let key = name.trim().to_ascii_lowercase();
        if key.is_empty() {
            return Err(ReadRequestError::BadRequest);
        }
        headers.entry(key).or_insert_with(|| val.trim().to_string());
    }

    Ok(ParsedRequest {
        method: method.to_string(),
        raw_target: raw_target.to_string(),
        headers,
    })
}

fn find_header_end(buf: &[u8]) -> Option<usize> {
    buf.windows(4).position(|w| w == b"\r\n\r\n")
}

#[allow(clippy::too_many_arguments)]
fn write_response(
    stream: &mut TcpStream,
    status: u16,
    reason: &str,
    kind: ResponseKind,
    extra_headers: &[(&str, &str)],
    body: &[u8],
    is_head: bool,
    is_https: bool,
    enable_hsts: bool,
) -> io::Result<()> {
    let mut head = String::with_capacity(512);
    head.push_str(&format!("HTTP/1.1 {status} {reason}\r\n"));
    for (name, val) in build_security_headers(kind, is_https, enable_hsts) {
        head.push_str(name);
        head.push_str(": ");
        head.push_str(val);
        head.push_str("\r\n");
    }
    for (name, val) in extra_headers {
        head.push_str(name);
        head.push_str(": ");
        head.push_str(val);
        head.push_str("\r\n");
    }
    head.push_str(&format!("Content-Length: {}\r\n", body.len()));
    head.push_str("Connection: close\r\n\r\n");

    stream.write_all(head.as_bytes())?;
    if !is_head && !body.is_empty() {
        stream.write_all(body)?;
    }
    stream.flush()
}

fn reason_phrase(status: u16) -> &'static str {
    match status {
        200 => "OK",
        400 => "Bad Request",
        404 => "Not Found",
        405 => "Method Not Allowed",
        413 => "Payload Too Large",
        414 => "URI Too Long",
        429 => "Too Many Requests",
        431 => "Request Header Fields Too Large",
        503 => "Service Unavailable",
        _ => "Internal Server Error",
    }
}

fn log_access(
    client_ip: &str,
    method: &str,
    path: &str,
    status: u16,
    duration_ms: u128,
    security_event: Option<&str>,
) {
    let level = if security_event.is_some() {
        "WARN"
    } else {
        "INFO"
    };
    let mut line = format!(
        "{{\"ts\":{},\"level\":{},\"ip\":{},\"method\":{},\"path\":{},\"status\":{},\"durationMs\":{}",
        json_string(&utc_timestamp_now()),
        json_string(level),
        json_string(&log_safe(client_ip, 64)),
        json_string(&log_safe(method, 16)),
        json_string(&log_safe(path, 128)),
        status,
        duration_ms
    );
    if let Some(ev) = security_event {
        line.push_str(",\"securityEvent\":");
        line.push_str(&json_string(ev));
    }
    line.push('}');
    println!("{line}");
}
