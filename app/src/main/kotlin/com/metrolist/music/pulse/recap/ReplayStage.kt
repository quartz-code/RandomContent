package com.metrolist.music.pulse.recap

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.metrolist.music.ui.player.PlayerTheme
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.sin

class ReplayWords(lines: List<String>, russian: Boolean) {
    private val entries = lines.associate {
        val fields = it.split('|')
        val i = if (russian) 3 else 1
        fields.first() to (fields[i] to fields[i + 1])
    }
    operator fun get(key: String) = entries.getValue(key)
}

class ReplayTransport(val mixer: ReplayMixer, initial: Boolean, private val beforePlay: () -> Unit = {}) {
    var running by mutableStateOf(initial)
        private set
    var failed by mutableStateOf(false)
    var rank by mutableIntStateOf(Int.MAX_VALUE)
    fun play() {
        beforePlay()
        running = true
    }
    fun pause() {
        running = false
        mixer.stop()
    }
}

@Composable
fun ReplayControls(
    transport: ReplayTransport?,
    chapter: Chapter,
    replay: Replay,
    songs: List<Pair<String, String>>,
    words: ReplayWords,
    ink: Color,
    play: Painter,
    pause: Painter,
    advance: () -> Unit,
) {
    if (transport == null || songs.isEmpty()) return
    val index = transport.rank.coerceAtMost(songs.lastIndex)
    val mix = chapter == Chapter.MIX
    val cue = if (mix) songs[index].first else replay.cues[chapter] ?: return
    val next by rememberUpdatedState(advance)
    val running = transport.running
    var progress by remember(chapter, index) { mutableFloatStateOf(0f) }
    LaunchedEffect(transport, chapter, running, cue) {
        if (!mix) transport.rank = songs.lastIndex
        if (!running) return@LaunchedEffect
        transport.failed = false
        val ok = transport.mixer.transition(cue)
        if (!ok) {
            transport.failed = true
            transport.pause()
            return@LaunchedEffect
        }
        val ticks = if (mix) 80 else 120
        repeat(ticks) {
            delay(100)
            progress = (it + 1f) / ticks
        }
        when {
            mix && index > 0 -> transport.rank = index - 1
            chapter == Chapter.CARD -> transport.pause()
            else -> next()
        }
    }
    val labels = words["CONTROL"]
    val toggle = {
        if (running) transport.pause() else {
            progress = 0f
            transport.play()
        }
    }
    Row(Modifier.height(46.dp).widthIn(max = 236.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = toggle) {
            Icon(if (running) pause else play, if (running) labels.second else labels.first, tint = ink, modifier = Modifier.size(21.dp))
        }
        Column(Modifier.weight(1f, fill = false).clickable(onClick = toggle)) {
            val label = when {
                transport.failed -> words["STATUS"].first
                !running -> labels.first
                mix -> "#${index + 1}   ${songs[index].second}"
                else -> songs.find { it.first == cue }?.second ?: labels.second
            }
            Text(label, color = ink, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (running) Box(Modifier.padding(top = 4.dp).width(92.dp).height(2.dp).background(ink.copy(.18f))) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(progress).background(ink))
            }
        }
    }
}

private data class PrintColors(val paper: Long, val ink: Long, val accent: Long)
private val prints = mapOf(
    ReplayLook.AURORA to PrintColors(0xFF082531, 0xFFE7FFFD, 0xFF75F8CE),
    ReplayLook.RETRO to PrintColors(0xFFFFE7BB, 0xFF381B20, 0xFFA72E18),
    ReplayLook.NEON to PrintColors(0xFF1E0D3E, 0xFFF9EFFF, 0xFFD8FF4C),
    ReplayLook.EDITORIAL to PrintColors(0xFFF4EFE4, 0xFF20201D, 0xFFB5203F),
    ReplayLook.DREAM to PrintColors(0xFFEEE5FF, 0xFF311E54, 0xFF6241AB),
    ReplayLook.WINTER to PrintColors(0xFF071B36, 0xFFF5FAFF, 0xFFFFD88F),
    ReplayLook.MONO to PrintColors(0xFF141414, 0xFFF7F7F2, 0xFFE1E1DD),
)

