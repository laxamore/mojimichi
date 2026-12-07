"""Unit tests for the pipeline helpers (no downloads needed): python3 -m unittest discover tests"""

import unittest
from pathlib import Path

from dictbuilder.build import _kanji_candidates, _match_reading, schema_statements
from dictbuilder.kana import kanji_in, kata_to_hira, reading_variants
from dictbuilder.learning_path import WordCandidate, build_path
from dictbuilder.loaders import KanjiEntry, _priority_from_tags
from dictbuilder.strokes import format_path, parse_path, sample


def kanji(lit, grade, freq, on=("セイ",), kun=()):
    return KanjiEntry(lit, 5, grade, freq, None, ["m"], list(on), list(kun), [])


class KanaTest(unittest.TestCase):
    def test_kata_to_hira(self):
        self.assertEqual(kata_to_hira("ガッコウ"), "がっこう")

    def test_reading_variants(self):
        self.assertIn("がっ", reading_variants("がく"))
        self.assertIn("ば", reading_variants("は"))
        self.assertIn("ぱ", reading_variants("は"))

    def test_kanji_in(self):
        self.assertEqual(kanji_in("学生々"), ["学", "生"])


class ReadingTest(unittest.TestCase):
    def test_match_rendaku_and_gemination(self):
        k = kanji("学", 1, 10, on=("ガク",))
        cands = _kanji_candidates(k)
        self.assertEqual(_match_reading("がっ", cands), "がく")
        self.assertIsNone(_match_reading("まな", cands))

    def test_regular_readings_preferred(self):
        k = kanji("亜", 8, 1000, on=("ア",), kun=("つ.ぐ",))
        k.reg_on = ["あ"]
        self.assertEqual(_kanji_candidates(k), {"あ": "on", "つ": "kun"})


class TaughtReadingTest(unittest.TestCase):
    def test_on_yomi_preferred_when_used(self):
        from collections import Counter
        from dictbuilder.build import _taught_reading

        # 入: kun い dominates, but にゅう is common too -> teach にゅう.
        self.assertEqual(_taught_reading(Counter({"い": 87, "にゅう": 75}), {"い": "kun", "にゅう": "on"}), "にゅう")
        # 何: か is barely used -> keep なに.
        self.assertEqual(_taught_reading(Counter({"なに": 280, "か": 16}), {"なに": "kun", "か": "on"}), "なに")


class PriorityTest(unittest.TestCase):
    def test_nf_band_wins(self):
        self.assertEqual(_priority_from_tags(["news1", "nf03"]), 3)
        self.assertEqual(_priority_from_tags(["ichi1"]), 24)
        self.assertEqual(_priority_from_tags([]), 100)


class StrokeTest(unittest.TestCase):
    def test_relative_and_smooth_commands(self):
        cubics = parse_path("M10,10c1,1 2,2 3,3s4,4 5,5l1,1")
        self.assertEqual(len(cubics), 3)
        self.assertEqual(cubics[0][3], (13.0, 13.0))
        self.assertEqual(cubics[1][1], (14.0, 14.0))  # reflected control point
        self.assertEqual(cubics[2][3], (19.0, 19.0))

    def test_format_round_trips_start(self):
        text = format_path(parse_path("M1,2 L3,4"))
        self.assertTrue(text.startswith("1 2,"))

    def test_sample_is_evenly_spaced(self):
        pts = sample(parse_path("M0,0 L32,0"), 33)
        self.assertEqual(len(pts), 33)
        self.assertAlmostEqual(pts[16][0], 16.0, places=1)


