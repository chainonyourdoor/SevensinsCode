package com.sevensins.code.ui.chat

import android.os.SystemClock
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.QuestionMark
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.ShortText
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sevensins.code.R
import com.sevensins.code.data.ProgressBarStyle
import com.sevensins.code.ui.theme.JetBrainsMonoFamily
import com.sevensins.code.ui.theme.LocalProgressBarStyle
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** Semantic icon & muted accent for inline activity rows. */
internal enum class ActivityTone(val icon: ImageVector, val accent: Color) {
    THINK(Icons.Rounded.AutoAwesome, Color(0xFFA78BFA)),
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

internal enum class ActivityGlyphKind {
    WORKING,
    THINK,
    READ,
    SEARCH,
    EDIT,
    COMMAND,
    VERIFY,
    NETWORK,
    WRITE,
    AGENT
}

@Composable
private fun loop(millis: Int): State<Float> =
    rememberInfiniteTransition(label = "activity").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(millis, easing = LinearEasing), RepeatMode.Restart),
        label = "phase"
    )

/**
 * Shared linear progress bar that honours the user's Flat vs Squiggly (M3 Expressive wavy) preference.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppLinearProgressIndicator(
    modifier: Modifier = Modifier,
    progress: Float? = null,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest
) {
    val style = LocalProgressBarStyle.current
    if (style == ProgressBarStyle.SQUIGGLY) {
        if (progress != null) {
            LinearWavyProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                modifier = modifier,
                color = color,
                trackColor = trackColor
            )
        } else {
            LinearWavyProgressIndicator(
                modifier = modifier,
                color = color,
                trackColor = trackColor
            )
        }
    } else {
        if (progress != null) {
            LinearProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                modifier = modifier.height(4.dp).clip(CircleShape),
                color = color,
                trackColor = trackColor
            )
        } else {
            LinearProgressIndicator(
                modifier = modifier.height(4.dp).clip(CircleShape),
                color = color,
                trackColor = trackColor
            )
        }
    }
}

/**
 * Minimal quiet loading indicator: three small dots pulsing in sequence.
 */
@Composable
fun DotLoading(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    dotSize: Dp = 4.dp
) {
    val transition = rememberInfiniteTransition(label = "dotLoading")
    val a0 by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(520, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
            initialStartOffset = StartOffset(0)
        ),
        label = "d0"
    )
    val a1 by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(520, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
            initialStartOffset = StartOffset(140)
        ),
        label = "d1"
    )
    val a2 by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(520, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
            initialStartOffset = StartOffset(280)
        ),
        label = "d2"
    )
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        listOf(a0, a1, a2).forEach { a ->
            Box(
                Modifier
                    .size(dotSize)
                    .graphicsLayer { alpha = a }
                    .clip(CircleShape)
                    .background(color)
            )
        }
    }
}

private const val OUTLINE_SEGMENTS = 40
private const val OUTLINE_TAIL = 0.36f
private const val OUTLINE_LEAD = 0.04f

/**
 * Solid hairline outline with a soft glowing arc gliding around the shape in draw phase
 * (zero recompositions). Used on the floating composer pill while the agent is busy.
 */
internal fun Modifier.shimmerOutline(
    shape: Shape,
    base: Color,
    glow: Color,
    width: Dp = 1.4.dp,
    arcs: Int = 1,
    intensity: () -> Float,
    phase: () -> Float
): Modifier = drawWithContent {
    drawContent()
    val stroke = width.toPx()
    val strength = intensity().coerceIn(0f, 1f)
    inset(stroke / 2f) {
        val brush = if (strength < 0.01f) {
            SolidColor(base)
        } else {
            val head = phase()
            Brush.sweepGradient(
                colors = List(OUTLINE_SEGMENTS + 1) { step ->
                    lerp(base, glow, outlineArcIntensity(step / OUTLINE_SEGMENTS.toFloat(), head, arcs) * strength)
                },
                center = center
            )
        }
        drawOutline(shape.createOutline(size, layoutDirection, this), brush, style = Stroke(stroke))
    }
}

private fun outlineArcIntensity(position: Float, head: Float, arcs: Int): Float {
    var best = 0f
    val count = arcs.coerceAtLeast(1)
    for (arc in 0 until count) {
        var delta = position - (head + arc.toFloat() / count)
        delta -= floor(delta + 0.5f)
        val value = if (delta <= 0f) {
            val t = (1f + delta / OUTLINE_TAIL).coerceAtLeast(0f)
            t * t
        } else {
            (1f - delta / OUTLINE_LEAD).coerceAtLeast(0f)
        }
        if (value > best) best = value
    }
    return best
}

/** Subtle shimmer highlight sweeping across in-progress labels without recomposing. */
@Composable
internal fun Modifier.shimmer(accent: Color): Modifier {
    val phase = loop(1650)
    return graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val band = size.width * 0.48f
            val x = phase.value * (size.width + band) - band
            drawRect(
                Brush.horizontalGradient(
                    listOf(Color.Transparent, accent.copy(alpha = 0.85f), Color.Transparent),
                    startX = x,
                    endX = x + band
                ),
                blendMode = BlendMode.SrcAtop
            )
        }
}

@Composable
internal fun ChatShimmerText(
    text: String,
    running: Boolean,
    style: TextStyle = MaterialTheme.typography.labelMedium,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    highlight: Color = MaterialTheme.colorScheme.onSurface,
    maxLines: Int = 1,
    modifier: Modifier = Modifier
) {
    Text(
        text = text,
        style = style,
        color = color,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.then(if (running) Modifier.shimmer(highlight) else Modifier)
    )
}