fun Replay.styleFor(chapter: Chapter) = when (chapter) {
    Chapter.TIME -> ReplayLook.NEON
    Chapter.ARTIST -> ReplayLook.EDITORIAL
    Chapter.HABITS -> ReplayLook.RETRO
    Chapter.DISCOVERY -> ReplayLook.DREAM
    Chapter.MIX -> ReplayLook.MONO
    Chapter.MONTHS -> ReplayLook.AURORA
    Chapter.SONG -> ReplayLook.entries[(look.ordinal + 2) % ReplayLook.entries.size]
    Chapter.CHANGE -> ReplayLook.MONO
    else -> look
}

fun ReplayLook.theme(base: PlayerTheme): PlayerTheme {
    val colors = prints.getValue(this)
    return base.copy(
        light = colors.ink < 0xFF808080,
        textColor = colors.ink,
        accent = colors.accent,
        accentFromArtwork = false,
        background = PlayerTheme.Background.SOLID,
        color1 = colors.paper,
        font = when (this) {
            ReplayLook.RETRO, ReplayLook.EDITORIAL -> PlayerTheme.Font.OSWALD
            ReplayLook.MONO -> PlayerTheme.Font.MONO
            else -> PlayerTheme.Font.SYSTEM
        },
    )
}

@Composable
fun ReplayBackdrop(look: ReplayLook, chapter: Chapter) {
    val colors = prints.getValue(look)
    val reveal = remember(chapter) { Animatable(0f) }
    LaunchedEffect(chapter) { reveal.animateTo(1f, tween(900)) }
    Canvas(Modifier.fillMaxSize().clipToBounds().background(Color(colors.paper))) {
        val w = size.width
        val h = size.height
        val r = size.minDimension
        val accent = Color(colors.accent)
        val t = reveal.value
        val origin = Offset(w * (.98f - .12f * t), h * .2f)
        fun haze(at: Offset, color: Color, radius: Float) {
            drawCircle(Brush.radialGradient(listOf(color, Color.Transparent), at, radius), radius, at)
        }
        when (look) {
            ReplayLook.WINTER -> {
                haze(origin, Color(0xFF1E638B).copy(.82f), r * .9f)
                repeat(54) { i ->
                    val pt = Offset((i * 43 % 101) * w / 101, ((i * 79 % 103) / 103f + .035f * t) * h)
                    val radius = r * if (i % 7 == 0) .013f else .002f
                    drawCircle(accent.copy(.55f), radius * .4f, pt)
                    if (i % 7 == 0) {
                        val dx = Offset(radius, 0f)
                        val dy = Offset(0f, radius * 1.6f)
                        drawLine(accent, pt - dx, pt + dx, 1.dp.toPx())
                        drawLine(accent, pt - dy, pt + dy, 1.dp.toPx())
                    }
                }
            }
            ReplayLook.AURORA, ReplayLook.DREAM -> {
                haze(origin, accent.copy(.35f), r * .9f)
                haze(Offset(w * .05f, h * (.92f - t * .1f)), Color(0xFF8461F6).copy(.36f), r * .85f)
                repeat(15) { i ->
                    drawCircle(accent.copy(.12f), r * (.13f + i * .04f), origin + Offset(0f, i * r * .021f), style = Stroke(1.dp.toPx()))
                }
            }
            ReplayLook.NEON -> {
                haze(origin, Color(0xFFB12DFF).copy(.45f), r)
                repeat(23) { i ->
                    val x = i * w / 22
                    drawLine(accent.copy(.14f), Offset(x, h), Offset(w / 2 + (x - w / 2) * .12f, h * .7f), 1.dp.toPx())
                }
                repeat(9) { i ->
                    val y = h * (.7f + i * i * .0045f)
                    drawLine(accent.copy(.15f), Offset(0f, y), Offset(w, y), 1.dp.toPx())
                }
            }
            ReplayLook.RETRO -> repeat(6) { i ->
                drawCircle(accent.copy(.08f + .018f * i), r * (.21f + .067f * i), origin, style = Stroke(r * .045f))
            }
            ReplayLook.EDITORIAL -> {
                drawCircle(accent.copy(.17f), r * .38f, origin)
                drawLine(accent, Offset(0f, 0f), Offset(0f, h), 12.dp.toPx())
            }
            ReplayLook.MONO -> repeat(36) { i ->
                val x = w * i / 35
                drawLine(accent.copy(.10f), Offset(x, h), Offset(x, h - r * (.3f + .2f * sin(i * .4f + t))), 2.dp.toPx())
            }
        }
    }
}

