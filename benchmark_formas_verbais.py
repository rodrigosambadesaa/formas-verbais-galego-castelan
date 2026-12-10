#!/usr/bin/env python3
"""Benchmark reproducible de las dos implementaciones de alineamiento.

La implementación original de Colab no es un programa ejecutable: contiene
comandos ``!`` y depende del estado del notebook. Por ello, la comparación
computacional se hace sobre la fase que ambas comparten: lectura de las mismas
salidas de LinguaKit y generación de las alineaciones simples, infinitivo
conjugado y tiempos compuestos.

Cada variante se ejecuta en un proceso separado para medir su pico de memoria
con ``ru_maxrss`` sin contaminarlo con la ejecución de la otra variante.
"""

from __future__ import annotations

import argparse
import json
import os
import shutil
import statistics
import subprocess
import sys
import tempfile
import time
from pathlib import Path


ROOT = Path(__file__).resolve().parent
DEFAULT_FIXTURE = ROOT / "tmp-inline-smoke" / "con_vbal.txt"


def _rss_mib() -> float:
    import resource

    value = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss
    # Linux reports KiB; macOS reports bytes.
    return value / (1024 * 1024) if sys.platform == "darwin" else value / 1024


def _cpu_seconds() -> float:
    import resource

    usage = resource.getrusage(resource.RUSAGE_SELF)
    return usage.ru_utime + usage.ru_stime


def _benchmark_ours(fixture: Path) -> dict[str, object]:
    import corpus_verbal as ours

    from copia_de_corpus_verbais_aliñados_adaptado import (
        align_compound,
        align_infinitivo_conxugado_only,
        align_simple,
        detect_conflicts,
        filter_conflicts,
        index_by_tense,
        load_literal_dicts,
        split_by_lang,
    )

    start = time.perf_counter()
    items = load_literal_dicts(fixture)
    conflicts = detect_conflicts(items)
    es_items, gl_items = split_by_lang(items)
    clean_es, clean_gl = filter_conflicts(es_items, gl_items, conflicts)
    ter_item = next(item for item in gl_items if item.get("verb") == "ter")

    rows: list[tuple[str, str, str, str]] = []
    logs: list[str] = []
    for es_item, gl_item in zip(clean_es, clean_gl):
        es_map = ours.build_tense_map(es_item)
        gl_map = ours.build_tense_map(gl_item)
        for tense_es, tense_gl in ours.SIMPLE_TENSE_PAIRS:
            ours.align_simple_pair(
                es_map, gl_map, tense_es, tense_gl,
                es_item["verb"], gl_item["verb"], rows, logs,
            )
        ours.align_infinitivo_conxugado(
            es_map, gl_map, es_item["verb"], gl_item["verb"], rows, logs,
        )
        ter_map = ours.build_tense_map(ter_item)
        for tense_es, tense_aux_gl in ours.COMPOUND_TENSE_PAIRS:
            ours.align_compound_pair(
                es_map, gl_map, ter_map, tense_es, tense_aux_gl,
                es_item["verb"], gl_item["verb"], rows, logs,
            )

    return {
        "implementation": "corpus_verbal.py",
        "rows": len(rows),
        "logs": len(logs),
        "pairs": len(clean_es),
        "elapsed_seconds": time.perf_counter() - start,
        "cpu_seconds": _cpu_seconds(),
        "rss_mib": _rss_mib(),
    }


def _child_main(implementation: str, fixture: Path) -> int:
    if implementation == "ours":
        result = _benchmark_ours(fixture)
    else:
        raise ValueError(f"Implementación desconocida: {implementation}")
    print(json.dumps(result, ensure_ascii=False))
    return 0


