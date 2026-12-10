package com.rodrigosambade.formasverbais.web;

import com.rodrigosambade.formasverbais.web.CorpusModels.AlignmentRow;
import com.rodrigosambade.formasverbais.web.CorpusModels.CorpusDataset;
import com.rodrigosambade.formasverbais.web.CorpusModels.VerbPair;
import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Loads verb pairs and alignments from TSV files into an immutable in-memory snapshot.
 * Supports both the modern 6-column alignment format (with explicit INFINITIVE_ES/GL)
 * and the legacy 4-column block format (grouping around FN-FN/Inf markers).
 *
 * Security (OWASP A01, A08): resolves canonical paths inside the configured data directory,
 * enforces maximum file sizes, and never uses native Java deserialization.
 */
public final class CorpusRepository {

    public static final String PAIRS_FILENAME = "verbos_relacionados.tsv";
    public static final String ALIGNMENTS_FILENAME = "alineaciones_completas.tsv";
    private static final long MAX_TSV_BYTES = 128L * 1024L * 1024L; // 128 MiB guard

    private static final Set<String> SIMPLE_TENSES = Set.of(
            "PI-PI", "II-II", "EI-EI", "FI-FI", "TI-TI",
            "PS-PS", "IS-IS", "FS-FS", "IA-IA", "IN-IN"
    );

    private final Path dataDir;
    private final Path fallbackAlignmentsFile;

    public CorpusRepository(Path dataDir) {
        this(dataDir, null);
    }

    public CorpusRepository(Path dataDir, Path fallbackAlignmentsFile) {
        if (dataDir == null) {
            throw new IllegalArgumentException("dataDir must not be null");
        }
        this.dataDir = dataDir.toAbsolutePath().normalize();
        this.fallbackAlignmentsFile = fallbackAlignmentsFile == null
                ? null
                : fallbackAlignmentsFile.toAbsolutePath().normalize();
    }

    public CorpusDataset loadDataset() throws IOException {
        Path canonicalDir = dataDir.toRealPath();
        Path pairsPath = resolveSafeChild(canonicalDir, PAIRS_FILENAME);
        if (!Files.isRegularFile(pairsPath)) {
            throw new IOException("No se encontró " + PAIRS_FILENAME);
        }
        enforceFileSizeLimit(pairsPath);

        Path alignmentsPath = resolveSafeChild(canonicalDir, ALIGNMENTS_FILENAME);
        if (!Files.isRegularFile(alignmentsPath) && fallbackAlignmentsFile != null
                && Files.isRegularFile(fallbackAlignmentsFile)) {
            alignmentsPath = fallbackAlignmentsFile.toRealPath();
        }

        boolean missingAlignments = !Files.isRegularFile(alignmentsPath);
        if (!missingAlignments) {
            enforceFileSizeLimit(alignmentsPath);
        }

        return parseDataset(pairsPath, alignmentsPath, missingAlignments);
    }

    private Path resolveSafeChild(Path canonicalDir, String filename) throws IOException {
        Path candidate = canonicalDir.resolve(filename).normalize();
        if (!candidate.startsWith(canonicalDir)) {
            throw new IOException("Ruta de archivo fuera del directorio permitido");
        }
        if (Files.exists(candidate)) {
            Path real = candidate.toRealPath();
            if (!real.startsWith(canonicalDir)) {
                throw new IOException("Enlace simbólico fuera del directorio permitido");
            }
            return real;
        }
        return candidate;
    }

    private void enforceFileSizeLimit(Path file) throws IOException {
        long size = Files.size(file);
        if (size > MAX_TSV_BYTES) {
            throw new IOException("El archivo de corpus supera el tamaño máximo permitido");
        }
    }

    private CorpusDataset parseDataset(Path pairsPath, Path alignmentsPath, boolean missingAlignments)
            throws IOException {
        Map<String, PairAggregate> pairAggregates = new HashMap<>();
        List<AlignmentRow> alignments = new ArrayList<>();
        Set<String> tenseSet = new HashSet<>();
        Set<String> personSet = new HashSet<>();

        if (!missingAlignments) {
            parseAlignments(alignmentsPath, alignments, pairAggregates, tenseSet, personSet);
        }

        List<VerbPair> pairs = parsePairs(pairsPath, pairAggregates);

        List<String> tenseOptions = new ArrayList<>(tenseSet);
        tenseOptions.sort(TextNormalizer::compareNormalized);

        List<String> personOptions = new ArrayList<>(personSet);
        personOptions.sort(TextNormalizer::compareNormalized);

        return new CorpusDataset(
                List.copyOf(pairs),
                List.copyOf(alignments),
                List.copyOf(tenseOptions),
                List.copyOf(personOptions),
                Set.copyOf(tenseSet),
                Set.copyOf(personSet),
                missingAlignments
        );
    }

