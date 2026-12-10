import { CommonModule } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { Component, OnInit } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { catchError, forkJoin, of } from 'rxjs';

type PairSortField = 'es' | 'gl' | 'alignmentCount';
type AlignmentSortField = 'pairEs' | 'pairGl' | 'es' | 'gl' | 'tense' | 'person';
type SortDirection = 'asc' | 'desc';

interface VerbPair {
  key: string;
  es: string;
  gl: string;
  esNorm: string;
  glNorm: string;
  alignmentCount: number;
  searchBlob: string;
}

interface Alignment {
  es: string;
  gl: string;
  tense: string;
  person: string;
  pairEs: string;
  pairGl: string;
  esNorm: string;
  glNorm: string;
  tenseNorm: string;
  personNorm: string;
  pairEsNorm: string;
  pairGlNorm: string;
  pairKey: string;
  searchBlob: string;
}

interface PairAggregate {
  count: number;
  parts: string[];
}

interface RawAlignment {
  es: string;
  gl: string;
  tense: string;
  person: string;
  pairEs?: string;
  pairGl?: string;
}

/**
 * Bounded O(N log K) binary max-heap keeping the K smallest elements under `compare`.
 */
class TopKCollector<T> {
  private readonly heap: T[] = [];

  constructor(
    private readonly limit: number,
    private readonly compare: (a: T, b: T) => number
  ) {}

  offer(item: T): void {
    if (this.limit <= 0) {
      return;
    }

    if (this.heap.length < this.limit) {
      this.heap.push(item);
      this.siftUp(this.heap.length - 1);
      return;
    }

    if (this.compare(item, this.heap[0]) >= 0) {
      return;
    }

    this.heap[0] = item;
    this.siftDown(0);
  }

  toSortedArray(): T[] {
    return this.heap.slice().sort(this.compare);
  }

  private siftUp(index: number): void {
    let i = index;
    while (i > 0) {
      const parent = (i - 1) >> 1;
      if (this.compare(this.heap[i], this.heap[parent]) > 0) {
        const tmp = this.heap[i];
        this.heap[i] = this.heap[parent];
        this.heap[parent] = tmp;
        i = parent;
      } else {
        break;
      }
    }
  }

  private siftDown(index: number): void {
    let i = index;
    const len = this.heap.length;
    while (true) {
      const left = (i << 1) + 1;
      if (left >= len) {
        break;
      }
      let largest = left;
      const right = left + 1;
      if (right < len && this.compare(this.heap[right], this.heap[left]) > 0) {
        largest = right;
      }
      if (this.compare(this.heap[largest], this.heap[i]) > 0) {
        const tmp = this.heap[i];
        this.heap[i] = this.heap[largest];
        this.heap[largest] = tmp;
        i = largest;
      } else {
        break;
      }
    }
  }
}

@Component({
  selector: 'app-root',
  standalone: true,
  imports: [CommonModule, FormsModule],
  templateUrl: './app.component.html',
  styleUrl: './app.component.scss'
})
export class AppComponent implements OnInit {
  pairSearch = '';
  alignmentSearch = '';
  selectedPair: VerbPair | null = null;
  selectedTense = 'ALL';
  selectedPerson = 'ALL';
  pairSortField: PairSortField = 'es';
  pairSortDirection: SortDirection = 'asc';
  alignmentSortField: AlignmentSortField = 'pairEs';
  alignmentSortDirection: SortDirection = 'asc';

  loadingPairs = true;
  loadingAlignments = true;

  pairs: VerbPair[] = [];
  filteredPairs: VerbPair[] = [];
  totalMatchingPairs = 0;

  alignments: Alignment[] = [];
  filteredAlignments: Alignment[] = [];
  totalMatchingAlignments = 0;

  tenseOptions: string[] = [];
  personOptions: string[] = [];

  errorMessage = '';

  readonly maxPairs = 300;
  readonly maxRows = 300;
  readonly maxQueryLength = 120;

  constructor(private readonly http: HttpClient) {}

  ngOnInit(): void {
    this.loadData();
  }

