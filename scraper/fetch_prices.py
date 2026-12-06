"""ดึงราคาน้ำมันขายปลีก กทม. ของ 6 ยี่ห้อ แล้วเขียนเป็น data/prices.json

แหล่งข้อมูล
- ปตท./OR : API ของ OR (SOAP)            -> ราคาวันนี้
- บางจาก  : API ของบางจาก (JSON)         -> ราคาเมื่อวาน / วันนี้ / พรุ่งนี้
- ทุกยี่ห้อ: gasprice.kapook.com (HTML)  -> รายการน้ำมันครบทุกยี่ห้อ
- LPG     : API ของ สนพ. (eppo.go.th)     -> ราคา LPG รถยนต์ (บาท/ลิตร) แยกบริษัท

ราคาจาก API ทางการของ ปตท. และบางจากจะใช้แทนราคาจาก kapook เมื่อเกรดตรงกัน
ถ้าแหล่งใดล้ม ยี่ห้อนั้นจะใช้ข้อมูลเดิมจากไฟล์ล่าสุดและติดธง stale=true

ใช้ไลบรารีมาตรฐานของ Python เท่านั้น
"""

from __future__ import annotations

import html
import json
import re
import sys
import urllib.request
from datetime import datetime, timedelta, timezone
from pathlib import Path

BKK = timezone(timedelta(hours=7))
ROOT = Path(__file__).resolve().parent.parent
OUT_FILE = ROOT / "data" / "prices.json"
HISTORY_DIR = ROOT / "data" / "history"

UA = "Mozilla/5.0 (Linux; Android 16) fuel-price-th/1.0"
TIMEOUT = 30

BANGCHAK_URL = "https://oil-price.bangchak.co.th/ApiOilPrice2/th"
PTTOR_URL = "https://orapiweb.pttor.com/oilservice/OilPrice.asmx"
KAPOOK_URL = "https://gasprice.kapook.com/gasprice.php"
EPPO_LPG_URL = "https://www.eppo.go.th/wp-json/oil-api/v1/lpg-prices"

# บริษัท LPG ตามคีย์ของ สนพ.: ชื่อไทย / ชื่ออังกฤษ (id เดียวกับยี่ห้อน้ำมันถ้ามี เพื่อใช้โลโก้)
LPG_COMPANIES = {
    "ptt": ("ปตท.", "PTT"),
    "pt": ("พีที", "PT"),
    "wp": ("เวิลด์แก๊ส (WP)", "WP"),
    "unique": ("ยูนิคแก๊ส", "Unique Gas"),
    "siam": ("สยามแก๊ส", "Siam Gas"),
    "orchid": ("Orchid", "Orchid"),
    "pap": ("PAP", "PAP"),
    "ns": ("NS", "NS"),
    "takuni": ("Takuni", "Takuni"),
    "sangthong": ("Sangthong", "Sangthong"),
    "thaigas": ("Thaigas", "Thaigas"),
}

# ยี่ห้อที่แอพแสดง: id, ชื่อ, id ของ section บน kapook
BRANDS = [
    ("ptt", "ปตท.", "brand-ptt"),
    ("bcp", "บางจาก", "brand-bcp"),
    ("shell", "เชลล์", "brand-shell"),
    ("caltex", "คาลเท็กซ์", "brand-caltex"),
    ("pt", "พีที", "brand-pt"),
    ("susco", "ซัสโก้", "brand-susco"),
]

# เกรดกลาง ใช้จัดน้ำมันที่เทียบกันได้ไว้แถวเดียวกัน (เรียงตามลำดับที่แสดง)
GRADES = [
    ("g95", "แก๊สโซฮอล์ 95", "gasohol"),
    ("g91", "แก๊สโซฮอล์ 91", "gasohol"),
    ("e20", "แก๊สโซฮอล์ E20", "gasohol"),
    ("e85", "แก๊สโซฮอล์ E85", "gasohol"),
    ("b95", "เบนซิน 95", "benzine"),
    ("p95", "พรีเมียม 95", "premium"),
    ("p98", "พรีเมียม 98 ขึ้นไป", "premium"),
    ("b7", "ดีเซล", "diesel"),
    ("b20", "ดีเซล B20", "diesel"),
    ("dprem", "ดีเซลพรีเมียม", "premium"),
    ("ngv", "NGV", "gas"),
]
GRADE_NAMES = {g[0]: g[1] for g in GRADES}

