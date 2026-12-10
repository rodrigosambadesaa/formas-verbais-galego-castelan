import 'dart:math' as math;

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

void main() {
  runApp(const VerbRelationsApp());
}

class VerbRelationsApp extends StatelessWidget {
  const VerbRelationsApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'Relaciones verbales ES-GL',
      debugShowCheckedModeBanner: false,
      theme: ThemeData(
        useMaterial3: true,
        brightness: Brightness.dark,
        colorScheme: ColorScheme.fromSeed(
          seedColor: const Color(0xFF55A2FF),
          brightness: Brightness.dark,
        ),
        scaffoldBackgroundColor: const Color(0xFF07111F),
      ),
      home: const VerbExplorerPage(),
    );
  }
}

enum SortDirection { asc, desc }

enum PairSortField { es, gl, alignmentCount }

enum AlignmentSortField { pairEs, pairGl, es, gl, tense, person }

class VerbPair {
  const VerbPair({
    required this.key,
    required this.es,
    required this.gl,
    required this.esNorm,
    required this.glNorm,
    required this.alignmentCount,
    required this.searchBlob,
  });

  final String key;
  final String es;
  final String gl;
  final String esNorm;
  final String glNorm;
  final int alignmentCount;
  final String searchBlob;
}

class AlignmentRow {
  const AlignmentRow({
    required this.es,
    required this.gl,
    required this.tense,
    required this.person,
    required this.pairEs,
    required this.pairGl,
    required this.esNorm,
    required this.glNorm,
    required this.tenseNorm,
    required this.personNorm,
    required this.pairEsNorm,
    required this.pairGlNorm,
    required this.pairKey,
    required this.searchBlob,
  });

  final String es;
  final String gl;
  final String tense;
  final String person;
  final String pairEs;
  final String pairGl;
  final String esNorm;
  final String glNorm;
  final String tenseNorm;
  final String personNorm;
  final String pairEsNorm;
  final String pairGlNorm;
  final String pairKey;
  final String searchBlob;
}

class PairAggregate {
  PairAggregate();

  int count = 0;
  final List<String> parts = <String>[];
}

class RawAlignment {
  const RawAlignment({
    required this.es,
    required this.gl,
    required this.tense,
    required this.person,
    this.pairEs,
    this.pairGl,
  });

  final String es;
  final String gl;
  final String tense;
  final String person;
  final String? pairEs;
  final String? pairGl;
}

class ParsedDataset {
  const ParsedDataset({
    required this.pairs,
    required this.alignments,
    required this.tenseOptions,
    required this.personOptions,
    required this.missingAlignments,
  });

  final List<VerbPair> pairs;
  final List<AlignmentRow> alignments;
  final List<String> tenseOptions;
  final List<String> personOptions;
  final bool missingAlignments;
}

/// Bounded O(N log K) binary max-heap keeping the K smallest elements under [_compare].
class _TopKCollector<T> {
  _TopKCollector(this._limit, this._compare);

  final int _limit;
  final int Function(T a, T b) _compare;
  final List<T> _heap = <T>[];

  void offer(T item) {
    if (_limit <= 0) {
      return;
    }

    if (_heap.length < _limit) {
      _heap.add(item);
      _siftUp(_heap.length - 1);
      return;
    }

    if (_compare(item, _heap[0]) >= 0) {
      return;
    }

    _heap[0] = item;
    _siftDown(0);
  }

  List<T> toSortedList() {
    final result = List<T>.of(_heap);
    result.sort(_compare);
    return result;
  }

  void _siftUp(int index) {
    var i = index;
    while (i > 0) {
      final parent = (i - 1) >> 1;
      if (_compare(_heap[i], _heap[parent]) > 0) {
        final tmp = _heap[i];
        _heap[i] = _heap[parent];
        _heap[parent] = tmp;
        i = parent;
      } else {
        break;
      }
    }
  }