def _run_original_once(fixture: Path) -> dict[str, object]:
    """Ejecuta la lógica del notebook adaptado usando el fixture común."""
    with tempfile.TemporaryDirectory(prefix="benchmark-colab-") as temp:
        workdir = Path(temp)
        shutil.copy2(fixture, workdir / "con_vbal.txt")
        started = time.perf_counter()
        proc = subprocess.run(
            [sys.executable, str(ROOT / "copia_de_corpus_verbais_aliñados_adaptado.py"),
             "--workdir", str(workdir), "--reuse-existing"],
            cwd=ROOT,
            text=True,
            capture_output=True,
            check=True,
        )
        summary = json.loads(proc.stdout)
        # The child process does not expose resource usage, so rerun through
        # the child benchmark mode below for a clean per-process measurement.
        del summary
        return {"elapsed_seconds": time.perf_counter() - started}


def _run_original_measured(fixture: Path) -> dict[str, object]:
    with tempfile.TemporaryDirectory(prefix="benchmark-colab-") as temp:
        workdir = Path(temp)
        shutil.copy2(fixture, workdir / "con_vbal.txt")
        script = (
            "import json, resource, subprocess, sys, time; "
            "s=time.perf_counter(); "
            "p=subprocess.run([sys.executable, sys.argv[1], '--workdir', sys.argv[2], '--reuse-existing'], "
            "cwd=sys.argv[3], text=True, capture_output=True, check=True); "
            "x=json.loads(p.stdout); "
            "u=resource.getrusage(resource.RUSAGE_CHILDREN); "
            "x.update(elapsed_seconds=time.perf_counter()-s, cpu_seconds=u.ru_utime+u.ru_stime, rss_mib=u.ru_maxrss/1024); "
            "print(json.dumps(x, ensure_ascii=False))"
        )
        proc = subprocess.run(
            [sys.executable, "-c", script,
             str(ROOT / "copia_de_corpus_verbais_aliñados_adaptado.py"),
             str(workdir), str(ROOT)],
            cwd=ROOT, text=True, capture_output=True, check=True,
        )
        result = json.loads(proc.stdout)
        result["implementation"] = "copia_de_corpus_verbais_aliñados.py (lógica original)"
        result["rows"] = result.pop("full_rows")
        result["logs"] = result.pop("conflict_rows")
        result["pairs"] = result.pop("pairs_clean")
        return result


def _run_ours_measured(fixture: Path) -> dict[str, object]:
    proc = subprocess.run(
        [sys.executable, str(Path(__file__)), "--child", "ours", "--fixture", str(fixture)],
        cwd=ROOT, text=True, capture_output=True, check=True,
    )
    return json.loads(proc.stdout)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fixture", type=Path, default=DEFAULT_FIXTURE)
    parser.add_argument("--iterations", type=int, default=5)
    parser.add_argument("--child", choices=["ours"])
    args = parser.parse_args()
    if args.child:
        return _child_main(args.child, args.fixture)

    fixture = args.fixture.resolve()
    if not fixture.exists():
        parser.error(f"No existe el fixture: {fixture}")
    if args.iterations < 1:
        parser.error("--iterations debe ser >= 1")

    results: dict[str, list[dict[str, object]]] = {"original": [], "ours": []}
    # Warm-up independiente, no incluido en las estadísticas.
    _run_original_measured(fixture)
    _run_ours_measured(fixture)
    for _ in range(args.iterations):
        results["original"].append(_run_original_measured(fixture))
        results["ours"].append(_run_ours_measured(fixture))

    report: dict[str, object] = {
        "fixture": str(fixture.relative_to(ROOT) if fixture.is_relative_to(ROOT) else fixture),
        "iterations": args.iterations,
        "results": results,
        "median": {},
    }
    for key, samples in results.items():
        report["median"][key] = {
            "elapsed_seconds": statistics.median(float(x["elapsed_seconds"]) for x in samples),
            "cpu_seconds": statistics.median(float(x["cpu_seconds"]) for x in samples),
            "rss_mib": statistics.median(float(x["rss_mib"]) for x in samples),
            "rows": samples[0]["rows"],
            "pairs": samples[0]["pairs"],
        }
    print(json.dumps(report, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