# ชื่อสินค้าใน API ของ OR -> เกรดกลาง
PTTOR_GRADE = {
    "Gasohol 95": "g95",
    "Gasohol 91": "g91",
    "Gasohol E20": "e20",
    "Gasohol E85": "e85",
    "Gasoline 95": "b95",
    "Super Power GSH95": "p95",
    "Super Power X99": "p98",
    "Diesel": "b7",
    "Diesel B20": "b20",
    "Premium Diesel": "dprem",
}

PREMIUM_WORDS = ("พรีเมียม", "วี-เพาเวอร์", "v-power", "power", "พาวเวอร์", "เทครอน", "techron")


def classify(name: str, category: str = "") -> str | None:
    """เดาเกรดกลางจากชื่อสินค้า (และหมวดของ kapook ถ้ามี)"""
    n = name.lower()
    premium = category == "พรีเมียม" or any(w in n for w in PREMIUM_WORDS)
    if "ngv" in n:
        return "ngv"
    if premium:
        if "ดีเซล" in n or "diesel" in n:
            return "dprem"
        if re.search(r"9[789]", n):
            return "p98"
        return "p95"
    if "e85" in n:
        return "e85"
    if "e20" in n:
        return "e20"
    if "b20" in n:
        return "b20"
    if "ดีเซล" in n or "diesel" in n:
        return "b7"
    if "เบนซิน" in n or "gasoline" in n:
        return "b95"
    if "91" in n:
        return "g91"
    if "95" in n:
        return "g95"
    return None


def valid_price(p: float) -> bool:
    return 10.0 <= p <= 100.0


def http_get(url: str, data: bytes | None = None, headers: dict | None = None) -> str:
    req = urllib.request.Request(url, data=data, headers={"User-Agent": UA, **(headers or {})})
    with urllib.request.urlopen(req, timeout=TIMEOUT) as r:
        return r.read().decode("utf-8", errors="replace")


# ---------------------------------------------------------------- parsers


def parse_kapook(text: str) -> dict[str, list[dict]]:
    """คืน {section_id: [ {name, category, price, unit}, ... ]}"""
    out: dict[str, list[dict]] = {}
    for m in re.finditer(r'<section id="(brand-[a-z0-9_-]+)"(.*?)</section>', text, re.S):
        sid, body = m.group(1), m.group(2)
        items = []
        for li in re.findall(r"<li\b.*?</li>", body, re.S):
            ps = [html.unescape(re.sub(r"<[^>]+>", "", p)).strip() for p in re.findall(r"<p\b[^>]*>(.*?)</p>", li, re.S)]
            span = re.search(r"<span\b[^>]*>(.*?)</span>", li, re.S)
            category = html.unescape(re.sub(r"<[^>]+>", "", span.group(1))).strip() if span else ""
            # ps = [ชื่อ, ราคา, หน่วย]
            if len(ps) < 3:
                continue
            try:
                price = float(ps[1].replace(",", ""))
            except ValueError:
                continue
            if not valid_price(price):
                continue
            items.append({"name": ps[0], "category": category, "price": price, "unit": ps[2]})
        if items:
            out[sid] = items
    return out


def parse_pttor(text: str) -> tuple[str | None, dict[str, float]]:
    """คืน (วันที่มีผล ISO, {เกรด: ราคา})"""
    x = html.unescape(text)
    prices: dict[str, float] = {}
    eff = None
    for d, prod, price in re.findall(
        r"<PRICE_DATE>(.*?)</PRICE_DATE>\s*<PRODUCT>(.*?)</PRODUCT>\s*<PRICE>(.*?)</PRICE>", x, re.S
    ):
        g = PTTOR_GRADE.get(prod.strip())
        try:
            p = float(price)
        except ValueError:
            continue
        if g and valid_price(p):
            prices[g] = p
            eff = eff or d.strip()[:10]
    return eff, prices


def thai_date(s: str) -> str | None:
    """'02/12/2569' -> '2026-12-02'"""
    m = re.match(r"(\d{1,2})/(\d{1,2})/(\d{4})", s or "")
    if not m:
        return None
    d, mo, y = int(m.group(1)), int(m.group(2)), int(m.group(3))
    if y > 2400:
        y -= 543
    return f"{y:04d}-{mo:02d}-{d:02d}"


