package com.fuelpriceth.app.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ColumnScope
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.RowScope
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import com.fuelpriceth.app.R
import com.fuelpriceth.app.data.Catalog
import com.fuelpriceth.app.data.Format
import com.fuelpriceth.app.data.GradeSummary
import com.fuelpriceth.app.data.PriceData
import com.fuelpriceth.app.data.Repository
import com.fuelpriceth.app.ui.MainActivity
import com.fuelpriceth.app.work.RefreshWorker

// ------------------------------------------------------------ การตั้งค่าของ widget แต่ละตัว

object WidgetKeys {
    /** เกรดที่เลือก คั่นด้วย , ตามลำดับที่แสดง */
    val GRADES = stringPreferencesKey("grades")
    /** ยี่ห้อในตาราง 4×2 */
    val BRANDS = stringPreferencesKey("brands")

    fun grades(p: Preferences): List<String> =
        p[GRADES]?.split(",")?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() } ?: Catalog.DEFAULT_GRADES

    fun brands(p: Preferences): List<String> =
        p[BRANDS]?.split(",")?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() } ?: Catalog.DEFAULT_TABLE_BRANDS
}

// ------------------------------------------------------------ สี: กลางวัน (A) / กลางคืน (B) สลับตามโหมดมืดอัตโนมัติ

private object C {
    val text = ColorProvider(day = Color(0xFF2A1F12), night = Color(0xFFFFFFFF))
    val sub = ColorProvider(day = Color(0xFF8A5A1C), night = Color(0xFF9FC3E6))
    val down = ColorProvider(day = Color(0xFF17803A), night = Color(0xFF6EE79A))
    val up = ColorProvider(day = Color(0xFFC62828), night = Color(0xFFFF8A80))
    val best = ColorProvider(day = Color(0xFF17803A), night = Color(0xFF6EE79A))
    val bestBg = ColorProvider(day = Color(0x1A17803A), night = Color(0x214ADE80))
    val line = ColorProvider(day = Color(0x248A5A1C), night = Color(0x24FFFFFF))
    val chipBg = ColorProvider(day = Color(0x1F8A5A1C), night = Color(0x24FFFFFF))
}

// ------------------------------------------------------------ widget

class FuelWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact
    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = Repository(context).cached()
        if (data == null) RefreshWorker.runNow(context)
        provideContent {
            val prefs = currentState<Preferences>()
            Content(data, WidgetKeys.grades(prefs), WidgetKeys.brands(prefs))
        }
    }
}

class RefreshAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        RefreshWorker.runNow(context)
    }
}

/** แยกตามขนาดจริงของ widget (หน่วย dp) */
private enum class Layout { SMALL, TALL, WIDE, TABLE }

private fun layoutFor(size: DpSize): Layout = when {
    size.width < 150.dp && size.height < 150.dp -> Layout.SMALL
    size.width < 150.dp -> Layout.TALL
    size.height < 150.dp -> Layout.WIDE
    else -> Layout.TABLE
}

