"""ดึงรายชื่อปั๊มน้ำมัน / LPG / NGV / จุดชาร์จ EV ทั้งประเทศจาก OpenStreetMap แล้วเขียนเป็น data/stations.json

แอพดาวน์โหลดไฟล์นี้เก็บไว้ในเครื่อง จึงค้นหาปั๊มใกล้ตัวได้ทันทีโดยไม่ต้องรอเซิร์ฟเวอร์
รันสัปดาห์ละครั้งก็พอ (ข้อมูลปั๊มไม่ได้เปลี่ยนบ่อย)

รูปแบบไฟล์ (หนึ่งแห่งต่อบรรทัด เพื่อให้ git เก็บเฉพาะส่วนที่เปลี่ยน):
  stations: [lat, lon, ชื่อ, ยี่ห้อ, ประเภท, ข้อมูลหัวชาร์จ]
  ยี่ห้อ = ptt/bcp/shell/caltex/pt/susco หรือ "" ถ้าเป็นยี่ห้ออื่น
  ประเภท = ตัวอักษรรวมกัน F=น้ำมัน L=LPG N=NGV E=EV เช่น "FLE"

ข้อมูล © OpenStreetMap contributors (ODbL)
ใช้ไลบรารีมาตรฐานของ Python เท่านั้น
"""

from __future__ import annotations

import json
import math
import re
import sys
import urllib.parse
import urllib.request
from datetime import datetime, timedelta, timezone
from pathlib import Path

BKK = timezone(timedelta(hours=7))
ROOT = Path(__file__).resolve().parent.parent
OUT_FILE = ROOT / "data" / "stations.json"

UA = "fuel-price-th/1.0 (weekly station list; github.com/lonelyfox1/fuel-price-th)"
ENDPOINTS = [
    "https://overpass-api.de/api/interpreter",
    "https://overpass.kumi.systems/api/interpreter",
]
QUERY = """[out:json][timeout:600];
area["ISO3166-1"="TH"][admin_level=2]->.th;
(nwr["amenity"="fuel"](area.th);nwr["amenity"="charging_station"](area.th););
out center tags;"""

# ถ้าได้น้อยกว่านี้ถือว่าผลผิดปกติ ไม่เขียนทับไฟล์เดิม
MIN_STATIONS = 2000

BRAND_PATTERNS = [
    ("ptt", re.compile(r"\bptt\b|ปตท|pttor|ptt station", re.I)),
    # บางจากซื้อเอสโซ่ประเทศไทยแล้วทยอยเปลี่ยนป้ายเป็นบางจาก จึงนับเอสโซ่เป็นบางจาก
    ("bcp", re.compile(r"bangchak|banchak|บางจาก|evolt|\besso\b|เอสโซ่", re.I)),
    ("shell", re.compile(r"shell|เชลล์|เชล", re.I)),
    ("caltex", re.compile(r"caltex|คาลเท็กซ์|คาลเทกซ์", re.I)),
    ("susco", re.compile(r"susco|ซัสโก้", re.I)),
    ("pt", re.compile(r"^pt\b|\bpt station|\bptg\b|พีที", re.I)),
]
# "แก๊ส" แต่ไม่ใช่ "แก๊สโซฮอล์"
LPG_NAME = re.compile(
    r"\blpg\b|autogas|auto gas|แอลพีจี|แก๊ส(?!โซ)|ก๊าซหุงต้ม|unique gas|ยูนิค|siam ?gas|สยามแก๊ส|\bwp\b|world ?gas|เวิลด์แก๊ส", re.I
)
NGV_NAME = re.compile(r"\bngv\b|\bcng\b|เอ็นจีวี", re.I)
GAS_ONLY_NAME = re.compile(r"autogas|auto gas|ออโต้แก๊ส|\bngv\b|\blpg\b", re.I)
NON_LIQUID = {"lpg", "cng", "ngv", "lng", "electricity", "adblue", "h2", "hydrogen", "biogas"}
SOCKETS = [
    ("type2_combo", "CCS2"),
    ("chademo", "CHAdeMO"),
    ("type2", "Type 2"),
    ("type2_cable", "Type 2"),
    ("type1_combo", "CCS1"),
    ("type1", "Type 1"),
    ("gb_t", "GB/T"),
    ("gb_t_dc", "GB/T DC"),
    ("tesla_supercharger", "Tesla"),
]
KW = re.compile(r"(\d+(?:\.\d+)?)\s*(kw|kva)?", re.I)
# ชื่อที่ไม่ได้บอกอะไร ถือว่าไม่มีชื่อ (แอพจะแสดงเป็นยี่ห้อ/ประเภทแทน)
GENERIC_NAMES = {
    "fuel station", "gas station", "petrol station", "independent", "independant", "independent fuel station",
    "noname", "no name", "brand", "fuel", "lpg", "lpg station", "ngv", "ปั๊มน้ำมัน", "ปั๊ม", "ปั๊มแก๊ส",
}
MERGE_M = 80  # จุดชาร์จที่ห่างจากปั๊มไม่เกินนี้ ถือว่าอยู่ในปั๊ม


