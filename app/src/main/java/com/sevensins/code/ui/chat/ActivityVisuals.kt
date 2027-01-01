package com.sevensins.code.ui.chat

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.QuestionMark
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/** What the agent is doing; drives the icon and accent of every activity. */
internal enum class ActivityTone(val icon: ImageVector, val accent: Color) {
    THINK(Icons.Rounded.Psychology, Color(0xFFA78BFA)),
    READ(Icons.Rounded.Description, Color(0xFF5B9DF9)),
    SEARCH(Icons.Rounded.Search, Color(0xFF38BDF8)),
    EDIT(Icons.Rounded.EditNote, Color(0xFFF2A93B)),
    RUN(Icons.Rounded.Terminal, Color(0xFF34C58A)),
    TEST(Icons.Rounded.Science, Color(0xFF2DD4BF)),
    WEB(Icons.Rounded.Language, Color(0xFF6C8CFF)),
    AGENT(Icons.Rounded.Hub, Color(0xFFE879C9)),
    MEMORY(Icons.Rounded.Psychology, Color(0xFFC084FC)),
    QUESTION(Icons.Rounded.QuestionMark, Color(0xFFFBBF24)),
    COMPACT(Icons.Rounded.Compress, Color(0xFF8B9CF9)),
    REPORT(Icons.Rounded.MonitorHeart, Color(0xFF4ADE80)),
    OTHER(Icons.Rounded.Build, Color(0xFF94A3B8))
}

internal fun toneFor(name: String, kind: ToolActivityKind): ActivityTone = when {
    name == "compact" -> ActivityTone.COMPACT
    name == "doctor" || name == "cost" -> ActivityTone.REPORT
    else -> when (kind) {
        ToolActivityKind.READ -> ActivityTone.READ
        ToolActivityKind.SEARCH -> ActivityTone.SEARCH
        ToolActivityKind.EDIT -> ActivityTone.EDIT
        ToolActivityKind.COMMAND -> ActivityTone.RUN
        ToolActivityKind.VERIFY -> ActivityTone.TEST
        ToolActivityKind.WEB -> ActivityTone.WEB
        ToolActivityKind.QUESTION -> ActivityTone.QUESTION
        ToolActivityKind.SUBAGENT -> ActivityTone.AGENT
        ToolActivityKind.MEMORY -> ActivityTone.MEMORY
        ToolActivityKind.OTHER -> ActivityTone.OTHER
    }
}

@Composable
private fun loop(millis: Int): Float {
    val value by rememberInfiniteTransition(label = "activity").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(millis, easing = LinearEasing), RepeatMode.Restart),
        label = "phase"
    )
    return value
}

/** Timeline node: tinted squircle, with an orbiting arc while running. */
@Composable
internal fun ActivityNode(tone: ActivityTone, running: Boolean, failed: Boolean) {
    val accent = if (failed) MaterialTheme.colorScheme.error else tone.accent
    Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(if (running) 22.dp else 28.dp)
                .clip(RoundedCornerShape(if (running) 50 else 34))
                .background(accent.copy(alpha = 0.18f))
        )
        if (running) {
            val phase = loop(900)
            Canvas(Modifier.size(28.dp)) {
                drawArc(accent, phase * 360f, 110f, false, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
            }
        }
        Icon(
            imageVector = if (failed) Icons.Rounded.ErrorOutline else tone.icon,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(if (running) 14.dp else 16.dp)
        )
    }
}

/** Light sweeping across the label of work in progress. */
@Composable
internal fun shimmerBrush(accent: Color): Brush {
    val x = loop(1600) * 900f - 300f
    val base = MaterialTheme.colorScheme.onSurfaceVariant
    return Brush.linearGradient(listOf(base, accent, base), Offset(x, 0f), Offset(x + 300f, 0f))
}

@Composable
internal fun RunningBar(accent: Color) {
    val phase = loop(1300)
    Canvas(Modifier.fillMaxWidth().height(3.dp)) {
        val w = size.width * 0.35f
        val x = phase * (size.width + w) - w
        drawLine(accent, Offset(x, size.height / 2), Offset(x + w, size.height / 2), size.height, StrokeCap.Round)
    }
}

/** Shape that keeps morphing while the agent is busy. */
@Composable
internal fun MorphingBlob(accent: Color) {
    val phase = loop(2400)
    val wave = kotlin.math.sin(phase * 2.0 * Math.PI).toFloat()
    val a = (42 + 10 * wave).toInt()
    val b = (42 - 14 * wave).toInt()
    Box(
        Modifier
            .size(26.dp)
            .graphicsLayer { rotationZ = phase * 360f }
            .clip(RoundedCornerShape(a, b, a, b))
            .background(Brush.linearGradient(listOf(accent, accent.copy(alpha = 0.45f))))
    )
}
