<?php

declare(strict_types=1);

namespace VerbosEsGl;

final class CorpusRepository
{
    private const CACHE_VERSION = 2;

    private string $dataDir;
    private string $cacheDir;

    public function __construct(?string $dataDir = null, ?string $cacheDir = null)
    {
        $this->dataDir = $dataDir
            ?? ($_ENV['CORPUS_DATA_DIR'] ?? dirname(__DIR__) . '/../web-angular/src/assets/data');
        $this->cacheDir = $cacheDir ?? dirname(__DIR__) . '/storage/cache';
    }

    /**
     * @return array{
     *   pairs: array<int, array{key:string, es:string, gl:string, alignmentCount:int, searchBlob:string}>,
     *   alignments: array<int, array{es:string, gl:string, tense:string, person:string, pairEs:string, pairGl:string, pairKey:string, searchBlob:string}>,
     *   tenseOptions: array<int, string>,
     *   personOptions: array<int, string>,
     *   missingAlignments: bool
     * }
     */
    public function getDataset(): array
    {
        $pairsPath = $this->dataDir . '/verbos_relacionados.tsv';
        $alignmentsPath = $this->dataDir . '/alineaciones_completas.tsv';

        if (!is_file($pairsPath)) {
            throw new \RuntimeException('No se encontró verbos_relacionados.tsv');
        }

        $cacheKey = md5(json_encode([
            self::CACHE_VERSION,
            $pairsPath,
            is_file($pairsPath) ? filemtime($pairsPath) : null,
            is_file($pairsPath) ? filesize($pairsPath) : null,
            $alignmentsPath,
            is_file($alignmentsPath) ? filemtime($alignmentsPath) : null,
            is_file($alignmentsPath) ? filesize($alignmentsPath) : null,
        ], JSON_THROW_ON_ERROR));

        $cacheFile = $this->cacheDir . '/corpus-' . $cacheKey . '.cache';
        if (is_file($cacheFile)) {
            $cached = unserialize((string) file_get_contents($cacheFile), ['allowed_classes' => false]);
            if (is_array($cached)) {
                return $cached;
            }
        }

        $dataset = $this->parseDataset($pairsPath, $alignmentsPath);

        if (!is_dir($this->cacheDir)) {
            mkdir($this->cacheDir, 0777, true);
        }

        file_put_contents($cacheFile, serialize($dataset));

        return $dataset;
    }

    /**
     * @return array{
     *   pairs: array<int, array{key:string, es:string, gl:string, alignmentCount:int, searchBlob:string}>,
     *   alignments: array<int, array{es:string, gl:string, tense:string, person:string, pairEs:string, pairGl:string, pairKey:string, searchBlob:string}>,
     *   tenseOptions: array<int, string>,
     *   personOptions: array<int, string>,
     *   missingAlignments: bool
     * }
     */
    private function parseDataset(string $pairsPath, string $alignmentsPath): array
    {
        $pairAggregates = [];
        $alignments = [];
        $missingAlignments = !is_file($alignmentsPath);

        $appendAlignment = function (array $row, string $pairEs, string $pairGl) use (&$alignments, &$pairAggregates): void {
            $pairKey = $this->buildPairKey($pairEs, $pairGl);
            $alignments[] = [
                'es' => $row['es'],
                'gl' => $row['gl'],
                'tense' => $row['tense'],
                'person' => $row['person'],
                'pairEs' => $pairEs,
                'pairGl' => $pairGl,
                'pairKey' => $pairKey,
                'searchBlob' => $this->normalizeText(
                    implode(' ', [$row['es'], $row['gl'], $row['tense'], $row['person'], $pairEs, $pairGl])
                ),
            ];

            $pairAggregates[$pairKey] ??= ['count' => 0, 'parts' => []];
            $pairAggregates[$pairKey]['count']++;
            array_push(
                $pairAggregates[$pairKey]['parts'],
                $row['es'],
                $row['gl'],
                $row['tense'],
                $row['person'],
            );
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
            $key = $this->buildPairKey($es, $gl);

            if (isset($seen[$key])) {
                continue;
            }

            $seen[$key] = true;
            $aggregate = $pairAggregates[$key] ?? ['count' => 0, 'parts' => []];
            $pairs[] = [
                'key' => $key,
                'es' => $es,
                'gl' => $gl,
                'alignmentCount' => $aggregate['count'],
                'searchBlob' => $this->normalizeText($es . ' ' . $gl . ' ' . implode(' ', $aggregate['parts'])),
            ];
        }

        fclose($handle);

        $tenseOptions = array_values(array_unique(array_column($alignments, 'tense')));
        usort($tenseOptions, fn (string $a, string $b): int => $this->compareText($a, $b));

        $personOptions = array_values(array_unique(array_column($alignments, 'person')));
        usort($personOptions, fn (string $a, string $b): int => $this->compareText($a, $b));

        return [
            'pairs' => $pairs,
            'alignments' => $alignments,
            'tenseOptions' => $tenseOptions,
            'personOptions' => $personOptions,
            'missingAlignments' => $missingAlignments,
        ];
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
