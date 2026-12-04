# fuel-price-th

แอพและ widget เทียบราคาน้ำมันรายวันของ ปตท., บางจาก, เชลล์, คาลเท็กซ์, พีที และซัสโก้ (ราคาขายปลีก กทม.)

## ตอนนี้มีอะไรแล้ว

**ช่วงที่ 1: ตัวดึงราคา** ✅
- `scraper/fetch_prices.py` ดึงราคาแล้วเขียนเป็น [`data/prices.json`](data/prices.json)
- GitHub Actions รันให้อัตโนมัติวันละ 5 รอบ (05:17, 11:43, 17:23, 19:37, 21:27 เวลาไทย)
- สำเนาของแต่ละวันเก็บไว้ที่ `data/history/` สำหรับทำกราฟย้อนหลังในอนาคต

แอพจะอ่านราคาจากลิงก์นี้:
`https://raw.githubusercontent.com/lonelyfox1/fuel-price-th/main/data/prices.json`

**ช่วงที่ 2: แอพ Android + widget** ✅
- โค้ดอยู่ใน `android/` (Kotlin, Jetpack Compose, Glance)
- ทุกครั้งที่แก้โค้ดใน `android/` GitHub Actions จะ build APK แล้วปล่อยในหน้า [Releases](https://github.com/lonelyfox1/fuel-price-th/releases)
- ลิงก์ดาวน์โหลดเวอร์ชันล่าสุดเสมอ: https://github.com/lonelyfox1/fuel-price-th/releases/latest/download/fuel-price-th.apk
- widget มี 4 แบบ: 1×1, 1×2, 4×1 และตาราง 4×2 · เลือกน้ำมันได้ 3 ชนิด และยี่ห้อในตารางได้ 4 ยี่ห้อ · สีสลับกลางวัน/กลางคืนตามโหมดมืด

## แหล่งข้อมูล

| ยี่ห้อ | แหล่ง |
|---|---|
| ปตท./OR | API ของ OR และ kapook |
| บางจาก | API ของบางจาก (มีราคาพรุ่งนี้) และ kapook |
| เชลล์, คาลเท็กซ์, พีที, ซัสโก้ | gasprice.kapook.com (อ้างอิงข้อมูลจาก สนพ.) |

- ถ้าราคาจาก API ทางการไม่ตรงกับ kapook จะใช้ราคาทางการ แล้วบันทึกลง `warnings`
- ถ้ายี่ห้อไหนดึงไม่ได้ จะใช้ข้อมูลเดิมแล้วติดธง `stale: true`

## รูปแบบ `prices.json` (ย่อ)

```json
{
  "updated_at": "2026-12-04T21:29:36+07:00",
  "effective_date": "2026-12-03",
  "grades": [{ "id": "g95", "name": "แก๊สโซฮอล์ 95", "group": "gasohol" }],
  "brands": [
    { "id": "ptt", "name": "ปตท.", "stale": false,
      "products": [{ "name": "แก๊สโซฮอล์ 95", "grade": "g95", "price": 38.19, "unit": "บาท/ลิตร" }] }
  ],
  "tomorrow": { "has_change": false, "changes": [{ "grade": "g95", "today": 38.19, "tomorrow": 38.19, "diff": 0 }] },
  "warnings": []
}
```

รหัสเกรด: `g95` `g91` `e20` `e85` `b95` (เบนซิน 95) `p95` (พรีเมียม 95) `p98` (พรีเมียม 98 ขึ้นไป) `b7` (ดีเซล) `b20` `dprem` (ดีเซลพรีเมียม) `ngv`

## ทดสอบในเครื่อง

```bash
python3 -m unittest discover -s scraper/tests
python3 scraper/fetch_prices.py
```

> ราคาอ้างอิงขายปลีก กทม. อาจต่างจากหน้าปั๊ม
