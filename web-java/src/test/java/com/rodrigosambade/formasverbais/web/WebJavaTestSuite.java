package com.rodrigosambade.formasverbais.web;

import com.rodrigosambade.formasverbais.web.CorpusModels.CorpusDataset;
import com.rodrigosambade.formasverbais.web.CorpusModels.QueryParams;
import com.rodrigosambade.formasverbais.web.CorpusModels.QueryResult;
import java.io.IOException;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

/**
 * Self-contained unit, integration, and OWASP Top 10 security test suite (zero external test JARs).
 */
public final class WebJavaTestSuite {

    private static int passed = 0;

    public static void main(String[] args) throws Exception {
        run("testTextNormalizerAndEscapers", WebJavaTestSuite::testTextNormalizerAndEscapers);
        run("testSecurityHeadersExactValues", WebJavaTestSuite::testSecurityHeadersExactValues);
        run("testCorpusParsing4And6Columns", WebJavaTestSuite::testCorpusParsing4And6Columns);
        run("testQueryFilteringAndSorting", WebJavaTestSuite::testQueryFilteringAndSorting);
        run("testRateLimiterBoundaries", WebJavaTestSuite::testRateLimiterBoundaries);
        run("testHttpServerFunctionalAndOwaspTop10", WebJavaTestSuite::testHttpServerFunctionalAndOwaspTop10);
        run("testHttpServerUnavailableDatasetReturns503", WebJavaTestSuite::testHttpServerUnavailableDatasetReturns503);
        System.out.println("ALL TESTS PASSED (" + passed + " suites)");
    }

    private static void run(String name, ThrowingRunnable test) throws Exception {
        test.run();
        passed++;
        System.out.println("[PASS] " + name);
    }

    private static void testTextNormalizerAndEscapers() {
        assertEquals("hablo falar", TextNormalizer.normalize("  Habló\t\nFálar  "), "normalize accents and whitespace");
        assertEquals("amar|amar", TextNormalizer.buildPairKey("Amar", "ámar"), "pair key normalization");
        assertEquals("&lt;script&gt;alert(&#x27;x&#x27;)&lt;&#x2F;script&gt;",
                OutputEscaper.html("<script>alert('x')</script>"), "HTML XSS escaping");
        assertEquals("\"a\\u003cb\\u003ec\\u0026d\\\"e\\\\f\\ng\"",
                OutputEscaper.jsonString("a<b>c&d\"e\\f\ng"), "JSON escaping");
        assertEquals("GET _injected_line",
                OutputEscaper.logSafe("GET \rinjected\nline", 64), "CRLF log injection sanitization");
    }

    private static void testSecurityHeadersExactValues() {
        com.sun.net.httpserver.Headers htmlHeaders = new com.sun.net.httpserver.Headers();
        SecurityHeaders.applyHtml(htmlHeaders, false, false);
        String csp = htmlHeaders.getFirst("Content-Security-Policy");
        assertTrue(csp != null && csp.contains("script-src 'none'"), "HTML CSP forbids scripts");
        assertTrue(csp.contains("frame-ancestors 'none'"), "HTML CSP forbids framing");
        assertTrue(csp.contains("object-src 'none'"), "HTML CSP forbids objects");
        assertTrue(csp.contains("base-uri 'none'"), "HTML CSP restricts base-uri");
        assertEquals("nosniff", htmlHeaders.getFirst("X-Content-Type-Options"), "XCTO");
        assertEquals("DENY", htmlHeaders.getFirst("X-Frame-Options"), "XFO");
        assertEquals("no-referrer", htmlHeaders.getFirst("Referrer-Policy"), "Referrer-Policy");
        assertEquals("same-origin", htmlHeaders.getFirst("Cross-Origin-Resource-Policy"), "CORP");
        assertEquals("same-origin", htmlHeaders.getFirst("Cross-Origin-Opener-Policy"), "COOP");
        assertEquals("none", htmlHeaders.getFirst("X-Permitted-Cross-Domain-Policies"), "Cross-Domain-Policies");
        assertTrue(htmlHeaders.getFirst("Strict-Transport-Security") == null, "No HSTS over plain HTTP");

        com.sun.net.httpserver.Headers httpsHeaders = new com.sun.net.httpserver.Headers();
        SecurityHeaders.applyJson(httpsHeaders, true, false);
        assertEquals("max-age=31536000; includeSubDomains", httpsHeaders.getFirst("Strict-Transport-Security"), "HSTS over HTTPS");
        assertEquals("default-src 'none'; frame-ancestors 'none'; base-uri 'none'", httpsHeaders.getFirst("Content-Security-Policy"), "API CSP");
    }

