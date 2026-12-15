#![forbid(unsafe_code)]

use std::env;
use std::io::{Read, Write};
use std::net::TcpStream;
use std::path::PathBuf;
use std::process::ExitCode;
use std::thread;
use std::time::Duration;
use web_rust::escaper::{json_string, utc_timestamp_now};
use web_rust::repository::load_dataset;
use web_rust::server::{CorpusHttpServer, ServerConfig};

const DEFAULT_HOST: &str = "0.0.0.0";
const DEFAULT_PORT: u16 = 8085;
const DEFAULT_RATE_LIMIT_PER_MIN: u32 = 180;

fn main() -> ExitCode {
    let args: Vec<String> = env::args().collect();
    if args.get(1).is_some_and(|a| a == "--healthcheck") {
        let port = parse_env_u16("PORT", DEFAULT_PORT);
        return run_healthcheck(port);
    }

    let host = env::var("HOST")
        .ok()
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| DEFAULT_HOST.to_string());
    let port = parse_env_u16("PORT", DEFAULT_PORT);
    let rate_limit_per_min = parse_env_u32("RATE_LIMIT_PER_MIN", DEFAULT_RATE_LIMIT_PER_MIN, 10, 10_000);
    let enable_hsts = env::var("ENABLE_HSTS")
        .ok()
        .is_some_and(|v| v.eq_ignore_ascii_case("true"));

    let data_dir = resolve_data_dir();
    let fallback_alignments = resolve_fallback_alignments();

    let (dataset, load_error) = match load_dataset(&data_dir, fallback_alignments.as_deref()) {
        Ok(ds) => {
            println!(
                "{{\"ts\":{},\"level\":\"INFO\",\"event\":\"corpus_loaded\",\"pairs\":{},\"alignments\":{},\"missingAlignments\":{}}}",
                json_string(&utc_timestamp_now()),
                ds.pairs.len(),
                ds.alignments.len(),
                ds.missing_alignments
            );
            (Some(ds), None)
        }
        Err(err) => {
            let kind = format!("{:?}", err.kind());
            eprintln!(
                "{{\"ts\":{},\"level\":\"ERROR\",\"event\":\"corpus_load_failed\",\"errorKind\":{}}}",
                json_string(&utc_timestamp_now()),
                json_string(&kind)
            );
            (None, Some(kind))
        }
    };

    let config = ServerConfig {
        host: host.clone(),
        port,
        enable_hsts,
        rate_limit_per_min,
    };

    let server = match CorpusHttpServer::start(config, dataset, load_error) {
        Ok(s) => s,
        Err(err) => {
            eprintln!(
                "{{\"ts\":{},\"level\":\"ERROR\",\"event\":\"server_start_failed\",\"errorKind\":{}}}",
                json_string(&utc_timestamp_now()),
                json_string(&format!("{:?}", err.kind()))
            );
            return ExitCode::FAILURE;
        }
    };

    println!(
        "{{\"ts\":{},\"level\":\"INFO\",\"event\":\"server_started\",\"host\":{},\"port\":{}}}",
        json_string(&utc_timestamp_now()),
        json_string(&host),
        server.local_addr().port()
    );

    // Keep main thread parked while worker pool serves traffic
    loop {
        thread::park();
    }
}

fn run_healthcheck(port: u16) -> ExitCode {
    let addr = format!("127.0.0.1:{port}");
    let Ok(mut stream) = TcpStream::connect(addr) else {
        return ExitCode::FAILURE;
    };
    let _ = stream.set_read_timeout(Some(Duration::from_secs(3)));
    let _ = stream.set_write_timeout(Some(Duration::from_secs(3)));
    if stream
        .write_all(b"GET /health HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n")
        .is_err()
    {
        return ExitCode::FAILURE;
    }
    let mut response = String::new();
    if stream.read_to_string(&mut response).is_err() {
        return ExitCode::FAILURE;
    }
    if response.starts_with("HTTP/1.1 200") && response.contains("\"status\":\"ok\"") {
        ExitCode::SUCCESS
    } else {
        ExitCode::FAILURE
    }
}

fn resolve_data_dir() -> PathBuf {
    if let Ok(env_dir) = env::var("CORPUS_DATA_DIR") {
        let trimmed = env_dir.trim();
        if !trimmed.is_empty() {
            return PathBuf::from(trimmed);
        }
    }
    let parent_angular = PathBuf::from("..")
        .join("web-angular")
        .join("src")
        .join("assets")
        .join("data");
    if parent_angular.is_dir() {
        return parent_angular;
    }
    PathBuf::from("web-angular")
        .join("src")
        .join("assets")
        .join("data")
}

fn resolve_fallback_alignments() -> Option<PathBuf> {
    let parent_root = PathBuf::from("..").join("formas_verbais_es_gl_completo.txt");
    if parent_root.is_file() {
        return Some(parent_root);
    }
    let current_root = PathBuf::from("formas_verbais_es_gl_completo.txt");
    if current_root.is_file() {
        return Some(current_root);
    }
    None
}

fn parse_env_u16(name: &str, fallback: u16) -> u16 {
    env::var(name)
        .ok()
        .and_then(|v| v.trim().parse::<u16>().ok())
        .filter(|&v| v > 0)
        .unwrap_or(fallback)
}

fn parse_env_u32(name: &str, fallback: u32, min: u32, max: u32) -> u32 {
    env::var(name)
        .ok()
        .and_then(|v| v.trim().parse::<u32>().ok())
        .map(|v| v.clamp(min, max))
        .unwrap_or(fallback)
}