def brand_of(tags: dict) -> str:
    for f in ("brand", "brand:en", "brand:th", "name", "name:en", "name:th", "operator", "network"):
        v = (tags.get(f) or "").strip()
        if not v:
            continue
        for bid, pat in BRAND_PATTERNS:
            if pat.search(v):
                return bid
    return ""


def _yes(tags: dict, key: str) -> bool:
    v = (tags.get(key) or "").lower()
    return v == "yes" or (v.isdigit() and int(v) > 0)


def _names(tags: dict) -> str:
    return " ".join(tags.get(k, "") for k in ("name", "name:th", "name:en", "brand", "operator"))


def fuel_kinds(tags: dict, brand: str) -> str:
    """ปั๊มขายอะไรบ้าง ดูจากแท็ก fuel:* ก่อน ถ้าไม่มีค่อยเดาจากชื่อ"""
    n = _names(tags)
    fuel_keys = [k for k in tags if k.startswith("fuel:")]
    lpg_name = bool(LPG_NAME.search(n))
    ngv_name = bool(NGV_NAME.search(n))
    liquid_tagged = any(k[5:] not in NON_LIQUID and _yes(tags, k) for k in fuel_keys)
    any_tagged = any(_yes(tags, k) for k in fuel_keys)
    if liquid_tagged:
        liquid = True
    elif brand:
        # ปั๊ม 6 ยี่ห้อถือว่ามีน้ำมัน ยกเว้นชื่อบอกชัดว่าเป็นปั๊มแก๊ส (เช่น ปตท. ออโต้แก๊ส)
        liquid = not GAS_ONLY_NAME.search(n)
    elif any_tagged:
        liquid = False  # มีแท็ก fuel:* แต่ไม่มีน้ำมันเลย = ปั๊มแก๊สล้วน
    else:
        liquid = not (lpg_name or ngv_name)
    k = ""
    if liquid:
        k += "F"
    if _yes(tags, "fuel:lpg") or lpg_name:
        k += "L"
    if _yes(tags, "fuel:cng") or _yes(tags, "fuel:ngv") or ngv_name:
        k += "N"
    if _yes(tags, "fuel:electricity"):
        k += "E"
    return k or "F"


def ev_info(tags: dict) -> str:
    """หัวชาร์จและกำลังไฟสูงสุด เช่น "CCS2 · Type 2 · 120 kW" """
    sockets = []
    for key, label in SOCKETS:
        v = tags.get(f"socket:{key}", "")
        if v and v not in ("no", "0") and label not in sockets:
            sockets.append(label)
    best = None
    for k, v in tags.items():
        if k.endswith(":output") or k in ("charging_station:output", "output"):
            m = KW.search(v)
            if not m:
                continue
            x = float(m.group(1))
            if not m.group(2) and x > 1000:
                x /= 1000  # บางที่ใส่เป็นวัตต์
            best = x if best is None else max(best, x)
    parts = sockets[:]
    if best:
        parts.append(f"{best:g} kW")
    return " · ".join(parts)


def _dist(a: tuple, b: tuple) -> float:
    lat1, lon1, lat2, lon2 = map(math.radians, (a[0], a[1], b[0], b[1]))
    h = math.sin((lat2 - lat1) / 2) ** 2 + math.cos(lat1) * math.cos(lat2) * math.sin((lon2 - lon1) / 2) ** 2
    return 2 * 6_371_000 * math.asin(math.sqrt(h))