  void _siftDown(int index) {
    var i = index;
    final len = _heap.length;
    while (true) {
      final left = (i << 1) + 1;
      if (left >= len) {
        break;
      }
      var largest = left;
      final right = left + 1;
      if (right < len && _compare(_heap[right], _heap[left]) > 0) {
        largest = right;
      }
      if (_compare(_heap[largest], _heap[i]) > 0) {
        final tmp = _heap[i];
        _heap[i] = _heap[largest];
        _heap[largest] = tmp;
        i = largest;
      } else {
        break;
      }
    }
  }
}

class VerbExplorerPage extends StatefulWidget {
  const VerbExplorerPage({super.key});

  @override
  State<VerbExplorerPage> createState() => _VerbExplorerPageState();
}

class _VerbExplorerPageState extends State<VerbExplorerPage> {
  final TextEditingController _pairSearchController = TextEditingController();
  final TextEditingController _alignmentSearchController = TextEditingController();

  bool _loading = true;
  String _errorMessage = '';
  bool _missingAlignments = false;

  List<VerbPair> _pairs = const <VerbPair>[];
  List<VerbPair> _visiblePairs = const <VerbPair>[];
  int _totalMatchingPairs = 0;

  List<AlignmentRow> _alignments = const <AlignmentRow>[];
  List<AlignmentRow> _visibleAlignments = const <AlignmentRow>[];
  int _totalMatchingAlignments = 0;

  List<String> _tenseOptions = const <String>[];
  List<String> _personOptions = const <String>[];

  VerbPair? _selectedPair;
  String _selectedTense = 'ALL';
  String _selectedPerson = 'ALL';
  PairSortField _pairSortField = PairSortField.es;
  SortDirection _pairSortDirection = SortDirection.asc;
  AlignmentSortField _alignmentSortField = AlignmentSortField.pairEs;
  SortDirection _alignmentSortDirection = SortDirection.asc;

  static const int _maxPairs = 300;
  static const int _maxRows = 300;

  static final RegExp _controlCharsRegex = RegExp(r'[\u0000-\u001F\u007F]');
  static final RegExp _whitespaceRegex = RegExp(r'\s+');
  static final RegExp _lineBreakRegex = RegExp(r'\r?\n');

  @override
  void initState() {
    super.initState();
    _loadData();
  }

  @override
  void dispose() {
    _pairSearchController.dispose();
    _alignmentSearchController.dispose();
    super.dispose();
  }

  Future<void> _loadData() async {
    try {
      final pairsRaw = await rootBundle.loadString('assets/data/verbos_relacionados.tsv');
      String alignmentsRaw = '';
      bool missingAlignments = false;

      try {
        alignmentsRaw = await rootBundle.loadString('assets/data/alineaciones_completas.tsv');
      } catch (_) {
        missingAlignments = true;
      }

      final dataset = _parseDataset(pairsRaw, alignmentsRaw, missingAlignments);

      if (!mounted) {
        return;
      }

      setState(() {
        _pairs = dataset.pairs;
        _alignments = dataset.alignments;
        _tenseOptions = dataset.tenseOptions;
        _personOptions = dataset.personOptions;
        _missingAlignments = dataset.missingAlignments;
        _loading = false;
      });
      _applyPairFilters();
      _applyAlignmentFilters();
    } catch (_) {
      if (!mounted) {
        return;
      }

      setState(() {
        _loading = false;
        _errorMessage =
            'No se pudieron cargar los datos. Ejecuta tool/sync_assets.ps1 y vuelve a lanzar la app.';
      });
    }
  }