  private loadData(): void {
    forkJoin({
      pairsRaw: this.http.get('assets/data/verbos_relacionados.tsv', { responseType: 'text' }),
      alignmentsRaw: this.http
        .get('assets/data/alineaciones_completas.tsv', { responseType: 'text' })
        .pipe(catchError(() => of('')))
    }).subscribe({
      next: ({ pairsRaw, alignmentsRaw }) => {
        const pairAggregates = new Map<string, PairAggregate>();

        this.alignments = alignmentsRaw ? this.parseAlignments(alignmentsRaw, pairAggregates) : [];
        this.pairs = this.parsePairs(pairsRaw, pairAggregates);
        this.tenseOptions = this.buildOptions(this.alignments.map((x) => x.tense));
        this.personOptions = this.buildOptions(this.alignments.map((x) => x.person));

        this.loadingPairs = false;
        this.loadingAlignments = false;
        this.errorMessage = '';

        this.applyPairFilters();
        this.applyAlignmentFilters();
      },
      error: () => {
        this.loadingPairs = false;
        this.loadingAlignments = false;
        this.errorMessage =
          'No se pudo cargar el listado de pares. Comprueba assets/data/verbos_relacionados.tsv';
      }
    });
  }

  private parsePairs(raw: string, pairAggregates: Map<string, PairAggregate>): VerbPair[] {
    const seen = new Set<string>();
    const out: VerbPair[] = [];

    for (const line of raw.split(/\r?\n/)) {
      if (!line.trim()) {
        continue;
      }

      const [es, gl] = line.split('\t');
      if (!es || !gl) {
        continue;
      }

      const cleanEs = es.trim();
      const cleanGl = gl.trim();
      const esNorm = this.normalizeText(cleanEs);
      const glNorm = this.normalizeText(cleanGl);
      const key = `${esNorm}|${glNorm}`;
      if (seen.has(key)) {
        continue;
      }

      seen.add(key);
      const aggregate = pairAggregates.get(key);
      const partsBlob = aggregate && aggregate.parts.length > 0 ? ` ${aggregate.parts.join(' ')}` : '';
      out.push({
        key,
        es: cleanEs,
        gl: cleanGl,
        esNorm,
        glNorm,
        alignmentCount: aggregate?.count ?? 0,
        searchBlob: `${esNorm} ${glNorm}${partsBlob}`
      });
    }

    return out;
  }

  private parseAlignments(raw: string, pairAggregates: Map<string, PairAggregate>): Alignment[] {
    const out: Alignment[] = [];
    const simpleTenses = new Set([
      'PI-PI', 'II-II', 'EI-EI', 'FI-FI', 'TI-TI',
      'PS-PS', 'IS-IS', 'FS-FS', 'IA-IA', 'IN-IN'
    ]);
    let legacyBlock: RawAlignment[] = [];
    let legacyPairEs = '';
    let legacyPairGl = '';

    const flushLegacyBlock = (): void => {
      if (legacyPairEs && legacyPairGl) {
        for (const row of legacyBlock) {
          this.appendAlignment(out, pairAggregates, row, legacyPairEs, legacyPairGl);
        }
      }
      legacyBlock = [];
      legacyPairEs = '';
      legacyPairGl = '';
    };

    for (const line of raw.split(/\r?\n/)) {
      if (!line.trim()) {
        continue;
      }

      const parts = line.split('\t');
      if (parts.length < 4) {
        continue;
      }

      const row: RawAlignment = {
        es: parts[0].trim(),
        gl: parts[1].trim(),
        tense: parts[2].trim(),
        person: parts[3].trim(),
        pairEs: parts[4]?.trim() || undefined,
        pairGl: parts[5]?.trim() || undefined
      };

      if (row.pairEs && row.pairGl) {
        flushLegacyBlock();
        this.appendAlignment(out, pairAggregates, row, row.pairEs, row.pairGl);
        continue;
      }

      if (row.tense === 'PAIR_ONLY') {
        flushLegacyBlock();
        this.appendAlignment(out, pairAggregates, row, row.es, row.gl);
        continue;
      }

      if (legacyPairEs && simpleTenses.has(row.tense)) {
        flushLegacyBlock();
      }

      legacyBlock.push(row);
      if (row.tense === 'FN-FN' && row.person === 'Inf') {
        legacyPairEs = row.es;
        legacyPairGl = row.gl;
      }
    }

    flushLegacyBlock();
    return out;
  }

