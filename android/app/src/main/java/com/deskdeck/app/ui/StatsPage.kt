package com.deskdeck.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.deskdeck.app.net.PcStats
import java.util.Locale

/** The page left of Home: live CPU, memory, graphics, disk and network numbers from the PC. */
@Composable
fun StatsPage(stats: PcStats?, connected: Boolean, pcName: String?, modifier: Modifier = Modifier) {
    val cpuHist = remember { mutableStateListOf<Float>() }
    val ramHist = remember { mutableStateListOf<Float>() }
    val gpuHist = remember { mutableStateListOf<Float>() }
    var showRam by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(stats) {
        stats?.cpuLoad?.let { cpuHist += it; if (cpuHist.size > 40) cpuHist.removeAt(0) }
        stats?.ramPercent()?.let { ramHist += it; if (ramHist.size > 40) ramHist.removeAt(0) }
        stats?.gpus?.firstOrNull()?.load?.let { gpuHist += it; if (gpuHist.size > 40) gpuHist.removeAt(0) }
    }
    if (showRam && stats != null) RamDetails(stats, onClose = { showRam = false })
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
            line = listOfNotNull(stats.cpuMhz?.let { String.format(Locale.US, "%.2f GHz", it / 1000f) }, stats.cpuThreads?.let { "$it threads" }, stats.uptimeSec?.let { "up ${uptime(it)}" }).joinToString(" · "),
            history = cpuHist,
        )
    }
    val ram: @Composable (Modifier) -> Unit = { m ->
        val pct = stats.ramPercent()
        GaugeCard(
            "RAM", pct, Palette.green, m.testTag("stats-ram"),
            title = if (pct != null) "${gb(stats.ramUsed!!)} used" else "Not reported",
            line = if (pct != null) listOfNotNull("of ${gb(stats.ramTotal!!)}", stats.ram.available?.let { "${gb(it)} free" }).joinToString("\n") else "",
            history = ramHist,
            onClick = { showRam = true },
        )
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
            listOf(Triple(Icons.Rounded.ArrowDownward, Palette.green, stats.netDown), Triple(Icons.Rounded.ArrowUpward, Palette.yellow, stats.netUp)).forEach { (icon, tint, v) ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 1.dp)) {
                    Icon(icon, null, tint = tint, modifier = Modifier.size(16.dp))
                    Text(rate(v), color = Palette.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.padding(start = 6.dp))
                }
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
    val apps: @Composable (Modifier) -> Unit = { m ->
        InfoCard(Icons.Rounded.Memory, "Top RAM apps", m.testTag("stats-top-apps").clickable { showRam = true }) {
            if (stats.topApps.isEmpty()) Text("Not reported", color = Palette.textDim, fontSize = 14.sp)
            // As many rows as the card has room for, never a half-cut one.
            FitRows { stats.topApps.take(8).forEach { a -> AppRow(a, stats.ramTotal, compact = true) } }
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
                    net(Modifier.weight(0.8f).fillMaxHeight()); disks(Modifier.weight(1.1f).fillMaxHeight()); apps(Modifier.weight(1.1f).fillMaxHeight())
                }
            }
        } else {
            Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(gap)) {
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) { cpu(Modifier.weight(1f).fillMaxHeight()); ram(Modifier.weight(1f).fillMaxHeight()) }
                Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) { gfx(Modifier.weight(1f).fillMaxHeight()); net(Modifier.weight(1f).fillMaxHeight()) }
                Row(Modifier.weight(0.7f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) { disks(Modifier.weight(1f).fillMaxHeight()); apps(Modifier.weight(1f).fillMaxHeight()) }
            }
        }
    }
}

@Composable
private fun GaugeCard(label: String, percent: Float?, color: Color, modifier: Modifier, title: String, line: String, history: List<Float> = emptyList(), onClick: (() -> Unit)? = null) {
    val shape = RoundedCornerShape(22.dp)
    val p by animateFloatAsState((percent ?: 0f) / 100f, tween(600), label = "gauge")
    Column(modifier.glass(Palette.glass, shape, LocalGlassQuality.current).clip(shape).let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label.uppercase(), color = Palette.textDim, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, modifier = Modifier.weight(1f))
            if (onClick != null) Icon(Icons.Rounded.ChevronRight, "Details", tint = Palette.textDim, modifier = Modifier.size(16.dp))
        }
        val gauge: @Composable (Modifier) -> Unit = { gm ->
            Box(gm, contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize().padding(4.dp)) {
                    val w = size.minDimension * 0.10f
                    val inset = w / 2
                    val arc = Size(size.minDimension - w, size.minDimension - w)
                    drawArc(Color.White.copy(alpha = 0.08f), 135f, 270f, false, Offset(inset, inset), arc, style = Stroke(w, cap = StrokeCap.Round))
                    if (percent != null) drawArc(color, 135f, 270f * p.coerceIn(0f, 1f), false, Offset(inset, inset), arc, style = Stroke(w, cap = StrokeCap.Round))
                }
                Text(percent?.let { "${it.toInt()}%" } ?: "—", color = Palette.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        val text: @Composable (Modifier) -> Unit = { tm ->
            Column(tm) {
                Text(title, color = Palette.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (line.isNotEmpty()) Text(line, color = Palette.textDim, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                if (history.size > 1) Spark(history, color, Modifier.fillMaxWidth().height(28.dp).padding(top = 8.dp))
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp)) {
            if (maxHeight > maxWidth * 0.9f) {
                // Tall card (phone upright): gauge on top, words underneath.
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    gauge(Modifier.weight(1f, fill = false).aspectRatio(1f, matchHeightConstraintsFirst = true))
                    text(Modifier.fillMaxWidth().padding(top = 6.dp))
                }
            } else {
                Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                    gauge(Modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true))
                    text(Modifier.weight(1f).padding(start = 10.dp))
                }
            }
        }
    }
}

