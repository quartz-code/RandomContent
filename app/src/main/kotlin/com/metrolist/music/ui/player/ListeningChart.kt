package com.metrolist.music.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun ListeningChart(
    values: List<Long>,
    labels: List<String>,
    accent: Color,
    ink: Color,
    duration: @Composable (Long) -> String,
) {
    val peak = values.maxOrNull() ?: return
    var selected by remember(values) { mutableIntStateOf(values.indexOf(peak)) }
    val months = values.size == 12
    Row(Modifier.fillMaxWidth().height(if (months) 200.dp else 164.dp).selectableGroup()) {
        values.forEachIndexed { index, ms ->
            val active = index == selected
            val label = labels[index]
            val description = "$label · ${duration(ms)}"
            Column(
                Modifier.weight(1f).fillMaxHeight()
                    .semantics { contentDescription = description }
                    .selectable(active, role = Role.RadioButton) { selected = index }
                    .padding(horizontal = 3.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier.weight(1f).fillMaxWidth(if (months) 1f else .62f)
                        .clip(CircleShape).background(ink.copy(.065f)),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    if (ms > 0) {
                        val color = if (active) accent else ink.copy(.45f)
                        Box(
                            Modifier.fillMaxWidth().fillMaxHeight(ms.toFloat() / peak)
                                .clip(CircleShape)
                                .background(Brush.verticalGradient(listOf(color, color.copy(alpha = color.alpha * .52f)))),
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(if (months) label.take(1) else label, color = if (active) accent else ink.copy(.72f), fontSize = 12.sp, maxLines = 1)
            }
        }
    }
    Text("${labels[selected]} · ${duration(values[selected])}", color = accent, fontSize = 16.sp, modifier = Modifier.padding(top = 12.dp))
}
