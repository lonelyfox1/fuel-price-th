package com.fuelpriceth.app.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.fuelpriceth.app.R
import com.fuelpriceth.app.data.Catalog
import com.fuelpriceth.app.data.Format
import com.fuelpriceth.app.data.Kind
import com.fuelpriceth.app.data.LocationHelper
import com.fuelpriceth.app.data.PriceData
import com.fuelpriceth.app.data.Station
import com.fuelpriceth.app.data.StationFinder
import com.fuelpriceth.app.data.StationStore
import kotlinx.coroutines.async
import com.fuelpriceth.app.work.Settings
import kotlinx.coroutines.launch

/** สถานะหน้าหาปั๊ม เก็บไว้ระดับหน้าจอหลัก ผลค้นหาจึงไม่หายตอนสลับแท็บ */
class StationState(context: Context) {
    var brands by mutableStateOf(Settings.stationBrands(context).toSet())
    var kinds by mutableStateOf(Settings.stationKinds(context).mapNotNull { runCatching { Kind.valueOf(it) }.getOrNull() }.toSet())
    var radiusKm by mutableStateOf(Settings.radiusKm(context))
    var status by mutableStateOf<Int?>(null) // R.string.s_locating / s_searching ระหว่างค้นหา
    var error by mutableStateOf<String?>(null)
    var results by mutableStateOf<List<Station>?>(null) // ทุกยี่ห้อ กรองตอนแสดง
    var searchedKm by mutableStateOf(0)
}

private val RADII = listOf(2, 5, 10, 20)
private const val OTHER = "other"

/** ไอคอน ชื่อ และสีป้ายของแต่ละประเภท */
private data class KindStyle(val icon: String, val label: Int, val bg: Color, val fg: Color)