def build(elements: list[dict]) -> list[list]:
    pumps: list[dict] = []
    chargers: list[dict] = []
    for e in elements:
        tags = e.get("tags") or {}
        lat = e.get("lat", (e.get("center") or {}).get("lat"))
        lon = e.get("lon", (e.get("center") or {}).get("lon"))
        if lat is None or lon is None:
            continue
        name = next((tags[k].strip() for k in ("name:th", "name", "brand", "name:en", "operator", "network") if tags.get(k, "").strip()), "")
        if name.lower() in GENERIC_NAMES:
            name = ""
        brand = brand_of(tags)
        if tags.get("amenity") == "charging_station":
            chargers.append({"lat": lat, "lon": lon, "name": name, "brand": brand, "kinds": "E", "ev": ev_info(tags)})
        else:
            kinds = fuel_kinds(tags, brand)
            pumps.append({"lat": lat, "lon": lon, "name": name, "brand": brand, "kinds": kinds, "ev": ev_info(tags) if "E" in kinds else ""})

    # ตารางกริด ~110 ม. ไว้หาปั๊มใกล้จุดชาร์จได้เร็ว
    grid: dict[tuple, list[int]] = {}
    for i, p in enumerate(pumps):
        grid.setdefault((round(p["lat"] * 1000), round(p["lon"] * 1000)), []).append(i)

    standalone = []
    for c in chargers:
        gy, gx = round(c["lat"] * 1000), round(c["lon"] * 1000)
        best, best_d = None, MERGE_M + 1
        for dy in (-1, 0, 1):
            for dx in (-1, 0, 1):
                for i in grid.get((gy + dy, gx + dx), ()):
                    p = pumps[i]
                    if c["brand"] and p["brand"] and c["brand"] != p["brand"]:
                        continue
                    d = _dist((c["lat"], c["lon"]), (p["lat"], p["lon"]))
                    if d < best_d:
                        best, best_d = i, d
        if best is None:
            standalone.append(c)
        else:
            p = pumps[best]
            if "E" not in p["kinds"]:
                p["kinds"] += "E"
            p["ev"] = p["ev"] or c["ev"]

    rows = [
        [round(s["lat"], 5), round(s["lon"], 5), s["name"], s["brand"], s["kinds"], s["ev"]]
        for s in pumps + standalone
    ]
    rows.sort(key=lambda r: (r[0], r[1], r[2]))
    return rows


def render(rows: list[list], now: datetime) -> str:
    head = {
        "schema": 1,
        "updated_at": now.isoformat(timespec="seconds"),
        "source": "OpenStreetMap",
        "license": "© OpenStreetMap contributors, ODbL",
        "count": len(rows),
        "fields": ["lat", "lon", "name", "brand", "kinds", "ev"],
    }
    lines = [json.dumps(r, ensure_ascii=False, separators=(",", ":")) for r in rows]
    h = json.dumps(head, ensure_ascii=False, separators=(",", ":"))[:-1]
    return h + ',"stations":[\n' + ",\n".join(lines) + "\n]}\n"


def fetch() -> list[dict]:
    body = urllib.parse.urlencode({"data": QUERY}).encode()
    last = None
    for ep in ENDPOINTS:
        try:
            req = urllib.request.Request(ep, data=body, headers={"User-Agent": UA})
            with urllib.request.urlopen(req, timeout=900) as r:
                return json.loads(r.read().decode("utf-8"))["elements"]
        except Exception as e:  # noqa: BLE001
            print(f"WARN {ep}: {e}", file=sys.stderr)
            last = e
    raise RuntimeError(f"ดึงจาก Overpass ไม่ได้: {last}")


def main() -> int:
    rows = build(fetch())
    if len(rows) < MIN_STATIONS:
        print(f"ERROR: ได้แค่ {len(rows)} แห่ง น้อยผิดปกติ ไม่เขียนทับไฟล์เดิม", file=sys.stderr)
        return 1
    OUT_FILE.parent.mkdir(parents=True, exist_ok=True)
    OUT_FILE.write_text(render(rows, datetime.now(BKK)), "utf-8")
    kinds = {k: sum(k in r[4] for r in rows) for k in "FLNE"}
    print(f"OK {len(rows)} แห่ง: น้ำมัน {kinds['F']}, LPG {kinds['L']}, NGV {kinds['N']}, EV {kinds['E']}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
