package com.fuelpriceth.app.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.LocaleList
import android.app.LocaleManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.fuelpriceth.app.R
import com.fuelpriceth.app.data.Catalog
import com.fuelpriceth.app.data.Format
import com.fuelpriceth.app.data.Lpg
import com.fuelpriceth.app.data.PriceData
import com.fuelpriceth.app.data.Repository
import com.fuelpriceth.app.work.Notifier
import com.fuelpriceth.app.work.RefreshWorker
import com.fuelpriceth.app.work.Settings
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        RefreshWorker.schedule(this)
        setContent { AppTheme { MainScreen() } }
    }
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

private val Green = Color(0xFF1A7F37)
private val Red = Color(0xFFC62828)

enum class Tab { PRICES, STATIONS, SETTINGS }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreen() {
    val ctx = LocalContext.current
    val repo = remember { Repository(ctx) }
    var data by remember { mutableStateOf(repo.cached()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var grades by remember { mutableStateOf(Settings.grades(ctx).toSet()) }
    var notifyOn by remember { mutableStateOf(Settings.notifyEnabled(ctx)) }
    var tab by rememberSaveable { mutableStateOf(Tab.PRICES) }
    val stations = remember { StationState(ctx) }
    val scope = rememberCoroutineScope()

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) {
            notifyOn = false
            Settings.setNotifyEnabled(ctx, false)
        }
    }