def parse_bangchak(text: str) -> dict:
    """คืน {announced_at, products:[{name, grade, yesterday, today, tomorrow}]}"""
    data = json.loads(text)
    d = data[0] if isinstance(data, list) else data
    oils = d.get("OilList")
    if isinstance(oils, str):
        oils = json.loads(oils)
    products = []
    for o in oils or []:
        name = (o.get("OilName") or "").strip()
        today = o.get("PriceToday")
        if not name or today is None or not valid_price(float(today)):
            continue
        products.append(
            {
                "name": name,
                "grade": classify(name),
                "yesterday": float(o.get("PriceYesterday") or today),
                "today": float(today),
                "tomorrow": float(o.get("PriceTomorrow") or today),
            }
        )
    announced = thai_date(d.get("OilPriceDate", ""))
    if announced and d.get("OilPriceTime"):
        announced += "T" + d["OilPriceTime"]
    return {"announced_at": announced, "remark": d.get("OilRemark2"), "products": products}


def _num(s: str) -> float | None:
    try:
        v = float(s.replace(",", "").strip())
    except ValueError:
        return None
    return v if 5.0 <= v <= 60.0 else None


def parse_eppo_lpg(text: str) -> dict | None:
    """ราคา LPG รถยนต์ต่อลิตร แยกบริษัท ราคาเป็นช่วงเพราะต่างกันตามพื้นที่ เช่น "14.74-15.96" """
    d = json.loads(text)
    if d.get("status") != "success":
        return None
    items = []
    for key, row in (d.get("data") or {}).items():
        raw = str(row.get(f"lpg_{key}_litre") or "").strip()
        parts = [_num(x) for x in raw.split("-") if x.strip()]
        if not parts or any(p is None for p in parts):
            continue  # "-" = ไม่มีขาย
        th, en = LPG_COMPANIES.get(key, (key.upper(), key.upper()))
        items.append(
            {"id": key, "name": th, "name_en": en, "min": min(parts), "max": max(parts), "since": row.get(f"lpg_{key}_date")}
        )
    if not items:
        return None
    items.sort(key=lambda i: (i["min"], i["max"]))
    return {"source": "eppo", "as_of": d.get("last_updated"), "as_of_th": d.get("last_updated_th"), "unit": "บาท/ลิตร", "items": items}


# ---------------------------------------------------------------- build


def build(
    kapook: dict | None, pttor: tuple | None, bangchak: dict | None, previous: dict | None, errors: list[str], lpg: dict | None = None
) -> dict:
    now = datetime.now(BKK)
    prev_brands = {b["id"]: b for b in (previous or {}).get("brands", [])}
    brands = []

    for bid, bname, sid in BRANDS:
        products: list[dict] = []
        sources: list[str] = []

        if kapook and sid in kapook:
            for it in kapook[sid]:
                products.append(
                    {"name": it["name"], "grade": classify(it["name"], it["category"]), "price": it["price"], "unit": it["unit"]}
                )
            sources.append("kapook")

        # ราคาจาก API ทางการมาก่อน
        official: dict[str, float] = {}
        official_names: dict[str, str] = {}
        if bid == "ptt" and pttor and pttor[1]:
            official = pttor[1]
            official_names = {g: GRADE_NAMES[g] for g in official}
            sources.append("pttor")
        if bid == "bcp" and bangchak and bangchak["products"]:
            for p in bangchak["products"]:
                if p["grade"]:
                    official[p["grade"]] = p["today"]
                    official_names[p["grade"]] = p["name"]
            sources.append("bangchak")

        if official:
            seen = set()
            for p in products:
                g = p["grade"]
                if g in official:
                    if abs(p["price"] - official[g]) > 0.001:
                        errors.append(f"{bid}/{g}: kapook {p['price']} != official {official[g]} (ใช้ราคาทางการ)")
                    p["price"] = official[g]
                    seen.add(g)
            for g, price in official.items():
                if g not in seen:
                    products.append({"name": official_names[g], "grade": g, "price": price, "unit": "บาท/ลิตร"})

        if products:
            order = {g[0]: i for i, g in enumerate(GRADES)}
            products.sort(key=lambda p: order.get(p["grade"], 99))
            brands.append({"id": bid, "name": bname, "sources": sources, "stale": False, "updated_at": now.isoformat(timespec="seconds"), "products": products})
        elif bid in prev_brands:
            old = dict(prev_brands[bid])
            old["stale"] = True
            brands.append(old)
            errors.append(f"{bid}: ดึงไม่ได้ ใช้ข้อมูลเดิมจาก {old.get('updated_at')}")
        else:
            errors.append(f"{bid}: ดึงไม่ได้ และไม่มีข้อมูลเดิม")

    tomorrow = None
    if bangchak and bangchak["products"]:
        changes = []
        for p in bangchak["products"]:
            if not p["grade"]:
                continue
            changes.append(
                {
                    "grade": p["grade"],
                    "name": p["name"],
                    "today": p["today"],
                    "tomorrow": p["tomorrow"],
                    "diff": round(p["tomorrow"] - p["today"], 2),
                }
            )
        tomorrow = {
            "source": "bangchak",
            "announced_at": bangchak["announced_at"],
            "remark": bangchak["remark"],
            "has_change": any(abs(c["diff"]) > 0.001 for c in changes),
            "changes": changes,
        }
    elif previous and previous.get("tomorrow"):
        tomorrow = previous["tomorrow"]

    if lpg is None and previous and previous.get("lpg"):
        lpg = dict(previous["lpg"], stale=True)

    effective = (pttor[0] if pttor and pttor[0] else None) or (previous or {}).get("effective_date")

    return {
        "schema": 1,
        "region": "กรุงเทพฯ",
        "updated_at": now.isoformat(timespec="seconds"),
        "effective_date": effective,
        "grades": [{"id": g, "name": n, "group": grp} for g, n, grp in GRADES],
        "brands": brands,
        "tomorrow": tomorrow,
        "lpg": lpg,
        "warnings": errors,
        "disclaimer": "ราคาอ้างอิงขายปลีก กทม. อาจต่างจากหน้าปั๊ม",
    }


