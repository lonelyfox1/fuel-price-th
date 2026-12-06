"""ทดสอบการจัดประเภทปั๊มและรวมจุดชาร์จเข้ากับปั๊ม (ข้อมูลตัวอย่างสมมติตามรูปแบบ Overpass)"""

import json
import sys
import unittest
from datetime import datetime
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent))

import fetch_stations as fs  # noqa: E402


def node(lat, lon, **tags):
    return {"type": "node", "lat": lat, "lon": lon, "tags": tags}


class StationTests(unittest.TestCase):
    def test_brand(self):
        self.assertEqual(fs.brand_of({"brand": "PTT Station"}), "ptt")
        self.assertEqual(fs.brand_of({"name": "ปั๊มบางจาก สุขุมวิท"}), "bcp")
        self.assertEqual(fs.brand_of({"name": "PT"}), "pt")
        self.assertEqual(fs.brand_of({"name": "PEA VOLTA"}), "")
        self.assertEqual(fs.brand_of({"name": "Banchak Station"}), "bcp")
        self.assertEqual(fs.brand_of({"name": "เอสโซ่"}), "bcp")

    def test_kinds(self):
        self.assertEqual(fs.fuel_kinds({"name": "ปตท."}, "ptt"), "F")
        self.assertEqual(fs.fuel_kinds({"name": "ปตท.", "fuel:lpg": "yes"}, "ptt"), "FL")
        self.assertEqual(fs.fuel_kinds({"name": "ปตท. ออโต้แก๊ส"}, "ptt"), "L")
        self.assertEqual(fs.fuel_kinds({"name": "ยูนิคแก๊ส"}, ""), "L")
        self.assertEqual(fs.fuel_kinds({"name": "ปั๊มแก๊สโซฮอล์ชุมชน"}, ""), "F")
        self.assertEqual(fs.fuel_kinds({"name": "NGV บางนา", "fuel:cng": "yes"}, ""), "N")
        self.assertEqual(fs.fuel_kinds({"fuel:diesel": "yes", "fuel:cng": "yes"}, ""), "FN")

    def test_ev_info(self):
        self.assertEqual(fs.ev_info({"socket:type2_combo": "2", "socket:type2_combo:output": "120 kW", "socket:type2": "1"}), "CCS2 · Type 2 · 120 kW")
        self.assertEqual(fs.ev_info({"charging_station:output": "50000"}), "50 kW")
        self.assertEqual(fs.ev_info({}), "")

    def test_merge_charger_into_pump(self):
        rows = fs.build([
            node(13.70000, 100.60000, amenity="fuel", brand="PTT"),
            node(13.70030, 100.60010, amenity="charging_station", name="PTT EV Station PluZ", **{"socket:type2_combo": "1"}),
            node(13.75000, 100.55000, amenity="charging_station", name="EA Anywhere"),
            {"type": "way", "center": {"lat": 13.8, "lon": 100.5}, "tags": {"amenity": "fuel", "name": "Shell"}},
        ])
        self.assertEqual(len(rows), 3)
        self.assertEqual(fs.build([node(13.0, 100.0, amenity="fuel", name="Fuel Station")])[0][2], "")
        ptt = next(r for r in rows if r[3] == "ptt")
        self.assertEqual((ptt[4], ptt[5]), ("FE", "CCS2"))
        ea = next(r for r in rows if r[2] == "EA Anywhere")
        self.assertEqual((ea[3], ea[4]), ("", "E"))

    def test_render_is_valid_json(self):
        text = fs.render([[13.7, 100.6, "ปตท.", "ptt", "F", ""]], datetime(2026, 12, 6))
        d = json.loads(text)
        self.assertEqual(d["count"], 1)
        self.assertEqual(d["stations"][0][2], "ปตท.")


if __name__ == "__main__":
    unittest.main()
