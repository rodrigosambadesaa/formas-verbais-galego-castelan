package com.rodrigosambade.formasverbais.web;

import com.rodrigosambade.formasverbais.web.CorpusModels.AlignmentRow;
import com.rodrigosambade.formasverbais.web.CorpusModels.AlignmentSortField;
import com.rodrigosambade.formasverbais.web.CorpusModels.CorpusDataset;
import com.rodrigosambade.formasverbais.web.CorpusModels.PairSortField;
import com.rodrigosambade.formasverbais.web.CorpusModels.QueryParams;
import com.rodrigosambade.formasverbais.web.CorpusModels.QueryResult;
import com.rodrigosambade.formasverbais.web.CorpusModels.SortDirection;
import com.rodrigosambade.formasverbais.web.CorpusModels.VerbPair;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Pure, thread-safe query engine over an immutable CorpusDataset.
 * Uses precomputed normalized sort keys and bounded O(N log K) top-K selection
 * to keep latency low even on 330k+ unfiltered alignment rows (OWASP A04 DoS resilience).
 */
public final class CorpusQueryService {

    public static final int MAX_VISIBLE_PAIRS = 300;
    public static final int MAX_VISIBLE_ALIGNMENTS = 300;

    public QueryResult execute(CorpusDataset dataset, QueryParams params) {
        List<String> pairTerms = TextNormalizer.searchTerms(params.pairSearch());
        int pairCap = Math.min(MAX_VISIBLE_PAIRS, params.limit());
        Comparator<VerbPair> pairCmp = pairComparator(params.pairSortField(), params.pairSortDirection());

        TopKCollector<VerbPair> pairCollector = new TopKCollector<>(pairCap, pairCmp);
        int matchingPairCount = 0;
        VerbPair selectedPair = null;
        String wantedPairKey = params.selectedPairKey();

        for (VerbPair pair : dataset.pairs()) {
            if (!wantedPairKey.isEmpty() && selectedPair == null && pair.key().equals(wantedPairKey)) {
                selectedPair = pair;
            }
            if (containsAllTerms(pair.searchBlob(), pairTerms)) {
                matchingPairCount++;
                pairCollector.offer(pair);
            }
        }

        List<VerbPair> visiblePairs = pairCollector.toSortedList();
        int hiddenPairCount = Math.max(0, matchingPairCount - visiblePairs.size());

        List<String> alignmentTerms = TextNormalizer.searchTerms(params.alignmentSearch());
        boolean filterTense = !"ALL".equals(params.tense());
        boolean filterPerson = !"ALL".equals(params.person());
        String selectedKey = selectedPair == null ? null : selectedPair.key();

        int rowCap = Math.min(MAX_VISIBLE_ALIGNMENTS, params.limit());
        Comparator<AlignmentRow> alignCmp = alignmentComparator(
                params.alignmentSortField(),
                params.alignmentSortDirection()
        );
        TopKCollector<AlignmentRow> alignCollector = new TopKCollector<>(rowCap, alignCmp);
        int matchingAlignCount = 0;

        for (AlignmentRow row : dataset.alignments()) {
            if (filterTense && !row.tense().equals(params.tense())) {
                continue;
            }
            if (filterPerson && !row.person().equals(params.person())) {
                continue;
            }
            if (selectedKey != null && !row.pairKey().equals(selectedKey)) {
                continue;
            }
            if (!containsAllTerms(row.searchBlob(), alignmentTerms)) {
                continue;
            }
            matchingAlignCount++;
            alignCollector.offer(row);
        }

        List<AlignmentRow> visibleAlignments = alignCollector.toSortedList();
        int hiddenAlignmentCount = Math.max(0, matchingAlignCount - visibleAlignments.size());

        return new QueryResult(
                dataset.pairs().size(),
                dataset.alignments().size(),
                matchingPairCount,
                visiblePairs,
                hiddenPairCount,
                selectedPair,
                matchingAlignCount,
                visibleAlignments,
                hiddenAlignmentCount,
                dataset.tenseOptions(),
                dataset.personOptions(),
                dataset.missingAlignments()
        );
    }

    private static boolean containsAllTerms(String blob, List<String> terms) {
        for (int i = 0; i < terms.size(); i++) {
            if (!blob.contains(terms.get(i))) {
                return false;
            }
        }
        return true;
    }

    private static Comparator<VerbPair> pairComparator(PairSortField field, SortDirection direction) {
        int factor = direction == SortDirection.ASC ? 1 : -1;
        return (a, b) -> {
            int diff = switch (field) {
                case ALIGNMENT_COUNT -> Integer.compare(a.alignmentCount(), b.alignmentCount()) * factor;
                case GL -> a.glNorm().compareTo(b.glNorm()) * factor;
                case ES -> a.esNorm().compareTo(b.esNorm()) * factor;
            };
            if (diff != 0) {
                return diff;
            }
            int esTie = a.esNorm().compareTo(b.esNorm());
            return esTie != 0 ? esTie : a.glNorm().compareTo(b.glNorm());
        };
    }

    private static Comparator<AlignmentRow> alignmentComparator(AlignmentSortField field, SortDirection direction) {
        int factor = direction == SortDirection.ASC ? 1 : -1;
        return (a, b) -> {
            int diff = switch (field) {
                case PAIR_ES -> a.pairEsNorm().compareTo(b.pairEsNorm()) * factor;
                case PAIR_GL -> a.pairGlNorm().compareTo(b.pairGlNorm()) * factor;
                case ES -> a.esNorm().compareTo(b.esNorm()) * factor;
                case GL -> a.glNorm().compareTo(b.glNorm()) * factor;
                case TENSE -> a.tenseNorm().compareTo(b.tenseNorm()) * factor;
                case PERSON -> a.personNorm().compareTo(b.personNorm()) * factor;
            };
            if (diff != 0) {
                return diff;
            }
            int cmp = a.pairEsNorm().compareTo(b.pairEsNorm());
            if (cmp != 0) return cmp;
            cmp = a.pairGlNorm().compareTo(b.pairGlNorm());
            if (cmp != 0) return cmp;
            cmp = a.tenseNorm().compareTo(b.tenseNorm());
            if (cmp != 0) return cmp;
            cmp = a.personNorm().compareTo(b.personNorm());
            if (cmp != 0) return cmp;
            cmp = a.esNorm().compareTo(b.esNorm());
            if (cmp != 0) return cmp;
            return a.glNorm().compareTo(b.glNorm());
        };
    }

    /**
     * Maintains only the best K items in O(N log K) time and O(K) memory using a max-heap.
     */
    private static final class TopKCollector<T> {
        private final int limit;
        private final Comparator<T> comparator;
        private final PriorityQueue<T> heap;

        TopKCollector(int limit, Comparator<T> comparator) {
            this.limit = limit;
            this.comparator = comparator;
            this.heap = new PriorityQueue<>(Math.max(1, limit + 1), comparator.reversed());
        }

        void offer(T item) {
            if (limit <= 0) {
                return;
            }
            if (heap.size() < limit) {
                heap.offer(item);
            } else if (comparator.compare(item, heap.peek()) < 0) {
                heap.poll();
                heap.offer(item);
            }
        }

        List<T> toSortedList() {
            List<T> list = new ArrayList<>(heap);
            list.sort(comparator);
            return List.copyOf(list);
        }
    }
}
