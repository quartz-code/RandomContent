package com.metrolist.music.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.time.LocalDate
import kotlin.math.cos
import kotlin.math.sin

internal data class WinterDecor(val enabled: Boolean, val label: String, val change: (Boolean) -> Unit)

internal val LocalWinterDecor = compositionLocalOf<WinterDecor?> { null }

internal fun LocalDate.isFestive() = monthValue == 12 || (monthValue == 1 && dayOfMonth <= 14)

@Composable
internal fun rememberWinterSeason(): Boolean {
    if (LocalWinterDecor.current?.enabled == false) return false
    val festive by produceState(remember { LocalDate.now().isFestive() }) {
        while (true) {
            delay(3_600_000)
            value = LocalDate.now().isFestive()
        }
    }
    return festive
}

@Composable
internal fun WinterLights(light: Boolean, playing: Boolean, levels: () -> FloatArray, modifier: Modifier = Modifier) {
    val readLevels by rememberUpdatedState(levels)
    var phase by remember { mutableFloatStateOf(0f) }
    var pulse by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playing) {
        pulse = 0f
        if (!playing || coroutineContext[androidx.compose.ui.MotionDurationScale]?.scaleFactor == 0f) return@LaunchedEffect
        while (true) {
            val bands = readLevels()
            var bass = 0f
            for (i in 0 until minOf(5, bands.size)) bass = maxOf(bass, bands[i])
            pulse += (bass.coerceIn(0f, 1f) - pulse) * if (bass > pulse) .55f else .18f
            phase = (phase + .065f) % (2 * Math.PI.toFloat())
            delay(45)
        }
    }
    Canvas(modifier.fillMaxSize().clipToBounds()) {
        val ink = if (light) Color(0xFF175A52) else Color(0xFFDBFFF5)
        val gold = if (light) Color(0xFFB36A14) else Color(0xFFFFDA88)
        val w = size.width
        if (size.minDimension <= 0f) return@Canvas
        val unit = minOf(w / 390, 1.4.dp.toPx())
        val glow = Offset(w * .91f, 0f)
        drawCircle(Brush.radialGradient(listOf(ink.copy(.11f), Color.Transparent), glow, w * .68f), w * .68f, glow)
        // Two scallops of fairy lights and hanging eight-point stars.
        var last = Offset.Zero
        for (i in 0..80) {
            val x = i / 80f
            val arc = sin(x * 2f * Math.PI).toFloat()
            val point = Offset(x * w, (5f + 21f * arc * arc) * unit)
            if (i > 0) drawLine(ink.copy(.38f), last, point, unit)
            last = point
            if (i % 4 != 2 || i in 27..53) continue
            val color = if (i % 8 == 2) gold else ink
            val star = i == 2 || i == 78
            val bulb = point + Offset(0f, (if (star) 49 else 6) * unit)
            val shimmer = .5f + .5f * sin(phase - x * 12f)
            val intensity = .32f + .28f * shimmer + .4f * pulse
            val radius = (10f + 11f * intensity) * unit
            drawLine(color.copy(.6f), point, bulb, unit)
            drawCircle(Brush.radialGradient(listOf(color.copy(intensity * .85f), Color.Transparent), bulb, radius), radius, bulb)
            drawCircle(color, (3f + intensity * 1.4f) * unit, bulb)
            drawCircle(Color.White.copy(.45f + .5f * intensity), 1.8f * unit, bulb - Offset(.5f, .8f) * unit)
            if (star) repeat(4) { ray ->
                val angle = ray * Math.PI / 4
                val delta = Offset(cos(angle).toFloat(), sin(angle).toFloat()) * (if (ray % 2 == 0) 10f else 6f) * unit
                drawLine(color, bulb - delta, bulb + delta, 1.5f * unit)
            }
        }
        repeat(12) { i ->
            val x = ((i * 37) % 100) / 100f
            val y = ((i * 73 + i * i) % 101) / 101f
            drawCircle(ink.copy(if (x < .1f || x > .9f) .56f else .24f), (.8f + i % 3 * .55f) * unit, Offset(w * x, size.height * y * .19f))
        }
    }
}

@Composable
internal fun PageSnow(light: Boolean, modifier: Modifier) {
    if (rememberWinterSeason()) WinterScene(light, true, modifier, page = true)
}

@Composable
internal fun WinterScene(light: Boolean, moving: Boolean, modifier: Modifier, page: Boolean = false) {
    var time by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(moving) {
        if (!moving || coroutineContext[androidx.compose.ui.MotionDurationScale]?.scaleFactor == 0f) return@LaunchedEffect
        var previous = withFrameNanos { it }
        while (true) {
            delay(50)
            val now = withFrameNanos { it }
            time += ((now - previous) / 1e9f).coerceIn(0f, .1f)
            previous = now
        }
    }
    Canvas(modifier.clipToBounds()) {
        val t = time
        val snow = if (light) Color(0xFF558CA8) else Color(0xFFE5FBFF)
        val u = minOf(size.width / 420, 1.4.dp.toPx())
        repeat(if (page) 36 else 28) { i ->
            val depth = (i % 5) * .2f
            val side = ((i * 13 % 29) + 1) / 29f * .14f
            val x = when {
                page -> (i * 43 % 89 + 1) / 91f
                i % 2 == 0 -> side
                else -> 1f - side
            }
            val y = ((i * 67 % 109) / 109f + t * (.026f + depth * .056f)) % 1f
            val center = Offset(size.width * x + sin(i + t * .6f) * u * 7, y * size.height)
            val edge = (if (page) .55f else 1f) * minOf(1f, y * 12, (1f - y) * 12)
            drawCircle(snow.copy((.15f + depth * .48f) * edge), (.55f + depth * 1.45f) * u, center)
            if (!page && i % 5 == 1) {
                val r = (3.4f + sin(t * 1.6f + i)) * u
                drawLine(snow.copy(.75f * edge), center - Offset(r, 0f), center + Offset(r, 0f), u)
                drawLine(snow.copy(.75f * edge), center - Offset(0f, r), center + Offset(0f, r), u)
            }
        }
    }
}


