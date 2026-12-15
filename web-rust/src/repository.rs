use crate::models::{AlignmentRow, CorpusDataset, VerbPair};
use crate::normalize::normalize_text;
use std::collections::{HashMap, HashSet};
use std::fs::{self, File};
use std::io::{self, BufRead, BufReader};
use std::path::{Path, PathBuf};

pub const PAIRS_FILENAME: &str = "verbos_relacionados.tsv";
pub const ALIGNMENTS_FILENAME: &str = "alineaciones_completas.tsv";
const MAX_TSV_BYTES: u64 = 128 * 1024 * 1024; // 128 MiB guard

const SIMPLE_TENSES: &[&str] = &[
    "PI-PI", "II-II", "EI-EI", "FI-FI", "TI-TI", "PS-PS", "IS-IS", "FS-FS", "IA-IA", "IN-IN",
];

struct PairAggregate {
    count: usize,
    tokens: HashSet<String>,
}

struct RawRow {
    es: String,
    gl: String,
    tense: String,
    person: String,
}

/// Loads verb pairs and alignments from validated canonical paths into an immutable dataset.
pub fn load_dataset(
    data_dir: &Path,
    fallback_alignments: Option<&Path>,
) -> io::Result<CorpusDataset> {
    let canonical_dir = fs::canonicalize(data_dir)?;
    let pairs_path = resolve_safe_child(&canonical_dir, PAIRS_FILENAME)?;
    if !pairs_path.is_file() {
        return Err(io::Error::new(
            io::ErrorKind::NotFound,
            "No se encontró verbos_relacionados.tsv",
        ));
    }
    enforce_file_size_limit(&pairs_path)?;

    let mut alignments_path = resolve_safe_child(&canonical_dir, ALIGNMENTS_FILENAME)?;
    if !alignments_path.is_file() {
        if let Some(fallback) = fallback_alignments {
            if fallback.is_file() {
                alignments_path = fs::canonicalize(fallback)?;
            }
        }
    }

    let missing_alignments = !alignments_path.is_file();
    if !missing_alignments {
        enforce_file_size_limit(&alignments_path)?;
    }

    parse_dataset(&pairs_path, &alignments_path, missing_alignments)
}

fn resolve_safe_child(canonical_dir: &Path, filename: &str) -> io::Result<PathBuf> {
    let candidate = canonical_dir.join(filename);
    if candidate.exists() {
        let real = fs::canonicalize(&candidate)?;
        if !real.starts_with(canonical_dir) {
            return Err(io::Error::new(
                io::ErrorKind::PermissionDenied,
                "Enlace simbólico fuera del directorio permitido",
            ));
        }
        return Ok(real);
    }
    if !candidate.starts_with(canonical_dir) {
        return Err(io::Error::new(
            io::ErrorKind::PermissionDenied,
            "Ruta fuera del directorio permitido",
        ));
    }
    Ok(candidate)
}

fn enforce_file_size_limit(path: &Path) -> io::Result<()> {
    let meta = fs::metadata(path)?;
    if meta.len() > MAX_TSV_BYTES {
        return Err(io::Error::new(
            io::ErrorKind::InvalidData,
            "El archivo de corpus supera el tamaño máximo permitido",
        ));
    }
    Ok(())
}

fn parse_dataset(
    pairs_path: &Path,
    alignments_path: &Path,
    missing_alignments: bool,
) -> io::Result<CorpusDataset> {
    let mut pair_aggregates: HashMap<String, PairAggregate> = HashMap::new();
    let mut alignments: Vec<AlignmentRow> = Vec::new();
    let mut tense_set: HashSet<String> = HashSet::new();
    let mut person_set: HashSet<String> = HashSet::new();

    if !missing_alignments {
        parse_alignments(
            alignments_path,
            &mut alignments,
            &mut pair_aggregates,
            &mut tense_set,
            &mut person_set,
        )?;
    }

    let pairs = parse_pairs(pairs_path, &pair_aggregates)?;

    let mut tense_options: Vec<String> = tense_set.iter().cloned().collect();
    tense_options.sort_by(|a, b| normalize_text(a).cmp(&normalize_text(b)));

    let mut person_options: Vec<String> = person_set.iter().cloned().collect();
    person_options.sort_by(|a, b| normalize_text(a).cmp(&normalize_text(b)));

    Ok(CorpusDataset {
        pairs,
        alignments,
        tense_options,
        person_options,
        valid_tenses: tense_set,
        valid_persons: person_set,
        missing_alignments,
    })
}

