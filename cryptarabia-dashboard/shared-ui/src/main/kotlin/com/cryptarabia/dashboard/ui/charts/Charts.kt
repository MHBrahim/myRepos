package com.cryptarabia.dashboard.ui.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cryptarabia.dashboard.ui.theme.LocalViz
import kotlin.math.max
import kotlin.math.roundToInt

data class ChartSeries(val label: String, val color: Color, val points: List<Pair<Long, Double>>)

private fun niceMax(v: Double): Double {
    if (v <= 0) return 1.0
    val exp = Math.pow(10.0, Math.floor(Math.log10(v)))
    val f = v / exp
    val nice = when { f <= 1 -> 1.0; f <= 2 -> 2.0; f <= 2.5 -> 2.5; f <= 5 -> 5.0; else -> 10.0 }
    return nice * exp
}

@Composable
private fun Legend(series: List<ChartSeries>) {
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(bottom = 6.dp)) {
        series.forEach { s ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(s.color))
                Spacer(Modifier.width(5.dp))
                Text(s.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * Line chart, single y-axis. Drag or tap to show a crosshair with the values at that date.
 */
@Composable
fun LineChart(
    series: List<ChartSeries>,
    modifier: Modifier = Modifier,
    height: Int = 180,
    /** false for cumulative live counters, so small changes stay visible. */
    zeroBased: Boolean = true,
    formatValue: (Double) -> String,
    formatX: (Long) -> String,
) {
    val viz = LocalViz.current
    val measurer = rememberTextMeasurer()
    val onSurface = MaterialTheme.colorScheme.onSurface
    val tooltipBg = MaterialTheme.colorScheme.surfaceVariant
    var touchX by remember { mutableStateOf<Float?>(null) }
    val all = series.flatMap { it.points }
    if (all.size < 2) {
        Text("Pas encore assez de données", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val minX = all.minOf { it.first }
    val maxX = all.maxOf { it.first }.coerceAtLeast(minX + 1)
    val minYRaw = all.minOf { it.second }
    val maxYRaw = all.maxOf { it.second }
    val pad = ((maxYRaw - minYRaw) * 0.15).takeIf { it > 0 } ?: maxOf(1.0, kotlin.math.abs(maxYRaw) * 0.05)
    val yMin = if (zeroBased) (if (minYRaw >= 0) 0.0 else minYRaw) else (minYRaw - pad).coerceAtLeast(if (minYRaw >= 0) 0.0 else Double.NEGATIVE_INFINITY)
    val yMax = if (zeroBased) niceMax(maxYRaw) else maxYRaw + pad
    val axisStyle = TextStyle(fontSize = 10.sp, color = viz.axisText)

    Column(modifier) {
        if (series.size >= 2) Legend(series)
        Canvas(
            Modifier.fillMaxWidth().height(height.dp)
                .pointerInput(series) {
                    detectDragGestures(onDragEnd = { touchX = null }, onDragCancel = { touchX = null }) { change, _ -> touchX = change.position.x }
                }
                .pointerInput(series) { detectTapGestures { touchX = if (touchX == null) it.x else null } },
        ) {
            val left = 44.dp.toPx()
            val bottom = 18.dp.toPx()
            val w = size.width - left
            val h = size.height - bottom
            fun xOf(t: Long) = left + ((t - minX).toFloat() / (maxX - minX)) * w
            fun yOf(v: Double) = (h - ((v - yMin) / (yMax - yMin)) * h).toFloat()

            // recessive grid + y labels
            for (i in 0..3) {
                val v = yMin + (yMax - yMin) * i / 3
                val y = yOf(v)
                drawLine(viz.grid, Offset(left, y), Offset(size.width, y), 1.dp.toPx())
                val tl = measurer.measure(formatValue(v), axisStyle)
                drawText(tl, topLeft = Offset(left - tl.size.width - 6.dp.toPx(), y - tl.size.height / 2))
            }
            // x labels: first / middle / last
            listOf(minX, (minX + maxX) / 2, maxX).forEachIndexed { i, t ->
                val tl = measurer.measure(formatX(t), axisStyle)
                val x = when (i) { 0 -> left; 2 -> size.width - tl.size.width; else -> xOf(t) - tl.size.width / 2 }
                drawText(tl, topLeft = Offset(x, h + 4.dp.toPx()))
            }
            series.forEach { s ->
                if (s.points.size < 2) return@forEach
                val path = Path()
                s.points.forEachIndexed { i, (t, v) -> if (i == 0) path.moveTo(xOf(t), yOf(v)) else path.lineTo(xOf(t), yOf(v)) }
                drawPath(path, s.color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                val (lt, lv) = s.points.last()
                endDot(Offset(xOf(lt), yOf(lv)), s.color)
            }
            touchX?.let { tx ->
                val t = minX + (((tx - left) / w).coerceIn(0f, 1f) * (maxX - minX)).toLong()
                val nearest = series.mapNotNull { s -> s.points.minByOrNull { kotlin.math.abs(it.first - t) }?.let { s to it } }
                val x = xOf(nearest.firstOrNull()?.second?.first ?: t)
                drawLine(onSurface.copy(alpha = 0.4f), Offset(x, 0f), Offset(x, h), 1.dp.toPx())
                nearest.forEach { (s, p) -> endDot(Offset(x, yOf(p.second)), s.color) }
                val label = buildString {
                    append(formatX(nearest.firstOrNull()?.second?.first ?: t))
                    nearest.forEach { (s, p) -> append("\n${s.label} : ${formatValue(p.second)}") }
                }
                tooltip(measurer.measure(label, TextStyle(fontSize = 11.sp, color = onSurface)), x, tooltipBg)
            }
        }
    }
}

private fun DrawScope.endDot(c: Offset, color: Color) {
    drawCircle(Color.Transparent, 5.dp.toPx(), c)
    drawCircle(color, 4.dp.toPx(), c)
}

private fun DrawScope.tooltip(tl: androidx.compose.ui.text.TextLayoutResult, x: Float, bg: Color) {
    val pad = 6.dp.toPx()
    val bw = tl.size.width + pad * 2
    val bh = tl.size.height + pad * 2
    val bx = (x + 8.dp.toPx()).let { if (it + bw > size.width) x - bw - 8.dp.toPx() else it }.coerceAtLeast(0f)
    drawRoundRect(bg, Offset(bx, 0f), Size(bw, bh), CornerRadius(6.dp.toPx()))
    drawText(tl, topLeft = Offset(bx + pad, pad))
}

data class Bar(val label: String, val value: Double, val detail: String? = null)

/** Vertical bars with rounded data-ends; tap a bar to see its value. */
@Composable
fun BarChart(
    bars: List<Bar>,
    modifier: Modifier = Modifier,
    color: Color = LocalViz.current.series1,
    highlightIndex: Int? = null,
    height: Int = 160,
    formatValue: (Double) -> String,
) {
    val viz = LocalViz.current
    val measurer = rememberTextMeasurer()
    val onSurface = MaterialTheme.colorScheme.onSurface
    val tooltipBg = MaterialTheme.colorScheme.surfaceVariant
    var selected by remember { mutableStateOf<Int?>(null) }
    if (bars.isEmpty()) return
    val yMax = niceMax(bars.maxOf { it.value })
    val axisStyle = TextStyle(fontSize = 10.sp, color = viz.axisText)
    Canvas(
        modifier.fillMaxWidth().height(height.dp).pointerInput(bars) {
            detectTapGestures { p ->
                val slot = size.width.toFloat() / bars.size
                val i = (p.x / slot).toInt().coerceIn(0, bars.size - 1)
                selected = if (selected == i) null else i
            }
        },
    ) {
        val bottom = 30.dp.toPx()
        val h = size.height - bottom
        val slot = size.width / bars.size
        val gap = max(2.dp.toPx(), slot * 0.25f)
        drawLine(viz.grid, Offset(0f, h), Offset(size.width, h), 1.dp.toPx())
        bars.forEachIndexed { i, b ->
            val bh = (b.value / yMax * h).toFloat().coerceAtLeast(if (b.value > 0) 2.dp.toPx() else 0f)
            val x = i * slot + gap / 2
            val c = if (highlightIndex == null || highlightIndex == i) color else color.copy(alpha = 0.45f)
            val r = 4.dp.toPx()
            if (bh > 0) {
                drawRoundRect(c, Offset(x, h - bh), Size(slot - gap, bh), CornerRadius(r))
                // square off the baseline end so bars stay anchored to the axis
                if (bh > r) drawRect(c, Offset(x, h - r), Size(slot - gap, r))
            }
            val tl = measurer.measure(b.label, axisStyle)
            drawText(tl, topLeft = Offset(i * slot + (slot - tl.size.width) / 2, h + 6.dp.toPx()))
        }
        selected?.let { i ->
            val b = bars[i]
            val label = b.label + " : " + formatValue(b.value) + (b.detail?.let { "\n$it" } ?: "")
            tooltip(measurer.measure(label, TextStyle(fontSize = 11.sp, color = onSurface)), i * slot + slot / 2, tooltipBg)
        }
    }
}

/** Ranked horizontal bars with text labels (demographics, breakdowns). */
@Composable
fun RankedBars(items: List<Pair<String, Double>>, formatValue: (Double) -> String, color: Color = LocalViz.current.series1) {
    if (items.isEmpty()) return
    val max = items.maxOf { it.second }.takeIf { it > 0 } ?: 1.0
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { (label, v) ->
            Column {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(label, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    Text(formatValue(v), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(3.dp))
                Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(LocalViz.current.emptyCell)) {
                    Box(Modifier.fillMaxWidth((v / max).toFloat().coerceIn(0.01f, 1f)).height(6.dp).clip(RoundedCornerShape(3.dp)).background(color))
                }
            }
        }
    }
}

/**
 * Audience retention: share of viewers still watching across the video.
 * Marks the 3-second hook and lets you scrub to read the exact value.
 */
@Composable
fun RetentionChart(
    curve: List<Double>,
    lengthSec: Double,
    modifier: Modifier = Modifier,
    reference: List<Double>? = null,
    dropOffPosition: Double? = null,
) {
    val viz = LocalViz.current
    val measurer = rememberTextMeasurer()
    val onSurface = MaterialTheme.colorScheme.onSurface
    val tooltipBg = MaterialTheme.colorScheme.surfaceVariant
    var touchX by remember { mutableStateOf<Float?>(null) }
    val axisStyle = TextStyle(fontSize = 10.sp, color = viz.axisText)
    Column(modifier) {
        if (reference != null) Legend(listOf(ChartSeries("Cette vidéo", viz.series1, emptyList()), ChartSeries("Médiane de vos vidéos", viz.series2, emptyList())))
        Canvas(
            Modifier.fillMaxWidth().height(200.dp)
                .pointerInput(curve) {
                    detectDragGestures(onDragEnd = { touchX = null }, onDragCancel = { touchX = null }) { c, _ -> touchX = c.position.x }
                }
                .pointerInput(curve) { detectTapGestures { touchX = if (touchX == null) it.x else null } },
        ) {
            val left = 36.dp.toPx()
            val bottom = 18.dp.toPx()
            val w = size.width - left
            val h = size.height - bottom
            fun xAt(i: Int, n: Int) = left + w * i / (n - 1).coerceAtLeast(1)
            fun yOf(v: Double) = (h - v * h).toFloat()
            listOf(0.0, 0.25, 0.5, 0.75, 1.0).forEach { v ->
                drawLine(viz.grid, Offset(left, yOf(v)), Offset(size.width, yOf(v)), 1.dp.toPx())
                val tl = measurer.measure("${(v * 100).roundToInt()} %", axisStyle)
                drawText(tl, topLeft = Offset(left - tl.size.width - 4.dp.toPx(), yOf(v) - tl.size.height / 2))
            }
            listOf(0.0, 0.5, 1.0).forEachIndexed { i, f ->
                val tl = measurer.measure(fmtTime(lengthSec * f), axisStyle)
                val x = when (i) { 0 -> left; 2 -> size.width - tl.size.width; else -> left + w * f.toFloat() - tl.size.width / 2 }
                drawText(tl, topLeft = Offset(x, h + 4.dp.toPx()))
            }
            // 3-second hook marker
            if (lengthSec > 6) {
                val x3 = left + w * (3.0 / lengthSec).toFloat()
                drawLine(viz.warning.copy(alpha = 0.8f), Offset(x3, 0f), Offset(x3, h), 1.dp.toPx())
                drawText(measurer.measure("3 s", axisStyle.copy(color = viz.warning)), topLeft = Offset(x3 + 3.dp.toPx(), 2.dp.toPx()))
            }
            dropOffPosition?.let { p ->
                val xd = left + w * p.toFloat()
                drawLine(viz.critical.copy(alpha = 0.6f), Offset(xd, 0f), Offset(xd, h), 1.dp.toPx())
            }
            reference?.let { ref ->
                val p = Path()
                ref.forEachIndexed { i, v -> if (i == 0) p.moveTo(xAt(i, ref.size), yOf(v)) else p.lineTo(xAt(i, ref.size), yOf(v)) }
                drawPath(p, viz.series2, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
            }
            val area = Path().apply {
                moveTo(left, h)
                curve.forEachIndexed { i, v -> lineTo(xAt(i, curve.size), yOf(v)) }
                lineTo(size.width, h); close()
            }
            drawPath(area, viz.series1.copy(alpha = 0.15f))
            val line = Path()
            curve.forEachIndexed { i, v -> if (i == 0) line.moveTo(xAt(i, curve.size), yOf(v)) else line.lineTo(xAt(i, curve.size), yOf(v)) }
            drawPath(line, viz.series1, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))

            touchX?.let { tx ->
                val f = ((tx - left) / w).coerceIn(0f, 1f)
                val i = (f * (curve.size - 1)).roundToInt()
                val x = xAt(i, curve.size)
                drawLine(onSurface.copy(alpha = 0.4f), Offset(x, 0f), Offset(x, h), 1.dp.toPx())
                endDot(Offset(x, yOf(curve[i])), viz.series1)
                val txt = "À ${fmtTime(lengthSec * i / (curve.size - 1))} : ${(curve[i] * 100).roundToInt()} % restent" +
                    (reference?.getOrNull(i * (reference.size - 1) / (curve.size - 1).coerceAtLeast(1))?.let { "\nMédiane : ${(it * 100).roundToInt()} %" } ?: "")
                tooltip(measurer.measure(txt, TextStyle(fontSize = 11.sp, color = onSurface)), x, tooltipBg)
            }
        }
    }
}

private fun fmtTime(sec: Double): String {
    val s = sec.roundToInt()
    return "%d:%02d".format(s / 60, s % 60)
}

/**
 * Weekday x hour heatmap of relative performance (sequential single-hue ramp).
 * Empty slots are neutral; tap a cell to read it.
 */
@Composable
fun Heatmap(
    cells: List<com.cryptarabia.dashboard.core.analytics.SlotCell>,
    modifier: Modifier = Modifier,
) {
    val viz = LocalViz.current
    val measurer = rememberTextMeasurer()
    val onSurface = MaterialTheme.colorScheme.onSurface
    val tooltipBg = MaterialTheme.colorScheme.surfaceVariant
    var selected by remember { mutableStateOf<com.cryptarabia.dashboard.core.analytics.SlotCell?>(null) }
    val days = listOf("L", "M", "M", "J", "V", "S", "D")
    val dayFull = listOf("lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi", "dimanche")
    val maxScore = cells.mapNotNull { it.score }.maxOrNull()?.coerceAtLeast(1.0) ?: 1.0
    val axisStyle = TextStyle(fontSize = 9.sp, color = viz.axisText)
    Column(modifier) {
        Canvas(
            Modifier.fillMaxWidth().height(170.dp).pointerInput(cells) {
                detectTapGestures { p ->
                    val left = 16.dp.toPx()
                    val cw = (size.width - left) / 24f
                    val ch = (size.height - 14.dp.toPx()) / 7f
                    val hIdx = ((p.x - left) / cw).toInt()
                    val dIdx = (p.y / ch).toInt()
                    selected = cells.firstOrNull { it.dayIndex == dIdx && it.hour == hIdx && it.count > 0 }
                        ?.takeIf { it != selected }
                }
            },
        ) {
            val left = 16.dp.toPx()
            val cw = (size.width - left) / 24f
            val ch = (size.height - 14.dp.toPx()) / 7f
            val gap = 2.dp.toPx()
            days.forEachIndexed { d, l ->
                val tl = measurer.measure(l, axisStyle)
                drawText(tl, topLeft = Offset(0f, d * ch + (ch - tl.size.height) / 2))
            }
            listOf(0, 6, 12, 18, 23).forEach { hr ->
                val tl = measurer.measure("${hr}h", axisStyle)
                drawText(tl, topLeft = Offset(left + hr * cw, 7 * ch + 1.dp.toPx()))
            }
            cells.forEach { c ->
                val color = c.score?.takeIf { c.count > 0 }?.let { s ->
                    val idx = ((s / maxScore) * (viz.sequential.size - 1)).roundToInt().coerceIn(0, viz.sequential.size - 1)
                    viz.sequential[idx]
                } ?: viz.emptyCell
                drawRoundRect(color, Offset(left + c.hour * cw + gap / 2, c.dayIndex * ch + gap / 2), Size(cw - gap, ch - gap), CornerRadius(2.dp.toPx()))
            }
            selected?.let { c ->
                val txt = "${dayFull[c.dayIndex]} ${c.hour}h : ${c.count} publication(s)\n" +
                    "${String.format(java.util.Locale.FRANCE, "%.1f", c.score ?: 0.0)}× les vues habituelles"
                tooltip(measurer.measure(txt, TextStyle(fontSize = 11.sp, color = onSurface)), left + c.hour * cw, tooltipBg)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
            Text("Moins", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(4.dp))
            viz.sequential.forEach { Box(Modifier.size(12.dp).padding(1.dp).background(it, RoundedCornerShape(2.dp))) }
            Spacer(Modifier.width(4.dp))
            Text("Plus de vues", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.size(10.dp).background(viz.emptyCell, RoundedCornerShape(2.dp)))
            Spacer(Modifier.width(4.dp))
            Text("aucune publication", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Tiny trend line for stat tiles (no axes). */
@Composable
fun Sparkline(values: List<Double>, color: Color, modifier: Modifier = Modifier) {
    if (values.size < 2) return
    Canvas(modifier) {
        val min = values.min()
        val max = values.max().takeIf { it > min } ?: (min + 1)
        val p = Path()
        values.forEachIndexed { i, v ->
            val x = size.width * i / (values.size - 1)
            val y = (size.height - (v - min) / (max - min) * size.height).toFloat()
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        drawPath(p, color, style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
