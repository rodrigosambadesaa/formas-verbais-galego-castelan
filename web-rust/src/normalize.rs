/// Normalizes Spanish/Galician text consistently across all corpus clients:
/// diacritic folding, combining mark stripping, ASCII control-char sanitization,
/// whitespace collapsing, and lowercase conversion.
pub fn normalize_text(value: &str) -> String {
    if value.is_empty() {
        return String::new();
    }

    let mut out = String::with_capacity(value.len());
    let mut prev_space = true;

    for ch in value.chars() {
        // Strip Unicode combining diacritical marks (NFD inputs)
        if ('\u{0300}'..='\u{036F}').contains(&ch) {
            continue;
        }

        // Replace ASCII control chars and whitespace with a single collapsed space
        if ch <= '\x1F' || ch == '\x7F' || ch.is_whitespace() {
            if !prev_space {
                out.push(' ');
                prev_space = true;
            }
            continue;
        }

        prev_space = false;
        let folded = match ch {
            'á' | 'à' | 'ä' | 'â' | 'ã' | 'Á' | 'À' | 'Ä' | 'Â' | 'Ã' => 'a',
            'é' | 'è' | 'ë' | 'ê' | 'É' | 'È' | 'Ë' | 'Ê' => 'e',
            'í' | 'ì' | 'ï' | 'î' | 'Í' | 'Ì' | 'Ï' | 'Î' => 'i',
            'ó' | 'ò' | 'ö' | 'ô' | 'õ' | 'Ó' | 'Ò' | 'Ö' | 'Ô' | 'Õ' => 'o',
            'ú' | 'ù' | 'ü' | 'û' | 'Ú' | 'Ù' | 'Ü' | 'Û' => 'u',
            _ => {
                for lc in ch.to_lowercase() {
                    out.push(lc);
                }
                continue;
            }
        };
        out.push(folded);
    }

    if out.ends_with(' ') {
        out.pop();
    }

    out
}

pub fn strip_control_chars(value: &str) -> String {
    let mut out = String::with_capacity(value.len());
    for ch in value.chars() {
        if ch <= '\x1F' || ch == '\x7F' {
            out.push(' ');
        } else {
            out.push(ch);
        }
    }
    out.trim().to_string()
}

pub fn build_pair_key(es: &str, gl: &str) -> String {
    format!("{}|{}", normalize_text(es), normalize_text(gl))
}

pub fn search_terms(query: &str) -> Vec<String> {
    let normalized = normalize_text(query);
    if normalized.is_empty() {
        return Vec::new();
    }
    normalized
        .split(' ')
        .filter(|t| !t.is_empty())
        .map(str::to_string)
        .collect()
}
