use crate::models::{
    AlignmentRow, AlignmentSortField, CorpusDataset, PairSortField, QueryParams, QueryResult,
    SortDirection, VerbPair,
};
use crate::normalize::search_terms;
use std::cmp::Ordering;
use std::collections::BinaryHeap;

pub const MAX_VISIBLE_PAIRS: usize = 300;
pub const MAX_VISIBLE_ALIGNMENTS: usize = 300;

/// Executes filtering and bounded O(N log K) top-K selection over precomputed normalized keys.
pub fn execute_query<'a>(dataset: &'a CorpusDataset, params: &QueryParams) -> QueryResult<'a> {
    let pair_terms = search_terms(&params.pair_search);
    let pair_cap = MAX_VISIBLE_PAIRS.min(params.limit);
    let mut pair_heap: BinaryHeap<OrderedPair<'a>> = BinaryHeap::with_capacity(pair_cap + 1);
    let mut matching_pairs = 0usize;
    let mut selected_pair: Option<&'a VerbPair> = None;

    for pair in &dataset.pairs {
        if !params.selected_pair_key.is_empty()
            && selected_pair.is_none()
            && pair.key == params.selected_pair_key
        {
            selected_pair = Some(pair);
        }

        if !contains_all_terms(&pair.search_blob, &pair_terms) {
            continue;
        }

        matching_pairs += 1;
        if pair_cap > 0 {
            let candidate = OrderedPair {
                pair,
                field: params.pair_sort_field,
                direction: params.pair_sort_direction,
            };
            if pair_heap.len() < pair_cap {
                pair_heap.push(candidate);
            } else if let Some(worst) = pair_heap.peek() {
                if candidate < *worst {
                    pair_heap.pop();
                    pair_heap.push(candidate);
                }
            }
        }
    }

    let visible_pairs: Vec<&'a VerbPair> = pair_heap
        .into_sorted_vec()
        .into_iter()
        .map(|item| item.pair)
        .collect();
    let hidden_pair_count = matching_pairs.saturating_sub(visible_pairs.len());

    let alignment_terms = search_terms(&params.alignment_search);
    let filter_tense = params.tense != "ALL";
    let filter_person = params.person != "ALL";
    let selected_key = selected_pair.map(|p| p.key.as_str());

    let row_cap = MAX_VISIBLE_ALIGNMENTS.min(params.limit);
    let mut align_heap: BinaryHeap<OrderedAlignment<'a>> = BinaryHeap::with_capacity(row_cap + 1);
    let mut matching_alignments = 0usize;

    for row in &dataset.alignments {
        if filter_tense && row.tense != params.tense {
            continue;
        }
        if filter_person && row.person != params.person {
            continue;
        }
        if let Some(key) = selected_key {
            if row.pair_key != key {
                continue;
            }
        }
        if !contains_all_terms(&row.search_blob, &alignment_terms) {
            continue;
        }

        matching_alignments += 1;
        if row_cap > 0 {
            let candidate = OrderedAlignment {
                row,
                field: params.alignment_sort_field,
                direction: params.alignment_sort_direction,
            };
            if align_heap.len() < row_cap {
                align_heap.push(candidate);
            } else if let Some(worst) = align_heap.peek() {
                if candidate < *worst {
                    align_heap.pop();
                    align_heap.push(candidate);
                }
            }
        }
    }

    let visible_alignments: Vec<&'a AlignmentRow> = align_heap
        .into_sorted_vec()
        .into_iter()
        .map(|item| item.row)
        .collect();
    let hidden_alignment_count = matching_alignments.saturating_sub(visible_alignments.len());

    QueryResult {
        total_pairs_in_corpus: dataset.pairs.len(),
        total_alignments_in_corpus: dataset.alignments.len(),
        total_matching_pairs: matching_pairs,
        visible_pairs,
        hidden_pair_count,
        selected_pair,
        total_matching_alignments: matching_alignments,
        visible_alignments,
        hidden_alignment_count,
        tense_options: &dataset.tense_options,
        person_options: &dataset.person_options,
        missing_alignments: dataset.missing_alignments,
    }
}

