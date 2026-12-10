import { AppComponent } from './app.component';

interface PairAggregate {
  count: number;
  parts: string[];
}

interface TestAlignment {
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

describe('AppComponent', () => {
  let component: AppComponent;

  const parsePairs = (raw: string, aggregates = new Map<string, PairAggregate>()) =>
    (component as never as {
      parsePairs(value: string, values: Map<string, PairAggregate>): AppComponent['pairs'];
    }).parsePairs(raw, aggregates);

  const parseAlignments = (raw: string, aggregates = new Map<string, PairAggregate>()) =>
    (component as never as {
      parseAlignments(value: string, values: Map<string, PairAggregate>): TestAlignment[];
    }).parseAlignments(raw, aggregates);

  beforeEach(() => {
    component = new AppComponent({} as never);
  });

  it('deduplicates and ignores malformed verb pairs', () => {
    const pairs = parsePairs('amar\tamar\tV\namar\tamar\tV\ncomer\tcomer\tV\nmalformed\n');

    expect(pairs.map(({ es, gl }) => ({ es, gl }))).toEqual([
      { es: 'amar', gl: 'amar' },
      { es: 'comer', gl: 'comer' }
    ]);
  });

  it('uses the explicit infinitive columns for every alignment', () => {
    const alignments = parseAlignments(
      'amo\tamo\tPRS\tP1\tamar\tamar\n' +
        'como\tcomo\tPRS\tP1\tcomer\tcomer\n'
    );

    expect(alignments[0]).toEqual(
      jasmine.objectContaining({ es: 'amo', pairEs: 'amar', pairGl: 'amar' })
    );
    expect(alignments[1]).toEqual(
      jasmine.objectContaining({ es: 'como', pairEs: 'comer', pairGl: 'comer' })
    );
  });

  it('assigns complete legacy blocks when the infinitive marker is in the middle', () => {
    const alignments = parseAlignments(
      'amo\tamo\tPI-PI\t1PS\n' +
        'amar\tamar\tFN-FN\tInf\n' +
        'he amado\ttiven amado\tPPI-EI\t1PS\n' +
        'como\tcomo\tPI-PI\t1PS\n' +
        'comer\tcomer\tFN-FN\tInf\n'
    );

    expect(alignments.map((row) => row.pairEs)).toEqual([
      'amar', 'amar', 'amar', 'comer', 'comer'
    ]);
  });

  it('filters by pair, tense, person and accent-insensitive search terms', () => {
    component.alignments = parseAlignments(
      'amar\tamar\tFN-FN\tInf\tamar\tamar\n' +
        'amó\tamou\tPRS\tP1\tamar\tamar\n' +
        'comía\tcomía\tPST\tP1\tcomer\tcomer\n'
    );
    component.selectedPair = parsePairs('amar\tamar\tV\n')[0];
    component.selectedTense = 'PRS';
    component.selectedPerson = 'P1';
    component.alignmentSearch = '  AMO  ';

    component.applyAlignmentFilters();

    expect(component.alignmentSearch).toBe('  AMO  ');
    expect(component.totalMatchingAlignments).toBe(1);
    expect(component.filteredAlignments).toEqual([
      jasmine.objectContaining({ es: 'amó', gl: 'amou', pairEs: 'amar', pairGl: 'amar' })
    ]);
  });

  it('caps visible alignments with top-K sorting and reports hidden counts', () => {
    const lines: string[] = [];
    for (let i = 350; i >= 1; i--) {
      const code = String(i).padStart(3, '0');
      lines.push(`forma${code}\tfgl${code}\tPI-PI\t1S\tverbo${code}\tvgl${code}`);
    }
    component.alignments = parseAlignments(lines.join('\n'));
    component.applyAlignmentFilters();

    expect(component.totalMatchingAlignments).toBe(350);
    expect(component.visibleAlignments.length).toBe(component.maxRows);
    expect(component.hiddenAlignmentCount).toBe(50);
    expect(component.visibleAlignments[0].pairEs).toBe('verbo001');
    expect(component.visibleAlignments[299].pairEs).toBe('verbo300');

    component.setAlignmentSort('pairEs');
    expect(component.visibleAlignments[0].pairEs).toBe('verbo350');
    expect(component.visibleAlignments[299].pairEs).toBe('verbo051');
  });
});
