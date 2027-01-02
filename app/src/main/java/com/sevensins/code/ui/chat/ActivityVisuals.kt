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
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.QuestionMark
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.sevensins.code.R

/** What the agent is doing; drives the icon and accent of every activity. */
internal enum class ActivityTone(val icon: ImageVector, val accent: Color) {
    THINK(Icons.Rounded.Psychology, Color(0xFFA78BFA)),
    READ(Icons.Rounded.Description, Color(0xFF5B9DF9)),
    SEARCH(Icons.Rounded.Search, Color(0xFF38BDF8)),
    EDIT(Icons.Rounded.EditNote, Color(0xFFF2A93B)),
    RUN(Icons.Rounded.Terminal, Color(0xFF34C58A)),
    TEST(Icons.Rounded.Science, Color(0xFF2DD4BF)),
    WEB(Icons.Rounded.Language, Color(0xFF6C8CFF)),
    NETWORK(Icons.Rounded.Public, Color(0xFF38BDF8)),
    AGENT(Icons.Rounded.Hub, Color(0xFFE879C9)),
    MEMORY(Icons.Rounded.Psychology, Color(0xFFC084FC)),
    QUESTION(Icons.Rounded.QuestionMark, Color(0xFFFBBF24)),
    COMPACT(Icons.Rounded.Compress, Color(0xFF8B9CF9)),
    REPORT(Icons.Rounded.MonitorHeart, Color(0xFF4ADE80)),
    OTHER(Icons.Rounded.Build, Color(0xFF94A3B8)),
    STOPPED(Icons.Rounded.Block, Color(0xFF8B8F9A))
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
private fun loop(millis: Int): State<Float> =
    rememberInfiniteTransition(label = "activity").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(millis, easing = LinearEasing), RepeatMode.Restart),
        label = "phase"
    )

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
                drawArc(accent, phase.value * 360f, 110f, false, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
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

/** Light sweeping across the label of work in progress, painted without recomposing. */
@Composable
internal fun Modifier.shimmer(accent: Color): Modifier {
    val phase = loop(1600)
    return graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val band = size.width * 0.5f
            val x = phase.value * (size.width + band) - band
            drawRect(
                Brush.horizontalGradient(
                    listOf(Color.Transparent, accent, Color.Transparent), startX = x, endX = x + band
                ),
                blendMode = BlendMode.SrcAtop
            )
        }
}

@Composable
internal fun RunningBar(accent: Color) {
    LiveProgressTrack(accent = accent, progress = null, modifier = Modifier.fillMaxWidth().height(3.dp))
}

/** Smooth gradient progress track: determinate when progress != null, fluid sweep otherwise. */
@Composable
internal fun LiveProgressTrack(
    accent: Color,
    progress: Float? = null,
    modifier: Modifier = Modifier
) {
    val trackBg = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.7f)
    val phase = loop(1350)
    Canvas(modifier) {
        val h = size.height
        val y = h / 2f
        drawLine(trackBg, Offset(0f, y), Offset(size.width, y), h, StrokeCap.Round)
        if (progress != null && progress > 0f) {
            val fillW = (size.width * progress.coerceIn(0.03f, 1f))
            drawLine(
                Brush.horizontalGradient(listOf(accent.copy(alpha = 0.65f), accent)),
                Offset(0f, y),
                Offset(fillW, y),
                h,
                StrokeCap.Round
            )
            // Soft highlight pulse gliding inside the filled region
            val glowW = (fillW * 0.35f).coerceAtLeast(18f)
            val gx = phase.value * (fillW + glowW) - glowW
            val s = gx.coerceIn(0f, fillW)
            val e = (gx + glowW).coerceIn(0f, fillW)
            if (e > s) {
                drawLine(
                    Brush.horizontalGradient(
                        listOf(Color.Transparent, Color.White.copy(alpha = 0.45f), Color.Transparent),
                        startX = gx,
                        endX = gx + glowW
                    ),
                    Offset(s, y),
                    Offset(e, y),
                    h,
                    StrokeCap.Round
                )
            }
        } else {
            val w = size.width * 0.38f
            val x = phase.value * (size.width + w) - w
            val s = x.coerceIn(0f, size.width)
            val e = (x + w).coerceIn(0f, size.width)
            if (e > s) {
                drawLine(
                    Brush.horizontalGradient(
                        listOf(Color.Transparent, accent, accent.copy(alpha = 0.85f), Color.Transparent),
                        startX = x,
                        endX = x + w
                    ),
                    Offset(s, y),
                    Offset(e, y),
                    h,
                    StrokeCap.Round
                )
            }
        }
    }
}

/** The SevensinsCode mark, breathing inside a soft halo and dual orbiting arcs while working. */
@Composable
internal fun WorkingMark(accent: Color, icon: ImageVector? = null) {
    val phase = loop(1600)
    Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(50))
                .background(accent.copy(alpha = 0.14f))
        )
        Canvas(Modifier.size(32.dp)) {
            val stroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round)
            drawArc(accent, phase.value * 360f, 95f, false, style = stroke)
            drawArc(accent.copy(alpha = 0.32f), phase.value * 360f + 180f, 60f, false, style = stroke)
        }
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(16.dp)
            )
        } else {
            Icon(
                painter = painterResource(R.drawable.ic_launcher_monochrome),
                contentDescription = null,
                tint = accent,
                // The launcher vector has wide safe-zone padding, so scale the glyph up.
                modifier = Modifier.size(18.dp).graphicsLayer {
                    val breath = kotlin.math.sin(phase.value * 2.0 * Math.PI).toFloat()
                    scaleX = 1.7f + 0.12f * breath
                    scaleY = 1.7f + 0.12f * breath
                }
            )
        }
    }
}

/** Fading rule with a highlight travelling along it. */
@Composable
internal fun FlowLine(accent: Color, modifier: Modifier = Modifier) {
    val phase = loop(1800)
    Canvas(modifier.height(2.dp)) {
        val y = size.height / 2
        drawLine(
            Brush.horizontalGradient(listOf(accent.copy(alpha = 0.45f), Color.Transparent)),
            Offset(0f, y), Offset(size.width, y), 1.dp.toPx(), StrokeCap.Round
        )
        val w = size.width * 0.28f
        val x = phase.value * (size.width + w) - w
        drawLine(
            Brush.horizontalGradient(
                listOf(Color.Transparent, accent, Color.Transparent), startX = x, endX = x + w
            ),
            Offset(x.coerceAtLeast(0f), y), Offset((x + w).coerceIn(0f, size.width), y),
            size.height, StrokeCap.Round
        )
    }
}
