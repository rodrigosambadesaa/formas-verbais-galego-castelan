<?php

declare(strict_types=1);

namespace VerbosEsGl;

final class CorpusRepository
{
    private const CACHE_VERSION = 4;
    public const MAX_VISIBLE_PAIRS = 300;
    public const MAX_VISIBLE_ALIGNMENTS = 300;

    // Column indices inside the pre-normalized streaming alignments index file:
    private const COL_ES = 0;
    private const COL_GL = 1;
    private const COL_TENSE = 2;
    private const COL_PERSON = 3;
    private const COL_PAIR_ES = 4;
    private const COL_PAIR_GL = 5;
    private const COL_ES_NORM = 6;
    private const COL_GL_NORM = 7;
    private const COL_TENSE_NORM = 8;
    private const COL_PERSON_NORM = 9;
    private const COL_PAIR_ES_NORM = 10;
    private const COL_PAIR_GL_NORM = 11;
    private const COL_PAIR_KEY = 12;
    private const COL_SEARCH_BLOB = 13;

    private string $dataDir;
    private string $cacheDir;

    public function __construct(?string $dataDir = null, ?string $cacheDir = null)
    {
        $this->dataDir = $dataDir
            ?? ($_ENV['CORPUS_DATA_DIR'] ?? dirname(__DIR__) . '/../web-angular/src/assets/data');
        $this->cacheDir = $cacheDir ?? dirname(__DIR__) . '/storage/cache';
    }

    /**
     * Ensures the pre-normalized flat streaming index and compact metadata cache exist
     * and returns the lightweight index descriptor (peak RAM ~10-20 MB instead of >500 MB).
     *
     * @return array{
     *   pairs: list<array{key:string, es:string, gl:string, esNorm:string, glNorm:string, alignmentCount:int, searchBlob:string}>,
     *   totalPairs: int,
     *   totalAlignments: int,
     *   tenseOptions: list<string>,
     *   personOptions: list<string>,
     *   missingAlignments: bool,
     *   indexPath: ?string
     * }
     */
    public function getDataset(): array
    {
        $pairsPath = $this->dataDir . '/verbos_relacionados.tsv';
        $alignmentsPath = $this->dataDir . '/alineaciones_completas.tsv';

        if (!is_file($pairsPath)) {
            throw new \RuntimeException('No se encontró verbos_relacionados.tsv');
        }

        $hasAlignments = is_file($alignmentsPath);
        $cacheKey = md5(json_encode([
            self::CACHE_VERSION,
            $pairsPath,
            filemtime($pairsPath),
            filesize($pairsPath),
            $alignmentsPath,
            $hasAlignments ? filemtime($alignmentsPath) : null,
            $hasAlignments ? filesize($alignmentsPath) : null,
        ], JSON_THROW_ON_ERROR));

        $metaFile = $this->cacheDir . '/corpus-' . $cacheKey . '.meta.json';
        $indexFile = $this->cacheDir . '/corpus-' . $cacheKey . '.alignments.idx';

        if (is_file($metaFile) && (!$hasAlignments || is_file($indexFile))) {
            $decoded = json_decode((string) file_get_contents($metaFile), true);
            if (is_array($decoded) && isset($decoded['pairs'])) {
                $decoded['indexPath'] = $hasAlignments ? $indexFile : null;
                return $decoded;
            }
        }

        if (!is_dir($this->cacheDir)) {
            mkdir($this->cacheDir, 0775, true);
        }

        return $this->buildStreamingIndex($pairsPath, $alignmentsPath, $metaFile, $indexFile);
    }

