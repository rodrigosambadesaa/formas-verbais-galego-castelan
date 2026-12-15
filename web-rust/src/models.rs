use std::collections::HashSet;

#[derive(Debug, Clone)]
pub struct VerbPair {
    pub key: String,
    pub es: String,
    pub gl: String,
    pub es_norm: String,
    pub gl_norm: String,
    pub alignment_count: usize,
    pub search_blob: String,
}

#[derive(Debug, Clone)]
pub struct AlignmentRow {
    pub es: String,
    pub gl: String,
    pub tense: String,
    pub person: String,
    pub pair_es: String,
    pub pair_gl: String,
    pub es_norm: String,
    pub gl_norm: String,
    pub tense_norm: String,
    pub person_norm: String,
    pub pair_es_norm: String,
    pub pair_gl_norm: String,
    pub pair_key: String,
    pub search_blob: String,
}

#[derive(Debug)]
pub struct CorpusDataset {
    pub pairs: Vec<VerbPair>,
    pub alignments: Vec<AlignmentRow>,
    pub tense_options: Vec<String>,
    pub person_options: Vec<String>,
    pub valid_tenses: HashSet<String>,
    pub valid_persons: HashSet<String>,
    pub missing_alignments: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum PairSortField {
    Es,
    Gl,
    AlignmentCount,
}

impl PairSortField {
    pub fn from_param(raw: Option<&str>) -> Self {
        match raw {
            Some("gl") => Self::Gl,
            Some("alignmentCount") => Self::AlignmentCount,
            _ => Self::Es,
        }
    }

    pub fn param_value(self) -> &'static str {
        match self {
            Self::Es => "es",
            Self::Gl => "gl",
            Self::AlignmentCount => "alignmentCount",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AlignmentSortField {
    PairEs,
    PairGl,
    Es,
    Gl,
    Tense,
    Person,
}

impl AlignmentSortField {
    pub fn from_param(raw: Option<&str>) -> Self {
        match raw {
            Some("pairGl") => Self::PairGl,
            Some("es") => Self::Es,
            Some("gl") => Self::Gl,
            Some("tense") => Self::Tense,
            Some("person") => Self::Person,
            _ => Self::PairEs,
        }
    }

    pub fn param_value(self) -> &'static str {
        match self {
            Self::PairEs => "pairEs",
            Self::PairGl => "pairGl",
            Self::Es => "es",
            Self::Gl => "gl",
            Self::Tense => "tense",
            Self::Person => "person",
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SortDirection {
    Asc,
    Desc,
}

impl SortDirection {
    pub fn from_param(raw: Option<&str>) -> Self {
        match raw {
            Some("desc") => Self::Desc,
            _ => Self::Asc,
        }
    }

    pub fn param_value(self) -> &'static str {
        match self {
            Self::Asc => "asc",
            Self::Desc => "desc",
        }
    }
}

#[derive(Debug, Clone)]
pub struct QueryParams {
    pub pair_search: String,
    pub alignment_search: String,
    pub tense: String,
    pub person: String,
    pub selected_pair_key: String,
    pub pair_sort_field: PairSortField,
    pub pair_sort_direction: SortDirection,
    pub alignment_sort_field: AlignmentSortField,
    pub alignment_sort_direction: SortDirection,
    pub limit: usize,
}

#[derive(Debug)]
pub struct QueryResult<'a> {
    pub total_pairs_in_corpus: usize,
    pub total_alignments_in_corpus: usize,
    pub total_matching_pairs: usize,
    pub visible_pairs: Vec<&'a VerbPair>,
    pub hidden_pair_count: usize,
    pub selected_pair: Option<&'a VerbPair>,
    pub total_matching_alignments: usize,
    pub visible_alignments: Vec<&'a AlignmentRow>,
    pub hidden_alignment_count: usize,
    pub tense_options: &'a [String],
    pub person_options: &'a [String],
    pub missing_alignments: bool,
}