/** Stacks its children top to bottom, leaving out any that would not fit whole. */
@Composable
private fun FitRows(content: @Composable () -> Unit) {
    Layout(content) { measurables, c ->
        val placeables = measurables.map { it.measure(c.copy(minHeight = 0)) }
        var used = 0
        val shown = ArrayList<androidx.compose.ui.layout.Placeable>()
        for (pl in placeables) { if (used + pl.height > c.maxHeight) break; used += pl.height; shown += pl }
        val width = if (c.hasBoundedWidth) c.maxWidth else shown.maxOfOrNull { it.width } ?: 0
        layout(width, used) { var y = 0; shown.forEach { it.placeRelative(0, y); y += it.height } }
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

@Composable
private fun AppRow(a: PcStats.App, total: Long?, compact: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = if (compact) 1.dp else 4.dp)) {
        Text(a.name, color = Palette.text, fontSize = if (compact) 13.sp else 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (!compact && total != null && total > 0) Bar(a.bytes.toFloat() / total, Palette.green, Modifier.width(90.dp).padding(horizontal = 10.dp))
        Text(gb(a.bytes), color = Palette.textDim, fontSize = if (compact) 12.sp else 14.sp, modifier = Modifier.padding(start = 8.dp))
    }
}

/** Everything about the PC's memory, with the apps using the most of it. */
@Composable
internal fun RamDetails(stats: PcStats, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose) {
        val shape = RoundedCornerShape(24.dp)
        Column(
            Modifier.widthIn(max = 560.dp).fillMaxWidth().background(Color(0xFF0E0E0E), shape).border(1.dp, Color.White.copy(alpha = 0.10f), shape)
                .padding(20.dp).verticalScroll(rememberScrollState()).testTag("ram-details"),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Memory, null, tint = Palette.green, modifier = Modifier.size(24.dp))
                Text("RAM", color = Palette.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 10.dp).weight(1f))
                IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "Close", tint = Palette.textDim) }
            }
            val pct = stats.ramPercent()
            if (pct != null) {
                Text("${gb(stats.ramUsed!!)} used of ${gb(stats.ramTotal!!)} (${pct.toInt()}%)", color = Palette.text, fontSize = 16.sp, modifier = Modifier.padding(top = 4.dp))
                Bar(pct / 100f, if (pct > 90) Palette.yellow else Palette.green, Modifier.fillMaxWidth().padding(vertical = 10.dp))
            }
            val r = stats.ram
            listOfNotNull(
                stats.ramUsed?.let { "In use" to gb(it) },
                r.available?.let { "Available" to gb(it) },
                r.cached?.let { "Cached" to gb(it) },
                r.committed?.let { c -> "Committed" to (gb(c) + (r.commitLimit?.let { " of ${gb(it)}" } ?: "")) },
                r.processes?.let { "Processes" to "$it" },
                ramHardware(r, long = true)?.let { "Hardware" to it },
            ).forEach { (k, v) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Text(k, color = Palette.textDim, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text(v, color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
            if (stats.topApps.isNotEmpty()) {
                Text("APPS USING THE MOST RAM", color = Palette.textDim, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
                stats.topApps.forEach { AppRow(it, stats.ramTotal, compact = false) }
                Text("All of an app's processes are added up. Updates every few seconds.", color = Palette.textDim, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

private fun PcStats.ramPercent(): Float? =
    if (ramUsed != null && ramTotal != null && ramTotal > 0) (100f * ramUsed / ramTotal).coerceIn(0f, 100f) else null

/** "DDR4 · 3200 MT/s · 2 of 4 slots", or null when the PC didn't say. */
private fun ramHardware(r: PcStats.Ram, long: Boolean = false): String? = listOfNotNull(
    r.type,
    r.speedMts?.let { "$it MT/s" },
    r.sticks?.let { s -> if (r.slots != null) "$s of ${r.slots} slots" else if (long) "$s stick${if (s > 1) "s" else ""}" else null },
).joinToString(" · ").ifEmpty { null }

private fun uptime(sec: Long?): String {
    if (sec == null) return "—"
    val d = sec / 86400; val h = (sec % 86400) / 3600; val m = (sec % 3600) / 60
    return if (d > 0) "${d}d ${h}h" else "${h}h ${m}m"
}

/** "AMD Ryzen 7 5800X 8-Core Processor" → "AMD Ryzen 7 5800X". */
private fun shortCpu(n: String) = n.replace(Regex("\\(R\\)|\\(TM\\)|CPU|Processor|\\d+-Core|@.*$", RegexOption.IGNORE_CASE), "").replace(Regex("\\s+"), " ").trim()

private fun shortGpu(n: String) = n.replace(Regex("\\(R\\)|\\(TM\\)|Graphics$", RegexOption.IGNORE_CASE), "").replace(Regex("\\s+"), " ").trim()
