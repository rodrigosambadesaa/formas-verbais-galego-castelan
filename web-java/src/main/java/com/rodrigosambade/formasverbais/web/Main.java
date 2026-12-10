package com.rodrigosambade.formasverbais.web;

import com.rodrigosambade.formasverbais.web.CorpusModels.CorpusDataset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;

/**
 * Application entrypoint for the hardened Java 21 ES-GL verb corpus web interface.
 */
public final class Main {

    private static final String DEFAULT_HOST = "0.0.0.0";
    private static final int DEFAULT_PORT = 8084;
    private static final int DEFAULT_RATE_LIMIT_PER_MIN = 180;

    private Main() {
    }

    public static void main(String[] args) throws Exception {
        String host = envOrDefault("HOST", DEFAULT_HOST);
        int port = parsePositiveInt(System.getenv("PORT"), DEFAULT_PORT, 1, 65535);
        int rateLimitPerMin = parsePositiveInt(
                System.getenv("RATE_LIMIT_PER_MIN"),
                DEFAULT_RATE_LIMIT_PER_MIN,
                10,
                10_000
        );
        boolean enableHsts = "true".equalsIgnoreCase(System.getenv("ENABLE_HSTS"));

        Path dataDir = resolveDataDir();
        Path fallbackAlignments = resolveFallbackAlignments();

        CorpusDataset dataset = null;
        String loadError = null;
        try {
            CorpusRepository repository = new CorpusRepository(dataDir, fallbackAlignments);
            dataset = repository.loadDataset();
            System.out.println("{\"ts\":" + OutputEscaper.jsonString(Instant.now().toString())
                    + ",\"level\":\"INFO\",\"event\":\"corpus_loaded\",\"pairs\":" + dataset.pairs().size()
                    + ",\"alignments\":" + dataset.alignments().size()
                    + ",\"missingAlignments\":" + dataset.missingAlignments()
                    + "}");
        } catch (Exception ex) {
            loadError = ex.getClass().getSimpleName();
            System.err.println("{\"ts\":" + OutputEscaper.jsonString(Instant.now().toString())
                    + ",\"level\":\"ERROR\",\"event\":\"corpus_load_failed\",\"errorType\":"
                    + OutputEscaper.jsonString(loadError)
                    + "}");
        }

        RateLimiter rateLimiter = new RateLimiter(rateLimitPerMin, 60_000L);
        CorpusHttpServer httpServer = new CorpusHttpServer(host, port, dataset, loadError, rateLimiter, enableHsts);
        httpServer.start();

        System.out.println("{\"ts\":" + OutputEscaper.jsonString(Instant.now().toString())
                + ",\"level\":\"INFO\",\"event\":\"server_started\",\"host\":"
                + OutputEscaper.jsonString(host)
                + ",\"port\":" + httpServer.getPort()
                + "}");

        CountDownLatch shutdownLatch = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            httpServer.stop(2);
            shutdownLatch.countDown();
        }, "http-shutdown"));

        shutdownLatch.await();
    }

    private static Path resolveDataDir() {
        String envDir = System.getenv("CORPUS_DATA_DIR");
        if (envDir != null && !envDir.isBlank()) {
            return Path.of(envDir.trim());
        }
        Path angularData = Path.of("..", "web-angular", "src", "assets", "data");
        if (Files.isDirectory(angularData)) {
            return angularData;
        }
        return Path.of("web-angular", "src", "assets", "data");
    }

    private static Path resolveFallbackAlignments() {
        Path parentRoot = Path.of("..", "formas_verbais_es_gl_completo.txt");
        if (Files.isRegularFile(parentRoot)) {
            return parentRoot;
        }
        Path currentRoot = Path.of("formas_verbais_es_gl_completo.txt");
        if (Files.isRegularFile(currentRoot)) {
            return currentRoot;
        }
        return null;
    }

    private static String envOrDefault(String name, String fallback) {
        String val = System.getenv(name);
        return (val == null || val.isBlank()) ? fallback : val.trim();
    }

    private static int parsePositiveInt(String raw, int fallback, int min, int max) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        try {
            int parsed = Integer.parseInt(raw.trim());
            return Math.max(min, Math.min(max, parsed));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }
}