@Composable
private fun Content(data: PriceData?, grades: List<String>, brands: List<String>) {
    val c = LocalContext.current
    val size = LocalSize.current
    val layout = layoutFor(size)
    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(22.dp)
            .background(ImageProvider(R.drawable.widget_bg), ContentScale.FillBounds)
            .clickable(actionStartActivity<MainActivity>()),
        contentAlignment = Alignment.BottomEnd,
    ) {
        // ภาพพื้นหลัง: กลางวัน = ตู้จ่ายน้ำมัน, กลางคืน = รถบนถนน (เปลี่ยนตาม drawable-night)
        // วางเป็นแถบเล็กมุมขวาล่าง ในพื้นที่ว่างใต้ตัวเลข ไม่ให้ทับราคา/โลโก้ (1×1 ไม่มีที่ว่างจึงไม่ใส่)
        val artHeight = when (layout) {
            Layout.SMALL -> null
            Layout.TALL -> 14.dp
            Layout.WIDE -> 18.dp
            Layout.TABLE -> 20.dp
        }
        if (artHeight != null) {
            Image(
                provider = ImageProvider(R.drawable.widget_art),
                contentDescription = null,
                modifier = GlanceModifier.width(artHeight * 2).height(artHeight).padding(end = 6.dp, bottom = 2.dp),
                contentScale = ContentScale.Fit,
            )
        }
        if (data == null) {
            Box(GlanceModifier.fillMaxSize().padding(10.dp), contentAlignment = Alignment.Center) {
                Text(c.getString(R.string.w_loading), style = TextStyle(color = C.sub, fontSize = 12.sp))
            }
        } else {
            when (layout) {
                Layout.SMALL -> Small(data, grades.first())
                Layout.TALL -> Tall(data, grades)
                Layout.WIDE -> Wide(data, grades, size.width)
                Layout.TABLE -> Table(data, grades, brands)
            }
        }
    }
}

// ------------------------------------------------------------ ชิ้นส่วนที่ใช้ซ้ำ

@Composable
private fun DiffChip(diff: Double?, prefix: String = "") {
    val c = LocalContext.current
    if (diff == null) return
    val color = when {
        diff > 0.001 -> C.up
        diff < -0.001 -> C.down
        else -> C.sub
    }
    Text(
        text = prefix + Format.diff(c, diff),
        modifier = GlanceModifier.background(C.chipBg).cornerRadius(8.dp).padding(horizontal = 5.dp, vertical = 1.dp),
        style = TextStyle(color = color, fontSize = 10.sp, fontWeight = if (kotlin.math.abs(diff) > 0.001) FontWeight.Bold else FontWeight.Normal),
        maxLines = 1,
    )
}

@Composable
private fun Logos(summary: GradeSummary, size: Int, max: Int = 3) {
    if (summary.allSame) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        val extra = summary.cheapest.size - max
        summary.cheapest.take(max).forEachIndexed { i, b ->
            if (i > 0) Spacer(GlanceModifier.width(2.dp))
            Image(
                provider = ImageProvider(Catalog.logo(b.id)),
                contentDescription = b.name,
                modifier = GlanceModifier.size(size.dp).cornerRadius((size / 4).dp),
            )
        }
        if (extra > 0) {
            Spacer(GlanceModifier.width(2.dp))
            Text("+$extra", style = TextStyle(color = C.sub, fontSize = 10.sp, fontWeight = FontWeight.Bold), maxLines = 1)
        }
    }
}

@Composable
private fun Label(text: String, size: TextUnit = 11.sp) {
    Text(text, style = TextStyle(color = C.sub, fontSize = size), maxLines = 1)
}

@Composable
private fun Price(p: Double, size: TextUnit) {
    Text(Format.price(p), style = TextStyle(color = C.text, fontSize = size, fontWeight = FontWeight.Bold), maxLines = 1)
}

@Composable
private fun RefreshButton() {
    Text(
        "⟳",
        modifier = GlanceModifier.padding(horizontal = 4.dp).clickable(actionRunCallback<RefreshAction>()),
        style = TextStyle(color = C.sub, fontSize = 13.sp),
    )
}

// ------------------------------------------------------------ 1×1

@Composable
private fun Small(data: PriceData, grade: String) {
    val c = LocalContext.current
    val s = data.summary(grade)
    Column(GlanceModifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 10.dp), verticalAlignment = Alignment.Top) {
        Label(fitName(c, grade), 10.sp)
        Spacer(GlanceModifier.defaultWeight())
        if (s == null) {
            Label(c.getString(R.string.w_no_data))
        } else {
            Price(s.minPrice, 24.sp)
            Spacer(GlanceModifier.defaultWeight())
            if (s.tomorrowDiff != null) DiffChip(s.tomorrowDiff, c.getString(R.string.w_tomorrow_prefix)) else Logos(s, 16)
        }
    }
}