  ParsedDataset _parseDataset(
    String pairsRaw,
    String alignmentsRaw,
    bool missingAlignments,
  ) {
    final pairAggregates = <String, PairAggregate>{};
    final alignments = <AlignmentRow>[];

    void appendAlignment(RawAlignment row, String pairEs, String pairGl) {
      final pairEsNorm = _normalizeText(pairEs);
      final pairGlNorm = _normalizeText(pairGl);
      final esNorm = _normalizeText(row.es);
      final glNorm = _normalizeText(row.gl);
      final tenseNorm = _normalizeText(row.tense);
      final personNorm = _normalizeText(row.person);
      final pairKey = '$pairEsNorm|$pairGlNorm';

      alignments.add(
        AlignmentRow(
          es: row.es,
          gl: row.gl,
          tense: row.tense,
          person: row.person,
          pairEs: pairEs,
          pairGl: pairGl,
          esNorm: esNorm,
          glNorm: glNorm,
          tenseNorm: tenseNorm,
          personNorm: personNorm,
          pairEsNorm: pairEsNorm,
          pairGlNorm: pairGlNorm,
          pairKey: pairKey,
          searchBlob: '$esNorm $glNorm $tenseNorm $personNorm $pairEsNorm $pairGlNorm',
        ),
      );

      final aggregate = pairAggregates.putIfAbsent(pairKey, PairAggregate.new);
      aggregate.count += 1;
      aggregate.parts.addAll(<String>[esNorm, glNorm, tenseNorm, personNorm]);
    }

    const simpleTenses = <String>{
      'PI-PI', 'II-II', 'EI-EI', 'FI-FI', 'TI-TI',
      'PS-PS', 'IS-IS', 'FS-FS', 'IA-IA', 'IN-IN',
    };
    var legacyBlock = <RawAlignment>[];
    var legacyPairEs = '';
    var legacyPairGl = '';

    void flushLegacyBlock() {
      if (legacyPairEs.isNotEmpty && legacyPairGl.isNotEmpty) {
        for (final row in legacyBlock) {
          appendAlignment(row, legacyPairEs, legacyPairGl);
        }
      }
      legacyBlock = <RawAlignment>[];
      legacyPairEs = '';
      legacyPairGl = '';
    }

    for (final line in alignmentsRaw.split(_lineBreakRegex)) {
      if (line.trim().isEmpty) {
        continue;
      }

      final parts = line.split('\t');
      if (parts.length < 4) {
        continue;
      }

      final row = RawAlignment(
        es: parts[0].trim(),
        gl: parts[1].trim(),
        tense: parts[2].trim(),
        person: parts[3].trim(),
        pairEs: parts.length >= 6 && parts[4].trim().isNotEmpty
            ? parts[4].trim()
            : null,
        pairGl: parts.length >= 6 && parts[5].trim().isNotEmpty
            ? parts[5].trim()
            : null,
      );

      if (row.pairEs != null && row.pairGl != null) {
        flushLegacyBlock();
        appendAlignment(row, row.pairEs!, row.pairGl!);
        continue;
      }

      if (row.tense == 'PAIR_ONLY') {
        flushLegacyBlock();
        appendAlignment(row, row.es, row.gl);
        continue;
      }
      if (legacyPairEs.isNotEmpty && simpleTenses.contains(row.tense)) {
        flushLegacyBlock();
      }
      legacyBlock.add(row);
      if (row.tense == 'FN-FN' && row.person == 'Inf') {
        legacyPairEs = row.es;
        legacyPairGl = row.gl;
      }
    }
    flushLegacyBlock();

    final seen = <String>{};
    final pairs = <VerbPair>[];

    for (final line in pairsRaw.split(_lineBreakRegex)) {
      if (line.trim().isEmpty) {
        continue;
      }

      final parts = line.split('\t');
      if (parts.length < 2) {
        continue;
      }

      final es = parts[0].trim();
      final gl = parts[1].trim();
      final esNorm = _normalizeText(es);
      final glNorm = _normalizeText(gl);
      final key = '$esNorm|$glNorm';

      if (!seen.add(key)) {
        continue;
      }

      final aggregate = pairAggregates[key];
      final partsBlob = (aggregate == null || aggregate.parts.isEmpty)
          ? ''
          : ' ${aggregate.parts.join(' ')}';
      pairs.add(
        VerbPair(
          key: key,
          es: es,
          gl: gl,
          esNorm: esNorm,
          glNorm: glNorm,
          alignmentCount: aggregate?.count ?? 0,
          searchBlob: '$esNorm $glNorm$partsBlob',
        ),
      );
    }

    final tenseOptions = alignments.map((row) => row.tense).toSet().toList()..sort(_compareText);
    final personOptions =
        alignments.map((row) => row.person).toSet().toList()..sort(_compareText);

    return ParsedDataset(
      pairs: pairs,
      alignments: alignments,
      tenseOptions: tenseOptions,
      personOptions: personOptions,
      missingAlignments: missingAlignments,
    );
  }

