package com.rodrigosambade.formasverbais.web;

import com.rodrigosambade.formasverbais.web.CorpusModels.CorpusDataset;
import com.rodrigosambade.formasverbais.web.CorpusModels.QueryParams;
import com.rodrigosambade.formasverbais.web.CorpusModels.QueryResult;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Hardened HTTP server built on JDK's standard HttpServer with OWASP Top 10 controls:
 * - Strict route and HTTP method allowlists (GET/HEAD only)
 * - Path traversal & oversized URI rejection
 * - Request body rejection on GET/HEAD (413)
 * - Bounded thread pool + per-IP sliding-window rate limiter (429)
 * - Comprehensive security headers on every response (including errors)
 * - Structured CRLF-sanitized JSON audit logs (stdout/stderr)
 * - Zero stack trace or internal path leakage
 */
public final class CorpusHttpServer {

    private static final int WORKER_THREADS = 16;
    private static final int MAX_QUEUED_REQUESTS = 128;

    private final CorpusDataset dataset;
    private final String loadError;
    private final CorpusQueryService queryService;
    private final HtmlRenderer htmlRenderer;
    private final JsonRenderer jsonRenderer;
    private final RateLimiter rateLimiter;
    private final byte[] stylesCssBytes;
    private final boolean enableHsts;

    private final HttpServer server;
    private final ThreadPoolExecutor executor;

    public CorpusHttpServer(
            String host,
            int port,
            CorpusDataset dataset,
            String loadError,
            RateLimiter rateLimiter,
            boolean enableHsts
    ) throws IOException {
        this.dataset = dataset;
        this.loadError = loadError;
        this.queryService = new CorpusQueryService();
        this.htmlRenderer = new HtmlRenderer();
        this.jsonRenderer = new JsonRenderer();
        this.rateLimiter = rateLimiter;
        this.enableHsts = enableHsts;
        this.stylesCssBytes = loadStaticResource("/static/styles.css");

        this.executor = new ThreadPoolExecutor(
                4,
                WORKER_THREADS,
                60L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(MAX_QUEUED_REQUESTS)
        );

        this.server = HttpServer.create(new InetSocketAddress(host, port), 128);
        this.server.setExecutor(command -> {
            try {
                executor.execute(command);
            } catch (RejectedExecutionException ex) {
                logSecurityEvent("executor_queue_full", "unknown", "-", "-", 503);
            }
        });
        this.server.createContext("/", this::handle);
    }

    public void start() {
        server.start();
    }

    public void stop(int delaySeconds) {
        server.stop(delaySeconds);
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException ignored) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    public int getPort() {
        return server.getAddress().getPort();
    }

