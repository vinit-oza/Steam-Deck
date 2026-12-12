package com.deskdeck.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deskdeck.app.net.PcStats
import java.util.Locale

/** The page left of Home: live CPU, memory, graphics, disk and network numbers from the PC. */
@Composable
fun StatsPage(stats: PcStats?, connected: Boolean, pcName: String?, modifier: Modifier = Modifier) {
    val cpuHist = remember { mutableStateListOf<Float>() }
    val gpuHist = remember { mutableStateListOf<Float>() }
    LaunchedEffect(stats) {
        stats?.cpuLoad?.let { cpuHist += it; if (cpuHist.size > 40) cpuHist.removeAt(0) }
        stats?.gpus?.firstOrNull()?.load?.let { gpuHist += it; if (gpuHist.size > 40) gpuHist.removeAt(0) }
    }
    if (stats == null) {
        Box(modifier.testTag("stats-page"), contentAlignment = Alignment.Center) {
            Column(
                Modifier.glass(Palette.glass, RoundedCornerShape(22.dp), LocalGlassQuality.current).padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(Icons.Rounded.Memory, null, tint = Palette.yellow, modifier = Modifier.size(36.dp))
                Spacer(Modifier.height(10.dp))
                Text(if (connected) "Reading ${pcName ?: "PC"} stats…" else "PC stats", color = Palette.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    if (connected) "CPU, memory, graphics, disks and network appear here." else "Connect to your PC to see its CPU, memory and graphics usage.",
                    color = Palette.textDim, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        return
    }
    val gpu = stats.gpus.firstOrNull()
    val cpu: @Composable (Modifier) -> Unit = { m ->
        GaugeCard(
            "CPU", stats.cpuLoad, Palette.yellow, m.testTag("stats-cpu"),
            title = stats.cpuName?.let(::shortCpu) ?: "Processor",
            line = listOfNotNull(stats.cpuMhz?.let { String.format(Locale.US, "%.2f GHz", it / 1000f) }, stats.cpuThreads?.let { "$it threads" }).joinToString(" · "),
            history = cpuHist,
        )
    }
    val ram: @Composable (Modifier) -> Unit = { m ->
        val pct = if (stats.ramUsed != null && stats.ramTotal != null && stats.ramTotal > 0) 100f * stats.ramUsed / stats.ramTotal else null
        GaugeCard("Memory", pct, Palette.green, m.testTag("stats-ram"), title = "RAM", line = if (pct != null) "${gb(stats.ramUsed!!)} of ${gb(stats.ramTotal!!)}" else "")
    }
    val gfx: @Composable (Modifier) -> Unit = { m ->
        GaugeCard(
            "GPU", gpu?.load, Palette.yellow, m.testTag("stats-gpu"),
            title = gpu?.name?.let(::shortGpu) ?: "Graphics",
            line = if (gpu?.memUsed != null && (gpu.memTotal ?: 0) > 0) "VRAM ${gb(gpu.memUsed)} of ${gb(gpu.memTotal!!)}" else if (gpu == null) "Not reported" else "",
            history = gpuHist,
        )
    }
    val net: @Composable (Modifier) -> Unit = { m ->
        InfoCard(Icons.Rounded.ArrowDownward, "Network", m) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.ArrowDownward, null, tint = Palette.green, modifier = Modifier.size(16.dp))
                Text(rate(stats.netDown), color = Palette.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp, end = 14.dp))
                Icon(Icons.Rounded.ArrowUpward, null, tint = Palette.yellow, modifier = Modifier.size(16.dp))
                Text(rate(stats.netUp), color = Palette.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp))
            }
        }
    }
    val disks: @Composable (Modifier) -> Unit = { m ->
        InfoCard(Icons.Rounded.Storage, "Disks", m) {
            if (stats.disks.isEmpty()) Text("Not reported", color = Palette.textDim, fontSize = 14.sp)
            stats.disks.take(2).forEach { d ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 1.dp)) {
                    Text(d.name.substringAfterLast('(').removeSuffix(")").ifBlank { d.name }, color = Palette.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(30.dp))
                    Bar(d.used.toFloat() / d.total, if (d.used.toFloat() / d.total > 0.9f) Palette.yellow else Palette.green, Modifier.weight(1f))
                    Text("${gb(d.total - d.used)} free", color = Palette.textDim, fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp))
                }
            }
        }
    }
    val up: @Composable (Modifier) -> Unit = { m ->
        InfoCard(Icons.Rounded.Timer, "Up time", m) {
            Text(uptime(stats.uptimeSec), color = Palette.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
    }
    BoxWithConstraints(modifier.testTag("stats-page")) {
        val gap = 10.dp
        if (maxWidth > maxHeight) {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap)) {
                Row(Modifier.weight(0.6f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    cpu(Modifier.weight(1f).fillMaxHeight()); ram(Modifier.weight(1f).fillMaxHeight()); gfx(Modifier.weight(1f).fillMaxHeight())
                }
                Row(Modifier.weight(0.4f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    net(Modifier.weight(1f).fillMaxHeight()); disks(Modifier.weight(1.3f).fillMaxHeight()); up(Modifier.weight(0.7f).fillMaxHeight())
                }
            }
        } else {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap)) {
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) { cpu(Modifier.weight(1f).fillMaxHeight()); ram(Modifier.weight(1f).fillMaxHeight()) }
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) { gfx(Modifier.weight(1f).fillMaxHeight()); net(Modifier.weight(1f).fillMaxHeight()) }
                disks(Modifier.weight(0.55f).fillMaxWidth())
            }
        }
    }
}

