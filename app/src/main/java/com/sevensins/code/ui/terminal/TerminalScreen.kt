package com.sevensins.code.ui.terminal

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapHoriz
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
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
    var ctrlLatched by remember { mutableStateOf(false) }
    var altLatched by remember { mutableStateOf(false) }
    val vScroll = rememberScrollState()

    val renderedAnsi = remember(snapshot.output) {
        renderVt100Ansi(snapshot.output.ifBlank { "Connecting to Linux PTY…" })
    }

    LaunchedEffect(snapshot.output.length) {
        vScroll.animateScrollTo(vScroll.maxValue)
    }

    fun sendArrow(code: Char) {
        val seq = when {
            ctrlLatched && altLatched -> "\u001b[1;7$code"
            ctrlLatched -> "\u001b[1;5$code"
            altLatched -> "\u001b[1;3$code"
            else -> "\u001b[$code"
        }
        ctrlLatched = false
        altLatched = false
        onSendInput(seq)
    }

    fun submitCommand() {
        val payload = cmd
        cmd = ""
        ctrlLatched = false
        altLatched = false
        onSendInput(payload + "\n")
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
                    color = if (snapshot.running) statusColors.success else scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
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

        // True dark ANSI VT100 terminal viewport (soft-wrapped, dynamic PTY resize)
        Surface(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 10.dp),
            shape = RoundedCornerShape(18.dp),
            color = Color(0xFF0E1117)
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val estCols = ((maxWidth.value - 24f) / (fontSizeSp * 0.62f)).toInt().coerceIn(44, 180)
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
                        .padding(12.dp)
                ) {
                    Text(
                        text = renderedAnsi,
                        color = Color(0xFFE6EDF3),
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = fontSizeSp.sp,
                        lineHeight = (fontSizeSp * 1.40f).sp,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // Termux-style 2x7 Extra Keys grid with chip backgrounds & sticky CTRL/ALT
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                ExtraKeyChip("ESC", Modifier.weight(1f)) {
                    ctrlLatched = false; altLatched = false
                    onSendInput("\u001b")
                }
                ExtraKeyChip("/", Modifier.weight(1f)) {
                    when {
                        ctrlLatched -> { ctrlLatched = false; onSendInput("\u001f") }
                        altLatched -> { altLatched = false; onSendInput("\u001b/") }
                        else -> cmd += "/"
                    }
                }
                ExtraKeyChip("-", Modifier.weight(1f)) {
                    when {
                        ctrlLatched -> { ctrlLatched = false; onSendInput("\u001f") }
                        altLatched -> { altLatched = false; onSendInput("\u001b-") }
                        else -> cmd += "-"
                    }
                }
                ExtraKeyChip("HOME", Modifier.weight(1f)) {
                    ctrlLatched = false; altLatched = false
                    onSendInput("\u001b[H")
                }
                ExtraKeyChip("↑", Modifier.weight(1f)) { sendArrow('A') }
                ExtraKeyChip("END", Modifier.weight(1f)) {
                    ctrlLatched = false; altLatched = false
                    onSendInput("\u001b[F")
                }
                ExtraKeyChip("PGUP", Modifier.weight(1f)) {
                    ctrlLatched = false; altLatched = false
                    onSendInput("\u001b[5~")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                ExtraKeyChip(
                    label = "TAB",
                    modifier = Modifier.weight(1f),
                    icon = Icons.Rounded.SwapHoriz
                ) {
                    ctrlLatched = false; altLatched = false
                    if (cmd.isNotEmpty()) {
                        val flush = cmd
                        cmd = ""
                        onSendInput("$flush\t")
                    } else {
                        onSendInput("\t")
                    }
                }
                ExtraKeyChip("CTRL", Modifier.weight(1f), active = ctrlLatched) {
                    ctrlLatched = !ctrlLatched
                }
                ExtraKeyChip("ALT", Modifier.weight(1f), active = altLatched) {
                    altLatched = !altLatched
                }
                ExtraKeyChip("←", Modifier.weight(1f)) { sendArrow('D') }
                ExtraKeyChip("↓", Modifier.weight(1f)) { sendArrow('B') }
                ExtraKeyChip("→", Modifier.weight(1f)) { sendArrow('C') }
                ExtraKeyChip("PGDN", Modifier.weight(1f)) {
                    ctrlLatched = false; altLatched = false
                    onSendInput("\u001b[6~")
                }
            }
        }

        // Pill command input with live CTRL/ALT chord interception & IME Send
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = scheme.surfaceContainerHigh,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 10.dp, bottom = 10.dp)
        ) {
            Row(
                modifier = Modifier.padding(start = 16.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    if (cmd.isEmpty()) {
                        Text(
                            text = when {
                                ctrlLatched -> "CTRL active — press a key (c, d, l, z…)"
                                altLatched -> "ALT active — press a key…"
                                else -> "Enter shell command…"
                            },
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 12.5.sp,
                            color = if (ctrlLatched || altLatched) scheme.primary else scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    BasicTextField(
                        value = cmd,
                        onValueChange = { next ->
                            if ((ctrlLatched || altLatched) && next.length == cmd.length + 1) {
                                val typed = next.last()
                                val payload = if (ctrlLatched) {
                                    toControlSequence(typed)
                                } else {
                                    "\u001b$typed"
                                }
                                ctrlLatched = false
                                altLatched = false
                                if (payload != null) {
                                    onSendInput(payload)
                                    return@BasicTextField
                                }
                            }
                            cmd = next
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { submitCommand() }),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = JetBrainsMonoFamily,
                            color = scheme.onSurface
                        ),
                        cursorBrush = SolidColor(scheme.primary),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.width(8.dp))
                FilledTonalIconButton(
                    onClick = { submitCommand() },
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

@Composable
private fun ExtraKeyChip(
    label: String,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    icon: ImageVector? = null,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (active) scheme.primaryContainer else scheme.surfaceContainerHigh,
        border = BorderStroke(
            width = if (active) 1.dp else 0.75.dp,
            color = if (active) scheme.primary else scheme.outlineVariant.copy(alpha = 0.45f)
        ),
        modifier = modifier.height(34.dp)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = if (active) scheme.onPrimaryContainer else scheme.onSurface,
                    modifier = Modifier.size(17.dp)
                )
            } else {
                Text(
                    text = label,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = if (label.length >= 4) 10.5.sp else 12.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    color = if (active) scheme.onPrimaryContainer else scheme.onSurface,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

private fun toControlSequence(ch: Char): String? {
    val lower = ch.lowercaseChar()
    return when {
        lower in 'a'..'z' -> ((lower.code - 'a'.code) + 1).toChar().toString()
        ch == '[' -> "\u001b"
        ch == '\\' -> "\u001c"
        ch == ']' -> "\u001d"
        ch == '^' -> "\u001e"
        ch == '_' || ch == '/' || ch == '-' -> "\u001f"
        ch == ' ' -> "\u0000"
        else -> null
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

private data class AnsiCell(val ch: Char, val style: SpanStyle)

/**
 * Stateful VT100/ANSI screen-line renderer:
 * - Honors \r overwrite, \x08 backspace, CSI K (erase to EOL / full line), CSI 2J/3J (clear screen)
 * - Parses SGR 16-color, bright, 256-color, and 24-bit RGB foreground/background + text styles
 * - Prevents duplicate bash prompts on SIGWINCH / readline redraws
 */
private fun renderVt100Ansi(raw: String): AnnotatedString {
    val lines = mutableListOf(mutableListOf<AnsiCell>())
    var row = 0
    var col = 0

    var fg: Color = Color.Unspecified
    var bg: Color = Color.Unspecified
    var bold = false
    var italic = false
    var underline = false
    var dim = false

    fun activeStyle(): SpanStyle = SpanStyle(
        color = if (dim && fg != Color.Unspecified) fg.copy(alpha = 0.65f) else fg,
        background = bg,
        fontWeight = if (bold) FontWeight.Bold else null,
        fontStyle = if (italic) FontStyle.Italic else null,
        textDecoration = if (underline) TextDecoration.Underline else null
    )

    fun putChar(c: Char, style: SpanStyle) {
        val line = lines[row]
        while (line.size < col) {
            line.add(AnsiCell(' ', SpanStyle()))
        }
        if (col < line.size) {
            line[col] = AnsiCell(c, style)
        } else {
            line.add(AnsiCell(c, style))
        }
        col++
    }

    var i = 0
    val n = raw.length
    while (i < n) {
        val ch = raw[i]
        when (ch) {
            '\r' -> {
                col = 0
                i++
            }
            '\n' -> {
                row++
                if (row >= lines.size) lines.add(mutableListOf())
                col = 0
                i++
            }
            '\u0008' -> {
                if (col > 0) col--
                i++
            }
            '\t' -> {
                val style = activeStyle()
                val spaces = 4 - (col % 4)
                repeat(spaces) { putChar(' ', style) }
                i++
            }
            '\u001B' -> {
                if (i + 1 < n && raw[i + 1] == '[') {
                    var j = i + 2
                    while (j < n && raw[j] !in '@'..'~') j++
                    if (j < n) {
                        val finalChar = raw[j]
                        val params = raw.substring(i + 2, j)
                        when (finalChar) {
                            'm' -> {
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
                            'K' -> {
                                val mode = params.toIntOrNull() ?: 0
                                val line = lines[row]
                                when (mode) {
                                    0 -> if (col < line.size) line.subList(col, line.size).clear()
                                    1 -> for (p in 0 until col.coerceAtMost(line.size)) line[p] = AnsiCell(' ', SpanStyle())
                                    2 -> { line.clear(); col = 0 }
                                }
                            }
                            'J' -> {
                                val mode = params.toIntOrNull() ?: 0
                                if (mode == 2 || mode == 3) {
                                    lines.clear()
                                    lines.add(mutableListOf())
                                    row = 0
                                    col = 0
                                }
                            }
                            'H' -> {
                                if (params.isEmpty() || params == "1;1") {
                                    if (lines.size == 1 && lines[0].isEmpty()) {
                                        row = 0; col = 0
                                    }
                                }
                            }
                        }
                        i = j + 1
                    } else {
                        i = n
                    }
                } else if (i + 1 < n && raw[i + 1] == ']') {
                    var j = i + 2
                    while (j < n && raw[j] != '\u0007' && !(raw[j] == '\u001B' && j + 1 < n && raw[j + 1] == '\\')) {
                        j++
                    }
                    i = if (j < n && raw[j] == '\u001B') j + 2 else (j + 1).coerceAtMost(n)
                } else {
                    i += 2
                }
            }
            '\u0007' -> i++
            else -> {
                if (ch >= ' ') {
                    putChar(ch, activeStyle())
                }
                i++
            }
        }
    }

    return buildAnnotatedString {
        lines.forEachIndexed { lineIdx, cells ->
            if (lineIdx > 0) append('\n')
            var runStart = 0
            while (runStart < cells.size) {
                val style = cells[runStart].style
                var runEnd = runStart + 1
                while (runEnd < cells.size && cells[runEnd].style == style) {
                    runEnd++
                }
                val chunk = buildString(runEnd - runStart) {
                    for (p in runStart until runEnd) append(cells[p].ch)
                }
                if (style == SpanStyle()) {
                    append(chunk)
                } else {
                    pushStyle(style)
                    append(chunk)
                    pop()
                }
                runStart = runEnd
            }
        }
    }
}
