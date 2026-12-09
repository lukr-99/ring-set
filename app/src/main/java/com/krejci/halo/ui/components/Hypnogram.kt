package com.krejci.halo.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.krejci.halo.ui.LocalDarkTheme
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.krejci.halo.data.Point
import com.krejci.halo.data.SleepSegment
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Sleep-stage accent colors. Stage codes: 2 light, 3 deep, 4 rem, 5 awake. The light set is darker
 * so each stage keeps 3:1 or more on a white card.
 */
fun sleepStageColor(stage: Int, dark: Boolean): Color = if (dark) when (stage) {
    5 -> Color(0xFFFBBF24) // awake - amber
    4 -> Color(0xFFC4B5FD) // rem - light violet
    2 -> Color(0xFF818CF8) // light - violet
    3 -> Color(0xFF5B54E0) // deep - deep indigo
    else -> Color(0xFF64748B)
} else when (stage) {
    5 -> Color(0xFFB45309)
    4 -> Color(0xFF8B5CF6)
    2 -> Color(0xFF3B82F6)
    3 -> Color(0xFF4338CA)
    else -> Color(0xFF64748B)
}

@Composable
@ReadOnlyComposable
fun sleepStageColor(stage: Int): Color = sleepStageColor(stage, LocalDarkTheme.current)

fun sleepStageLabel(stage: Int) = when (stage) { 5 -> "Awake"; 4 -> "REM"; 2 -> "Light"; 3 -> "Deep"; else -> "?" }

// Row order top→bottom: Awake, REM, Light, Deep.
private val STAGE_ROW = mapOf(5 to 0, 4 to 1, 2 to 2, 3 to 3)
// A stretch with no stage data longer than this is treated as a missing-data gap, not sleep.
private const val SLEEP_GAP_TOL_S = 10 * 60L

/**
 * Stepped hypnogram: colored blocks per stage across the night. Tap or drag across it to select a
 * segment; a readout shows the stage, its length, and the from–to times.
 */
@Composable
fun Hypnogram(segments: List<SleepSegment>, modifier: Modifier = Modifier) {
    if (segments.isEmpty()) return
    val dark = LocalDarkTheme.current
    val axisArgb = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
    val scrubColor = MaterialTheme.colorScheme.onSurface
    val outlineColor = MaterialTheme.colorScheme.onSurface
    var selected by remember(segments) { mutableStateOf(-1) }
    val zoom = rememberZoomPan(segments)

    val nightStart = segments.first().epoch
    val nightEnd = segments.last().epoch + segments.last().durationMin * 60L
    val span = (nightEnd - nightStart).coerceAtLeast(1L)

    // Map a screen fraction [0,1] (already un-zoomed) to the segment nearest that wall-clock time.
    fun indexAtFrac(dataFrac: Float): Int {
        val target = nightStart + (dataFrac.coerceIn(0f, 1f) * span).toLong()
        var best = 0; var bestDist = Long.MAX_VALUE
        segments.forEachIndexed { i, s ->
            val end = s.epoch + s.durationMin * 60L
            if (target in s.epoch..end) return i
            val d = minOf(kotlin.math.abs(target - s.epoch), kotlin.math.abs(target - end))
            if (d < bestDist) { bestDist = d; best = i }
        }
        return best
    }

    Column(modifier) {
        // ---- detail readout ----
        Box(Modifier.fillMaxWidth().height(30.dp), contentAlignment = Alignment.CenterStart) {
            val sel = segments.getOrNull(selected)
            if (sel != null) {
                val endEpoch = sel.epoch + sel.durationMin * 60L
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(sleepStageColor(sel.stage)))
                    Spacer(Modifier.width(8.dp))
                    Text(sleepStageLabel(sel.stage), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, fontSize = MaterialTheme.typography.bodyMedium.fontSize)
                    Spacer(Modifier.width(8.dp))
                    Text("${fmtDur(sel.durationMin)} · ${fmtClk(sel.epoch)}–${fmtClk(endEpoch)}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = MaterialTheme.typography.bodyMedium.fontSize)
                }
            } else {
                Text(
                    if (zoom.zoomed) "Drag to pan · double-tap to reset zoom"
                    else "Tap a stage to inspect · pinch to zoom",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = MaterialTheme.typography.bodySmall.fontSize,
                )
            }
        }
        Spacer(Modifier.height(6.dp))

        Canvas(
            Modifier.fillMaxWidth().height(150.dp)
                .semantics { contentDescription = hypnogramSummary(segments) }
                .zoomPan(zoom)
                .pointerInput(segments) {
                    detectTapGestures(
                        onDoubleTap = { zoom.reset() },
                        onTap = { pos -> selected = indexAtFrac(zoom.frac(pos.x / size.width)) },
                    )
                },
        ) {
            val bottomAxis = 22f
            val plotH = size.height - bottomAxis
            val rowH = plotH / 4
            var selX0 = -1f; var selX1 = -1f
            var prevYc = -1f
            val stepColor = scrubColor.copy(alpha = 0.35f)
            // Position blocks by real wall-clock time, so a stretch the ring didn't record shows as
            // an empty gap (bridged by a dashed connector) instead of being packed away.
            fun ux(epoch: Long) = zoom.x((epoch - nightStart).toFloat() / span, 0f, size.width)
            clipRect(0f, 0f, size.width, plotH) {
                var prevEndEpoch = nightStart; var prevEndX = -1f
                for ((i, s) in segments.withIndex()) {
                    val row = STAGE_ROW[s.stage]
                    val segEnd = s.epoch + s.durationMin * 60L
                    if (row == null) { prevEndEpoch = segEnd; continue }
                    val x0 = ux(s.epoch); val x1 = ux(segEnd)
                    val top = row * rowH + rowH * 0.18f
                    val h = rowH * 0.64f
                    val w = (x1 - x0).coerceAtLeast(1.5f)
                    val isSel = i == selected
                    drawRoundRect(
                        color = sleepStageColor(s.stage, dark).copy(alpha = if (selected < 0 || isSel) 1f else 0.55f),
                        topLeft = Offset(x0, top), size = Size(w, h), cornerRadius = CornerRadius(4f, 4f),
                    )
                    // stepped connector joining the stages; dashed across a missing-data gap
                    val yc = row * rowH + rowH * 0.5f
                    if (prevYc >= 0f) {
                        if (s.epoch - prevEndEpoch > SLEEP_GAP_TOL_S)
                            drawLine(stepColor, Offset(prevEndX, prevYc), Offset(x0, yc), strokeWidth = 2f, pathEffect = GapDash)
                        else
                            drawLine(stepColor, Offset(x0, prevYc), Offset(x0, yc), strokeWidth = 2f)
                    }
                    drawLine(stepColor, Offset(x0, yc), Offset(x1, yc), strokeWidth = 2f)
                    prevYc = yc; prevEndEpoch = segEnd; prevEndX = x1
                    if (isSel) { selX0 = x0; selX1 = x1 }
                }
                // scrubber highlight over the selected segment
                if (selX0 >= 0f) {
                    drawRoundRect(
                        color = outlineColor.copy(alpha = 0.9f),
                        topLeft = Offset(selX0 - 1.5f, 0f), size = Size(selX1 - selX0 + 3f, plotH),
                        cornerRadius = CornerRadius(5f, 5f), style = Stroke(width = 2f),
                    )
                    val cx = (selX0 + selX1) / 2f
                    drawLine(scrubColor.copy(alpha = 0.5f), Offset(cx, 0f), Offset(cx, plotH), strokeWidth = 1.5f)
                }
            }
            // start/end time labels for the visible window
            val visStart = nightStart + (zoom.start * (nightEnd - nightStart)).toLong()
            val visEnd = nightStart + ((zoom.start + zoom.width) * (nightEnd - nightStart)).toLong()
            val fmt = SimpleDateFormat("HH:mm", Locale.US)
            val paint = android.graphics.Paint().apply { isAntiAlias = true; color = axisArgb; textSize = 24f }
            val startStr = fmt.format(Date(visStart * 1000))
            val endStr = fmt.format(Date(visEnd * 1000))
            drawContext.canvas.nativeCanvas.drawText(startStr, 0f, size.height - 2f, paint)
            drawContext.canvas.nativeCanvas.drawText(endStr, size.width - paint.measureText(endStr), size.height - 2f, paint)
        }
    }
}