def fetch_all(errors: list[str]):
    kapook = pttor = bangchak = None
    try:
        kapook = parse_kapook(http_get(KAPOOK_URL)) or None
        if not kapook:
            errors.append("kapook: อ่านหน้าเว็บได้แต่ไม่พบราคา (หน้าเว็บอาจเปลี่ยนรูปแบบ)")
    except Exception as e:  # noqa: BLE001
        errors.append(f"kapook: {e}")
    try:
        body = (
            '<?xml version="1.0" encoding="utf-8"?>'
            '<soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/"><soap:Body>'
            '<CurrentOilPrice xmlns="http://www.pttor.com"><Language>en</Language></CurrentOilPrice>'
            "</soap:Body></soap:Envelope>"
        ).encode()
        pttor = parse_pttor(
            http_get(PTTOR_URL, body, {"Content-Type": "text/xml; charset=utf-8", "SOAPAction": '"http://www.pttor.com/CurrentOilPrice"'})
        )
        if not pttor[1]:
            errors.append("pttor: ไม่พบราคาในผลลัพธ์")
    except Exception as e:  # noqa: BLE001
        errors.append(f"pttor: {e}")
    try:
        bangchak = parse_bangchak(http_get(BANGCHAK_URL))
        if not bangchak["products"]:
            errors.append("bangchak: ไม่พบราคาในผลลัพธ์")
    except Exception as e:  # noqa: BLE001
        errors.append(f"bangchak: {e}")
    return kapook, pttor, bangchak


def fetch_lpg(errors: list[str]) -> dict | None:
    try:
        lpg = parse_eppo_lpg(http_get(EPPO_LPG_URL))
        if not lpg:
            errors.append("eppo lpg: ไม่พบราคาในผลลัพธ์")
        return lpg
    except Exception as e:  # noqa: BLE001
        errors.append(f"eppo lpg: {e}")
        return None


def main() -> int:
    previous = json.loads(OUT_FILE.read_text("utf-8")) if OUT_FILE.exists() else None
    errors: list[str] = []
    kapook, pttor, bangchak = fetch_all(errors)
    lpg = fetch_lpg(errors)
    result = build(kapook, pttor, bangchak, previous, errors, lpg)

    fresh = [b for b in result["brands"] if not b["stale"]]
    for w in errors:
        print("WARN", w, file=sys.stderr)
    if not fresh:
        print("ERROR: ไม่มียี่ห้อไหนดึงได้เลย ไม่เขียนไฟล์", file=sys.stderr)
        return 1

    OUT_FILE.parent.mkdir(parents=True, exist_ok=True)
    text = json.dumps(result, ensure_ascii=False, indent=2) + "\n"
    OUT_FILE.write_text(text, "utf-8")

    # เก็บสำเนารายวันไว้ทำกราฟย้อนหลังในอนาคต (ไฟล์ละวัน เขียนทับได้ภายในวันเดียวกัน)
    HISTORY_DIR.mkdir(parents=True, exist_ok=True)
    day = datetime.now(BKK).strftime("%Y-%m-%d")
    (HISTORY_DIR / f"{day}.json").write_text(text, "utf-8")

    print(f"OK {len(fresh)}/{len(BRANDS)} ยี่ห้อ, คำเตือน {len(errors)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
