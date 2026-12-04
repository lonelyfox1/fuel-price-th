package com.fuelpriceth.app.data

import com.fuelpriceth.app.R
import org.json.JSONObject

/** ข้อมูลจาก data/prices.json (ดู README ของ repo) */
data class PriceData(
    val updatedAt: String,
    val effectiveDate: String?,
    val region: String,
    val grades: List<Grade>,
    val brands: List<Brand>,
    val tomorrow: Tomorrow?,
    val disclaimer: String,
) {
    fun brand(id: String) = brands.firstOrNull { it.id == id }

    /** ราคาของน้ำมันเกรดหนึ่งในทุกยี่ห้อ เรียงจากถูกไปแพง */
    fun offers(gradeId: String, brandIds: List<String>? = null): List<Offer> =
        brands
            .filter { brandIds == null || it.id in brandIds }
            .mapNotNull { b -> b.products.firstOrNull { it.grade == gradeId }?.let { Offer(b, it) } }
            .sortedBy { it.product.price }

    fun summary(gradeId: String, brandIds: List<String>? = null): GradeSummary? {
        val offers = offers(gradeId, brandIds)
        if (offers.isEmpty()) return null
        val min = offers.first().product.price
        val cheapest = offers.filter { it.product.price <= min + 0.001 }
        val allSame = offers.size > 1 && cheapest.size == offers.size
        return GradeSummary(gradeId, min, cheapest.map { it.brand }, allSame, offers.size, tomorrowDiff(gradeId))
    }

    fun tomorrowDiff(gradeId: String): Double? =
        tomorrow?.changes?.firstOrNull { it.grade == gradeId }?.diff

    companion object {
        fun parse(text: String): PriceData {
            val o = JSONObject(text)
            val grades = o.getJSONArray("grades").let { a ->
                (0 until a.length()).map { i ->
                    val g = a.getJSONObject(i)
                    Grade(g.getString("id"), g.getString("name"), g.optString("group"))
                }
            }
            val brands = o.getJSONArray("brands").let { a ->
                (0 until a.length()).map { i ->
                    val b = a.getJSONObject(i)
                    val ps = b.getJSONArray("products")
                    Brand(
                        id = b.getString("id"),
                        name = b.getString("name"),
                        stale = b.optBoolean("stale"),
                        products = (0 until ps.length()).map { j ->
                            val p = ps.getJSONObject(j)
                            Product(p.getString("name"), p.optString("grade").ifEmpty { null }, p.getDouble("price"), p.optString("unit", "บาท/ลิตร"))
                        },
                    )
                }
            }
            val tomorrow = o.optJSONObject("tomorrow")?.let { t ->
                val cs = t.optJSONArray("changes")
                Tomorrow(
                    announcedAt = t.optString("announced_at").ifEmpty { null },
                    hasChange = t.optBoolean("has_change"),
                    changes = if (cs == null) emptyList() else (0 until cs.length()).map { i ->
                        val c = cs.getJSONObject(i)
                        Change(c.getString("grade"), c.optString("name"), c.getDouble("today"), c.getDouble("tomorrow"), c.getDouble("diff"))
                    },
                )
            }
            return PriceData(
                updatedAt = o.optString("updated_at"),
                effectiveDate = o.optString("effective_date").ifEmpty { null },
                region = o.optString("region", "กรุงเทพฯ"),
                grades = grades,
                brands = brands,
                tomorrow = tomorrow,
                disclaimer = o.optString("disclaimer"),
            )
        }
    }
}

data class Grade(val id: String, val name: String, val group: String)
data class Brand(val id: String, val name: String, val stale: Boolean, val products: List<Product>)
data class Product(val name: String, val grade: String?, val price: Double, val unit: String)
data class Tomorrow(val announcedAt: String?, val hasChange: Boolean, val changes: List<Change>)
data class Change(val grade: String, val name: String, val today: Double, val tomorrow: Double, val diff: Double)
data class Offer(val brand: Brand, val product: Product)

data class GradeSummary(
    val grade: String,
    val minPrice: Double,
    val cheapest: List<Brand>,
    /** ทุกยี่ห้อราคาเท่ากัน (น้ำมันเกรดธรรมดา) */
    val allSame: Boolean,
    val brandCount: Int,
    val tomorrowDiff: Double?,
)

/** ข้อมูลที่แอพรู้เองเกี่ยวกับยี่ห้อและเกรด */
object Catalog {
    val BRAND_IDS = listOf("ptt", "bcp", "shell", "caltex", "pt", "susco")

    fun logo(brandId: String): Int = when (brandId) {
        "ptt" -> R.drawable.logo_ptt
        "bcp" -> R.drawable.logo_bcp
        "shell" -> R.drawable.logo_shell
        "caltex" -> R.drawable.logo_caltex
        "pt" -> R.drawable.logo_pt
        else -> R.drawable.logo_susco
    }

    fun brandName(brandId: String): String = when (brandId) {
        "ptt" -> "ปตท."
        "bcp" -> "บางจาก"
        "shell" -> "เชลล์"
        "caltex" -> "คาลเท็กซ์"
        "pt" -> "พีที"
        "susco" -> "ซัสโก้"
        else -> brandId
    }

    /** คำค้นใน Google Maps */
    fun mapsQuery(brandId: String): String = when (brandId) {
        "ptt" -> "ปั๊ม ปตท."
        "bcp" -> "ปั๊ม บางจาก"
        "shell" -> "ปั๊ม Shell"
        "caltex" -> "ปั๊ม Caltex"
        "pt" -> "ปั๊ม PT"
        "susco" -> "ปั๊ม Susco"
        else -> "ปั๊มน้ำมัน"
    }

    val GRADE_IDS = listOf("g95", "g91", "e20", "e85", "b95", "p95", "p98", "b7", "b20", "dprem", "ngv")

    fun gradeName(id: String): String = when (id) {
        "g95" -> "แก๊สโซฮอล์ 95"
        "g91" -> "แก๊สโซฮอล์ 91"
        "e20" -> "แก๊สโซฮอล์ E20"
        "e85" -> "แก๊สโซฮอล์ E85"
        "b95" -> "เบนซิน 95"
        "p95" -> "พรีเมียม 95"
        "p98" -> "พรีเมียม 98+"
        "b7" -> "ดีเซล"
        "b20" -> "ดีเซล B20"
        "dprem" -> "ดีเซลพรีเมียม"
        "ngv" -> "NGV"
        else -> id
    }

    /** ชื่อสั้นสำหรับหัวตารางใน widget */
    fun gradeShort(id: String): String = when (id) {
        "g95" -> "แก๊สโซฮอล์ 95"
        "g91" -> "แก๊สโซฮอล์ 91"
        "e20" -> "E20"
        "e85" -> "E85"
        "b95" -> "เบนซิน 95"
        "p95" -> "พรีเมียม 95"
        "p98" -> "พรีเมียม 98+"
        "b7" -> "ดีเซล"
        "b20" -> "ดีเซล B20"
        "dprem" -> "ดีเซลพรีเมียม"
        "ngv" -> "NGV"
        else -> id
    }

    val DEFAULT_GRADES = listOf("g95", "b7", "dprem")
    val DEFAULT_TABLE_BRANDS = listOf("ptt", "bcp", "shell", "caltex")
}