private val KIND_STYLES = mapOf(
    Kind.FUEL to KindStyle("⛽", R.string.k_fuel, Color(0xFFFFF1D6), Color(0xFF8A5A1C)),
    Kind.LPG to KindStyle("🔥", R.string.k_lpg, Color(0xFFFFE0DC), Color(0xFFB3261E)),
    Kind.NGV to KindStyle("💨", R.string.k_ngv, Color(0xFFDCEBFF), Color(0xFF1B5FAA)),
    Kind.EV to KindStyle("🔌", R.string.k_ev, Color(0xFFDCF3E2), Color(0xFF17803A)),
)
private const val MAX_ROWS = 60

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StationsTab(st: StationState, data: PriceData?, grades: Set<String>) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    // เปิดแท็บแล้วโหลดรายชื่อปั๊มในเครื่องเข้าหน่วยความจำไว้ก่อน กดค้นหาจะได้เร็ว
    LaunchedEffect(Unit) { StationStore.get(ctx) }

    fun search() {
        if (st.status != null) return
        scope.launch {
            st.error = null
            try {
                st.status = if (StationStore.hasFile(ctx)) R.string.s_locating else R.string.s_first_download
                // หาตำแหน่งกับโหลดรายชื่อปั๊มไปพร้อมกัน
                val stations = async { StationStore.get(ctx) ?: runCatching { StationStore.download(ctx) }.getOrNull() }
                val loc = LocationHelper.current(ctx)
                if (loc == null) {
                    stations.cancel()
                    st.error = ctx.getString(R.string.s_no_location)
                    return@launch
                }
                st.status = R.string.s_searching
                val km = st.radiusKm
                val all = stations.await()
                st.results = if (all != null) {
                    StationStore.nearby(all, loc.latitude, loc.longitude, km * 1000)
                } else {
                    // ยังโหลดรายชื่อไม่ได้ ค้นสดจาก OpenStreetMap แทน
                    StationFinder.nearby(loc.latitude, loc.longitude, km * 1000)
                }
                st.searchedKm = km
                // ของในเครื่องเก่ากว่า 7 วัน แอบโหลดใหม่ไว้ใช้ครั้งหน้า
                launch { StationStore.refreshIfStale(ctx) }
            } catch (e: Exception) {
                st.error = ctx.getString(R.string.s_error, e.message ?: e.javaClass.simpleName)
            } finally {
                st.status = null
            }
        }
    }

    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res.values.any { it }) search() else st.error = ctx.getString(R.string.s_no_permission)
    }

    fun onSearchClick() {
        val granted = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            .any { ContextCompat.checkSelfPermission(ctx, it) == PackageManager.PERMISSION_GRANTED }
        if (granted) {
            search()
        } else {
            locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
    }

    val shown = st.results?.filter { s ->
        (st.brands.isEmpty() || (s.brandId ?: OTHER) in st.brands) &&
            (st.kinds.isEmpty() || s.kinds.any { it in st.kinds })
    }
    // ราคาที่แสดงใต้ชื่อปั๊ม: ชนิดที่เลือกไว้ในหน้าราคา หรือชนิดยอดนิยมถ้ายังไม่ได้เลือก
    val priceGrades = Catalog.GRADE_IDS.filter { it in grades }.ifEmpty { Catalog.DEFAULT_GRADES }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Card {
                Column(Modifier.fillMaxWidth().padding(14.dp)) {
                    Text(stringResource(R.string.s_types), fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Kind.entries.forEach { k ->
                            val ks = KIND_STYLES.getValue(k)
                            FilterChip(
                                selected = k in st.kinds,
                                onClick = {
                                    st.kinds = if (k in st.kinds) st.kinds - k else st.kinds + k
                                    Settings.setStationKinds(ctx, st.kinds.map { it.name })
                                },
                                label = { Text("${ks.icon} ${stringResource(ks.label)}") },
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(stringResource(R.string.s_brands), fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Catalog.BRAND_IDS.forEach { b ->
                            FilterChip(
                                selected = b in st.brands,
                                onClick = {
                                    st.brands = if (b in st.brands) st.brands - b else st.brands + b
                                    Settings.setStationBrands(ctx, st.brands)
                                },
                                leadingIcon = { Logo(b, 22) },
                                label = { Text(Catalog.brandName(ctx, b)) },
                            )
                        }
                        FilterChip(
                            selected = OTHER in st.brands,
                            onClick = {
                                st.brands = if (OTHER in st.brands) st.brands - OTHER else st.brands + OTHER
                                Settings.setStationBrands(ctx, st.brands)
                            },
                            label = { Text(stringResource(R.string.s_other_chip)) },
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(stringResource(R.string.s_radius), fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RADII.forEach { km ->
                            FilterChip(
                                selected = st.radiusKm == km,
                                onClick = {
                                    st.radiusKm = km
                                    Settings.setRadiusKm(ctx, km)
                                },
                                label = { Text(stringResource(R.string.s_km, km)) },
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = { onSearchClick() }, enabled = st.status == null, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.s_search))
                    }
                }
            }
        }

        st.status?.let { s ->
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(stringResource(s))
                }
            }
        }
        st.error?.let { e -> item { Text(e, color = MaterialTheme.colorScheme.error) } }

        if (shown != null && st.status == null) {
            item {
                Column {
                    Text(
                        if (shown.isEmpty()) stringResource(R.string.s_none, st.searchedKm)
                        else stringResource(R.string.s_found, shown.size, st.searchedKm),
                        fontWeight = FontWeight.Bold,
                    )
                    if (shown.isNotEmpty()) {
                        Text(stringResource(R.string.s_tap_hint), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            items(shown.take(MAX_ROWS)) { s -> StationRow(s, data, priceGrades) }
            item {
                Text(stringResource(R.string.s_osm_note), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        item { GoogleMapsCard(st.brands, st.kinds) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StationRow(s: Station, data: PriceData?, grades: List<String>) {
    val ctx = LocalContext.current
    val brandName = s.brandId?.let { Catalog.brandName(ctx, it) } ?: stringResource(R.string.s_other)
    // ไม่มีชื่อ: ใช้ชื่อยี่ห้อ หรือประเภท เช่น "จุดชาร์จ EV"
    val kindName = when {
        Kind.FUEL in s.kinds -> stringResource(R.string.s_unnamed_fuel)
        Kind.LPG in s.kinds -> stringResource(R.string.maps_lpg)
        Kind.NGV in s.kinds -> stringResource(R.string.maps_ngv)
        else -> stringResource(R.string.maps_ev)
    }
    val title = s.name.ifBlank { if (s.brandId != null) brandName else kindName }
    val prices = if (Kind.FUEL !in s.kinds) "" else s.brandId?.let { b -> data?.brand(b) }?.let { brand ->
        grades.mapNotNull { g ->
            brand.products.firstOrNull { it.grade == g }?.let { "${Catalog.gradeShort(ctx, g)} ${Format.price(it.price)}" }
        }.joinToString(" · ")
    }.orEmpty()
    Card(Modifier.fillMaxWidth().clickable { openStation(ctx, s, title) }) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (s.brandId != null) {
                Logo(s.brandId, 36)
            } else {
                val icon = Kind.entries.firstOrNull { it in s.kinds && it != Kind.FUEL }?.let { KIND_STYLES.getValue(it).icon } ?: "⛽"
                Box(
                    Modifier.size(36.dp).clip(RoundedCornerShape(9.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) { Text(icon) }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (title != brandName && s.brandId != null) {
                    Text(brandName, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                FlowRow(
                    Modifier.padding(top = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Kind.entries.filter { it in s.kinds }.forEach { k ->
                        val ks = KIND_STYLES.getValue(k)
                        Text(
                            "${ks.icon} ${stringResource(ks.label)}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = ks.fg,
                            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(ks.bg).padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    }
                    s.evInfo?.let { Text(it, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                if (prices.isNotEmpty()) {
                    Text(prices, fontSize = 12.sp, color = MaterialTheme.colorScheme.primary, maxLines = 2)
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(distanceText(ctx, s.distanceM), fontWeight = FontWeight.Bold)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GoogleMapsCard(selectedBrands: Set<String>, selectedKinds: Set<Kind>) {
    val ctx = LocalContext.current
    val kinds = selectedKinds.ifEmpty { Kind.entries.toSet() }
    val brands = if (Kind.FUEL in kinds) Catalog.BRAND_IDS.filter { selectedBrands.isEmpty() || it in selectedBrands } else emptyList()
    val typeQueries = listOf(Kind.LPG to R.string.maps_lpg, Kind.NGV to R.string.maps_ngv, Kind.EV to R.string.maps_ev)
        .filter { it.first in kinds }
    Card {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Text(stringResource(R.string.s_gmaps_title), fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.s_gmaps_hint), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // ปั๊มน้ำมันทุกยี่ห้อ ไว้ใช้ตอนเติมที่ไหนก็ได้
                if (Kind.FUEL in kinds) {
                    val ks = KIND_STYLES.getValue(Kind.FUEL)
                    Column(
                        Modifier.clip(RoundedCornerShape(12.dp)).clickable { openMaps(ctx, ctx.getString(R.string.maps_any_fuel)) }.padding(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(ks.bg),
                            contentAlignment = Alignment.Center,
                        ) { Text(ks.icon, fontSize = 20.sp) }
                        Text(stringResource(R.string.s_any_brand), fontSize = 12.sp)
                    }
                }
                brands.forEach { b ->
                    Column(
                        Modifier.clip(RoundedCornerShape(12.dp)).clickable { openMaps(ctx, Catalog.mapsQuery(ctx, b)) }.padding(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Logo(b, 40)
                        Text(Catalog.brandName(ctx, b), fontSize = 12.sp)
                    }
                }
                typeQueries.forEach { (k, q) ->
                    val ks = KIND_STYLES.getValue(k)
                    Column(
                        Modifier.clip(RoundedCornerShape(12.dp)).clickable { openMaps(ctx, ctx.getString(q)) }.padding(6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(ks.bg),
                            contentAlignment = Alignment.Center,
                        ) { Text(ks.icon, fontSize = 20.sp) }
                        Text(stringResource(ks.label), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

private fun distanceText(ctx: Context, m: Double): String =
    if (m < 1000) ctx.getString(R.string.s_m, (m / 10).toInt() * 10)
    else ctx.getString(R.string.s_km1, m / 1000)

/** เปิดตำแหน่งปั๊มใน Google Maps (ปักหมุดตามพิกัด พร้อมชื่อปั๊ม) */
private fun openStation(ctx: Context, s: Station, label: String) {
    val ll = "${s.lat},${s.lon}"
    val geo = Intent(Intent.ACTION_VIEW, Uri.parse("geo:$ll?q=" + Uri.encode("$ll($label)")))
    try {
        ctx.startActivity(geo)
    } catch (_: ActivityNotFoundException) {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/search/?api=1&query=" + Uri.encode(ll))))
    }
}
