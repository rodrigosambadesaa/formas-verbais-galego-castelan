use crate::models::{
    AlignmentSortField, CorpusDataset, PairSortField, QueryParams, SortDirection,
};
use crate::normalize::strip_control_chars;
use std::collections::HashMap;
use std::sync::Mutex;
use std::time::{Duration, Instant};

pub const MAX_RAW_URI_LENGTH: usize = 2048;
pub const MAX_QUERY_PARAMS: usize = 20;
pub const MAX_SEARCH_LENGTH: usize = 120;
pub const MAX_PAIR_KEY_LENGTH: usize = 160;
pub const DEFAULT_LIMIT: usize = 300;
pub const MIN_LIMIT: usize = 1;
pub const MAX_LIMIT: usize = 300;

pub const CSP_HTML: &str = "default-src 'none'; style-src 'self'; img-src 'self' data:; font-src 'self'; connect-src 'self'; script-src 'none'; object-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'";
pub const CSP_API: &str = "default-src 'none'; frame-ancestors 'none'; base-uri 'none'";
pub const PERMISSIONS_POLICY: &str =
    "geolocation=(), microphone=(), camera=(), payment=(), usb=(), interest-cohort=()";

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ResponseKind {
    Html,
    Json,
    Css,
    PlainError,
}

/// Builds the complete OWASP Top 10 security header block for every response.
pub fn build_security_headers(
    kind: ResponseKind,
    is_https: bool,
    enable_hsts: bool,
) -> Vec<(&'static str, &'static str)> {
    let mut headers = Vec::with_capacity(13);
    headers.push(("X-Content-Type-Options", "nosniff"));
    headers.push(("X-Frame-Options", "DENY"));
    headers.push(("Referrer-Policy", "no-referrer"));
    headers.push(("Permissions-Policy", PERMISSIONS_POLICY));
    headers.push(("Cross-Origin-Resource-Policy", "same-origin"));
    headers.push(("Cross-Origin-Opener-Policy", "same-origin"));
    headers.push(("X-Permitted-Cross-Domain-Policies", "none"));

    if is_https || enable_hsts {
        headers.push((
            "Strict-Transport-Security",
            "max-age=31536000; includeSubDomains",
        ));
    }

    match kind {
        ResponseKind::Html => {
            headers.push(("Content-Security-Policy", CSP_HTML));
            headers.push(("Cache-Control", "no-store, max-age=0"));
            headers.push(("Pragma", "no-cache"));
            headers.push(("Content-Type", "text/html; charset=utf-8"));
        }
        ResponseKind::Json => {
            headers.push(("Content-Security-Policy", CSP_API));
            headers.push(("Cache-Control", "no-store, max-age=0"));
            headers.push(("Pragma", "no-cache"));
            headers.push(("Content-Type", "application/json; charset=utf-8"));
        }
        ResponseKind::Css => {
            headers.push(("Content-Security-Policy", CSP_API));
            headers.push(("Cache-Control", "public, max-age=86400"));
            headers.push(("Content-Type", "text/css; charset=utf-8"));
        }
        ResponseKind::PlainError => {
            headers.push(("Content-Security-Policy", CSP_API));
            headers.push(("Cache-Control", "no-store, max-age=0"));
            headers.push(("Content-Type", "text/plain; charset=utf-8"));
        }
    }

    headers
}

#[derive(Debug, Clone)]
pub struct ValidationError {
    pub status_code: u16,
    pub message: &'static str,
}

/// Detects path traversal attempts, encoded slashes/backslashes, and null/CRLF bytes.
pub fn has_suspicious_path(raw_path: &str) -> bool {
    if raw_path.is_empty() || !raw_path.starts_with('/') {
        return true;
    }
    let lower = raw_path.to_ascii_lowercase();
    lower.contains("..")
        || lower.contains('\\')
        || lower.contains("%2e")
        || lower.contains("%2f")
        || lower.contains("%5c")
        || lower.contains("%00")
        || raw_path.contains('\0')
        || raw_path.contains('\r')
        || raw_path.contains('\n')
}

/// Parses a URL query string with strict length, count, and UTF-8 percent-decoding checks.
pub fn parse_query_string(raw_query: &str) -> Result<HashMap<String, String>, ValidationError> {
    if raw_query.is_empty() {
        return Ok(HashMap::new());
    }
    if raw_query.len() > MAX_RAW_URI_LENGTH {
        return Err(ValidationError {
            status_code: 414,
            message: "Query string exceeds maximum allowed length",
        });
    }

    let mut params = HashMap::new();
    let mut count = 0usize;
    for pair in raw_query.split('&') {
        count += 1;
        if count > MAX_QUERY_PARAMS {
            return Err(ValidationError {
                status_code: 400,
                message: "Too many query parameters",
            });
        }
        if pair.is_empty() {
            continue;
        }
        let (raw_k, raw_v) = match pair.find('=') {
            Some(idx) => (&pair[..idx], &pair[idx + 1..]),
            None => (pair, ""),
        };
        let key = percent_decode(raw_k)?;
        let val = percent_decode(raw_v)?;
        if !key.is_empty() {
            params.entry(key).or_insert(val);
        }
    }
    Ok(params)
}