    fun refresh() {
        scope.launch {
            loading = true
            error = null
            try {
                val d = repo.refresh()
                data = d
                Notifier.maybeNotify(ctx, d)
            } catch (e: Exception) {
                error = ctx.getString(R.string.m_error, e.message ?: ctx.getString(R.string.m_no_internet))
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(Unit) {
        refresh()
        if (notifyOn && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.m_title), fontWeight = FontWeight.Bold) },
                actions = {
                    if (tab == Tab.PRICES) TextButton(onClick = { refresh() }, enabled = !loading) { Text(stringResource(R.string.m_refresh)) }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                listOf(
                    Triple(Tab.PRICES, "⛽", R.string.tab_prices),
                    Triple(Tab.STATIONS, "📍", R.string.tab_stations),
                    Triple(Tab.SETTINGS, "⚙️", R.string.tab_settings),
                ).forEach { (t, icon, label) ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        icon = { Text(icon, fontSize = 20.sp) },
                        label = { Text(stringResource(label)) },
                    )
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                Tab.PRICES -> PricesTab(data, loading, error, grades) { g ->
                    grades = g
                    Settings.setGrades(ctx, g)
                }
                Tab.STATIONS -> StationsTab(stations, data, grades)
                Tab.SETTINGS -> LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        SettingsCard(notifyOn) { on ->
                            notifyOn = on
                            Settings.setNotifyEnabled(ctx, on)
                            if (on && Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                    item { LanguageCard() }
                    item { Footer(showVersion = true) }
                }
            }
        }
    }
}

@Composable
private fun PricesTab(data: PriceData?, loading: Boolean, error: String?, selected: Set<String>, onSelect: (Set<String>) -> Unit) {
    val ctx = LocalContext.current
    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
    val d = data
    if (d == null) {
        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(error ?: stringResource(R.string.m_loading), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val gradeIds = Catalog.GRADE_IDS.filter { g -> d.offers(g).isNotEmpty() } + listOfNotNull(d.lpg?.let { "lpg" })
    // เกรดที่เลือกไว้แต่วันนี้ไม่มีข้อมูล ไม่นับ ถ้าไม่เหลือเลยให้แสดงทั้งหมด
    val shown = gradeIds.filter { it in selected }.ifEmpty { gradeIds }
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Header(d, error) }
        item { TomorrowCard(d) }
        item {
            Column {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(selected = selected.isEmpty(), onClick = { onSelect(emptySet()) }, label = { Text(stringResource(R.string.m_all)) })
                    }
                    items(gradeIds) { g ->
                        FilterChip(
                            selected = g in selected,
                            onClick = { onSelect(if (g in selected) selected - g else selected + g) },
                            label = { Text(Catalog.gradeName(ctx, g)) },
                        )
                    }
                }
                Text(stringResource(R.string.m_grades_hint), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        items(shown, key = { it }) { g -> if (g == "lpg") d.lpg?.let { LpgCard(it) } else GradeCard(d, g) }
        item { Footer(showVersion = false) }
    }
}

@Composable
private fun Header(d: PriceData, error: String?) {
    val ctx = LocalContext.current
    Column {
        Text(
            stringResource(R.string.m_region) + (d.effectiveDate?.let { ctx.getString(R.string.m_effective, Format.date(ctx, it)) } ?: ""),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            stringResource(R.string.m_updated, Format.updated(ctx, d.updatedAt)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (error != null) {
            Spacer(Modifier.height(6.dp))
            Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun TomorrowCard(d: PriceData) {
    val ctx = LocalContext.current
    val t = d.tomorrow ?: return
    val changed = t.changes.filter { kotlin.math.abs(it.diff) > 0.001 }
    val up = changed.any { it.diff > 0 }
    val down = changed.any { it.diff < 0 }
    val bg = when {
        changed.isEmpty() -> MaterialTheme.colorScheme.surfaceVariant
        up && !down -> Red.copy(alpha = 0.12f)
        else -> Green.copy(alpha = 0.12f)
    }
    Card(colors = CardDefaults.cardColors(containerColor = bg)) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Text(
                when {
                    changed.isEmpty() -> stringResource(R.string.m_tmr_same)
                    up && !down -> stringResource(R.string.m_tmr_up)
                    down && !up -> stringResource(R.string.m_tmr_down)
                    else -> stringResource(R.string.m_tmr_mixed)
                },
                fontWeight = FontWeight.Bold,
            )
            changed.forEach { c ->
                Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    Text(Catalog.gradeName(ctx, c.grade), Modifier.weight(1f))
                    Text("${Format.price(c.today)} → ${Format.price(c.tomorrow)}  ")
                    Text(Format.diff(ctx, c.diff), color = if (c.diff > 0) Red else Green, fontWeight = FontWeight.Bold)
                }
            }
            Text(
                stringResource(R.string.m_tmr_source, t.announcedAt?.let { " · ${it.replace("T", " ")}" } ?: ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
internal fun Logo(brandId: String, size: Int = 32) {
    val ctx = LocalContext.current
    Image(
        painterResource(Catalog.logo(brandId)),
        contentDescription = Catalog.brandName(ctx, brandId),
        modifier = Modifier.size(size.dp).clip(RoundedCornerShape((size / 4).dp)),
    )
}

/** ราคา LPG รถยนต์ แยกบริษัท (ช่วงราคาเพราะต่างกันตามพื้นที่) */
@Composable
private fun LpgCard(lpg: Lpg) {
    val ctx = LocalContext.current
    val thai = ctx.resources.getBoolean(R.bool.buddhist_year)
    val min = lpg.items.minOf { it.min }
    Card {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Text(stringResource(R.string.m_lpg_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            lpg.items.forEachIndexed { i, it ->
                if (i > 0) HorizontalDivider(Modifier.padding(vertical = 6.dp))
                val cheapest = it.min <= min + 0.001 && lpg.items.size > 1
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (it.id in Catalog.BRAND_IDS) {
                        Logo(it.id)
                    } else {
                        Box(
                            Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center,
                        ) { Text("🔥") }
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        if (thai || it.nameEn.isEmpty()) it.name else it.nameEn,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    if (cheapest) {
                        Text(
                            stringResource(R.string.m_cheapest),
                            fontSize = 11.sp,
                            color = Green,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Green.copy(alpha = 0.12f))
                                .padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        if (it.max - it.min < 0.001) Format.price(it.min) else "${Format.price(it.min)}–${Format.price(it.max)}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (cheapest) Green else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.m_lpg_note, (if (thai) lpg.asOfTh else lpg.asOf) ?: "-") +
                    if (lpg.stale) stringResource(R.string.m_stale) else "",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GradeCard(d: PriceData, gradeId: String) {
    val ctx = LocalContext.current
    val offers = d.offers(gradeId)
    val s = d.summary(gradeId) ?: return
    Card {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(Catalog.gradeName(ctx, gradeId), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                s.tomorrowDiff?.takeIf { kotlin.math.abs(it) > 0.001 }?.let {
                    Text(stringResource(R.string.m_tomorrow_diff, Format.diff(ctx, it)), color = if (it > 0) Red else Green, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(8.dp))
            if (s.allSame) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(Format.price(s.minPrice), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("  " + Catalog.unit(ctx, offers.first().product.unit), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                    Spacer(Modifier.weight(1f))
                    Text(stringResource(R.string.m_same_all), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { offers.forEach { Logo(it.brand.id, 28) } }
            } else {
                offers.forEachIndexed { i, o ->
                    if (i > 0) HorizontalDivider(Modifier.padding(vertical = 6.dp))
                    val cheapest = o.product.price <= s.minPrice + 0.001 && offers.size > 1
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Logo(o.brand.id)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(Catalog.brandName(ctx, o.brand.id) + if (o.brand.stale) stringResource(R.string.m_stale) else "", fontWeight = FontWeight.Medium)
                            Text(
                                o.product.name,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (cheapest) {
                            Text(
                                stringResource(R.string.m_cheapest),
                                fontSize = 11.sp,
                                color = Green,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Green.copy(alpha = 0.12f))
                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(
                            Format.price(o.product.price),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (cheapest) Green else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

internal fun openMaps(ctx: Context, query: String) {
    val geo = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(query)))
    try {
        ctx.startActivity(geo)
    } catch (_: ActivityNotFoundException) {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/search/?api=1&query=" + Uri.encode(query))))
    }
}

@Composable
private fun SettingsCard(notifyOn: Boolean, onChange: (Boolean) -> Unit) {
    Card {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.m_notify_title), fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.m_notify_desc), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = notifyOn, onCheckedChange = onChange)
        }
    }
}

/** หน้าราคา: คำเตือนว่าราคาอาจต่างจากหน้าปั๊ม · หน้าตั้งค่า: แหล่งข้อมูลและเวอร์ชัน */
@Composable
private fun Footer(showVersion: Boolean) {
    val ctx = LocalContext.current
    val version = remember {
        try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""
        } catch (_: Exception) {
            ""
        }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (showVersion) {
            Text(stringResource(R.string.m_source, version), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Text(stringResource(R.string.m_disclaimer), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** เลือกภาษาในแอพ (Android 13 ขึ้นไป) ตั้งค่าเดียวกับ ตั้งค่า > แอพ > ราคาน้ำมัน > ภาษา */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LanguageCard() {
    if (Build.VERSION.SDK_INT < 33) return
    val ctx = LocalContext.current
    val lm = remember { ctx.getSystemService(LocaleManager::class.java) }
    var current by remember { mutableStateOf(lm.applicationLocales.toLanguageTags()) }
    val options = listOf("" to stringResource(R.string.m_lang_system), "th" to "ไทย", "en" to "English")
    Card {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Text(stringResource(R.string.m_language), fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEach { (tag, label) ->
                    val selected = if (tag.isEmpty()) current.isEmpty() else current.startsWith(tag)
                    FilterChip(
                        selected = selected,
                        onClick = {
                            current = tag
                            // ระบบจะสร้างหน้าจอใหม่เป็นภาษาที่เลือก
                            lm.applicationLocales = if (tag.isEmpty()) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(tag)
                        },
                        label = { Text(label) },
                    )
                }
            }
        }
    }
}