@Composable
private fun GaugeCard(label: String, percent: Float?, color: Color, modifier: Modifier, title: String, line: String, history: List<Float> = emptyList()) {
    val shape = RoundedCornerShape(22.dp)
    val p by animateFloatAsState((percent ?: 0f) / 100f, tween(600), label = "gauge")
    Column(modifier.glass(Palette.glass, shape, LocalGlassQuality.current).padding(14.dp)) {
        Text(label.uppercase(), color = Palette.textDim, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Row(Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize().padding(4.dp)) {
                    val w = size.minDimension * 0.10f
                    val inset = w / 2
                    val arc = Size(size.minDimension - w, size.minDimension - w)
                    drawArc(Color.White.copy(alpha = 0.08f), 135f, 270f, false, Offset(inset, inset), arc, style = Stroke(w, cap = StrokeCap.Round))
                    if (percent != null) drawArc(color, 135f, 270f * p.coerceIn(0f, 1f), false, Offset(inset, inset), arc, style = Stroke(w, cap = StrokeCap.Round))
                }
                Text(percent?.let { "${it.toInt()}%" } ?: "—", color = Palette.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            }
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(title, color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (line.isNotEmpty()) Text(line, color = Palette.textDim, fontSize = 12.sp, maxLines = 2, modifier = Modifier.padding(top = 2.dp))
                if (history.size > 1) Spark(history, color, Modifier.fillMaxWidth().height(28.dp).padding(top = 8.dp))
            }
        }
    }
}

@Composable
private fun InfoCard(icon: ImageVector, label: String, modifier: Modifier, content: @Composable () -> Unit) {
    Column(modifier.glass(Palette.glass, RoundedCornerShape(22.dp), LocalGlassQuality.current).padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.Center) {
        Text(label.uppercase(), color = Palette.textDim, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
        Spacer(Modifier.height(4.dp))
        content()
    }
}

@Composable
private fun Bar(fraction: Float, color: Color, modifier: Modifier) {
    Box(modifier.height(5.dp).clip(RoundedCornerShape(5.dp)).background(Color.White.copy(alpha = 0.10f))) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).clip(RoundedCornerShape(5.dp)).background(color))
    }
}

@Composable
private fun Spark(values: List<Float>, color: Color, modifier: Modifier) {
    Canvas(modifier) {
        val n = values.size
        val path = Path()
        values.forEachIndexed { i, v ->
            val x = size.width * i / (40 - 1).coerceAtLeast(1)
            val y = size.height * (1f - (v / 100f).coerceIn(0f, 1f))
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color.copy(alpha = 0.9f), style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round))
        val fill = Path().apply { addPath(path); lineTo(size.width * (n - 1) / 39f, size.height); lineTo(0f, size.height); close() }
        drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = 0.18f), Color.Transparent)))
    }
}

private fun gb(bytes: Long): String = if (bytes >= 1L shl 30) String.format(Locale.US, "%.1f GB", bytes / 1073741824.0) else "${bytes shr 20} MB"

private fun rate(bps: Long?): String = when {
    bps == null -> "—"
    bps >= 1_000_000 -> String.format(Locale.US, "%.1f MB/s", bps / 1e6)
    bps >= 1_000 -> "${bps / 1000} KB/s"
    else -> "$bps B/s"
}

private fun uptime(sec: Long?): String {
    if (sec == null) return "—"
    val d = sec / 86400; val h = (sec % 86400) / 3600; val m = (sec % 3600) / 60
    return if (d > 0) "${d}d ${h}h" else "${h}h ${m}m"
}

/** "AMD Ryzen 7 5800X 8-Core Processor" → "AMD Ryzen 7 5800X". */
private fun shortCpu(n: String) = n.replace(Regex("\\(R\\)|\\(TM\\)|CPU|Processor|\\d+-Core|@.*$", RegexOption.IGNORE_CASE), "").replace(Regex("\\s+"), " ").trim()

private fun shortGpu(n: String) = n.replace(Regex("\\(R\\)|\\(TM\\)|Graphics$", RegexOption.IGNORE_CASE), "").replace(Regex("\\s+"), " ").trim()