fn percent_decode(input: &str) -> Result<String, ValidationError> {
    let bytes = input.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        match bytes[i] {
            b'+' => {
                out.push(b' ');
                i += 1;
            }
            b'%' => {
                if i + 2 >= bytes.len() {
                    return Err(ValidationError {
                        status_code: 400,
                        message: "Malformed URL encoding in query parameter",
                    });
                }
                let hi = from_hex(bytes[i + 1])?;
                let lo = from_hex(bytes[i + 2])?;
                out.push((hi << 4) | lo);
                i += 3;
            }
            b => {
                out.push(b);
                i += 1;
            }
        }
    }
    String::from_utf8(out).map_err(|_| ValidationError {
        status_code: 400,
        message: "Invalid UTF-8 in query parameter",
    })
}

fn from_hex(b: u8) -> Result<u8, ValidationError> {
    match b {
        b'0'..=b'9' => Ok(b - b'0'),
        b'a'..=b'f' => Ok(b - b'a' + 10),
        b'A'..=b'F' => Ok(b - b'A' + 10),
        _ => Err(ValidationError {
            status_code: 400,
            message: "Malformed URL encoding in query parameter",
        }),
    }
}

pub fn validate_query_params(
    raw_params: &HashMap<String, String>,
    dataset: Option<&CorpusDataset>,
) -> QueryParams {
    let pair_search = truncate_and_sanitize(raw_params.get("pairSearch"), MAX_SEARCH_LENGTH);
    let alignment_search =
        truncate_and_sanitize(raw_params.get("alignmentSearch"), MAX_SEARCH_LENGTH);
    let selected_pair_key =
        truncate_and_sanitize(raw_params.get("selectedPair"), MAX_PAIR_KEY_LENGTH);

    let req_tense = truncate_and_sanitize(raw_params.get("tense"), 40);
    let tense = if !req_tense.is_empty()
        && req_tense != "ALL"
        && dataset.is_some_and(|ds| ds.valid_tenses.contains(&req_tense))
    {
        req_tense
    } else {
        "ALL".to_string()
    };

    let req_person = truncate_and_sanitize(raw_params.get("person"), 40);
    let person = if !req_person.is_empty()
        && req_person != "ALL"
        && dataset.is_some_and(|ds| ds.valid_persons.contains(&req_person))
    {
        req_person
    } else {
        "ALL".to_string()
    };

    let pair_sort_field = PairSortField::from_param(raw_params.get("pairSortField").map(String::as_str));
    let pair_sort_direction =
        SortDirection::from_param(raw_params.get("pairSortDirection").map(String::as_str));
    let alignment_sort_field =
        AlignmentSortField::from_param(raw_params.get("alignmentSortField").map(String::as_str));
    let alignment_sort_direction =
        SortDirection::from_param(raw_params.get("alignmentSortDirection").map(String::as_str));

    let limit = raw_params
        .get("limit")
        .and_then(|s| s.trim().parse::<usize>().ok())
        .map(|v| v.clamp(MIN_LIMIT, MAX_LIMIT))
        .unwrap_or(DEFAULT_LIMIT);

    QueryParams {
        pair_search,
        alignment_search,
        tense,
        person,
        selected_pair_key,
        pair_sort_field,
        pair_sort_direction,
        alignment_sort_field,
        alignment_sort_direction,
        limit,
    }
}

fn truncate_and_sanitize(raw: Option<&String>, max_chars: usize) -> String {
    let Some(val) = raw else {
        return String::new();
    };
    let clean = strip_control_chars(val);
    clean.chars().take(max_chars).collect::<String>().trim().to_string()
}

/// Thread-safe bounded-memory per-IP fixed-window rate limiter (OWASP A04 DoS protection).
pub struct RateLimiter {
    max_requests: u32,
    window: Duration,
    max_clients: usize,
    buckets: Mutex<HashMap<String, WindowBucket>>,
}

struct WindowBucket {
    window_start: Instant,
    count: u32,
}

#[derive(Debug, Clone, Copy)]
pub struct RateDecision {
    pub allowed: bool,
    pub retry_after_secs: u64,
}

impl RateLimiter {
    pub fn new(max_requests: u32, window: Duration) -> Self {
        Self {
            max_requests: max_requests.max(1),
            window: if window.is_zero() {
                Duration::from_secs(60)
            } else {
                window
            },
            max_clients: 10_000,
            buckets: Mutex::new(HashMap::new()),
        }
    }

    pub fn allow(&self, client_key: &str) -> RateDecision {
        self.allow_at(client_key, Instant::now())
    }

    pub fn allow_at(&self, client_key: &str, now: Instant) -> RateDecision {
        let mut map = match self.buckets.lock() {
            Ok(guard) => guard,
            Err(poisoned) => poisoned.into_inner(),
        };

        if map.len() >= self.max_clients && !map.contains_key(client_key) {
            map.retain(|_, b| now.saturating_duration_since(b.window_start) < self.window);
            if map.len() >= self.max_clients {
                return RateDecision {
                    allowed: false,
                    retry_after_secs: self.window.as_secs().max(1),
                };
            }
        }

        let entry = map
            .entry(client_key.to_string())
            .or_insert(WindowBucket {
                window_start: now,
                count: 0,
            });

        if now.saturating_duration_since(entry.window_start) >= self.window {
            entry.window_start = now;
            entry.count = 0;
        }

        entry.count += 1;
        if entry.count > self.max_requests {
            let elapsed = now.saturating_duration_since(entry.window_start);
            let remaining = self.window.saturating_sub(elapsed);
            let retry_after = remaining.as_secs().max(1);
            return RateDecision {
                allowed: false,
                retry_after_secs: retry_after,
            };
        }

        RateDecision {
            allowed: true,
            retry_after_secs: 0,
        }
    }
}
