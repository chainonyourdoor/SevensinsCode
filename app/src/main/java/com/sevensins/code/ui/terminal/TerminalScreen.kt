package com.sevensins.code.ui.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TextDecrease
import androidx.compose.material.icons.rounded.TextIncrease
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sevensins.code.data.TerminalSnapshotData
import com.sevensins.code.ui.theme.JetBrainsMonoFamily
import com.sevensins.code.ui.theme.LocalStatusColors

@Composable
fun TerminalScreen(
    snapshot: TerminalSnapshotData,
    onBack: () -> Unit,
    onSendInput: (String) -> Unit,
    onResize: (cols: Int, rows: Int) -> Unit,
    onRestart: () -> Unit,
    onStop: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current
    var cmd by remember { mutableStateOf("") }
    var fontSizeSp by remember { mutableFloatStateOf(12f) }
    val vScroll = rememberScrollState()
    val hScroll = rememberScrollState()

    val renderedAnsi = remember(snapshot.output) {
        parseAnsiTerminalText(snapshot.output.ifBlank { "Connecting to Linux PTY…" })
    }

    LaunchedEffect(snapshot.output.length) {
        vScroll.animateScrollTo(vScroll.maxValue)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.surface)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = scheme.onSurface)
            }
            Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text("Terminal", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                Text(
                    text = (if (snapshot.running) "running" else "stopped") +
                        if (snapshot.cwd.isNotBlank()) " · ${snapshot.cwd}" else "",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = if (snapshot.running) statusColors.success else scheme.onSurfaceVariant
                )
            }
            IconButton(onClick = { fontSizeSp = (fontSizeSp - 1f).coerceAtLeast(9f) }) {
                Icon(Icons.Rounded.TextDecrease, contentDescription = "Smaller font", tint = scheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = { fontSizeSp = (fontSizeSp + 1f).coerceAtMost(18f) }) {
                Icon(Icons.Rounded.TextIncrease, contentDescription = "Larger font", tint = scheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onRestart) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Restart shell", tint = scheme.onSurfaceVariant)
            }
            IconButton(onClick = onStop) {
                Icon(Icons.Rounded.Stop, contentDescription = "Stop shell", tint = scheme.error)
            }
        }

        // True dark ANSI terminal viewport with dynamic PTY resize calculation
        Surface(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFF0E1117)
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val estCols = ((maxWidth.value - 24f) / (fontSizeSp * 0.62f)).toInt().coerceIn(50, 180)
                val estRows = ((maxHeight.value - 24f) / (fontSizeSp * 1.45f)).toInt().coerceIn(14, 60)
                LaunchedEffect(estCols, estRows, snapshot.running) {
                    if (snapshot.running && (kotlin.math.abs(estCols - snapshot.cols) >= 4 || kotlin.math.abs(estRows - snapshot.rows) >= 3)) {
                        onResize(estCols, estRows)
                    }
                }
                SelectionContainer(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(vScroll)
                        .horizontalScroll(hScroll)
                        .padding(12.dp)
                ) {
                    Text(
                        text = renderedAnsi,
                        color = Color(0xFFE6EDF3),
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = fontSizeSp.sp,
                        lineHeight = (fontSizeSp * 1.42f).sp
                    )
                }
            }
        }

        // Interactive VT100 control & arrow key strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                "Ctrl+C" to "\u0003",
                "Ctrl+D" to "\u0004",
                "Ctrl+L" to "\u000c",
                "Tab" to "\t",
                "Esc" to "\u001b",
                "↑" to "\u001b[A",
                "↓" to "\u001b[B",
                "←" to "\u001b[D",
                "→" to "\u001b[C",
                "Clear" to "clear\n",
                "ls -la" to "ls -la\n",
                "git status" to "git status\n"
            ).forEach { (label, payload) ->
                Surface(
                    onClick = { onSendInput(payload) },
                    shape = CircleShape,
                    color = scheme.surfaceContainerHigh
                ) {
                    Text(
                        text = label,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.5.sp,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                    )
                }
            }
        }

        // Pill command input
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = scheme.surfaceContainerHigh,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 12.dp, bottom = 10.dp)
        ) {
            Row(
                modifier = Modifier.padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    if (cmd.isEmpty()) {
                        Text("Enter shell command…", fontFamily = JetBrainsMonoFamily, fontSize = 13.sp, color = scheme.onSurfaceVariant)
                    }
                    BasicTextField(
                        value = cmd,
                        onValueChange = { cmd = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFamily, color = scheme.onSurface),
                        cursorBrush = SolidColor(scheme.primary),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.width(8.dp))
                FilledTonalIconButton(
                    onClick = {
                        onSendInput(cmd + "\n")
                        cmd = ""
                    },
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = scheme.primary,
                        contentColor = scheme.onPrimary
                    ),
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(Icons.Rounded.ArrowUpward, contentDescription = "Run", modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

private val ANSI_STD = listOf(
    Color(0xFF484F58), // black
    Color(0xFFFF7B72), // red
    Color(0xFF3FB950), // green
    Color(0xFFD29922), // yellow
    Color(0xFF58A6FF), // blue
    Color(0xFFBC8CFF), // magenta
    Color(0xFF39C5CF), // cyan
    Color(0xFFD0D7DE)  // white
)

private val ANSI_BRIGHT = listOf(
    Color(0xFF6E7681),
    Color(0xFFFFA198),
    Color(0xFF56D364),
    Color(0xFFE3B341),
    Color(0xFF79C0FF),
    Color(0xFFD2A8FF),
    Color(0xFF56D4DD),
    Color(0xFFFFFFFF)
)

private fun ansi256Color(n: Int): Color {
    if (n in 0..7) return ANSI_STD[n]
    if (n in 8..15) return ANSI_BRIGHT[n - 8]
    if (n in 16..231) {
        val idx = n - 16
        val r = (idx / 36) * 51
        val g = ((idx / 6) % 6) * 51
        val b = (idx % 6) * 51
        return Color(r, g, b)
    }
    if (n in 232..255) {
        val gray = 8 + (n - 232) * 10
        return Color(gray, gray, gray)
    }
    return Color(0xFFE6EDF3)
}

/**
 * Parses VT100/ANSI SGR colors and strips non-visual OSC/CSI terminal control codes
 * while honoring carriage-return (\r) overwrite on the active line.
 */
private fun parseAnsiTerminalText(raw: String): AnnotatedString {
    // Normalize \r\n -> \n, then apply \r line overwrites per line
    val normalized = buildString(raw.length) {
        raw.replace("\r\n", "\n").split('\n').forEachIndexed { idx, line ->
            if (idx > 0) append('\n')
            val crIdx = line.lastIndexOf('\r')
            append(if (crIdx >= 0) line.substring(crIdx + 1) else line)
        }
    }

    return buildAnnotatedString {
        var fg: Color = Color.Unspecified
        var bg: Color = Color.Unspecified
        var bold = false
        var italic = false
        var underline = false
        var dim = false

        fun currentStyle(): SpanStyle = SpanStyle(
            color = if (dim && fg != Color.Unspecified) fg.copy(alpha = 0.65f) else fg,
            background = bg,
            fontWeight = if (bold) FontWeight.Bold else null,
            fontStyle = if (italic) FontStyle.Italic else null,
            textDecoration = if (underline) TextDecoration.Underline else null
        )

        var i = 0
        val n = normalized.length
        while (i < n) {
            val ch = normalized[i]
            if (ch == '\u001B' && i + 1 < n) {
                val next = normalized[i + 1]
                when (next) {
                    '[' -> {
                        var j = i + 2
                        while (j < n && normalized[j] !in '@'..'~') j++
                        if (j < n) {
                            val finalChar = normalized[j]
                            val params = normalized.substring(i + 2, j)
                            if (finalChar == 'm') {
                                val codes = if (params.isEmpty()) listOf(0)
                                else params.split(';').mapNotNull { it.toIntOrNull() }
                                var k = 0
                                while (k < codes.size) {
                                    when (val c = codes[k]) {
                                        0 -> { fg = Color.Unspecified; bg = Color.Unspecified; bold = false; italic = false; underline = false; dim = false }
                                        1 -> bold = true
                                        2 -> dim = true
                                        3 -> italic = true
                                        4 -> underline = true
                                        22 -> { bold = false; dim = false }
                                        23 -> italic = false
                                        24 -> underline = false
                                        in 30..37 -> fg = ANSI_STD[c - 30]
                                        39 -> fg = Color.Unspecified
                                        in 40..47 -> bg = ANSI_STD[c - 40].copy(alpha = 0.35f)
                                        49 -> bg = Color.Unspecified
                                        in 90..97 -> fg = ANSI_BRIGHT[c - 90]
                                        in 100..107 -> bg = ANSI_BRIGHT[c - 100].copy(alpha = 0.35f)
                                        38 -> {
                                            if (k + 2 < codes.size && codes[k + 1] == 5) {
                                                fg = ansi256Color(codes[k + 2]); k += 2
                                            } else if (k + 4 < codes.size && codes[k + 1] == 2) {
                                                fg = Color(codes[k + 2].coerceIn(0, 255), codes[k + 3].coerceIn(0, 255), codes[k + 4].coerceIn(0, 255))
                                                k += 4
                                            }
                                        }
                                        48 -> {
                                            if (k + 2 < codes.size && codes[k + 1] == 5) {
                                                bg = ansi256Color(codes[k + 2]).copy(alpha = 0.35f); k += 2
                                            } else if (k + 4 < codes.size && codes[k + 1] == 2) {
                                                bg = Color(codes[k + 2].coerceIn(0, 255), codes[k + 3].coerceIn(0, 255), codes[k + 4].coerceIn(0, 255)).copy(alpha = 0.35f)
                                                k += 4
                                            }
                                        }
                                    }
                                    k++
                                }
                            }
                            i = j + 1
                            continue
                        }
                    }
                    ']' -> {
                        // OSC sequence terminated by BEL (\u0007) or ST (\u001B\\)
                        var j = i + 2
                        while (j < n && normalized[j] != '\u0007' && !(normalized[j] == '\u001B' && j + 1 < n && normalized[j + 1] == '\\')) {
                            j++
                        }
                        i = if (j < n && normalized[j] == '\u001B') j + 2 else (j + 1).coerceAtMost(n)
                        continue
                    }
                    else -> {
                        i += 2
                        continue
                    }
                }
            }
            if (ch == '\u0007' || ch == '\u0008') {
                i++
                continue
            }
            val start = i
            while (i < n && normalized[i] != '\u001B' && normalized[i] != '\u0007' && normalized[i] != '\u0008') {
                i++
            }
            pushStyle(currentStyle())
            append(normalized.substring(start, i))
            pop()
        }
    }
}