    /**
     * Executes filtering and bounded O(N log K) top-K selection over precomputed normalized keys
     * by streaming the flat alignment index line-by-line (constant memory, no unserialize overhead).
     *
     * @param array<string, mixed> $dataset
     * @return array{
     *   matchingPairCount: int,
     *   visiblePairs: list<array<string, mixed>>,
     *   hiddenPairCount: int,
     *   selectedPair: ?array<string, mixed>,
     *   matchingAlignmentCount: int,
     *   visibleAlignments: list<array<string, mixed>>,
     *   hiddenAlignmentCount: int
     * }
     */
    public function query(
        array $dataset,
        string $pairSearch,
        string $alignmentSearch,
        string $selectedTense,
        string $selectedPerson,
        string $selectedPairKey,
        string $pairSortField,
        string $pairSortDirection,
        string $alignmentSortField,
        string $alignmentSortDirection,
        int $maxPairs = self::MAX_VISIBLE_PAIRS,
        int $maxRows = self::MAX_VISIBLE_ALIGNMENTS,
    ): array {
        $pairTerms = $this->searchTerms($pairSearch);
        $pairCmp = $this->pairComparator($pairSortField, $pairSortDirection);

        $pairHeap = [];
        $pairHeapSize = 0;
        $matchingPairCount = 0;
        $selectedPair = null;

        foreach ($dataset['pairs'] as $pair) {
            if ($selectedPairKey !== '' && $selectedPair === null && $pair['key'] === $selectedPairKey) {
                $selectedPair = $pair;
            }

            if ($pairTerms !== []) {
                $matched = true;
                foreach ($pairTerms as $term) {
                    if (!str_contains($pair['searchBlob'], $term)) {
                        $matched = false;
                        break;
                    }
                }
                if (!$matched) {
                    continue;
                }
            }

            $matchingPairCount++;
            $this->heapOffer($pairHeap, $pairHeapSize, $maxPairs, $pair, $pairCmp);
        }

        usort($pairHeap, $pairCmp);
        $visiblePairs = $pairHeap;
        $hiddenPairCount = max($matchingPairCount - count($visiblePairs), 0);

        $alignmentTerms = $this->searchTerms($alignmentSearch);
        $filterTense = $selectedTense !== 'ALL';
        $filterPerson = $selectedPerson !== 'ALL';
        $selectedKey = $selectedPair !== null ? $selectedPair['key'] : null;

        $alignCmp = $this->alignmentTupleComparator($alignmentSortField, $alignmentSortDirection);
        $alignHeap = [];
        $alignHeapSize = 0;
        $matchingAlignmentCount = 0;

        $indexPath = $dataset['indexPath'] ?? null;
        if (is_string($indexPath) && is_file($indexPath)) {
            $handle = fopen($indexPath, 'rb');
            if ($handle !== false) {
                while (($line = fgets($handle)) !== false) {
                    $cols = explode("\t", rtrim($line, "\r\n"));
                    if (count($cols) < 14) {
                        continue;
                    }
                    if ($filterTense && $cols[self::COL_TENSE] !== $selectedTense) {
                        continue;
                    }
                    if ($filterPerson && $cols[self::COL_PERSON] !== $selectedPerson) {
                        continue;
                    }
                    if ($selectedKey !== null && $cols[self::COL_PAIR_KEY] !== $selectedKey) {
                        continue;
                    }
                    if ($alignmentTerms !== []) {
                        $blob = $cols[self::COL_SEARCH_BLOB];
                        $matched = true;
                        foreach ($alignmentTerms as $term) {
                            if (!str_contains($blob, $term)) {
                                $matched = false;
                                break;
                            }
                        }
                        if (!$matched) {
                            continue;
                        }
                    }

                    $matchingAlignmentCount++;
                    $this->heapOffer($alignHeap, $alignHeapSize, $maxRows, $cols, $alignCmp);
                }
                fclose($handle);
            }
        }

        usort($alignHeap, $alignCmp);
        $visibleAlignments = [];
        foreach ($alignHeap as $cols) {
            $visibleAlignments[] = [
                'es' => $cols[self::COL_ES],
                'gl' => $cols[self::COL_GL],
                'tense' => $cols[self::COL_TENSE],
                'person' => $cols[self::COL_PERSON],
                'pairEs' => $cols[self::COL_PAIR_ES],
                'pairGl' => $cols[self::COL_PAIR_GL],
                'pairKey' => $cols[self::COL_PAIR_KEY],
            ];
        }
        $hiddenAlignmentCount = max($matchingAlignmentCount - count($visibleAlignments), 0);

        return [
            'matchingPairCount' => $matchingPairCount,
            'visiblePairs' => $visiblePairs,
            'hiddenPairCount' => $hiddenPairCount,
            'selectedPair' => $selectedPair,
            'matchingAlignmentCount' => $matchingAlignmentCount,
            'visibleAlignments' => $visibleAlignments,
            'hiddenAlignmentCount' => $hiddenAlignmentCount,
        ];
    }