  static String _normalizeText(String value) {
    const replacements = <String, String>{
      'á': 'a',
      'à': 'a',
      'ä': 'a',
      'â': 'a',
      'ã': 'a',
      'Á': 'a',
      'À': 'a',
      'Ä': 'a',
      'Â': 'a',
      'Ã': 'a',
      'é': 'e',
      'è': 'e',
      'ë': 'e',
      'ê': 'e',
      'É': 'e',
      'È': 'e',
      'Ë': 'e',
      'Ê': 'e',
      'í': 'i',
      'ì': 'i',
      'ï': 'i',
      'î': 'i',
      'Í': 'i',
      'Ì': 'i',
      'Ï': 'i',
      'Î': 'i',
      'ó': 'o',
      'ò': 'o',
      'ö': 'o',
      'ô': 'o',
      'õ': 'o',
      'Ó': 'o',
      'Ò': 'o',
      'Ö': 'o',
      'Ô': 'o',
      'Õ': 'o',
      'ú': 'u',
      'ù': 'u',
      'ü': 'u',
      'û': 'u',
      'Ú': 'u',
      'Ù': 'u',
      'Ü': 'u',
      'Û': 'u',
    };

    final buffer = StringBuffer();
    for (final rune in value.runes) {
      final char = String.fromCharCode(rune);
      buffer.write(replacements[char] ?? char);
    }

    return buffer
        .toString()
        .replaceAll(_controlCharsRegex, ' ')
        .replaceAll(_whitespaceRegex, ' ')
        .trim()
        .toLowerCase();
  }

  static int _compareText(String a, String b) => _normalizeText(a).compareTo(_normalizeText(b));

  List<String> _queryTerms(String raw) {
    return _normalizeText(raw).split(_whitespaceRegex).where((term) => term.isNotEmpty).toList();
  }

