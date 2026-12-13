package com.metrolist.music.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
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
import kotlinx.coroutines.delay
import java.time.LocalDate
import kotlin.math.cos
import kotlin.math.sin

internal fun LocalDate.isFestive() = monthValue == 12 || (monthValue == 1 && dayOfMonth <= 14)

/** Static decoration behind the controls, including when player motion is disabled. */
@Composable
internal fun WinterLights(light: Boolean, modifier: Modifier = Modifier) {
    val festive by produceState(LocalDate.now().isFestive()) {
        while (true) {
            delay(3_600_000)
            value = LocalDate.now().isFestive()
        }
    }
    if (!festive) return
    Canvas(modifier.fillMaxSize().clipToBounds()) {
        val ink = if (light) Color(0xFF175A52) else Color(0xFFDBFFF5)
        val gold = if (light) Color(0xFFB36A14) else Color(0xFFFFDA88)
        val w = size.width
        val h = size.height
        val unit = minOf(w / 390, 1.4.dp.toPx())
        val glow = Offset(w * .85f, 0f)
        drawCircle(Brush.radialGradient(listOf(ink.copy(.16f), Color.Transparent), glow, w * .68f), w * .68f, glow)
        // Two scallops of fairy lights and hanging eight-point stars.
        var last = Offset.Zero
        for (i in 0..80) {
            val x = i / 80f
            val arc = sin(x * 2f * Math.PI).toFloat()
            val point = Offset(x * w, (1f + 15f * arc * arc) * unit)
            if (i > 0) drawLine(ink.copy(.38f), last, point, unit)
            last = point
            if (i % 4 != 2 || i in 29..51) continue
            val color = if (i % 8 == 2) gold else ink
            val star = i == 2 || i == 78
            val bulb = point + Offset(0f, (if (star) 48 else 4) * unit)
            drawLine(color.copy(.6f), point, bulb, unit)
            drawCircle(Brush.radialGradient(listOf(color.copy(.48f), Color.Transparent), bulb, 11 * unit), 11 * unit, bulb)
            drawCircle(color, 2.4f * unit, bulb)
            if (star) repeat(4) { ray ->
                val angle = ray * Math.PI / 4
                val delta = Offset(cos(angle).toFloat(), sin(angle).toFloat()) * (if (ray % 2 == 0) 10f else 6f) * unit
                drawLine(color, bulb - delta, bulb + delta, 1.5f * unit)
            }
        }
        repeat(54) { i ->
            val x = ((i * 37) % 100) / 100f
            val y = ((i * 73 + i * i) % 101) / 101f
            drawCircle(ink.copy(if (x < .1f || x > .9f) .56f else .24f), (.8f + i % 3 * .55f) * unit, Offset(w * x, h * y))
        }
    }
}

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