    private void handle(HttpExchange exchange) throws IOException {
        long startedAt = System.nanoTime();
        String method = exchange.getRequestMethod();
        URI uri = exchange.getRequestURI();
        String rawPath = uri.getRawPath();
        String rawQuery = uri.getRawQuery();
        String clientIp = extractClientIp(exchange);
        boolean isHttps = "https".equalsIgnoreCase(exchange.getRequestHeaders().getFirst("X-Forwarded-Proto"));
        int statusCode = 500;
        String securityEvent = null;

        try {
            // 1. URI length guard (OWASP A04)
            int totalUriLen = (rawPath == null ? 0 : rawPath.length())
                    + (rawQuery == null ? 0 : rawQuery.length() + 1);
            if (totalUriLen > InputValidator.MAX_RAW_URI_LENGTH) {
                statusCode = 414;
                securityEvent = "uri_too_long";
                sendPlainError(exchange, statusCode, "URI Too Long", isHttps);
                return;
            }

            // 2. Method allowlist (OWASP A01, A05)
            boolean isHead = "HEAD".equals(method);
            if (!"GET".equals(method) && !isHead) {
                statusCode = 405;
                securityEvent = "method_not_allowed";
                exchange.getResponseHeaders().set("Allow", "GET, HEAD");
                sendPlainError(exchange, statusCode, "Method Not Allowed", isHttps);
                return;
            }

            // 3. Reject unexpected request body on GET/HEAD (OWASP A04)
            String contentLength = exchange.getRequestHeaders().getFirst("Content-Length");
            if (contentLength != null && !contentLength.trim().equals("0")) {
                statusCode = 413;
                securityEvent = "unexpected_body_on_get";
                sendPlainError(exchange, statusCode, "Payload Too Large", isHttps);
                return;
            }

            // 4. Path traversal & null-byte check (OWASP A01, A03)
            if (InputValidator.hasSuspiciousPath(rawPath)) {
                statusCode = 400;
                securityEvent = "suspicious_path";
                sendPlainError(exchange, statusCode, "Bad Request", isHttps);
                return;
            }

            // 5. Rate limiting (skip /health so orchestrator probes never lock out) (OWASP A04)
            if (!"/health".equals(rawPath)) {
                RateLimiter.Decision decision = rateLimiter.allow(clientIp);
                if (!decision.allowed()) {
                    statusCode = 429;
                    securityEvent = "rate_limited";
                    exchange.getResponseHeaders().set("Retry-After", Long.toString(decision.retryAfterSeconds()));
                    sendPlainError(exchange, statusCode, "Too Many Requests", isHttps);
                    return;
                }
            }

            // 6. Strict route allowlist (OWASP A01)
            switch (rawPath) {
                case "/health" -> {
                    boolean healthy = dataset != null;
                    statusCode = healthy ? 200 : 503;
                    String json = jsonRenderer.renderHealth(
                            healthy,
                            healthy ? dataset.pairs().size() : 0,
                            healthy ? dataset.alignments().size() : 0
                    );
                    SecurityHeaders.applyJson(exchange.getResponseHeaders(), isHttps, enableHsts);
                    sendBytes(exchange, statusCode, json.getBytes(StandardCharsets.UTF_8), isHead);
                }
                case "/styles.css" -> {
                    statusCode = 200;
                    SecurityHeaders.applyCss(exchange.getResponseHeaders(), isHttps, enableHsts);
                    sendBytes(exchange, statusCode, stylesCssBytes, isHead);
                }
                case "/api/alignments" -> {
                    statusCode = handleApiAlignments(exchange, rawQuery, isHttps, isHead);
                }
                case "/", "/index.html" -> {
                    statusCode = handleHtmlIndex(exchange, rawQuery, isHttps, isHead);
                }
                default -> {
                    statusCode = 404;
                    sendPlainError(exchange, statusCode, "Not Found", isHttps);
                }
            }
        } catch (InputValidator.ValidationException vex) {
            statusCode = vex.statusCode();
            securityEvent = "validation_failed";
            if ("/api/alignments".equals(rawPath)) {
                SecurityHeaders.applyJson(exchange.getResponseHeaders(), isHttps, enableHsts);
                byte[] body = jsonRenderer.renderError(statusCode, vex.getMessage()).getBytes(StandardCharsets.UTF_8);
                sendBytes(exchange, statusCode, body, "HEAD".equals(method));
            } else {
                sendPlainError(exchange, statusCode, vex.getMessage(), isHttps);
            }
        } catch (Exception ex) {
            // Never expose internal exception details or stack traces to clients (OWASP A05)
            statusCode = 500;
            securityEvent = "internal_error";
            logInternalError(rawPath, ex);
            sendPlainError(exchange, statusCode, "Internal Server Error", isHttps);
        } finally {
            drainRequestBody(exchange);
            exchange.close();
            long durationMs = (System.nanoTime() - startedAt) / 1_000_000L;
            logAccess(clientIp, method, rawPath, statusCode, durationMs, securityEvent);
        }
    }

    private int handleHtmlIndex(HttpExchange exchange, String rawQuery, boolean isHttps, boolean isHead)
            throws IOException {
        Map<String, String> rawParams = InputValidator.parseQueryString(rawQuery);
        QueryParams params = InputValidator.validateQueryParams(rawParams, dataset);
        QueryResult result = dataset == null ? null : queryService.execute(dataset, params);
        String html = htmlRenderer.render(params, result, dataset == null ? safeLoadError() : null);
        int status = dataset == null ? 503 : 200;
        SecurityHeaders.applyHtml(exchange.getResponseHeaders(), isHttps, enableHsts);
        sendBytes(exchange, status, html.getBytes(StandardCharsets.UTF_8), isHead);
        return status;
    }