    /**
     * Maintains a bounded binary max-heap of size <= $limit under $cmp (keeps the smallest $limit items).
     *
     * @param array<int, array<int|string, mixed>> $heap
     * @param callable(array<int|string, mixed>, array<int|string, mixed>): int $cmp
     */
    private function heapOffer(array &$heap, int &$size, int $limit, array $item, callable $cmp): void
    {
        if ($limit <= 0) {
            return;
        }

        if ($size < $limit) {
            $i = $size++;
            $heap[$i] = $item;
            while ($i > 0) {
                $parent = ($i - 1) >> 1;
                if ($cmp($heap[$i], $heap[$parent]) > 0) {
                    $tmp = $heap[$i];
                    $heap[$i] = $heap[$parent];
                    $heap[$parent] = $tmp;
                    $i = $parent;
                } else {
                    break;
                }
            }
            return;
        }

        if ($cmp($item, $heap[0]) >= 0) {
            return;
        }

        $heap[0] = $item;
        $i = 0;
        while (true) {
            $left = ($i << 1) + 1;
            if ($left >= $size) {
                break;
            }
            $largest = $left;
            $right = $left + 1;
            if ($right < $size && $cmp($heap[$right], $heap[$left]) > 0) {
                $largest = $right;
            }
            if ($cmp($heap[$largest], $heap[$i]) > 0) {
                $tmp = $heap[$i];
                $heap[$i] = $heap[$largest];
                $heap[$largest] = $tmp;
                $i = $largest;
            } else {
                break;
            }
        }
    }

    /**
     * @return callable(array<string, mixed>, array<string, mixed>): int
     */
    private function pairComparator(string $field, string $direction): callable
    {
        $factor = $direction === 'asc' ? 1 : -1;
        if ($field === 'alignmentCount') {
            return static function (array $a, array $b) use ($factor): int {
                $diff = ($a['alignmentCount'] <=> $b['alignmentCount']) * $factor;
                if ($diff !== 0) {
                    return $diff;
                }
                return strcmp($a['esNorm'], $b['esNorm']) ?: strcmp($a['glNorm'], $b['glNorm']);
            };
        }

        $normKey = $field === 'gl' ? 'glNorm' : 'esNorm';
        return static function (array $a, array $b) use ($normKey, $factor): int {
            $diff = strcmp($a[$normKey], $b[$normKey]) * $factor;
            if ($diff !== 0) {
                return $diff;
            }
            return strcmp($a['esNorm'], $b['esNorm']) ?: strcmp($a['glNorm'], $b['glNorm']);
        };
    }

    /**
     * @return callable(array<int, string>, array<int, string>): int
     */
    private function alignmentTupleComparator(string $field, string $direction): callable
    {
        $factor = $direction === 'asc' ? 1 : -1;
        $col = match ($field) {
            'pairGl' => self::COL_PAIR_GL_NORM,
            'es' => self::COL_ES_NORM,
            'gl' => self::COL_GL_NORM,
            'tense' => self::COL_TENSE_NORM,
            'person' => self::COL_PERSON_NORM,
            default => self::COL_PAIR_ES_NORM,
        };

        return static function (array $a, array $b) use ($col, $factor): int {
            $diff = strcmp($a[$col], $b[$col]) * $factor;
            if ($diff !== 0) {
                return $diff;
            }
            return strcmp($a[self::COL_PAIR_ES_NORM], $b[self::COL_PAIR_ES_NORM])
                ?: strcmp($a[self::COL_PAIR_GL_NORM], $b[self::COL_PAIR_GL_NORM])
                ?: strcmp($a[self::COL_TENSE_NORM], $b[self::COL_TENSE_NORM])
                ?: strcmp($a[self::COL_PERSON_NORM], $b[self::COL_PERSON_NORM])
                ?: strcmp($a[self::COL_ES_NORM], $b[self::COL_ES_NORM])
                ?: strcmp($a[self::COL_GL_NORM], $b[self::COL_GL_NORM]);
        };
    }

    /**
     * @return list<string>
     */
    public function searchTerms(string $value): array
    {
        $normalized = $this->normalizeText($value);
        if ($normalized === '') {
            return [];
        }

        return array_values(array_filter(explode(' ', $normalized), static fn (string $t): bool => $t !== ''));
    }