// Anchor each drift to the track, leaving a gap around the draggable thumb.
internal inline fun DrawScope.drawSnowBanks(thumb: Float, light: Boolean, top: (Float) -> Float) {
    val unit = minOf(size.width / 310f, 1.dp.toPx())
    if (unit <= 0f) return
    val path = Path()
    val snow = if (light) Color(0xFFC1DDEC) else Color(0xFFF1FAFF)
    repeat(4) { i ->
        val start = size.width * when (i) { 0 -> .025f; 1 -> .32f; 2 -> .63f; else -> .82f }
        val width = unit * (if (i % 2 == 0) 48 else 32)
        path.reset()
        for (j in 0..24) {
            val x = start + width * j / 24
            val gap = ((kotlin.math.abs(x - thumb) / unit - 8f) / 4f).coerceIn(0f, 1f)
            val h = sin(j * .1309f) * (3.8f + 1.1f * sin(j * .45f + i)) * unit * gap
            if (j == 0) path.moveTo(x, top(x)) else path.lineTo(x, top(x) - h)
        }
        for (j in 24 downTo 0) {
            val x = start + width * j / 24
            path.lineTo(x, top(x))
        }
        path.close()
        drawPath(path, snow)
    }
}

internal fun DrawScope.drawSnowman(base: Offset, height: Float) {
    val ink = Color(0xFF223752)
    val coral = Color(0xFFFF535C)
    translate(base.x, base.y) {
        scale(height / 40f, pivot = Offset.Zero) {
            drawCircle(Color(0xFFC1E3F8), 11f, Offset(0f, -10f))
            drawCircle(Color.White, 9.5f, Offset(-1f, -11f))
            drawCircle(Color.White, 8f, Offset(0f, -25f))
            drawLine(coral, Offset(-7f, -19f), Offset(7f, -19f), 4f, androidx.compose.ui.graphics.StrokeCap.Round)
            drawLine(coral, Offset(4f, -19f), Offset(8f, -11f), 3f, androidx.compose.ui.graphics.StrokeCap.Round)
            drawCircle(ink, 1.2f, Offset(-5f, -26f))
            drawCircle(ink, 1.2f, Offset(1f, -26f))
            drawLine(Color(0xFFFF922D), Offset(-2f, -23f), Offset(-10f, -22f), 2f)
            drawCircle(ink, 1.3f, Offset(-2f, -13f))
            drawCircle(ink, 1.3f, Offset(-2f, -7f))
            drawCircle(coral, 7f, Offset(0f, -32f))
            drawLine(ink, Offset(-8f, -31f), Offset(8f, -29f), 4f, androidx.compose.ui.graphics.StrokeCap.Round)
            drawCircle(Color.White, 3f, Offset(4f, -39f))
        }
    }
}


internal fun DrawScope.drawSnowball(at: Offset, radius: Float) {
    drawCircle(Color(0x44335372), radius * 1.1f, at + Offset(0f, radius * .12f))
    drawCircle(
        Brush.radialGradient(listOf(Color.White, Color(0xFFE6FAFF), Color(0xFF87BDE5)),
            at - Offset(.28f, .32f) * radius, radius * 1.36f),
        radius, at,
    )
    drawCircle(Color.White, radius, at, style = Stroke(radius * .1f))
    drawCircle(Color.White, radius * .23f, at - Offset(.36f, .38f) * radius)
    drawCircle(Color(0xFF92C2DE), radius * .10f, at + Offset(.38f, .12f) * radius)
    drawCircle(Color(0xFF92C2DE), radius * .08f, at + Offset(.08f, .44f) * radius)
}

@Composable
internal fun WinterGift(modifier: Modifier) {
    Canvas(modifier) {
        val u = size.minDimension / 24f
        val gold = Color(0xFFFFDC91)
        drawRoundRect(Color(0xFFE54A61), Offset(3f, 10f) * u, Size(18f, 12f) * u, androidx.compose.ui.geometry.CornerRadius(2f * u))
        drawRect(Color(0xFFFF7782), Offset(1f, 8f) * u, Size(22f, 4f) * u)
        drawRect(gold, Offset(10f, 8f) * u, Size(4f, 14f) * u)
        for (x in listOf(9f, 15f)) drawCircle(gold, 3f * u, Offset(x, 5f) * u, style = Stroke(1.7f * u))
    }
}