#[inline]
fn contains_all_terms(blob: &str, terms: &[String]) -> bool {
    for term in terms {
        if !blob.contains(term.as_str()) {
            return false;
        }
    }
    true
}

struct OrderedPair<'a> {
    pair: &'a VerbPair,
    field: PairSortField,
    direction: SortDirection,
}

impl OrderedPair<'_> {
    fn cmp_pair(&self, other: &Self) -> Ordering {
        let primary = match self.field {
            PairSortField::AlignmentCount => self.pair.alignment_count.cmp(&other.pair.alignment_count),
            PairSortField::Gl => self.pair.gl_norm.cmp(&other.pair.gl_norm),
            PairSortField::Es => self.pair.es_norm.cmp(&other.pair.es_norm),
        };
        let ordered = match self.direction {
            SortDirection::Asc => primary,
            SortDirection::Desc => primary.reverse(),
        };
        ordered
            .then_with(|| self.pair.es_norm.cmp(&other.pair.es_norm))
            .then_with(|| self.pair.gl_norm.cmp(&other.pair.gl_norm))
    }
}

impl PartialEq for OrderedPair<'_> {
    fn eq(&self, other: &Self) -> bool {
        self.cmp_pair(other) == Ordering::Equal
    }
}

impl Eq for OrderedPair<'_> {}

impl PartialOrd for OrderedPair<'_> {
    fn partial_cmp(&self, other: &Self) -> Option<Ordering> {
        Some(self.cmp(other))
    }
}

impl Ord for OrderedPair<'_> {
    fn cmp(&self, other: &Self) -> Ordering {
        self.cmp_pair(other)
    }
}

struct OrderedAlignment<'a> {
    row: &'a AlignmentRow,
    field: AlignmentSortField,
    direction: SortDirection,
}

impl OrderedAlignment<'_> {
    fn cmp_row(&self, other: &Self) -> Ordering {
        let primary = match self.field {
            AlignmentSortField::PairEs => self.row.pair_es_norm.cmp(&other.row.pair_es_norm),
            AlignmentSortField::PairGl => self.row.pair_gl_norm.cmp(&other.row.pair_gl_norm),
            AlignmentSortField::Es => self.row.es_norm.cmp(&other.row.es_norm),
            AlignmentSortField::Gl => self.row.gl_norm.cmp(&other.row.gl_norm),
            AlignmentSortField::Tense => self.row.tense_norm.cmp(&other.row.tense_norm),
            AlignmentSortField::Person => self.row.person_norm.cmp(&other.row.person_norm),
        };
        let ordered = match self.direction {
            SortDirection::Asc => primary,
            SortDirection::Desc => primary.reverse(),
        };
        ordered
            .then_with(|| self.row.pair_es_norm.cmp(&other.row.pair_es_norm))
            .then_with(|| self.row.pair_gl_norm.cmp(&other.row.pair_gl_norm))
            .then_with(|| self.row.tense_norm.cmp(&other.row.tense_norm))
            .then_with(|| self.row.person_norm.cmp(&other.row.person_norm))
            .then_with(|| self.row.es_norm.cmp(&other.row.es_norm))
            .then_with(|| self.row.gl_norm.cmp(&other.row.gl_norm))
    }
}

impl PartialEq for OrderedAlignment<'_> {
    fn eq(&self, other: &Self) -> bool {
        self.cmp_row(other) == Ordering::Equal
    }
}

impl Eq for OrderedAlignment<'_> {}

impl PartialOrd for OrderedAlignment<'_> {
    fn partial_cmp(&self, other: &Self) -> Option<Ordering> {
        Some(self.cmp(other))
    }
}

impl Ord for OrderedAlignment<'_> {
    fn cmp(&self, other: &Self) -> Ordering {
        self.cmp_row(other)
    }
}