  private appendAlignment(
    out: Alignment[],
    pairAggregates: Map<string, PairAggregate>,
    row: RawAlignment,
    pairEs: string,
    pairGl: string
  ): void {
    const pairEsNorm = this.normalizeText(pairEs);
    const pairGlNorm = this.normalizeText(pairGl);
    const esNorm = this.normalizeText(row.es);
    const glNorm = this.normalizeText(row.gl);
    const tenseNorm = this.normalizeText(row.tense);
    const personNorm = this.normalizeText(row.person);
    const pairKey = `${pairEsNorm}|${pairGlNorm}`;
    const searchBlob = `${esNorm} ${glNorm} ${tenseNorm} ${personNorm} ${pairEsNorm} ${pairGlNorm}`;

    out.push({
      es: row.es,
      gl: row.gl,
      tense: row.tense,
      person: row.person,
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
    });

    const aggregate = pairAggregates.get(pairKey) ?? { count: 0, parts: [] };
    aggregate.count += 1;
    aggregate.parts.push(esNorm, glNorm, tenseNorm, personNorm);
    pairAggregates.set(pairKey, aggregate);
  }

  private buildOptions(values: string[]): string[] {
    return [...new Set(values)].sort((a, b) => this.compareNorm(this.normalizeText(a), this.normalizeText(b)));
  }

  private normalizeText(raw: string): string {
    return raw
      .normalize('NFD')
      .replace(/[\u0300-\u036f]/g, '')
      .replace(/[\u0000-\u001F\u007F]/g, ' ')
      .replace(/\s+/g, ' ')
      .trim()
      .toLowerCase();
  }

  private normalizeQuery(raw: string): string {
    return this.normalizeText(raw).slice(0, this.maxQueryLength);
  }

  private compareNorm(a: string, b: string): number {
    return a < b ? -1 : a > b ? 1 : 0;
  }

  private directionFactor(direction: SortDirection): number {
    return direction === 'asc' ? 1 : -1;
  }

  onPairSearchChange(): void {
    this.applyPairFilters();
  }

  onPairSortFieldChange(): void {
    this.applyPairFilters();
  }

  togglePairSortDirection(): void {
    this.pairSortDirection = this.pairSortDirection === 'asc' ? 'desc' : 'asc';
    this.applyPairFilters();
  }

  choosePair(pair: VerbPair): void {
    this.selectedPair = pair;
    this.applyAlignmentFilters();
  }

  clearPair(): void {
    this.selectedPair = null;
    this.applyAlignmentFilters();
  }

  clearAlignmentFilters(): void {
    this.selectedTense = 'ALL';
    this.selectedPerson = 'ALL';
    this.alignmentSearch = '';
    this.applyAlignmentFilters();
  }

  setAlignmentSort(field: AlignmentSortField): void {
    if (this.alignmentSortField === field) {
      this.alignmentSortDirection = this.alignmentSortDirection === 'asc' ? 'desc' : 'asc';
    } else {
      this.alignmentSortField = field;
      this.alignmentSortDirection = 'asc';
    }

    this.applyAlignmentFilters();
  }

  private applyPairFilters(): void {
    const terms = this.normalizeQuery(this.pairSearch).split(/\s+/).filter(Boolean);
    const collector = new TopKCollector<VerbPair>(this.maxPairs, (a, b) => this.comparePairs(a, b));
    let matches = 0;

    for (let i = 0; i < this.pairs.length; i++) {
      const pair = this.pairs[i];
      let matched = true;
      for (let t = 0; t < terms.length; t++) {
        if (!pair.searchBlob.includes(terms[t])) {
          matched = false;
          break;
        }
      }
      if (!matched) {
        continue;
      }
      matches += 1;
      collector.offer(pair);
    }

    this.totalMatchingPairs = matches;
    this.filteredPairs = collector.toSortedArray();
  }

  applyAlignmentFilters(): void {
    const terms = this.normalizeQuery(this.alignmentSearch).split(/\s+/).filter(Boolean);
    const filterTense = this.selectedTense !== 'ALL';
    const filterPerson = this.selectedPerson !== 'ALL';
    const selectedKey = this.selectedPair ? this.selectedPair.key : null;

    const collector = new TopKCollector<Alignment>(this.maxRows, (a, b) => this.compareAlignments(a, b));
    let matches = 0;

    for (let i = 0; i < this.alignments.length; i++) {
      const row = this.alignments[i];
      if (filterTense && row.tense !== this.selectedTense) {
        continue;
      }
      if (filterPerson && row.person !== this.selectedPerson) {
        continue;
      }
      if (selectedKey !== null && row.pairKey !== selectedKey) {
        continue;
      }
      let matched = true;
      for (let t = 0; t < terms.length; t++) {
        if (!row.searchBlob.includes(terms[t])) {
          matched = false;
          break;
        }
      }
      if (!matched) {
        continue;
      }
      matches += 1;
      collector.offer(row);
    }

    this.totalMatchingAlignments = matches;
    this.filteredAlignments = collector.toSortedArray();
  }

