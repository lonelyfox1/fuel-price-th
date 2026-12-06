package com.fuelpriceth.app.data

import android.content.Context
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
    val lpg: Lpg? = null,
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
            val lpg = o.optJSONObject("lpg")?.let { l ->
                val its = l.optJSONArray("items")
                Lpg(
                    asOf = l.optString("as_of").ifEmpty { null },
                    asOfTh = l.optString("as_of_th").ifEmpty { null },
                    stale = l.optBoolean("stale"),
                    items = if (its == null) emptyList() else (0 until its.length()).map { i ->
                        val it = its.getJSONObject(i)
                        LpgItem(it.getString("id"), it.optString("name"), it.optString("name_en"), it.getDouble("min"), it.getDouble("max"))
                    },
                )
            }?.takeIf { it.items.isNotEmpty() }
            return PriceData(
                updatedAt = o.optString("updated_at"),
                effectiveDate = o.optString("effective_date").ifEmpty { null },
                region = o.optString("region", "กรุงเทพฯ"),
                grades = grades,
                brands = brands,
                tomorrow = tomorrow,
                disclaimer = o.optString("disclaimer"),
                lpg = lpg,
            )
        }
    }
}

/** ราคา LPG รถยนต์ (บาท/ลิตร) แยกบริษัท จาก สนพ. ราคาเป็นช่วงเพราะต่างกันตามพื้นที่ */
data class Lpg(val asOf: String?, val asOfTh: String?, val stale: Boolean, val items: List<LpgItem>)
data class LpgItem(val id: String, val name: String, val nameEn: String, val min: Double, val max: Double)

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

/** ข้อมูลที่แอพรู้เองเกี่ยวกับยี่ห้อและเกรด ชื่อมาจาก string resources (ไทย/อังกฤษ) */
object Catalog {
    val BRAND_IDS = listOf("ptt", "bcp", "shell", "caltex", "pt", "susco")
    val GRADE_IDS = listOf("g95", "g91", "e20", "e85", "b95", "p95", "p98", "b7", "b20", "dprem", "ngv")
    val DEFAULT_GRADES = listOf("g95", "b7", "dprem")

    fun logo(brandId: String): Int = when (brandId) {
        "ptt" -> R.drawable.logo_ptt
        "bcp" -> R.drawable.logo_bcp
        "shell" -> R.drawable.logo_shell
        "caltex" -> R.drawable.logo_caltex
        "pt" -> R.drawable.logo_pt
        else -> R.drawable.logo_susco
    }

    private fun brandRes(id: String): Int? = when (id) {
        "ptt" -> R.string.brand_ptt
        "bcp" -> R.string.brand_bcp
        "shell" -> R.string.brand_shell
        "caltex" -> R.string.brand_caltex
        "pt" -> R.string.brand_pt
        "susco" -> R.string.brand_susco
        else -> null
    }

    private fun gradeRes(id: String): Int? = when (id) {
        "lpg" -> R.string.grade_lpg
        "g95" -> R.string.grade_g95
        "g91" -> R.string.grade_g91
        "e20" -> R.string.grade_e20
        "e85" -> R.string.grade_e85
        "b95" -> R.string.grade_b95
        "p95" -> R.string.grade_p95
        "p98" -> R.string.grade_p98
        "b7" -> R.string.grade_b7
        "b20" -> R.string.grade_b20
        "dprem" -> R.string.grade_dprem
        "ngv" -> R.string.grade_ngv
        else -> null
    }

    private fun shortRes(id: String): Int? = when (id) {
        "g95" -> R.string.short_g95
        "g91" -> R.string.short_g91
        "e20" -> R.string.short_e20
        "e85" -> R.string.short_e85
        "b95" -> R.string.short_b95
        "p95" -> R.string.short_p95
        "p98" -> R.string.short_p98
        "b7" -> R.string.short_b7
        "b20" -> R.string.short_b20
        "dprem" -> R.string.short_dprem
        "ngv" -> R.string.short_ngv
        else -> null
    }

    fun brandName(c: Context, id: String): String = brandRes(id)?.let(c::getString) ?: id
    fun gradeName(c: Context, id: String): String = gradeRes(id)?.let(c::getString) ?: id
    fun gradeShort(c: Context, id: String): String = shortRes(id)?.let(c::getString) ?: id
    fun mapsQuery(c: Context, id: String): String = c.getString(R.string.maps_query, brandName(c, id))

    /** หน่วยจาก JSON เป็นภาษาไทย แปลงตามภาษาที่เลือก */
    fun unit(c: Context, raw: String): String =
        c.getString(if (raw.contains("กก") || raw.contains("kg", ignoreCase = true)) R.string.unit_kg else R.string.unit_litre)
}