class PathTest(unittest.TestCase):
    def test_prerequisites_come_first_and_words_follow_kanji(self):
        ks = {
            "口": kanji("口", 1, 50),
            "日": kanji("日", 1, 1),
            "語": kanji("語", 2, 300),
            "言": kanji("言", 2, 100),
        }
        krad = {"語": ["言", "五", "口"], "言": ["言", "口", "亠"], "口": ["口"], "日": ["日"]}
        words = [WordCandidate(1, "日語", 5), WordCandidate(2, "口", 10)]
        items, prereqs = build_path(ks, krad, words, kanji_per_level=2, words_per_kanji=3)
        order = [i.item_key for i in items]
        self.assertLess(order.index("k:口"), order.index("k:言"))
        self.assertLess(order.index("k:言"), order.index("k:語"))
        self.assertIn("c:五", prereqs["k:語"])
        word_level = next(i.level for i in items if i.item_key == "w:1:日語")
        kanji_level = max(i.level for i in items if i.item_key in ("k:日", "k:語"))
        self.assertEqual(word_level, kanji_level)

    def test_rare_part_does_not_hold_back_a_common_kanji(self):
        ks = {"新": kanji("新", 1, 51), "斤": kanji("斤", 1, 2500)}
        ks.update({c: kanji(c, 1, 100 + i) for i, c in enumerate("一二三四五六七八九十")})
        krad = {"新": ["斤"], "斤": ["斤"], **{c: [c] for c in "一二三四五六七八九十"}}
        items, _ = build_path(ks, krad, [], kanji_per_level=4, words_per_kanji=1)
        order = [i.item_key for i in items if i.item_type == "kanji"]
        self.assertEqual(order[:2], ["k:斤", "k:新"])

    def test_each_kanji_keeps_its_own_word(self):
        ks = {"見": kanji("見", 1, 20), "会": kanji("会", 2, 10), "意": kanji("意", 3, 30)}
        krad = {"見": ["見"], "会": ["会"], "意": ["意"]}
        # Compounds that outrank 見る would fill 見's slots on their own.
        words = [WordCandidate(i, f, 1) for i, f in enumerate(["会見", "意見", "見方", "見直し", "見通し", "見解"], 1)]
        words += [WordCandidate(7, "見る", 14, 5), WordCandidate(8, "会見場", 2)]
        items, _ = build_path(ks, krad, words, kanji_per_level=3, words_per_kanji=1)
        keys = [i.item_key for i in items]
        self.assertIn("w:7:見る", keys)
        self.assertEqual(next(i.track for i in items if i.item_key == "w:7:見る"), "main")


class CoverageTest(unittest.TestCase):
    def test_counts_every_language_folder(self):
        import json
        import sqlite3
        import tempfile

        from dictbuilder.coverage import compute

        db = sqlite3.connect(":memory:")
        db.executescript("""
            CREATE TABLE path_item (seq, level, item_type, item_key, track);
            CREATE TABLE word (ent_seq, common);
            CREATE TABLE mnemonic (item_key, lang, kind, text, draft);
            INSERT INTO path_item VALUES (1, 1, 'kanji', 'k:空', 'main'), (2, 1, 'word', 'w:10:空', 'main');
            INSERT INTO word VALUES (10, 1), (11, 1), (12, 0);
            INSERT INTO mnemonic VALUES ('k:空', 'en', 'meaning', 'm', 0), ('k:空', 'en', 'reading', 'r', 1);
        """)
        with tempfile.TemporaryDirectory() as tmp:
            for lang, verified in (("id", True), ("xx", False)):
                d = Path(tmp) / "translations" / lang
                d.mkdir(parents=True)
                d.joinpath("kanji.json").write_text(json.dumps({"空": {"meanings": ["langit"], "verified": verified}}))
                d.joinpath("words.json").write_text(json.dumps({"11": {"senses": {"0": {"glosses": ["kosong"], "verified": verified}}}}))
            cov = compute(db, Path(tmp))
        self.assertEqual(cov["totals"]["common_words"], 2)
        self.assertEqual(cov["languages"]["id"]["meanings"]["course_kanji"], [1, 1])
        self.assertEqual(cov["languages"]["xx"]["meanings"]["common_words"], [1, 0])
        self.assertEqual(cov["languages"]["en"]["mnemonics"], [1, 0])


class SchemaTest(unittest.TestCase):
    def test_reads_create_statements_from_app_schema(self):
        from dictbuilder.__main__ import DEFAULT_SQ

        statements = schema_statements(DEFAULT_SQ)
        self.assertTrue(any(s.startswith("CREATE TABLE kanji") for s in statements))
        self.assertFalse(any(":" in s.splitlines()[0] for s in statements))


if __name__ == "__main__":
    unittest.main()


class ExtraAnswersTest(unittest.TestCase):
    def test_drops_listed_and_ignored_variants(self):
        from dictbuilder.answers import clean

        item = {"listed": ["sebelumnya", "lebih dulu", "pergi (ke suatu tempat)"]}
        got = clean(item, ["Sebelum", "sebelumnya", "yang lebih dulu", "pergi", "dahulu", "dahulu", "先", "x" * 41])
        # "sebelum" differs from a listed meaning only by -nya, which the app already ignores.
        self.assertEqual(got, ["dahulu"])
