"""ทดสอบตัวอ่านข้อมูลกับไฟล์ตัวอย่างจริง (เก็บไว้ 4 ธ.ค. 2569)

รัน: python -m unittest discover -s scraper/tests
"""

import sys
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))

import fetch_prices as fp  # noqa: E402

FIX = HERE / "fixtures"


def read(name):
    return (FIX / name).read_text("utf-8")


class ParserTests(unittest.TestCase):
    def test_kapook_has_all_brands(self):
        k = fp.parse_kapook(read("kapook.html"))
        for _, _, sid in fp.BRANDS:
            self.assertIn(sid, k, sid)
            self.assertGreaterEqual(len(k[sid]), 5, sid)
        shell = {i["name"]: i["price"] for i in k["brand-shell"]}
        self.assertEqual(shell["เชลล์ วี-เพาเวอร์ แก๊สโซฮอล์ 95"], 51.84)

    def test_pttor(self):
        eff, prices = fp.parse_pttor(read("pttor.xml"))
        self.assertEqual(eff, "2026-12-03")
        self.assertEqual(prices["g95"], 38.19)
        self.assertEqual(prices["p95"], 47.05)
        self.assertEqual(prices["p98"], 49.05)

    def test_bangchak(self):
        b = fp.parse_bangchak(read("bangchak.json"))
        self.assertEqual(b["announced_at"], "2026-12-02T20:00")
        g = {p["grade"]: p for p in b["products"]}
        self.assertEqual(g["g95"]["today"], 38.19)
        self.assertEqual(g["p98"]["name"], "ไฮ พรีเมียม 98 พลัส")
        self.assertEqual(g["dprem"]["today"], 49.05)

    def test_classify(self):
        c = fp.classify
        self.assertEqual(c("เชลล์ วี-เพาเวอร์ ดีเซล", "พรีเมียม"), "dprem")
        self.assertEqual(c("เชลล์ วี-เพาเวอร์ แก๊สโซฮอล์ 95", "พรีเมียม"), "p95")
        self.assertEqual(c("แก๊สโซฮอล์ 99 พรีเมียม", "พรีเมียม"), "p98")
        self.assertEqual(c("ไฮดีเซล S"), "b7")
        self.assertEqual(c("ดีเซล B20", "ดีเซล"), "b20")
        self.assertEqual(c("แก๊สโซฮอล์ E20 S EVO"), "e20")
        self.assertEqual(c("เบนซิน 95", "เบนซิน"), "b95")
        self.assertEqual(c("แก๊ส NGV", "NGV"), "ngv")

    def test_every_kapook_item_gets_a_grade(self):
        k = fp.parse_kapook(read("kapook.html"))
        for _, _, sid in fp.BRANDS:
            for it in k[sid]:
                self.assertIsNotNone(fp.classify(it["name"], it["category"]), it)

    def test_build_full(self):
        errs = []
        r = fp.build(
            fp.parse_kapook(read("kapook.html")),
            fp.parse_pttor(read("pttor.xml")),
            fp.parse_bangchak(read("bangchak.json")),
            None,
            errs,
        )
        self.assertEqual([b["id"] for b in r["brands"]], [b[0] for b in fp.BRANDS])
        self.assertTrue(all(not b["stale"] for b in r["brands"]))
        self.assertEqual(errs, [])  # ราคาทางการตรงกับ kapook
        self.assertFalse(r["tomorrow"]["has_change"])
        self.assertEqual(r["effective_date"], "2026-12-03")

    def test_build_fallback_to_previous(self):
        prev = fp.build(fp.parse_kapook(read("kapook.html")), None, None, None, [])
        errs = []
        r = fp.build(None, fp.parse_pttor(read("pttor.xml")), None, prev, errs)
        by = {b["id"]: b for b in r["brands"]}
        self.assertFalse(by["ptt"]["stale"])
        self.assertTrue(by["shell"]["stale"])
        self.assertEqual(len(r["brands"]), 6)


    def test_eppo_lpg(self):
        lpg = fp.parse_eppo_lpg(read("eppo_lpg.json"))
        items = {i["id"]: i for i in lpg["items"]}
        self.assertEqual((items["ptt"]["min"], items["ptt"]["max"]), (14.74, 15.96))
        self.assertEqual((items["wp"]["min"], items["wp"]["max"]), (15.24, 15.24))
        self.assertNotIn("big", items)  # "-" = ไม่มีขาย
        self.assertEqual(lpg["items"], sorted(lpg["items"], key=lambda i: (i["min"], i["max"])))

    def test_lpg_kept_when_fetch_fails(self):
        prev = {"lpg": {"items": [{"id": "ptt", "min": 15.0, "max": 15.0}]}}
        out = fp.build(None, None, None, prev, [], None)
        self.assertTrue(out["lpg"]["stale"])


if __name__ == "__main__":
    unittest.main()
