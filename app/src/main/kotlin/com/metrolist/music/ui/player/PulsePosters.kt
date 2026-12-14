package com.metrolist.music.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/** Record grooves for years, offset sound waves for months. */
@Composable
internal fun RecapPrint(year: Boolean, accent: Color) {
    Canvas(Modifier.fillMaxSize().clipToBounds()) {
        val radius = size.minDimension * .65f
        val origin = Offset(size.width * .91f, size.height * .13f)
        val tint = if (year) Color(0xFFFF835F) else Color(0xFF63E7D1)
        val echo = if (year) Color(0xFFB36CFF) else Color(0xFF6582FF)
        drawCircle(Brush.radialGradient(listOf(tint.copy(.46f), Color.Transparent), origin, radius), radius, origin)
        val edge = Offset(0f, size.height * .76f)
        drawCircle(Brush.radialGradient(listOf(echo.copy(.30f), Color.Transparent), edge, radius), radius, edge)
        repeat(18) { i ->
            val center = if (year) origin else origin + Offset(-i * radius * .024f, i * radius * .024f)
            drawCircle(accent.copy(.19f - i * .008f), radius * (.15f + i * .046f), center, style = Stroke(radius * .005f))
        }
    }
}

@Composable
internal fun RecordSleeves(covers: List<String>, accent: Color, modifier: Modifier, artwork: @Composable (String, Modifier) -> Unit) {
    BoxWithConstraints(modifier.aspectRatio(1.5f), contentAlignment = Alignment.Center) {
        val side = maxWidth * .54f
        val discOffset = if (covers.isEmpty()) 0f else .20f
        Canvas(Modifier.offset(x = maxWidth * discOffset).size(side)) {
            drawCircle(Color(0xFF171623))
            repeat(14) { drawCircle(Color.White.copy(.12f), size.width * (.21f + .02f * it), style = Stroke(1.dp.toPx())) }
            drawCircle(accent, size.width * .18f)
            drawCircle(Color.Black, size.width * .025f)
        }
        for (i in minOf(covers.size, 3) - 1 downTo 0) {
            Box(Modifier.offset(x = maxWidth * (-.076f - .062f * i)).rotate(-4f - i * 6f).size(side)) {
                artwork(covers[i], Modifier.fillMaxSize())
            }
        }
    }
}

/** One pulse per day or month, in calendar order. Empty slots stay on the baseline. */
@Composable
internal fun ListeningStrip(values: List<Long>, accent: Color, ink: Color, modifier: Modifier) {
    Canvas(modifier) {
        if (values.isEmpty()) return@Canvas
        val peak = values.max().coerceAtLeast(1)
        val step = size.width / values.size
        val stroke = minOf(step * .55f, size.height * .18f)
        values.forEachIndexed { index, ms ->
            val x = step * (index + .5f)
            val extent = (size.height - stroke) * .5f * (ms.toFloat() / peak)
            val color = when (ms) {
                0L -> ink.copy(.18f)
                peak -> accent
                else -> ink.copy(.62f)
            }
            drawLine(color, Offset(x, center.y - extent), Offset(x, center.y + extent), stroke, StrokeCap.Round)
        }
    }
}