// ------------------------------------------------------------ 1×2

@Composable
private fun Tall(data: PriceData, grades: List<String>) {
    val c = LocalContext.current
    Column(GlanceModifier.fillMaxSize().padding(horizontal = 9.dp, vertical = 9.dp)) {
        grades.forEachIndexed { i, g ->
            if (i > 0) Divider()
            Column(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
                val s = data.summary(g)
                Label(fitName(c, g), 10.sp)
                if (s == null) {
                    Label("–")
                } else {
                    Price(s.minPrice, 19.sp)
                    if (!s.allSame && s.brandCount > 1) Logos(s, 14) else DiffChip(s.tomorrowDiff)
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.Divider() {
    Spacer(GlanceModifier.fillMaxWidth().height(1.dp).background(C.line))
}

// ------------------------------------------------------------ 4×1

@Composable
private fun Wide(data: PriceData, grades: List<String>, width: androidx.compose.ui.unit.Dp) {
    val c = LocalContext.current
    val shown = if (width < 250.dp) grades.take(2) else grades
    Column(GlanceModifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                c.getString(R.string.w_wide_title, Format.shortDate(c, data.updatedAt)),
                style = TextStyle(color = C.sub, fontSize = 11.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight(),
            )
            Label(c.getString(R.string.w_updated, Format.time(data.updatedAt)), 10.sp)
            RefreshButton()
        }
        Spacer(GlanceModifier.height(3.dp))
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            shown.forEachIndexed { i, g ->
                if (i > 0) Spacer(GlanceModifier.width(1.dp).height(36.dp).background(C.line))
                Column(GlanceModifier.defaultWeight().padding(start = if (i > 0) 10.dp else 0.dp)) {
                    val s = data.summary(g)
                    val cheapLabel = if (s != null && !s.allSame && s.brandCount > 1) c.getString(R.string.w_cheapest_suffix) else ""
                    Label(fitName(c, g) + cheapLabel, 10.sp)
                    if (s == null) {
                        Label("–")
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Price(s.minPrice, 20.sp)
                            Spacer(GlanceModifier.width(5.dp))
                            if (!s.allSame && s.brandCount > 1) Logos(s, 18, max = 2) else DiffChip(s.tomorrowDiff)
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------ 4×2

@Composable
private fun Table(data: PriceData, grades: List<String>, brands: List<String>) {
    val c = LocalContext.current
    // ราคาต่ำสุดของแต่ละเกรดในยี่ห้อที่เลือก ใช้ไฮไลต์สีเขียว
    val best = grades.associateWith { g -> data.summary(g, brands) }
    Column(GlanceModifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 9.dp)) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                c.getString(R.string.w_table_title, Format.shortDate(c, data.updatedAt)),
                style = TextStyle(color = C.text, fontSize = 12.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight(),
            )
            Label(c.getString(R.string.w_updated, Format.time(data.updatedAt)), 10.sp)
            RefreshButton()
        }
        Spacer(GlanceModifier.height(3.dp))
        // หัวตาราง
        Row(GlanceModifier.fillMaxWidth()) {
            Label(c.getString(R.string.w_col_brand), 10.sp)
            Spacer(GlanceModifier.defaultWeight())
            grades.forEach { g -> HeaderCell(Catalog.gradeShort(c, g)) }
        }
        // แถวยี่ห้ออยู่ใน Column ย่อย: Glance วางลูกได้ไม่เกิน 10 ชิ้นต่อ Column
        Column(GlanceModifier.fillMaxWidth().defaultWeight()) {
            brands.forEach { bid ->
                Spacer(GlanceModifier.fillMaxWidth().height(1.dp).background(C.line))
                Row(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
                    Row(GlanceModifier.defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
                        Image(
                            provider = ImageProvider(Catalog.logo(bid)),
                            contentDescription = null,
                            modifier = GlanceModifier.size(20.dp).cornerRadius(5.dp),
                        )
                        Spacer(GlanceModifier.width(6.dp))
                        Text(Catalog.brandName(c, bid), style = TextStyle(color = C.text, fontSize = 13.sp), maxLines = 1)
                    }
                    grades.forEach { g ->
                        val p = data.brand(bid)?.products?.firstOrNull { it.grade == g }?.price
                        val s = best[g]
                        val isBest = p != null && s != null && !s.allSame && s.brandCount > 1 && p <= s.minPrice + 0.001
                        Cell(isBest) {
                            Text(
                                if (p == null) "–" else Format.price(p),
                                style = TextStyle(
                                    color = if (isBest) C.best else if (p == null) C.sub else C.text,
                                    fontSize = 13.sp,
                                    fontWeight = if (isBest) FontWeight.Bold else FontWeight.Normal,
                                    textAlign = TextAlign.End,
                                ),
                                maxLines = 1,
                                modifier = GlanceModifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
        Spacer(GlanceModifier.height(2.dp))
        Text(
            tomorrowLine(c, data),
            style = TextStyle(color = C.sub, fontSize = 10.sp),
            maxLines = 1,
        )
    }
}

@Composable
private fun RowScope.Cell(highlight: Boolean = false, content: @Composable () -> Unit) {
    Box(
        modifier = GlanceModifier
            .width(CELL_WIDTH)
            .fillMaxHeight()
            .let { if (highlight) it.background(C.bestBg).cornerRadius(6.dp) else it }
            .padding(horizontal = 5.dp),
        contentAlignment = Alignment.CenterEnd,
    ) { content() }
}

/** หัวคอลัมน์: ความสูงตามตัวหนังสือ (ห้าม fillMaxHeight ไม่งั้นหัวตารางจะกินพื้นที่แถวทั้งหมด) */
@Composable
private fun HeaderCell(t: String) {
    Box(GlanceModifier.width(CELL_WIDTH).padding(horizontal = 5.dp), contentAlignment = Alignment.CenterEnd) { HeaderText(t) }
}

@Composable
private fun HeaderText(t: String) {
    Text(
        t,
        style = TextStyle(color = C.sub, fontSize = 10.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End),
        maxLines = 1,
        modifier = GlanceModifier.fillMaxWidth(),
    )
}

private val CELL_WIDTH = 80.dp

/** สระ/วรรณยุกต์ไทยที่ไม่กินความกว้าง */
private val THAI_MARKS = Regex("[\u0E31\u0E34-\u0E3A\u0E47-\u0E4E]")

/** ชื่อเต็มถ้าสั้นพอสำหรับ widget แคบ ไม่งั้นใช้ชื่อย่อ */
private fun fitName(c: Context, grade: String): String {
    val full = Catalog.gradeName(c, grade)
    return if (full.replace(THAI_MARKS, "").length <= 12) full else Catalog.gradeShort(c, grade)
}

private fun tomorrowLine(c: Context, data: PriceData): String {
    val t = data.tomorrow ?: return c.getString(R.string.w_legend)
    val changed = t.changes.filter { kotlin.math.abs(it.diff) > 0.001 }
    if (!t.hasChange || changed.isEmpty()) return c.getString(R.string.w_tomorrow_same)
    return c.getString(R.string.w_tomorrow_line, changed.groupBy { it.diff }.entries.joinToString(" · ") { (d, cs) ->
        cs.joinToString(", ") { Catalog.gradeShort(c, it.grade) } + " " + Format.diff(c, d)
    })
}

// ------------------------------------------------------------ receivers: 4 แบบในหน้าเลือก widget (ใช้ widget ตัวเดียวกัน ปรับตามขนาด)

class SmallWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = FuelWidget()
}

class TallWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = FuelWidget()
}

class WideWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = FuelWidget()
}

class TableWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = FuelWidget()
}
