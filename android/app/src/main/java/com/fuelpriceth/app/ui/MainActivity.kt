package com.fuelpriceth.app.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.glance.appwidget.updateAll
import com.fuelpriceth.app.data.Catalog
import com.fuelpriceth.app.data.Format
import com.fuelpriceth.app.data.PriceData
import com.fuelpriceth.app.data.Repository
import com.fuelpriceth.app.work.Notifier
import com.fuelpriceth.app.work.RefreshWorker
import com.fuelpriceth.app.work.Settings
import com.fuelpriceth.app.widget.FuelWidget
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreen() {
    val ctx = LocalContext.current
    val repo = remember { Repository(ctx) }
    var data by remember { mutableStateOf(repo.cached()) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var filter by remember { mutableStateOf<String?>(null) }
    var notifyOn by remember { mutableStateOf(Settings.notifyEnabled(ctx)) }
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
                FuelWidget().updateAll(ctx)
                Notifier.maybeNotify(ctx, d)
            } catch (e: Exception) {
                error = "ดึงข้อมูลไม่ได้ (${e.message ?: "ไม่มีอินเทอร์เน็ต"}) แสดงราคาล่าสุดที่มี"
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
                title = { Text("⛽ ราคาน้ำมันวันนี้", fontWeight = FontWeight.Bold) },
                actions = { TextButton(onClick = { refresh() }, enabled = !loading) { Text("รีเฟรช") } },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            val d = data
            if (d == null) {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(error ?: "กำลังโหลดราคา…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                return@Column
            }
            val gradeIds = Catalog.GRADE_IDS.filter { g -> d.offers(g).isNotEmpty() }
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item { Header(d, error) }
                item { TomorrowCard(d) }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item { FilterChip(selected = filter == null, onClick = { filter = null }, label = { Text("ทั้งหมด") }) }
                        items(gradeIds) { g ->
                            FilterChip(selected = filter == g, onClick = { filter = g }, label = { Text(Catalog.gradeName(g)) })
                        }
                    }
                }
                items(gradeIds.filter { filter == null || it == filter }) { g -> GradeCard(d, g) }
                item { FindStationCard() }
                item {
                    SettingsCard(notifyOn) { on ->
                        notifyOn = on
                        Settings.setNotifyEnabled(ctx, on)
                        if (on && Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
                item { Footer(d) }
            }
        }
    }
}

@Composable
private fun Header(d: PriceData, error: String?) {
    Column {
        Text(
            "ราคาขายปลีก ${d.region}" + (d.effectiveDate?.let { " · มีผล ${Format.date(it)}" } ?: ""),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            "อัปเดตข้อมูล ${Format.updated(d.updatedAt)}",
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
                    changed.isEmpty() -> "พรุ่งนี้ราคาคงที่"
                    up && !down -> "พรุ่งนี้ขึ้นราคา · เติมวันนี้คุ้มกว่า"
                    down && !up -> "พรุ่งนี้ลดราคา · รอเติมพรุ่งนี้"
                    else -> "พรุ่งนี้ราคาเปลี่ยน"
                },
                fontWeight = FontWeight.Bold,
            )
            changed.forEach { c ->
                Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    Text(Catalog.gradeName(c.grade), Modifier.weight(1f))
                    Text("${Format.price(c.today)} → ${Format.price(c.tomorrow)}  ")
                    Text(Format.diff(c.diff), color = if (c.diff > 0) Red else Green, fontWeight = FontWeight.Bold)
                }
            }
            Text(
                "อ้างอิงประกาศของบางจาก" + (t.announcedAt?.let { " · ${it.replace("T", " ")}" } ?: "") + " · มีผล 05:00 น.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
private fun Logo(brandId: String, size: Int = 32) {
    Image(
        painterResource(Catalog.logo(brandId)),
        contentDescription = Catalog.brandName(brandId),
        modifier = Modifier.size(size.dp).clip(RoundedCornerShape((size / 4).dp)),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GradeCard(d: PriceData, gradeId: String) {
    val offers = d.offers(gradeId)
    val s = d.summary(gradeId) ?: return
    Card {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(Catalog.gradeName(gradeId), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                s.tomorrowDiff?.takeIf { kotlin.math.abs(it) > 0.001 }?.let {
                    Text("พรุ่งนี้ ${Format.diff(it)}", color = if (it > 0) Red else Green, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(8.dp))
            if (s.allSame) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(Format.price(s.minPrice), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("  ${offers.first().product.unit}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                    Spacer(Modifier.weight(1f))
                    Text("ราคาเท่ากันทุกยี่ห้อ", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                            Text(o.brand.name + if (o.brand.stale) " (ข้อมูลเก่า)" else "", fontWeight = FontWeight.Medium)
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
                                "ถูกสุด",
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FindStationCard() {
    val ctx = LocalContext.current
    Card {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Text("หาปั๊มใกล้ฉัน", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text("กดโลโก้เพื่อเปิด Google Maps", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Catalog.BRAND_IDS.forEach { b ->
                    Column(
                        Modifier.clip(RoundedCornerShape(12.dp)).clickable { openMaps(ctx, Catalog.mapsQuery(b)) }.padding(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Logo(b, 44)
                        Text(Catalog.brandName(b), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

private fun openMaps(ctx: Context, query: String) {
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
                Text("แจ้งเตือนราคาพรุ่งนี้", fontWeight = FontWeight.Bold)
                Text("แจ้งเมื่อมีประกาศราคาขึ้นหรือลง (ปกติช่วงหัวค่ำ)", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(checked = notifyOn, onCheckedChange = onChange)
        }
    }
}

@Composable
private fun Footer(d: PriceData) {
    val ctx = LocalContext.current
    val version = remember {
        try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
        } catch (_: Exception) {
            ""
        }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(d.disclaimer.ifEmpty { "ราคาอ้างอิง อาจต่างจากหน้าปั๊ม" }, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("ข้อมูล: OR, บางจาก, kapook (สนพ.) · เวอร์ชัน $version", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