/**
 * Compact 18dp live activity glyph with subtle phase-specific micro-motion.
 */
@Composable
internal fun ActivityGlyph(
    kind: ActivityGlyphKind,
    color: Color,
    modifier: Modifier = Modifier,
    animate: Boolean = true
) {
    val phase = if (animate) loop(1600).value else 0f
    val wave = sin(phase * 2.0 * PI).toFloat()
    val waveCos = cos(phase * 2.0 * PI).toFloat()

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        if (kind == ActivityGlyphKind.WORKING) {
            Icon(
                painter = painterResource(R.drawable.ic_launcher_monochrome),
                contentDescription = null,
                tint = color,
                modifier = Modifier
                    .size(16.dp)
                    .graphicsLayer {
                        val s = if (animate) 1.55f + 0.10f * wave else 1.55f
                        scaleX = s
                        scaleY = s
                        alpha = if (animate) 0.72f + 0.28f * ((wave + 1f) / 2f) else 1f
                    }
            )
        } else {
            val icon = when (kind) {
                ActivityGlyphKind.THINK -> Icons.Rounded.AutoAwesome
                ActivityGlyphKind.READ -> Icons.Rounded.Visibility
                ActivityGlyphKind.SEARCH -> Icons.Rounded.Search
                ActivityGlyphKind.EDIT -> Icons.Rounded.Edit
                ActivityGlyphKind.COMMAND -> Icons.Rounded.Terminal
                ActivityGlyphKind.VERIFY -> Icons.Rounded.Science
                ActivityGlyphKind.NETWORK -> Icons.Rounded.Public
                ActivityGlyphKind.WRITE -> Icons.Rounded.ShortText
                ActivityGlyphKind.AGENT -> Icons.Rounded.Hub
                ActivityGlyphKind.WORKING -> Icons.Rounded.AutoAwesome
            }
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = color,
                modifier = Modifier
                    .size(16.dp)
                    .graphicsLayer {
                        if (!animate) return@graphicsLayer
                        when (kind) {
                            ActivityGlyphKind.READ -> {
                                translationX = wave * 1.4f
                            }
                            ActivityGlyphKind.SEARCH -> {
                                translationX = wave * 1.2f
                                translationY = waveCos * 1.2f
                            }
                            ActivityGlyphKind.EDIT -> {
                                rotationZ = -6f + wave * 6f
                                translationX = wave * 1.0f
                            }
                            ActivityGlyphKind.NETWORK -> {
                                rotationZ = phase * 360f
                            }
                            ActivityGlyphKind.THINK, ActivityGlyphKind.AGENT -> {
                                val s = 0.92f + 0.12f * ((wave + 1f) / 2f)
                                scaleX = s
                                scaleY = s
                                alpha = 0.65f + 0.35f * ((wave + 1f) / 2f)
                            }
                            else -> {
                                alpha = 0.55f + 0.45f * ((wave + 1f) / 2f)
                            }
                        }
                    }
            )
        }
    }
}

/**
 * Slim, borderless live-activity strip sitting quietly right above the composer pill.
 * A compact 18dp morphing glyph sits on the left, the current step rolls up cleanly on
 * each phase change with a subtle shimmer, and a quiet mono timer sits on the right.
 */
@Composable
internal fun AgentStatusStrip(
    action: String?,
    glyphKind: ActivityGlyphKind,
    busy: Boolean,
    startedAt: Long,
    step: Int = 0,
    total: Int = 0,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = busy && !action.isNullOrBlank(),
        enter = fadeIn(tween(150)) + expandVertically(animationSpec = spring(0.85f, 520f)),
        exit = fadeOut(tween(120)) + shrinkVertically(animationSpec = spring(0.9f, 560f))
    ) {
        val scheme = MaterialTheme.colorScheme
        val context = LocalContext.current
        val motion = remember(context) {
            runCatching {
                Settings.Global.getFloat(
                    context.contentResolver,
                    Settings.Global.ANIMATOR_DURATION_SCALE,
                    1f
                ) > 0f
            }.getOrDefault(true)
        }
        fun seconds() = ((SystemClock.elapsedRealtime() - startedAt) / 1000).toInt().coerceAtLeast(0)
        var elapsedSec by remember(startedAt) { mutableIntStateOf(seconds()) }
        LaunchedEffect(startedAt, busy) {
            if (!busy) return@LaunchedEffect
            while (true) {
                delay(1000)
                elapsedSec = seconds()
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = modifier
                .fillMaxWidth()
                .background(scheme.surface)
                .padding(horizontal = 18.dp, vertical = 6.dp)
        ) {
            ActivityGlyph(
                kind = glyphKind,
                color = scheme.primary,
                modifier = Modifier.size(18.dp),
                animate = motion
            )
            Spacer(Modifier.width(10.dp))
            AnimatedContent(
                targetState = action.orEmpty(),
                transitionSpec = {
                    (slideInVertically(tween(220)) { it } + fadeIn(tween(180))) togetherWith
                        (slideOutVertically(tween(170)) { -it } + fadeOut(tween(120)))
                },
                label = "agentStatusRollup",
                modifier = Modifier.weight(1f)
            ) { text ->
                ChatShimmerText(
                    text = text,
                    running = motion,
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant,
                    highlight = scheme.onSurface
                )
            }
            if (step > 0 && total > 0) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "$step/$total",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.5.sp,
                    color = scheme.primary.copy(alpha = 0.85f)
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = "%d:%02d".format(elapsedSec / 60, elapsedSec % 60),
                fontFamily = JetBrainsMonoFamily,
                fontSize = 10.5.sp,
                color = scheme.onSurfaceVariant.copy(alpha = 0.72f)
            )
        }
    }
}