    private static void testCorpusParsing4And6Columns() throws IOException {
        Path tmp = Files.createTempDirectory("web-java-corpus-test");
        try {
            Files.writeString(tmp.resolve(CorpusRepository.PAIRS_FILENAME),
                    "hablar\tfalar\tV\n"
                    + "ser\tser\tV\n"
                    + "ir\tir\tV\n"
                    + "hablar\tfalar\tV\n", // duplicate ignored
                    StandardCharsets.UTF_8);

            // Mix of 4-column legacy block and 6-column explicit infinitive pairs
            Files.writeString(tmp.resolve(CorpusRepository.ALIGNMENTS_FILENAME),
                    "hablo\tfalo\tPI-PI\t1S\n"
                    + "hablar\tfalar\tFN-FN\tInf\n"
                    + "fui\tfun\tEI-EI\t1S\tser\tser\n"
                    + "fui\tfun\tEI-EI\t1S\tir\tir\n",
                    StandardCharsets.UTF_8);

            CorpusDataset ds = new CorpusRepository(tmp).loadDataset();
            assertEquals(3, ds.pairs().size(), "deduplicated pair count");
            assertEquals(4, ds.alignments().size(), "total alignments across 4-col and 6-col rows");
            assertTrue(!ds.missingAlignments(), "alignments present");

            // Both ser|ser and ir|ir must retain their own "fui -> fun" row
            long serCount = ds.alignments().stream().filter(a -> a.pairKey().equals("ser|ser")).count();
            long irCount = ds.alignments().stream().filter(a -> a.pairKey().equals("ir|ir")).count();
            long hablarCount = ds.alignments().stream().filter(a -> a.pairKey().equals("hablar|falar")).count();
            assertEquals(1L, serCount, "ser|ser kept its row");
            assertEquals(1L, irCount, "ir|ir kept its identical conjugated row");
            assertEquals(2L, hablarCount, "4-col legacy block grouped properly");
        } finally {
            deleteRecursively(tmp);
        }
    }

    private static void testQueryFilteringAndSorting() throws IOException {
        Path tmp = Files.createTempDirectory("web-java-query-test");
        try {
            Files.writeString(tmp.resolve(CorpusRepository.PAIRS_FILENAME),
                    "cantar\tcantar\ncomer\tcomer\nhablar\tfalar\n", StandardCharsets.UTF_8);
            Files.writeString(tmp.resolve(CorpusRepository.ALIGNMENTS_FILENAME),
                    "canto\tcanto\tPI-PI\t1S\tcantar\tcantar\n"
                    + "habló\tfalou\tEI-EI\t3S\thablar\tfalar\n"
                    + "comí\tcomín\tEI-EI\t1S\tcomer\tcomer\n", StandardCharsets.UTF_8);

            CorpusDataset ds = new CorpusRepository(tmp).loadDataset();
            CorpusQueryService svc = new CorpusQueryService();

            // Search without diacritics matches "habló"
            QueryParams q1 = InputValidator.validateQueryParams(Map.of(
                    "alignmentSearch", "hablo",
                    "tense", "EI-EI",
                    "person", "3S"
            ), ds);
            QueryResult r1 = svc.execute(ds, q1);
            assertEquals(1, r1.totalMatchingAlignments(), "diacritic-insensitive search + tense/person filters");
            assertEquals("habló", r1.visibleAlignments().get(0).es(), "matched exact form");

            // Invalid tense/person gets safely ignored -> ALL
            QueryParams q2 = InputValidator.validateQueryParams(Map.of(
                    "tense", "<script>bad</script>",
                    "person", "DROP TABLE"
            ), ds);
            assertEquals("ALL", q2.tense(), "unknown tense rejected to ALL");
            assertEquals("ALL", q2.person(), "unknown person rejected to ALL");
        } finally {
            deleteRecursively(tmp);
        }
    }