fn parse_alignments(
    path: &Path,
    alignments: &mut Vec<AlignmentRow>,
    pair_aggregates: &mut HashMap<String, PairAggregate>,
    tense_set: &mut HashSet<String>,
    person_set: &mut HashSet<String>,
) -> io::Result<()> {
    let file = File::open(path)?;
    let reader = BufReader::with_capacity(64 * 1024, file);

    let mut legacy_block: Vec<RawRow> = Vec::new();
    let mut legacy_pair_es = String::new();
    let mut legacy_pair_gl = String::new();

    for line_res in reader.lines() {
        let line = line_res?;
        let trimmed = line.trim();
        if trimmed.is_empty() {
            continue;
        }
        let parts: Vec<&str> = trimmed.split('\t').collect();
        if parts.len() < 4 {
            continue;
        }
        let form_es = parts[0].trim();
        let form_gl = parts[1].trim();
        let tense = parts[2].trim();
        let person = parts[3].trim();
        if form_es.is_empty() || form_gl.is_empty() || tense.is_empty() || person.is_empty() {
            continue;
        }

        let row = RawRow {
            es: form_es.to_string(),
            gl: form_gl.to_string(),
            tense: tense.to_string(),
            person: person.to_string(),
        };

        if parts.len() >= 6 {
            let pair_es = parts[4].trim();
            let pair_gl = parts[5].trim();
            if !pair_es.is_empty() && !pair_gl.is_empty() {
                flush_legacy_block(
                    &mut legacy_block,
                    &mut legacy_pair_es,
                    &mut legacy_pair_gl,
                    alignments,
                    pair_aggregates,
                    tense_set,
                    person_set,
                );
                append_alignment(
                    row,
                    pair_es,
                    pair_gl,
                    alignments,
                    pair_aggregates,
                    tense_set,
                    person_set,
                );
                continue;
            }
        }

        if row.tense == "PAIR_ONLY" {
            flush_legacy_block(
                &mut legacy_block,
                &mut legacy_pair_es,
                &mut legacy_pair_gl,
                alignments,
                pair_aggregates,
                tense_set,
                person_set,
            );
            let pair_es = row.es.clone();
            let pair_gl = row.gl.clone();
            append_alignment(
                row,
                &pair_es,
                &pair_gl,
                alignments,
                pair_aggregates,
                tense_set,
                person_set,
            );
            continue;
        }

        if !legacy_pair_es.is_empty() && SIMPLE_TENSES.contains(&row.tense.as_str()) {
            flush_legacy_block(
                &mut legacy_block,
                &mut legacy_pair_es,
                &mut legacy_pair_gl,
                alignments,
                pair_aggregates,
                tense_set,
                person_set,
            );
        }

        let is_inf_marker = row.tense == "FN-FN" && row.person == "Inf";
        if is_inf_marker {
            legacy_pair_es = row.es.clone();
            legacy_pair_gl = row.gl.clone();
        }
        legacy_block.push(row);
    }

    flush_legacy_block(
        &mut legacy_block,
        &mut legacy_pair_es,
        &mut legacy_pair_gl,
        alignments,
        pair_aggregates,
        tense_set,
        person_set,
    );
    Ok(())
}