    private void parseAlignments(
            Path alignmentsPath,
            List<AlignmentRow> alignments,
            Map<String, PairAggregate> pairAggregates,
            Set<String> tenseSet,
            Set<String> personSet
    ) throws IOException {
        List<RawRow> legacyBlock = new ArrayList<>();
        String[] legacyPair = new String[] { "", "" };

        Runnable flushLegacyBlock = () -> {
            if (!legacyPair[0].isEmpty() && !legacyPair[1].isEmpty()) {
                for (RawRow row : legacyBlock) {
                    appendAlignment(row, legacyPair[0], legacyPair[1], alignments, pairAggregates, tenseSet, personSet);
                }
            }
            legacyBlock.clear();
            legacyPair[0] = "";
            legacyPair[1] = "";
        };

        try (BufferedReader reader = Files.newBufferedReader(alignmentsPath, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                String[] parts = trimmed.split("\t", -1);
                if (parts.length < 4) {
                    continue;
                }
                String formEs = parts[0].trim();
                String formGl = parts[1].trim();
                String tense = parts[2].trim();
                String person = parts[3].trim();
                if (formEs.isEmpty() || formGl.isEmpty() || tense.isEmpty() || person.isEmpty()) {
                    continue;
                }
                RawRow row = new RawRow(formEs, formGl, tense, person);

                if (parts.length >= 6) {
                    String pairEs = parts[4].trim();
                    String pairGl = parts[5].trim();
                    if (!pairEs.isEmpty() && !pairGl.isEmpty()) {
                        flushLegacyBlock.run();
                        appendAlignment(row, pairEs, pairGl, alignments, pairAggregates, tenseSet, personSet);
                        continue;
                    }
                }

                if ("PAIR_ONLY".equals(tense)) {
                    flushLegacyBlock.run();
                    appendAlignment(row, formEs, formGl, alignments, pairAggregates, tenseSet, personSet);
                    continue;
                }

                if (!legacyPair[0].isEmpty() && SIMPLE_TENSES.contains(tense)) {
                    flushLegacyBlock.run();
                }

                legacyBlock.add(row);
                if ("FN-FN".equals(tense) && "Inf".equals(person)) {
                    legacyPair[0] = formEs;
                    legacyPair[1] = formGl;
                }
            }
        }
        flushLegacyBlock.run();
    }

    private void appendAlignment(
            RawRow row,
            String pairEs,
            String pairGl,
            List<AlignmentRow> alignments,
            Map<String, PairAggregate> pairAggregates,
            Set<String> tenseSet,
            Set<String> personSet
    ) {
        String pairEsNorm = TextNormalizer.normalize(pairEs);
        String pairGlNorm = TextNormalizer.normalize(pairGl);
        String esNorm = TextNormalizer.normalize(row.es);
        String glNorm = TextNormalizer.normalize(row.gl);
        String tenseNorm = TextNormalizer.normalize(row.tense);
        String personNorm = TextNormalizer.normalize(row.person);
        String pairKey = pairEsNorm + "|" + pairGlNorm;
        String searchBlob = esNorm + " " + glNorm + " " + tenseNorm + " " + personNorm + " " + pairEsNorm + " " + pairGlNorm;
        alignments.add(new AlignmentRow(
                row.es,
                row.gl,
                row.tense,
                row.person,
                pairEs,
                pairGl,
                esNorm,
                glNorm,
                tenseNorm,
                personNorm,
                pairEsNorm,
                pairGlNorm,
                pairKey,
                searchBlob
        ));
        tenseSet.add(row.tense);
        personSet.add(row.person);

        PairAggregate agg = pairAggregates.computeIfAbsent(pairKey, k -> new PairAggregate());
        agg.count++;
        agg.addSearchPart(row.es);
        agg.addSearchPart(row.gl);
        agg.addSearchPart(row.tense);
        agg.addSearchPart(row.person);
    }

    private List<VerbPair> parsePairs(Path pairsPath, Map<String, PairAggregate> pairAggregates)
            throws IOException {
        List<VerbPair> pairs = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        try (BufferedReader reader = Files.newBufferedReader(pairsPath, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                String[] parts = trimmed.split("\t", -1);
                if (parts.length < 2) {
                    continue;
                }
                String es = parts[0].trim();
                String gl = parts[1].trim();
                if (es.isEmpty() || gl.isEmpty()) {
                    continue;
                }
                String esNorm = TextNormalizer.normalize(es);
                String glNorm = TextNormalizer.normalize(gl);
                String key = esNorm + "|" + glNorm;
                if (!seen.add(key)) {
                    continue;
                }
                PairAggregate agg = pairAggregates.get(key);
                int count = agg == null ? 0 : agg.count;
                String blobInput = agg == null
                        ? es + " " + gl
                        : es + " " + gl + " " + agg.searchParts;
                pairs.add(new VerbPair(key, es, gl, esNorm, glNorm, count, TextNormalizer.normalize(blobInput)));
            }
        }
        return pairs;
    }

    private record RawRow(String es, String gl, String tense, String person) {
    }

    private static final class PairAggregate {
        int count = 0;
        final StringBuilder searchParts = new StringBuilder();

        void addSearchPart(String part) {
            if (part != null && !part.isEmpty()) {
                if (searchParts.length() > 0) {
                    searchParts.append(' ');
                }
                searchParts.append(part);
            }
        }
    }
}