@Composable
fun ReplayFeature(
    chapter: Chapter,
    replay: Replay,
    words: ReplayWords,
    lead: String?,
    discovery: String?,
    day: String?,
    year: Boolean,
) {
    val colors = prints.getValue(replay.styleFor(chapter))
    val accent = Color(colors.accent)
    val ink = Color(colors.ink)
    val fact = if (chapter == Chapter.CHANGE) replay.change else replay.detail
    val portrait = chapter == Chapter.PORTRAIT
    val find = chapter == Chapter.DISCOVERY
    val key = when {
        portrait -> replay.portrait.habit.name
        find -> "FIND"
        else -> requireNotNull(fact).kind.name
    }
    val (title, body) = words[key]
    val percent = if (portrait) replay.portrait.habit !in setOf(Habit.DAILY, Habit.STREAK, Habit.RESIDENCY, Habit.VARIETY, Habit.SNAPSHOT)
        else fact?.kind in setOf(Highlight.DAY, Highlight.SHARE, Highlight.WEEKEND, Highlight.GROWTH, Highlight.DECLINE)
    val caption = when {
        portrait -> words["PROFILE"].first
        find -> title
        fact?.kind == Highlight.DAY -> day
        fact?.songId != null -> lead
        chapter == Chapter.CHANGE -> if (year) words["COMPARE"].second else words["COMPARE"].first
        else -> null
    }
    val anim = remember(chapter) { Animatable(0f) }
    LaunchedEffect(chapter) { anim.animateTo(1f, tween(750)) }
    Column(Modifier.fillMaxWidth().graphicsLayer { alpha = anim.value; translationY = (1 - anim.value) * 45f }) {
        caption?.let { Text(it.uppercase(), color = accent, fontSize = 13.sp, letterSpacing = 1.6.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        Spacer(Modifier.height(12.dp))
        Text(if (find) discovery ?: title else title, color = ink, fontWeight = FontWeight.Black, fontSize = 42.sp, lineHeight = 46.sp)
        if (portrait || find) {
            Canvas(Modifier.padding(vertical = 18.dp).fillMaxWidth().height(170.dp)) {
                val r = size.minDimension * .43f
                val count = 5 + replay.portrait.habit.ordinal
                repeat(count) { i ->
                    val angle = 2 * Math.PI * i / count + anim.value
                    val offset = Offset(cos(angle).toFloat(), sin(angle).toFloat()) * (r * .48f)
                    drawCircle(accent.copy(.65f), r * .62f, center + offset, style = Stroke(2.dp.toPx()))
                }
            }
        }
        if (!find) {
            val n = if (portrait) replay.portrait.number else requireNotNull(fact).number
            val sign = when (if (portrait) null else fact?.kind) {
                Highlight.GROWTH -> "+"
                Highlight.DECLINE -> "−"
                else -> ""
            }
            Text("$sign$n" + if (percent) "%" else "", color = accent, fontSize = 74.sp, fontWeight = FontWeight.Black, lineHeight = 84.sp)
        }
        Text(body, color = ink.copy(.84f), fontSize = 19.sp, lineHeight = 26.sp)
    }
}