  void _applyPairFilters() {
    final terms = _queryTerms(_pairSearchController.text);
    final collector = _TopKCollector<VerbPair>(_maxPairs, _comparePairs);
    var matches = 0;

    for (final pair in _pairs) {
      var matched = true;
      for (final term in terms) {
        if (!pair.searchBlob.contains(term)) {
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

    setState(() {
      _totalMatchingPairs = matches;
      _visiblePairs = collector.toSortedList();
    });
  }

  void _applyAlignmentFilters() {
    final terms = _queryTerms(_alignmentSearchController.text);
    final filterTense = _selectedTense != 'ALL';
    final filterPerson = _selectedPerson != 'ALL';
    final selectedKey = _selectedPair?.key;

    final collector = _TopKCollector<AlignmentRow>(_maxRows, _compareAlignments);
    var matches = 0;

    for (final row in _alignments) {
      if (filterTense && row.tense != _selectedTense) {
        continue;
      }
      if (filterPerson && row.person != _selectedPerson) {
        continue;
      }
      if (selectedKey != null && row.pairKey != selectedKey) {
        continue;
      }
      var matched = true;
      for (final term in terms) {
        if (!row.searchBlob.contains(term)) {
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

    setState(() {
      _totalMatchingAlignments = matches;
      _visibleAlignments = collector.toSortedList();
    });
  }

  int _comparePairs(VerbPair a, VerbPair b) {
    final factor = _pairSortDirection == SortDirection.asc ? 1 : -1;

    switch (_pairSortField) {
      case PairSortField.alignmentCount:
        final diff = (a.alignmentCount - b.alignmentCount) * factor;
        if (diff != 0) {
          return diff;
        }
        break;
      case PairSortField.es:
        final diff = a.esNorm.compareTo(b.esNorm) * factor;
        if (diff != 0) {
          return diff;
        }
        break;
      case PairSortField.gl:
        final diff = a.glNorm.compareTo(b.glNorm) * factor;
        if (diff != 0) {
          return diff;
        }
        break;
    }

    final esTie = a.esNorm.compareTo(b.esNorm);
    return esTie != 0 ? esTie : a.glNorm.compareTo(b.glNorm);
  }

  int _compareAlignments(AlignmentRow a, AlignmentRow b) {
    final factor = _alignmentSortDirection == SortDirection.asc ? 1 : -1;
    final diff = _alignmentNormField(a, _alignmentSortField)
            .compareTo(_alignmentNormField(b, _alignmentSortField)) *
        factor;

    if (diff != 0) {
      return diff;
    }

    var cmp = a.pairEsNorm.compareTo(b.pairEsNorm);
    if (cmp != 0) return cmp;
    cmp = a.pairGlNorm.compareTo(b.pairGlNorm);
    if (cmp != 0) return cmp;
    cmp = a.tenseNorm.compareTo(b.tenseNorm);
    if (cmp != 0) return cmp;
    cmp = a.personNorm.compareTo(b.personNorm);
    if (cmp != 0) return cmp;
    cmp = a.esNorm.compareTo(b.esNorm);
    if (cmp != 0) return cmp;
    return a.glNorm.compareTo(b.glNorm);
  }

  String _alignmentNormField(AlignmentRow row, AlignmentSortField field) {
    switch (field) {
      case AlignmentSortField.pairEs:
        return row.pairEsNorm;
      case AlignmentSortField.pairGl:
        return row.pairGlNorm;
      case AlignmentSortField.es:
        return row.esNorm;
      case AlignmentSortField.gl:
        return row.glNorm;
      case AlignmentSortField.tense:
        return row.tenseNorm;
      case AlignmentSortField.person:
        return row.personNorm;
    }
  }

  void _togglePairDirection() {
    setState(() {
      _pairSortDirection =
          _pairSortDirection == SortDirection.asc ? SortDirection.desc : SortDirection.asc;
    });
    _applyPairFilters();
  }

  void _setAlignmentSort(AlignmentSortField field) {
    setState(() {
      if (_alignmentSortField == field) {
        _alignmentSortDirection =
            _alignmentSortDirection == SortDirection.asc ? SortDirection.desc : SortDirection.asc;
      } else {
        _alignmentSortField = field;
        _alignmentSortDirection = SortDirection.asc;
      }
    });
    _applyAlignmentFilters();
  }

  @override
  Widget build(BuildContext context) {
    final visibleAlignments = _visibleAlignments;
    final hiddenCount = math.max(_totalMatchingAlignments - visibleAlignments.length, 0);

    return Scaffold(
      body: DecoratedBox(
        decoration: const BoxDecoration(
          gradient: LinearGradient(
            colors: <Color>[Color(0xFF07111F), Color(0xFF0A1830), Color(0xFF040B16)],
            begin: Alignment.topLeft,
            end: Alignment.bottomRight,
          ),
        ),
        child: SafeArea(
          child: _loading
              ? const Center(child: CircularProgressIndicator())
              : _errorMessage.isNotEmpty
                  ? Center(
                      child: Padding(
                        padding: const EdgeInsets.all(24),
                        child: Text(_errorMessage, textAlign: TextAlign.center),
                      ),
                    )
                  : LayoutBuilder(
                      builder: (context, constraints) {
                        final wide = constraints.maxWidth >= 1100;
                        return SingleChildScrollView(
                          padding: const EdgeInsets.all(16),
                          child: Center(
                            child: ConstrainedBox(
                              constraints: const BoxConstraints(maxWidth: 1480),
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.stretch,
                                children: <Widget>[
                                  _buildHero(),
                                  const SizedBox(height: 16),
                                  wide
                                      ? Row(
                                          crossAxisAlignment: CrossAxisAlignment.start,
                                          children: <Widget>[
                                            Expanded(
                                              flex: 4,
                                              child: _buildPairsPanel(),
                                            ),
                                            const SizedBox(width: 16),
                                            Expanded(
                                              flex: 8,
                                              child: _buildAlignmentsPanel(
                                                visibleAlignments,
                                                hiddenCount,
                                              ),
                                            ),
                                          ],
                                        )
                                      : Column(
                                          children: <Widget>[
                                            _buildPairsPanel(),
                                            const SizedBox(height: 16),
                                            _buildAlignmentsPanel(visibleAlignments, hiddenCount),
                                          ],
                                        ),
                                ],
                              ),
                            ),
                          ),
                        );
                      },
                    ),
        ),
      ),
    );
  }

  Widget _buildHero() {
    return Container(
      decoration: BoxDecoration(
        borderRadius: BorderRadius.circular(28),
        border: Border.all(color: Colors.white.withOpacity(0.1)),
        gradient: const LinearGradient(
          colors: <Color>[Color(0x66205093), Color(0xCC07111F)],
          begin: Alignment.topLeft,
          end: Alignment.bottomRight,
        ),
      ),
      padding: const EdgeInsets.all(20),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: <Widget>[
          Container(
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
            decoration: BoxDecoration(
              borderRadius: BorderRadius.circular(999),
              border: Border.all(color: const Color(0x6672E4FF)),
            ),
            child: const Text('Corpus ES-GL', style: TextStyle(color: Color(0xFF72E4FF))),
          ),
          const SizedBox(height: 12),
          const Text(
            'Buscador total de formas verbales',
            style: TextStyle(fontSize: 34, fontWeight: FontWeight.w800),
          ),
          const SizedBox(height: 8),
          const Text(
            'Busca por infinitivos, formas conjugadas, tiempo o persona y ordena los resultados en la misma experiencia que la web Angular.',
            style: TextStyle(color: Color(0xFFCADCF5)),
          ),
          const SizedBox(height: 18),
          Wrap(
            spacing: 12,
            runSpacing: 12,
            children: <Widget>[
              _buildStatCard(_pairs.length, 'Pares de infinitivos'),
              _buildStatCard(_alignments.length, 'Formas alineadas'),
              _buildStatCard(_totalMatchingAlignments, 'Resultados activos'),
            ],
          ),
        ],
      ),
    );
  }

  Widget _buildStatCard(int value, String label) {
    return Container(
      width: 220,
      padding: const EdgeInsets.all(16),
      decoration: BoxDecoration(
        color: const Color(0x99081120),
        borderRadius: BorderRadius.circular(18),
        border: Border.all(color: Colors.white.withOpacity(0.08)),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: <Widget>[
          Text(
            value.toString(),
            style: const TextStyle(fontSize: 26, fontWeight: FontWeight.w700),
          ),
          const SizedBox(height: 6),
          Text(label, style: const TextStyle(color: Color(0xFF9BB2D0))),
        ],
      ),
    );
  }

  Widget _buildPairsPanel() {
    final hiddenPairCount = math.max(_totalMatchingPairs - _visiblePairs.length, 0);

    return _Panel(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          Text('Pares relacionados', style: Theme.of(context).textTheme.titleMedium),
          const SizedBox(height: 4),
          Text(
            _pairSearchController.text.trim().isEmpty
                ? '${_pairs.length} pares disponibles'
                : '$_totalMatchingPairs pares coinciden',
            style: const TextStyle(color: Color(0xFF9BB2D0)),
          ),
          const SizedBox(height: 16),
          TextField(
            controller: _pairSearchController,
            onChanged: (_) => _applyPairFilters(),
            decoration: const InputDecoration(
              hintText: 'Buscar infinitivo o cualquier forma ES/GL',
            ),
          ),
          const SizedBox(height: 12),
          Wrap(
            spacing: 12,
            runSpacing: 12,
            children: <Widget>[
              SizedBox(
                width: 180,
                child: DropdownButtonFormField<PairSortField>(
                  value: _pairSortField,
                  decoration: const InputDecoration(labelText: 'Orden pares'),
                  items: const <DropdownMenuItem<PairSortField>>[
                    DropdownMenuItem(value: PairSortField.es, child: Text('ES')),
                    DropdownMenuItem(value: PairSortField.gl, child: Text('GL')),
                    DropdownMenuItem(value: PairSortField.alignmentCount, child: Text('N.º formas')),
                  ],
                  onChanged: (value) {
                    if (value == null) {
                      return;
                    }
                    setState(() => _pairSortField = value);
                    _applyPairFilters();
                  },
                ),
              ),
              FilledButton.tonal(
                onPressed: _togglePairDirection,
                child: Text(_pairSortDirection == SortDirection.asc ? 'A-Z' : 'Z-A'),
              ),
              FilledButton(
                onPressed: _selectedPair == null
                    ? null
                    : () {
                        setState(() => _selectedPair = null);
                        _applyAlignmentFilters();
                      },
                child: const Text('Limpiar selección'),
              ),
            ],
          ),
          const SizedBox(height: 16),
          SizedBox(
            height: 520,
            child: _visiblePairs.isEmpty
                ? const Center(child: Text('No hay pares que coincidan con la búsqueda actual.'))
                : ListView.separated(
                    itemCount: _visiblePairs.length,
                    separatorBuilder: (_, __) => const SizedBox(height: 8),
                    itemBuilder: (context, index) {
                      final pair = _visiblePairs[index];
                      final active = _selectedPair?.key == pair.key;
                      return InkWell(
                        borderRadius: BorderRadius.circular(18),
                        onTap: () {
                          setState(() => _selectedPair = pair);
                          _applyAlignmentFilters();
                        },
                        child: Container(
                          padding: const EdgeInsets.all(14),
                          decoration: BoxDecoration(
                            borderRadius: BorderRadius.circular(18),
                            border: Border.all(
                              color: active
                                  ? const Color(0xFF55A2FF)
                                  : Colors.white.withOpacity(0.08),
                            ),
                            gradient: active
                                ? const LinearGradient(
                                    colors: <Color>[Color(0x662F74C9), Color(0xAA081120)],
                                  )
                                : null,
                          ),
                          child: Row(
                            children: <Widget>[
                              Expanded(
                                child: Text('${pair.es} → ${pair.gl}'),
                              ),
                              const SizedBox(width: 12),
                              Text(
                                '${pair.alignmentCount} formas',
                                style: const TextStyle(color: Color(0xFFBFDBFE), fontSize: 12),
                              ),
                            ],
                          ),
                        ),
                      );
                    },
                  ),
          ),
          if (hiddenPairCount > 0)
            Padding(
              padding: const EdgeInsets.only(top: 12),
              child: Text(
                'Hay $hiddenPairCount pares adicionales. Refina la búsqueda para verlos.',
                style: const TextStyle(color: Color(0xFF93C5FD)),
              ),
            ),
        ],
      ),
    );
  }

  Widget _buildAlignmentsPanel(List<AlignmentRow> visibleAlignments, int hiddenCount) {
    return _Panel(
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: <Widget>[
          Text('Formas verbales alineadas', style: Theme.of(context).textTheme.titleMedium),
          const SizedBox(height: 4),
          Text(
            'Mostrando ${visibleAlignments.length} de $_totalMatchingAlignments resultados',
            style: const TextStyle(color: Color(0xFF9BB2D0)),
          ),
          const SizedBox(height: 16),
          Wrap(
            spacing: 12,
            runSpacing: 12,
            children: <Widget>[
              SizedBox(
                width: 320,
                child: TextField(
                  controller: _alignmentSearchController,
                  onChanged: (_) => _applyAlignmentFilters(),
                  decoration: const InputDecoration(
                    hintText: 'Buscar forma, tiempo, persona o infinitivo',
                  ),
                ),
              ),
              SizedBox(
                width: 220,
                child: DropdownButtonFormField<String>(
                  value: _selectedTense,
                  decoration: const InputDecoration(labelText: 'Tiempo'),
                  items: <DropdownMenuItem<String>>[
                    const DropdownMenuItem(value: 'ALL', child: Text('Todos los tiempos')),
                    ..._tenseOptions.map((value) => DropdownMenuItem(value: value, child: Text(value))),
                  ],
                  onChanged: (value) {
                    if (value == null) {
                      return;
                    }
                    setState(() => _selectedTense = value);
                    _applyAlignmentFilters();
                  },
                ),
              ),
              SizedBox(
                width: 220,
                child: DropdownButtonFormField<String>(
                  value: _selectedPerson,
                  decoration: const InputDecoration(labelText: 'Persona'),
                  items: <DropdownMenuItem<String>>[
                    const DropdownMenuItem(value: 'ALL', child: Text('Todas las personas')),
                    ..._personOptions.map((value) => DropdownMenuItem(value: value, child: Text(value))),
                  ],
                  onChanged: (value) {
                    if (value == null) {
                      return;
                    }
                    setState(() => _selectedPerson = value);
                    _applyAlignmentFilters();
                  },
                ),
              ),
              FilledButton.tonal(
                onPressed: () {
                  setState(() {
                    _selectedTense = 'ALL';
                    _selectedPerson = 'ALL';
                    _alignmentSearchController.clear();
                  });
                  _applyAlignmentFilters();
                },
                child: const Text('Limpiar filtros'),
              ),
            ],
          ),
          if (_missingAlignments)
            const Padding(
              padding: EdgeInsets.only(top: 12),
              child: Text(
                'Falta assets/data/alineaciones_completas.tsv. Ejecuta tool/sync_assets.ps1 para habilitar la búsqueda completa.',
                style: TextStyle(color: Color(0xFF9BB2D0)),
              ),
            ),
          if (hiddenCount > 0)
            Padding(
              padding: const EdgeInsets.only(top: 12),
              child: Text(
                'Hay $hiddenCount resultados adicionales ocultos. Refina la búsqueda para una lista más precisa.',
                style: const TextStyle(color: Color(0xFF93C5FD)),
              ),
            ),
          const SizedBox(height: 16),
          SingleChildScrollView(
            scrollDirection: Axis.horizontal,
            child: DataTable(
              columns: <DataColumn>[
                _sortableColumn('Infinitivo ES', AlignmentSortField.pairEs),
                _sortableColumn('Infinitivo GL', AlignmentSortField.pairGl),
                _sortableColumn('Forma ES', AlignmentSortField.es),
                _sortableColumn('Forma GL', AlignmentSortField.gl),
                _sortableColumn('Tiempo', AlignmentSortField.tense),
                _sortableColumn('Persona', AlignmentSortField.person),
              ],
              rows: visibleAlignments
                  .map(
                    (row) => DataRow(
                      cells: <DataCell>[
                        DataCell(Text(row.pairEs)),
                        DataCell(Text(row.pairGl)),
                        DataCell(Text(row.es)),
                        DataCell(Text(row.gl)),
                        DataCell(Text(row.tense)),
                        DataCell(Text(row.person)),
                      ],
                    ),
                  )
                  .toList(),
            ),
          ),
        ],
      ),
    );
  }

  DataColumn _sortableColumn(String label, AlignmentSortField field) {
    final selected = _alignmentSortField == field;
    final arrow = !selected ? '' : _alignmentSortDirection == SortDirection.asc ? ' ▲' : ' ▼';
    return DataColumn(
      label: InkWell(
        onTap: () => _setAlignmentSort(field),
        child: Text('$label$arrow'),
      ),
    );
  }
}

class _Panel extends StatelessWidget {
  const _Panel({required this.child});

  final Widget child;

  @override
  Widget build(BuildContext context) {
    return Container(
      decoration: BoxDecoration(
        borderRadius: BorderRadius.circular(24),
        border: Border.all(color: Colors.white.withOpacity(0.1)),
        gradient: const LinearGradient(
          colors: <Color>[Color(0xEE091426), Color(0xF508101E)],
          begin: Alignment.topCenter,
          end: Alignment.bottomCenter,
        ),
      ),
      padding: const EdgeInsets.all(18),
      child: child,
    );
  }
}