fn flush_legacy_block(
    legacy_block: &mut Vec<RawRow>,
    legacy_pair_es: &mut String,
    legacy_pair_gl: &mut String,
    alignments: &mut Vec<AlignmentRow>,
    pair_aggregates: &mut HashMap<String, PairAggregate>,
    tense_set: &mut HashSet<String>,
    person_set: &mut HashSet<String>,
) {
    if !legacy_pair_es.is_empty() && !legacy_pair_gl.is_empty() {
        for row in legacy_block.drain(..) {
            append_alignment(
                row,
                legacy_pair_es,
                legacy_pair_gl,
                alignments,
                pair_aggregates,
                tense_set,
                person_set,
            );
        }
    } else {
        legacy_block.clear();
    }
    legacy_pair_es.clear();
    legacy_pair_gl.clear();
}

fn append_alignment(
    row: RawRow,
    pair_es: &str,
    pair_gl: &str,
    alignments: &mut Vec<AlignmentRow>,
    pair_aggregates: &mut HashMap<String, PairAggregate>,
    tense_set: &mut HashSet<String>,
    person_set: &mut HashSet<String>,
) {
    let pair_es_norm = normalize_text(pair_es);
    let pair_gl_norm = normalize_text(pair_gl);
    let es_norm = normalize_text(&row.es);
    let gl_norm = normalize_text(&row.gl);
    let tense_norm = normalize_text(&row.tense);
    let person_norm = normalize_text(&row.person);
    let pair_key = format!("{pair_es_norm}|{pair_gl_norm}");
    let search_blob =
        format!("{es_norm} {gl_norm} {tense_norm} {person_norm} {pair_es_norm} {pair_gl_norm}");

    tense_set.insert(row.tense.clone());
    person_set.insert(row.person.clone());

    let agg = pair_aggregates
        .entry(pair_key.clone())
        .or_insert_with(|| PairAggregate {
            count: 0,
            tokens: HashSet::new(),
        });
    agg.count += 1;
    agg.tokens.insert(es_norm.clone());
    agg.tokens.insert(gl_norm.clone());
    agg.tokens.insert(tense_norm.clone());
    agg.tokens.insert(person_norm.clone());

    alignments.push(AlignmentRow {
        es: row.es,
        gl: row.gl,
        tense: row.tense,
        person: row.person,
        pair_es: pair_es.to_string(),
        pair_gl: pair_gl.to_string(),
        es_norm,
        gl_norm,
        tense_norm,
        person_norm,
        pair_es_norm,
        pair_gl_norm,
        pair_key,
        search_blob,
    });
}

fn parse_pairs(
    path: &Path,
    pair_aggregates: &HashMap<String, PairAggregate>,
) -> io::Result<Vec<VerbPair>> {
    let file = File::open(path)?;
    let reader = BufReader::with_capacity(64 * 1024, file);
    let mut pairs = Vec::new();
    let mut seen: HashSet<String> = HashSet::new();

    for line_res in reader.lines() {
        let line = line_res?;
        let trimmed = line.trim();
        if trimmed.is_empty() {
            continue;
        }
        let mut parts = trimmed.split('\t');
        let Some(es_raw) = parts.next() else { continue };
        let Some(gl_raw) = parts.next() else { continue };
        let es = es_raw.trim();
        let gl = gl_raw.trim();
        if es.is_empty() || gl.is_empty() {
            continue;
        }

        let es_norm = normalize_text(es);
        let gl_norm = normalize_text(gl);
        let key = format!("{es_norm}|{gl_norm}");
        if !seen.insert(key.clone()) {
            continue;
        }

        let (alignment_count, search_blob) = match pair_aggregates.get(&key) {
            Some(agg) => {
                let mut blob = String::with_capacity(es_norm.len() + gl_norm.len() + agg.tokens.len() * 12);
                blob.push_str(&es_norm);
                blob.push(' ');
                blob.push_str(&gl_norm);
                for token in &agg.tokens {
                    blob.push(' ');
                    blob.push_str(token);
                }
                (agg.count, blob)
            }
            None => (0, format!("{es_norm} {gl_norm}")),
        };

        pairs.push(VerbPair {
            key,
            es: es.to_string(),
            gl: gl.to_string(),
            es_norm,
            gl_norm,
            alignment_count,
            search_blob,
        });
    }

    Ok(pairs)
}