    /**
     * Streams raw TSV files once, writing the flat pre-normalized index directly to disk
     * without retaining 332k alignment rows in memory.
     *
     * @return array<string, mixed>
     */
    private function buildStreamingIndex(
        string $pairsPath,
        string $alignmentsPath,
        string $metaFile,
        string $indexFile,
    ): array {
        $pairAggregates = [];
        $tenseSet = [];
        $personSet = [];
        $totalAlignments = 0;
        $missingAlignments = !is_file($alignmentsPath);

        $tmpIndex = $indexFile . '.' . getmypid() . '.tmp';
        $indexOut = null;

        if (!$missingAlignments) {
            $indexOut = fopen($tmpIndex, 'wb');
            if ($indexOut === false) {
                throw new \RuntimeException('No se pudo crear el índice de alineaciones');
            }
        }

        $appendAlignment = function (array $row, string $pairEs, string $pairGl) use (
            &$pairAggregates,
            &$tenseSet,
            &$personSet,
            &$totalAlignments,
            $indexOut,
        ): void {
            $pairEsNorm = $this->normalizeText($pairEs);
            $pairGlNorm = $this->normalizeText($pairGl);
            $esNorm = $this->normalizeText($row['es']);
            $glNorm = $this->normalizeText($row['gl']);
            $tenseNorm = $this->normalizeText($row['tense']);
            $personNorm = $this->normalizeText($row['person']);
            $pairKey = $pairEsNorm . '|' . $pairGlNorm;
            $searchBlob = $esNorm . ' ' . $glNorm . ' ' . $tenseNorm . ' ' . $personNorm . ' ' . $pairEsNorm . ' ' . $pairGlNorm;

            if ($indexOut !== null) {
                fwrite(
                    $indexOut,
                    $row['es'] . "\t" . $row['gl'] . "\t" . $row['tense'] . "\t" . $row['person'] . "\t"
                    . $pairEs . "\t" . $pairGl . "\t"
                    . $esNorm . "\t" . $glNorm . "\t" . $tenseNorm . "\t" . $personNorm . "\t"
                    . $pairEsNorm . "\t" . $pairGlNorm . "\t"
                    . $pairKey . "\t" . $searchBlob . "\n"
                );
            }

            $totalAlignments++;
            $tenseSet[$row['tense']] = true;
            $personSet[$row['person']] = true;

            if (!isset($pairAggregates[$pairKey])) {
                $pairAggregates[$pairKey] = ['count' => 0, 'tokens' => []];
            }
            $pairAggregates[$pairKey]['count']++;
            $pairAggregates[$pairKey]['tokens'][$esNorm] = true;
            $pairAggregates[$pairKey]['tokens'][$glNorm] = true;
            $pairAggregates[$pairKey]['tokens'][$tenseNorm] = true;
            $pairAggregates[$pairKey]['tokens'][$personNorm] = true;
        };

        $legacyBlock = [];
        $legacyPairEs = '';
        $legacyPairGl = '';
        $flushLegacyBlock = function () use (
            &$legacyBlock,
            &$legacyPairEs,
            &$legacyPairGl,
            $appendAlignment,
        ): void {
            if ($legacyPairEs !== '' && $legacyPairGl !== '') {
                foreach ($legacyBlock as $row) {
                    $appendAlignment($row, $legacyPairEs, $legacyPairGl);
                }
            }

            $legacyBlock = [];
            $legacyPairEs = '';
            $legacyPairGl = '';
        };
        $simpleTenses = array_fill_keys([
            'PI-PI', 'II-II', 'EI-EI', 'FI-FI', 'TI-TI',
            'PS-PS', 'IS-IS', 'FS-FS', 'IA-IA', 'IN-IN',
        ], true);

        if (!$missingAlignments) {
            $handle = fopen($alignmentsPath, 'rb');
            if ($handle === false) {
                if ($indexOut !== null) {
                    fclose($indexOut);
                    @unlink($tmpIndex);
                }
                throw new \RuntimeException('No se pudo abrir alineaciones_completas.tsv');
            }

            while (($line = fgets($handle)) !== false) {
                $line = trim($line);
                if ($line === '') {
                    continue;
                }

                $parts = explode("\t", $line);
                if (count($parts) < 4) {
                    continue;
                }

                [$formEs, $formGl, $tense, $person] = array_map('trim', array_slice($parts, 0, 4));
                $row = ['es' => $formEs, 'gl' => $formGl, 'tense' => $tense, 'person' => $person];

                if (count($parts) >= 6 && trim($parts[4]) !== '' && trim($parts[5]) !== '') {
                    $flushLegacyBlock();
                    $appendAlignment($row, trim($parts[4]), trim($parts[5]));
                    continue;
                }

                if ($tense === 'PAIR_ONLY') {
                    $flushLegacyBlock();
                    $appendAlignment($row, $formEs, $formGl);
                    continue;
                }

                if ($legacyPairEs !== '' && isset($simpleTenses[$tense])) {
                    $flushLegacyBlock();
                }

                $legacyBlock[] = $row;
                if ($tense === 'FN-FN' && $person === 'Inf') {
                    $legacyPairEs = $formEs;
                    $legacyPairGl = $formGl;
                }
            }

            fclose($handle);
            $flushLegacyBlock();
            if ($indexOut !== null) {
                fclose($indexOut);
                rename($tmpIndex, $indexFile);
            }
        }

        $pairs = [];
        $seen = [];
        $handle = fopen($pairsPath, 'rb');
        if ($handle === false) {
            throw new \RuntimeException('No se pudo abrir verbos_relacionados.tsv');
        }

        while (($line = fgets($handle)) !== false) {
            $line = trim($line);
            if ($line === '') {
                continue;
            }

            $parts = explode("\t", $line);
            if (count($parts) < 2) {
                continue;
            }

            $es = trim($parts[0]);
            $gl = trim($parts[1]);
            $esNorm = $this->normalizeText($es);
            $glNorm = $this->normalizeText($gl);
            $key = $esNorm . '|' . $glNorm;

            if (isset($seen[$key])) {
                continue;
            }

            $seen[$key] = true;
            $aggregate = $pairAggregates[$key] ?? ['count' => 0, 'tokens' => []];
            $tokens = array_keys($aggregate['tokens']);
            $partsBlob = $tokens === [] ? '' : ' ' . implode(' ', $tokens);
            $pairs[] = [
                'key' => $key,
                'es' => $es,
                'gl' => $gl,
                'esNorm' => $esNorm,
                'glNorm' => $glNorm,
                'alignmentCount' => $aggregate['count'],
                'searchBlob' => $esNorm . ' ' . $glNorm . $partsBlob,
            ];
        }

        fclose($handle);

        $tenseOptions = array_keys($tenseSet);
        usort($tenseOptions, fn (string $a, string $b): int => $this->compareText($a, $b));

        $personOptions = array_keys($personSet);
        usort($personOptions, fn (string $a, string $b): int => $this->compareText($a, $b));

        $meta = [
            'pairs' => $pairs,
            'totalPairs' => count($pairs),
            'totalAlignments' => $totalAlignments,
            'tenseOptions' => $tenseOptions,
            'personOptions' => $personOptions,
            'missingAlignments' => $missingAlignments,
        ];

        $tmpMeta = $metaFile . '.' . getmypid() . '.tmp';
        file_put_contents($tmpMeta, json_encode($meta, JSON_UNESCAPED_UNICODE | JSON_THROW_ON_ERROR));
        rename($tmpMeta, $metaFile);

        $meta['indexPath'] = $missingAlignments ? null : $indexFile;
        return $meta;
    }