/**
 * Compact read-only line chart for an HR trace. When [labeled] it also draws the min/max value on
 * a left axis with faint top/bottom gridlines and an endpoint dot.
 */
@Composable
fun MiniLine(points: List<Point>, color: Color, modifier: Modifier = Modifier, labeled: Boolean = false, heightDp: Int = 64) {
    if (points.size < 2) return
    val axisArgb = MaterialTheme.colorScheme.onSurfaceVariant.toArgb()
    val gridColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f)
    Canvas(modifier.fillMaxWidth().height(heightDp.dp)) {
        val lo = points.minOf { it.value }; val hi = points.maxOf { it.value }
        val span = (hi - lo).coerceAtLeast(1f)
        val leftInset = if (labeled) 42f else 0f
        val pad = if (labeled) 12f else size.height * 0.09f
        val plotTop = pad; val plotBottom = size.height - pad
        fun px(i: Int) = leftInset + i.toFloat() / (points.size - 1) * (size.width - leftInset)
        fun py(v: Float) = plotBottom - (v - lo) / span * (plotBottom - plotTop)

        if (labeled) {
            drawLine(gridColor, Offset(leftInset, plotTop), Offset(size.width, plotTop), 1f)
            drawLine(gridColor, Offset(leftInset, plotBottom), Offset(size.width, plotBottom), 1f)
            val paint = android.graphics.Paint().apply { this.color = axisArgb; textSize = 22f; isAntiAlias = true }
            drawContext.canvas.nativeCanvas.drawText(hi.roundToInt().toString(), 2f, plotTop + 18f, paint)
            drawContext.canvas.nativeCanvas.drawText(lo.roundToInt().toString(), 2f, plotBottom, paint)
        }

        val line = Path().apply { points.forEachIndexed { i, p -> if (i == 0) moveTo(px(i), py(p.value)) else lineTo(px(i), py(p.value)) } }
        val fill = Path().apply {
            moveTo(px(0), plotBottom); points.forEachIndexed { i, p -> lineTo(px(i), py(p.value)) }
            lineTo(px(points.size - 1), plotBottom); close()
        }
        drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = 0.30f), color.copy(alpha = 0f)), startY = plotTop, endY = plotBottom))
        drawPath(line, color, style = Stroke(width = 2.4f))
        if (labeled) drawCircle(color, 4f, Offset(px(points.size - 1), py(points.last().value)))
    }
}

/** One sentence for screen readers: total time in each stage. */
private fun hypnogramSummary(segments: List<SleepSegment>): String {
    val parts = listOf(3, 2, 4, 5).mapNotNull { stage ->
        val min = segments.filter { it.stage == stage }.sumOf { it.durationMin }
        if (min > 0) "${sleepStageLabel(stage)} ${fmtDur(min)}" else null
    }
    return "Sleep stages chart. " + parts.joinToString(", ")
}

private fun fmtDur(min: Int): String { val h = min / 60; val m = min % 60; return if (h > 0) "${h}h ${m}m" else "${m}m" }
private fun fmtClk(e: Long) = SimpleDateFormat("HH:mm", Locale.US).format(Date(e * 1000))
