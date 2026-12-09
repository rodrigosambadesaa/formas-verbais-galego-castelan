import tempfile
import unittest
from pathlib import Path

from corpus_verbal import write_outputs


class WriteOutputsTests(unittest.TestCase):
    def test_keeps_equal_forms_from_different_infinitive_pairs(self) -> None:
        rows = [
            ("como", "como", "PI-PI", "1PS", "comer", "comer"),
            ("como", "como", "PI-PI", "1PS", "comer", "xantar"),
            ("como", "como", "PI-PI", "1PS", "comer", "comer"),
        ]

        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "alignments.tsv"
            log = Path(directory) / "alignments.log"

            write_outputs(output, log, rows, [])

            self.assertEqual(
                output.read_text(encoding="utf-8").splitlines(),
                [
                    "como\tcomo\tPI-PI\t1PS\tcomer\tcomer",
                    "como\tcomo\tPI-PI\t1PS\tcomer\txantar",
                ],
            )
            self.assertIn("Sin incidencias.", log.read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