    private static void testRateLimiterBoundaries() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-10T10:00:00Z"));
        RateLimiter limiter = new RateLimiter(2, 60_000L, clock);
        assertTrue(limiter.allow("10.0.0.1").allowed(), "1st request allowed");
        assertTrue(limiter.allow("10.0.0.1").allowed(), "2nd request allowed");
        RateLimiter.Decision blocked = limiter.allow("10.0.0.1");
        assertTrue(!blocked.allowed(), "3rd request rate-limited");
        assertTrue(blocked.retryAfterSeconds() >= 1, "Retry-After is positive");
        assertTrue(limiter.allow("10.0.0.2").allowed(), "other IP unaffected");

        clock.advance(Duration.ofSeconds(61));
        assertTrue(limiter.allow("10.0.0.1").allowed(), "allowed again after window expires");
    }

    private static void testHttpServerFunctionalAndOwaspTop10() throws Exception {
        Path tmp = Files.createTempDirectory("web-java-http-test");
        CorpusHttpServer server = null;
        try {
            Files.writeString(tmp.resolve(CorpusRepository.PAIRS_FILENAME),
                    "hablar\tfalar\ncomer\tcomer\n", StandardCharsets.UTF_8);
            Files.writeString(tmp.resolve(CorpusRepository.ALIGNMENTS_FILENAME),
                    "hablo\tfalo\tPI-PI\t1S\thablar\tfalar\n"
                    + "hablé\tfalei\tEI-EI\t1S\thablar\tfalar\n"
                    + "como\tcomo\tPI-PI\t1S\tcomer\tcomer\n", StandardCharsets.UTF_8);

            CorpusDataset ds = new CorpusRepository(tmp).loadDataset();
            // Rate limit 20 per minute (enough for the test sequence, then we test 429 on a dedicated server)
            server = new CorpusHttpServer("127.0.0.1", 0, ds, null, new RateLimiter(30, 60_000L), false);
            server.start();
            String base = "http://127.0.0.1:" + server.getPort();

            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(5))
                    .build();

            // 1. GET / -> 200 HTML + full OWASP security headers
            HttpResponse<String> home = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/")).GET().build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, home.statusCode(), "GET / returns 200");
            assertTrue(home.body().contains("Buscador total de formas verbales en Java"), "page title rendered");
            assertTrue(home.body().contains("hablé"), "corpus row rendered");
            assertSecurityHeaders(home, true);
            String htmlCsp = home.headers().firstValue("Content-Security-Policy").orElse("");
            assertTrue(htmlCsp.contains("frame-ancestors 'none'") && htmlCsp.contains("object-src 'none'") && htmlCsp.contains("base-uri 'none'"),
                    "HTML CSP core directives present, got: " + htmlCsp);
            assertTrue(home.headers().firstValue("Strict-Transport-Security").isEmpty(),
                    "No HSTS on plain HTTP without proxy header");

            // 2. X-Forwarded-Proto: https -> HSTS added (OWASP A02)
            HttpResponse<String> httpsProxy = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/health"))
                            .header("X-Forwarded-Proto", "https")
                            .GET().build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, httpsProxy.statusCode(), "GET /health returns 200");
            assertTrue(httpsProxy.body().contains("\"status\":\"ok\""), "health JSON status ok");
            assertTrue(httpsProxy.headers().firstValue("Strict-Transport-Security").orElse("").contains("max-age=31536000"),
                    "HSTS enabled when X-Forwarded-Proto is https");

            // 3. GET /styles.css and HEAD /styles.css
            HttpResponse<String> css = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/styles.css")).GET().build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, css.statusCode(), "GET /styles.css returns 200");
            assertTrue(css.headers().firstValue("Content-Type").orElse("").startsWith("text/css"), "CSS content type");
            assertSecurityHeaders(css, false);

            HttpResponse<String> headCss = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/styles.css"))
                            .method("HEAD", HttpRequest.BodyPublishers.noBody()).build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, headCss.statusCode(), "HEAD /styles.css returns 200");
            assertEquals("", headCss.body(), "HEAD has empty body");

            // 4. GET /api/alignments with filter
            HttpResponse<String> api = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/alignments?alignmentSearch=falei&tense=EI-EI")).GET().build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, api.statusCode(), "GET /api/alignments returns 200");
            assertTrue(api.body().contains("\"matchingAlignments\":1"), "API filtered count");
            assertTrue(api.body().contains("\"es\":\"hablé\""), "API returned matching row");
            assertSecurityHeaders(api, true);

            // 5. OWASP A03 XSS reflection test (HTML & JSON)
            String xssEncoded = "%3Cscript%3Ealert(1)%3C%2Fscript%3E%22%20onmouseover%3D%22x";
            HttpResponse<String> xssResp = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/?pairSearch=" + xssEncoded + "&alignmentSearch=" + xssEncoded))
                            .GET().build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(200, xssResp.statusCode(), "XSS input handled safely");
            assertTrue(!xssResp.body().contains("<script>"), "no unescaped <script> tag in HTML");
            assertTrue(xssResp.body().contains("&lt;script&gt;"), "payload escaped in HTML");

            // 6. OWASP A01 Method allowlist -> POST / DELETE / TRACE return 405
            for (String m : List.of("POST", "PUT", "DELETE", "OPTIONS")) {
                HttpResponse<String> methodResp = client.send(
                        HttpRequest.newBuilder(URI.create(base + "/"))
                                .method(m, HttpRequest.BodyPublishers.noBody()).build(),
                        HttpResponse.BodyHandlers.ofString()
                );
                assertEquals(405, methodResp.statusCode(), m + " returns 405");
                assertEquals("GET, HEAD", methodResp.headers().firstValue("Allow").orElse(""), "Allow header present");
                assertSecurityHeaders(methodResp, true);
            }

            // 7. OWASP A01 Unknown path -> 404
            HttpResponse<String> notFound = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/admin")).GET().build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(404, notFound.statusCode(), "unknown route returns 404");
            assertSecurityHeaders(notFound, true);

            // 8. OWASP A01/A03 Path traversal via raw socket -> 400
            String rawTraversal = sendRawHttp("127.0.0.1", server.getPort(),
                    "GET /%2e%2e/etc/passwd HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n");
            assertTrue(rawTraversal.startsWith("HTTP/1.1 400"), "encoded path traversal returns 400: " + firstLine(rawTraversal));

            // 9. OWASP A04 Oversized query -> 414
            String huge = "a".repeat(InputValidator.MAX_RAW_URI_LENGTH + 50);
            HttpResponse<String> tooLong = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/?pairSearch=" + huge)).GET().build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(414, tooLong.statusCode(), "oversized URI returns 414");

            // 10. OWASP A03 Malformed percent encoding via raw socket -> 400
            String badEnc = sendRawHttp("127.0.0.1", server.getPort(),
                    "GET /?pairSearch=%ZZ HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n");
            assertTrue(badEnc.startsWith("HTTP/1.1 400"), "malformed URL encoding returns 400: " + firstLine(badEnc));

            // 11. OWASP A04 Request body on GET -> 413
            String rawBodyOnGet = sendRawHttp("127.0.0.1", server.getPort(),
                    "GET / HTTP/1.1\r\nHost: localhost\r\nContent-Length: 5\r\nConnection: close\r\n\r\nhello");
            assertTrue(rawBodyOnGet.startsWith("HTTP/1.1 413"), "body on GET returns 413: " + firstLine(rawBodyOnGet));

            // 12. OWASP A04 Rate limiting -> 429 on dedicated low-limit server
            CorpusHttpServer strictServer = new CorpusHttpServer("127.0.0.1", 0, ds, null, new RateLimiter(2, 60_000L), false);
            strictServer.start();
            try {
                String strictBase = "http://127.0.0.1:" + strictServer.getPort();
                assertEquals(200, client.send(HttpRequest.newBuilder(URI.create(strictBase + "/")).GET().build(),
                        HttpResponse.BodyHandlers.ofString()).statusCode(), "rate limit 1");
                assertEquals(200, client.send(HttpRequest.newBuilder(URI.create(strictBase + "/")).GET().build(),
                        HttpResponse.BodyHandlers.ofString()).statusCode(), "rate limit 2");
                HttpResponse<String> limited = client.send(HttpRequest.newBuilder(URI.create(strictBase + "/")).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertEquals(429, limited.statusCode(), "rate limit 3 returns 429");
                assertTrue(limited.headers().firstValue("Retry-After").isPresent(), "Retry-After header set");
                // /health still returns 200 even while rate-limited
                assertEquals(200, client.send(HttpRequest.newBuilder(URI.create(strictBase + "/health")).GET().build(),
                        HttpResponse.BodyHandlers.ofString()).statusCode(), "/health bypasses rate limit");
            } finally {
                strictServer.stop(0);
            }
        } finally {
            if (server != null) {
                server.stop(0);
            }
            deleteRecursively(tmp);
        }
    }

    private static void testHttpServerUnavailableDatasetReturns503() throws Exception {
        CorpusHttpServer server = new CorpusHttpServer("127.0.0.1", 0, null, "IOException", new RateLimiter(20, 60_000L), true);
        server.start();
        try {
            HttpClient client = HttpClient.newHttpClient();
            String base = "http://127.0.0.1:" + server.getPort();
            HttpResponse<String> health = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/health")).GET().build(),
                    HttpResponse.BodyHandlers.ofString()
            );
            assertEquals(503, health.statusCode(), "/health returns 503 when dataset missing");
            assertTrue(!health.body().contains("IOException"), "no internal exception name leaked");
            assertTrue(health.headers().firstValue("Strict-Transport-Security").isPresent(), "HSTS forced when enableHsts=true");
        } finally {
            server.stop(0);
        }
    }

    private static void assertSecurityHeaders(HttpResponse<?> resp, boolean expectNoStore) {
        assertEquals("nosniff", resp.headers().firstValue("X-Content-Type-Options").orElse(""), "X-Content-Type-Options");
        assertEquals("DENY", resp.headers().firstValue("X-Frame-Options").orElse(""), "X-Frame-Options");
        assertEquals("no-referrer", resp.headers().firstValue("Referrer-Policy").orElse(""), "Referrer-Policy");
        assertEquals("same-origin", resp.headers().firstValue("Cross-Origin-Resource-Policy").orElse(""), "CORP");
        assertEquals("same-origin", resp.headers().firstValue("Cross-Origin-Opener-Policy").orElse(""), "COOP");
        assertEquals("none", resp.headers().firstValue("X-Permitted-Cross-Domain-Policies").orElse(""), "X-Permitted-Cross-Domain-Policies");
        assertTrue(resp.headers().firstValue("Permissions-Policy").isPresent(), "Permissions-Policy present");
        assertTrue(resp.headers().firstValue("Content-Security-Policy").isPresent(), "CSP present");
        if (expectNoStore) {
            assertTrue(resp.headers().firstValue("Cache-Control").orElse("").contains("no-store"), "Cache-Control no-store");
        }
    }

    private static String sendRawHttp(String host, int port, String rawRequest) throws IOException {
        try (Socket socket = new Socket(host, port)) {
            socket.setSoTimeout(3000);
            socket.getOutputStream().write(rawRequest.getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            return new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String firstLine(String text) {
        int idx = text.indexOf('\n');
        return idx >= 0 ? text.substring(0, idx).trim() : text;
    }

    private static void deleteRecursively(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (var walk = Files.walk(root)) {
            walk.sorted((a, b) -> b.compareTo(a)).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                }
            });
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError("Assertion failed: " + msg);
        }
    }

    private static void assertEquals(Object expected, Object actual, String msg) {
        if ((expected == null && actual != null) || (expected != null && !expected.equals(actual))) {
            throw new AssertionError("Assertion failed (" + msg + "): expected=<" + expected + "> actual=<" + actual + ">");
        }
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        MutableClock(Instant initial) {
            this.current = initial;
        }

        void advance(Duration delta) {
            this.current = this.current.plus(delta);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }
}
