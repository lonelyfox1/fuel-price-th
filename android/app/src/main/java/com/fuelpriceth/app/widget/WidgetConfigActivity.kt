package com.fuelpriceth.app.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.datastore.preferences.core.Preferences
import androidx.lifecycle.lifecycleScope
import com.fuelpriceth.app.R
import com.fuelpriceth.app.data.Catalog
import com.fuelpriceth.app.ui.AppTheme
import kotlinx.coroutines.launch

/** หน้าตั้งค่า widget: เลือกน้ำมันได้ 3 ชนิด (ตามลำดับที่กด) และยี่ห้อในตารางได้ 4 ยี่ห้อ */
class WidgetConfigActivity : ComponentActivity() {
    private val appWidgetId by lazy {
        intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // ถ้ากดออกโดยไม่บันทึก widget ยังวางได้ด้วยค่าเริ่มต้น
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        lifecycleScope.launch {
            val manager = GlanceAppWidgetManager(this@WidgetConfigActivity)
            val glanceId = manager.getGlanceIdBy(appWidgetId)
            val prefs = getAppWidgetState<Preferences>(this@WidgetConfigActivity, PreferencesGlanceStateDefinition, glanceId)
            val grades = WidgetKeys.grades(prefs)
            val brands = WidgetKeys.brands(prefs)
            setContent {
                AppTheme {
                    ConfigScreen(grades, brands) { g, b ->
                        lifecycleScope.launch {
                            updateAppWidgetState(this@WidgetConfigActivity, glanceId) { p ->
                                p[WidgetKeys.GRADES] = g.joinToString(",")
                                p[WidgetKeys.BRANDS] = b.joinToString(",")
                            }
                            FuelWidget().update(this@WidgetConfigActivity, glanceId)
                            finish()
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConfigScreen(initialGrades: List<String>, initialBrands: List<String>, onSave: (List<String>, List<String>) -> Unit) {
    val grades = remember { mutableStateListOf<String>().apply { addAll(initialGrades) } }
    val brands = remember { mutableStateListOf<String>().apply { addAll(initialBrands) } }
    val ctx = LocalContext.current

    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
        ) {
            Text(stringResource(R.string.c_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Text(
                stringResource(R.string.c_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.c_grades), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text(
                    if (grades.size >= 3) stringResource(R.string.c_full) else stringResource(R.string.c_left, 3 - grades.size),
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 13.sp,
                )
            }
            Text(stringResource(R.string.c_order), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Catalog.GRADE_IDS.forEach { g ->
                val idx = grades.indexOf(g)
                val selected = idx >= 0
                val enabled = selected || grades.size < 3
                val shape = RoundedCornerShape(14.dp)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 3.dp)
                        .clip(shape)
                        .border(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, shape)
                        .clickable(enabled = enabled) {
                            if (selected) {
                                if (grades.size > 1) grades.remove(g)
                            } else {
                                grades.add(g)
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .border(2.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (selected) {
                            Surface(color = MaterialTheme.colorScheme.primary, shape = CircleShape, modifier = Modifier.fillMaxSize()) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text("${idx + 1}", color = MaterialTheme.colorScheme.onPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.size(12.dp))
                    Text(
                        Catalog.gradeName(ctx, g),
                        color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                    )
                }
            }

            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.c_brands), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text("${brands.size}/4", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
            }
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Catalog.BRAND_IDS.forEach { b ->
                    val selected = b in brands
                    FilterChip(
                        selected = selected,
                        enabled = selected || brands.size < 4,
                        onClick = {
                            if (selected) {
                                if (brands.size > 1) brands.remove(b)
                            } else {
                                brands.add(b)
                            }
                        },
                        label = { Text(Catalog.brandName(ctx, b)) },
                        leadingIcon = {
                            Image(painterResource(Catalog.logo(b)), null, Modifier.size(20.dp).clip(RoundedCornerShape(5.dp)))
                        },
                    )
                }
            }

            Spacer(Modifier.height(24.dp))
            Button(
                onClick = {
                    // เรียงยี่ห้อตามลำดับมาตรฐาน
                    onSave(grades.toList(), Catalog.BRAND_IDS.filter { it in brands })
                },
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) { Text(stringResource(R.string.c_save), fontWeight = FontWeight.Bold) }
        }
    }
}
