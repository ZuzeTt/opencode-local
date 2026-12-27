package ai.opencode.feature.settings

import android.widget.Toast
import ai.opencode.core.ui.OpenCodeTheme
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.max

/** Settings › Phone tools › Diagnostics: live PSS/CPU charts and text/ZIP report export. */
@Composable
fun DiagnosticsSettingsView(store: SettingsStore) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val samples by DiagnosticsMonitor.samples.collectAsState()
    var busy by remember { mutableStateOf(false) }
    var lastResult by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { DiagnosticsMonitor.ensureStarted(context) }
    val latest = samples.lastOrNull()
    val chartFooter = stringResource(R.string.settings_diagnostics_chart_footer)
    val pssTitle = stringResource(R.string.settings_diagnostics_pss_chart)
    val cpuTitle = stringResource(R.string.settings_diagnostics_cpu_chart)
    val appLabel = stringResource(R.string.settings_diagnostics_legend_app)
    val serverLabel = stringResource(R.string.settings_diagnostics_legend_server)
    val currentText = latest?.let {
        stringResource(
            R.string.settings_diagnostics_current,
            String.format(Locale.US, "%.1f", it.appPssMb),
            String.format(Locale.US, "%.1f", it.serverPssMb),
            String.format(Locale.US, "%.1f", it.appCpuPct),
            String.format(Locale.US, "%.1f", it.serverCpuPct),
        )
    } ?: stringResource(R.string.settings_diagnostics_collecting)
    val textReportTitle = stringResource(R.string.settings_diagnostics_save_text)
    val zipReportTitle = stringResource(R.string.settings_diagnostics_save_zip)
    val lastResultTitle = stringResource(R.string.settings_diagnostics_last_result)
    val chartHeader = stringResource(R.string.settings_diagnostics_chart_header)

    SettingsPageScaffold(title = stringResource(R.string.settings_diagnostics_title), store = store) {
        settingsSection(
            key = "diagnostics-chart",
            header = chartHeader,
            footer = footerText(chartFooter),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(currentText, style = SettingsText.summary, color = OpenCodeTheme.colors.secondaryText)
                Chart(
                    title = pssTitle,
                    legend1 = appLabel,
                    legend2 = serverLabel,
                    samples = samples,
                    value1 = { it.appPssMb },
                    value2 = { it.serverPssMb },
                    unit = "MB",
                )
                Chart(
                    title = cpuTitle,
                    legend1 = appLabel,
                    legend2 = serverLabel,
                    samples = samples,
                    value1 = { it.appCpuPct },
                    value2 = { it.serverCpuPct },
                    unit = "%",
                )
            }
        }
        settingsSection(key = "diagnostics-actions") {
            SettingsButtonRow(
                textReportTitle,
                enabled = !busy,
                onClick = {
                    scope.launch {
                        busy = true
                        val result = runCatching {
                            withContext(Dispatchers.IO) { DiagnosticsReport.generate(context) }
                        }
                        busy = false
                        result.fold(
                            onSuccess = {
                                lastResult = it.path
                                Toast.makeText(context, resources.getString(R.string.settings_diagnostics_saved, it.path), Toast.LENGTH_LONG).show()
                            },
                            onFailure = {
                                Toast.makeText(context, resources.getString(R.string.settings_diagnostics_failed, it.message ?: "error"), Toast.LENGTH_LONG).show()
                            },
                        )
                    }
                },
            )
            SettingsDivider(inset = true)
            SettingsButtonRow(
                zipReportTitle,
                enabled = !busy,
                onClick = {
                    scope.launch {
                        busy = true
                        val result = runCatching {
                            withContext(Dispatchers.IO) { DiagnosticsReport.generateZip(context) }
                        }
                        busy = false
                        result.fold(
                            onSuccess = {
                                lastResult = it.path
                                Toast.makeText(context, resources.getString(R.string.settings_diagnostics_saved, it.path), Toast.LENGTH_LONG).show()
                            },
                            onFailure = {
                                Toast.makeText(context, resources.getString(R.string.settings_diagnostics_failed, it.message ?: "error"), Toast.LENGTH_LONG).show()
                            },
                        )
                    }
                },
            )
        }
        lastResult?.let { path ->
            settingsSection(key = "diagnostics-last-result") {
                SettingsValueRow(lastResultTitle, path)
            }
        }
    }
}

@Composable
private fun Chart(
    title: String,
    legend1: String,
    legend2: String,
    samples: List<DiagnosticsMonitor.Sample>,
    value1: (DiagnosticsMonitor.Sample) -> Float,
    value2: (DiagnosticsMonitor.Sample) -> Float,
    unit: String,
) {
    val colors = OpenCodeTheme.colors
    val line1 = colors.accent
    val line2 = colors.link
    val grid = colors.border
    Text(title, style = SettingsText.title, color = colors.text)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        LegendDot(line1, legend1, colors.secondaryText)
        LegendDot(line2, legend2, colors.secondaryText)
    }
    val latest1 = samples.lastOrNull()?.let(value1)
    val latest2 = samples.lastOrNull()?.let(value2)
    val maxValue = max(1f, max(samples.maxOfOrNull(value1) ?: 0f, samples.maxOfOrNull(value2) ?: 0f) * 1.15f)
    Canvas(Modifier.fillMaxWidth().height(130.dp)) {
        for (i in 0..3) {
            val y = size.height * i / 3f
            drawLine(grid, androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(size.width, y), strokeWidth = 1f)
        }
        fun line(value: (DiagnosticsMonitor.Sample) -> Float, color: Color) {
            if (samples.size < 2) return
            val path = Path()
            samples.forEachIndexed { index, sample ->
                val x = size.width * index / (samples.size - 1).toFloat()
                val y = size.height - (value(sample).coerceIn(0f, maxValue) / maxValue) * size.height
                if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, color, style = Stroke(width = 2.2.dp.toPx()))
        }
        line(value1, line1)
        line(value2, line2)
    }
    Text(
        if (latest1 != null && latest2 != null) {
            String.format(Locale.US, "0–%.1f %s · %s %.1f · %s %.1f", maxValue, unit, legend1, latest1, legend2, latest2)
        } else {
            "—"
        },
        style = SettingsText.summary,
        color = colors.tertiaryText,
    )
}

@Composable
private fun LegendDot(color: Color, label: String, textColor: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.size(8.dp).background(color, CircleShape))
        Spacer(Modifier.width(5.dp))
        Text(label, style = SettingsText.summary, color = textColor)
    }
}