    public function normalizeText(string $value): string
    {
        $value = strtr($value, [
            'á' => 'a', 'à' => 'a', 'ä' => 'a', 'â' => 'a', 'ã' => 'a',
            'Á' => 'a', 'À' => 'a', 'Ä' => 'a', 'Â' => 'a', 'Ã' => 'a',
            'é' => 'e', 'è' => 'e', 'ë' => 'e', 'ê' => 'e',
            'É' => 'e', 'È' => 'e', 'Ë' => 'e', 'Ê' => 'e',
            'í' => 'i', 'ì' => 'i', 'ï' => 'i', 'î' => 'i',
            'Í' => 'i', 'Ì' => 'i', 'Ï' => 'i', 'Î' => 'i',
            'ó' => 'o', 'ò' => 'o', 'ö' => 'o', 'ô' => 'o', 'õ' => 'o',
            'Ó' => 'o', 'Ò' => 'o', 'Ö' => 'o', 'Ô' => 'o', 'Õ' => 'o',
            'ú' => 'u', 'ù' => 'u', 'ü' => 'u', 'û' => 'u',
            'Ú' => 'u', 'Ù' => 'u', 'Ü' => 'u', 'Û' => 'u',
        ]);

        $value = preg_replace('/[\x00-\x1F\x7F]/u', ' ', $value) ?? $value;
        $value = preg_replace('/\s+/u', ' ', $value) ?? $value;

        return mb_strtolower(trim($value), 'UTF-8');
    }

    public function buildPairKey(string $es, string $gl): string
    {
        return $this->normalizeText($es) . '|' . $this->normalizeText($gl);
    }

    public function compareText(string $a, string $b): int
    {
        return strcmp($this->normalizeText($a), $this->normalizeText($b));
    }
}