    private int handleApiAlignments(HttpExchange exchange, String rawQuery, boolean isHttps, boolean isHead)
            throws IOException {
        if (dataset == null) {
            SecurityHeaders.applyJson(exchange.getResponseHeaders(), isHttps, enableHsts);
            byte[] body = jsonRenderer.renderError(503, "Corpus unavailable").getBytes(StandardCharsets.UTF_8);
            sendBytes(exchange, 503, body, isHead);
            return 503;
        }
        Map<String, String> rawParams = InputValidator.parseQueryString(rawQuery);
        QueryParams params = InputValidator.validateQueryParams(rawParams, dataset);
        QueryResult result = queryService.execute(dataset, params);
        String json = jsonRenderer.renderQueryResult(result);
        SecurityHeaders.applyJson(exchange.getResponseHeaders(), isHttps, enableHsts);
        sendBytes(exchange, 200, json.getBytes(StandardCharsets.UTF_8), isHead);
        return 200;
    }

    private String safeLoadError() {
        return loadError == null || loadError.isBlank()
                ? "El corpus verbal no está disponible en este momento."
                : "No se pudo cargar el corpus verbal.";
    }

    private void sendPlainError(HttpExchange exchange, int status, String message, boolean isHttps)
            throws IOException {
        SecurityHeaders.applyPlainError(exchange.getResponseHeaders(), isHttps, enableHsts);
        byte[] body = (message + "\n").getBytes(StandardCharsets.UTF_8);
        sendBytes(exchange, status, body, "HEAD".equals(exchange.getRequestMethod()));
    }

    private static void sendBytes(HttpExchange exchange, int status, byte[] body, boolean isHead)
            throws IOException {
        if (isHead) {
            exchange.getResponseHeaders().set("Content-Length", Integer.toString(body.length));
            exchange.sendResponseHeaders(status, -1);
            return;
        }
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    private static void drainRequestBody(HttpExchange exchange) {
        try (InputStream in = exchange.getRequestBody()) {
            byte[] buf = new byte[256];
            // Read at most 1 KiB to cleanly close the stream without risking memory/CPU drain
            int remaining = 1024;
            while (remaining > 0) {
                int read = in.read(buf, 0, Math.min(buf.length, remaining));
                if (read <= 0) {
                    break;
                }
                remaining -= read;
            }
        } catch (IOException ignored) {
            // Best-effort cleanup
        }
    }

    private static String extractClientIp(HttpExchange exchange) {
        InetSocketAddress remote = exchange.getRemoteAddress();
        if (remote == null || remote.getAddress() == null) {
            return "unknown";
        }
        return remote.getAddress().getHostAddress();
    }

    private static byte[] loadStaticResource(String resourcePath) throws IOException {
        try (InputStream in = CorpusHttpServer.class.getResourceAsStream(resourcePath)) {
            if (in == null) {
                throw new IOException("Static resource missing from classpath: " + resourcePath);
            }
            return in.readAllBytes();
        }
    }

    private static void logAccess(
            String clientIp,
            String method,
            String path,
            int status,
            long durationMs,
            String securityEvent
    ) {
        StringBuilder sb = new StringBuilder(160);
        sb.append("{\"ts\":").append(OutputEscaper.jsonString(Instant.now().toString()))
                .append(",\"level\":").append(OutputEscaper.jsonString(securityEvent != null ? "WARN" : "INFO"))
                .append(",\"ip\":").append(OutputEscaper.jsonString(OutputEscaper.logSafe(clientIp, 64)))
                .append(",\"method\":").append(OutputEscaper.jsonString(OutputEscaper.logSafe(method, 16)))
                .append(",\"path\":").append(OutputEscaper.jsonString(OutputEscaper.logSafe(path, 128)))
                .append(",\"status\":").append(status)
                .append(",\"durationMs\":").append(durationMs);
        if (securityEvent != null) {
            sb.append(",\"securityEvent\":").append(OutputEscaper.jsonString(securityEvent));
        }
        sb.append('}');
        System.out.println(sb);
    }

    private static void logSecurityEvent(String event, String ip, String method, String path, int status) {
        logAccess(ip, method, path, status, 0L, event);
    }

    private static void logInternalError(String path, Exception ex) {
        System.err.println("{\"ts\":" + OutputEscaper.jsonString(Instant.now().toString())
                + ",\"level\":\"ERROR\",\"path\":"
                + OutputEscaper.jsonString(OutputEscaper.logSafe(path, 128))
                + ",\"errorType\":"
                + OutputEscaper.jsonString(ex.getClass().getSimpleName())
                + "}");
    }
}