  private comparePairs(a: VerbPair, b: VerbPair): number {
    const factor = this.directionFactor(this.pairSortDirection);

    if (this.pairSortField === 'alignmentCount') {
      const countDiff = (a.alignmentCount - b.alignmentCount) * factor;
      if (countDiff !== 0) {
        return countDiff;
      }
    } else if (this.pairSortField === 'gl') {
      const fieldDiff = this.compareNorm(a.glNorm, b.glNorm) * factor;
      if (fieldDiff !== 0) {
        return fieldDiff;
      }
    } else {
      const fieldDiff = this.compareNorm(a.esNorm, b.esNorm) * factor;
      if (fieldDiff !== 0) {
        return fieldDiff;
      }
    }

    return this.compareNorm(a.esNorm, b.esNorm) || this.compareNorm(a.glNorm, b.glNorm);
  }

  private compareAlignments(a: Alignment, b: Alignment): number {
    const factor = this.directionFactor(this.alignmentSortDirection);
    let primaryDiff = 0;

    switch (this.alignmentSortField) {
      case 'pairGl':
        primaryDiff = this.compareNorm(a.pairGlNorm, b.pairGlNorm) * factor;
        break;
      case 'es':
        primaryDiff = this.compareNorm(a.esNorm, b.esNorm) * factor;
        break;
      case 'gl':
        primaryDiff = this.compareNorm(a.glNorm, b.glNorm) * factor;
        break;
      case 'tense':
        primaryDiff = this.compareNorm(a.tenseNorm, b.tenseNorm) * factor;
        break;
      case 'person':
        primaryDiff = this.compareNorm(a.personNorm, b.personNorm) * factor;
        break;
      default:
        primaryDiff = this.compareNorm(a.pairEsNorm, b.pairEsNorm) * factor;
        break;
    }

    if (primaryDiff !== 0) {
      return primaryDiff;
    }

    return (
      this.compareNorm(a.pairEsNorm, b.pairEsNorm) ||
      this.compareNorm(a.pairGlNorm, b.pairGlNorm) ||
      this.compareNorm(a.tenseNorm, b.tenseNorm) ||
      this.compareNorm(a.personNorm, b.personNorm) ||
      this.compareNorm(a.esNorm, b.esNorm) ||
      this.compareNorm(a.glNorm, b.glNorm)
    );
  }

  trackPair(_index: number, pair: VerbPair): string {
    return pair.key;
  }

  trackAlignment(_index: number, row: Alignment): string {
    return `${row.pairKey}|${row.es}|${row.gl}|${row.tense}|${row.person}`;
  }

  get visibleAlignments(): Alignment[] {
    return this.filteredAlignments;
  }

  get visiblePairs(): VerbPair[] {
    return this.filteredPairs;
  }

  get hiddenPairCount(): number {
    return Math.max(this.totalMatchingPairs - this.filteredPairs.length, 0);
  }

  get hiddenAlignmentCount(): number {
    return Math.max(this.totalMatchingAlignments - this.filteredAlignments.length, 0);
  }

  get pairSearchSummary(): string {
    return this.pairSearch.trim()
      ? `${this.totalMatchingPairs.toLocaleString('es-ES')} pares coinciden`
      : `${this.pairs.length.toLocaleString('es-ES')} pares disponibles`;
  }

  get alignmentSortLabel(): string {
    return this.alignmentSortDirection === 'asc' ? 'ascendente' : 'descendente';
  }

  getPairSortLabel(): string {
    return this.pairSortDirection === 'asc' ? 'A-Z' : 'Z-A';
  }

  getAlignmentHeaderLabel(field: AlignmentSortField): string {
    if (this.alignmentSortField !== field) {
      return '';
    }

    return this.alignmentSortDirection === 'asc' ? '▲' : '▼';
  }
}
