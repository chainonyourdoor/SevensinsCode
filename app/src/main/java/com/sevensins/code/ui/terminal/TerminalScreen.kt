package com.sevensins.code.ui.terminal

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.TextDecrease
import androidx.compose.material.icons.rounded.TextIncrease
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sevensins.code.data.TerminalSnapshotData
import com.sevensins.code.ui.theme.JetBrainsMonoFamily
import com.sevensins.code.ui.theme.LocalStatusColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val IME_SENTINEL = " "

@Composable
fun TerminalScreen(
    snapshot: TerminalSnapshotData,
    hapticsEnabled: Boolean = true,
    onBack: () -> Unit,
    onSendInput: (String) -> Unit,
    onResize: (cols: Int, rows: Int) -> Unit,
    onRestart: () -> Unit,
    onStop: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current
    val haptics = LocalHapticFeedback.current
    val keyboard = LocalSoftwareKeyboardController.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    val vScroll = rememberScrollState()

    var fontSizeSp by remember { mutableFloatStateOf(12f) }
    var ctrlLatched by remember { mutableStateOf(false) }
    var altLatched by remember { mutableStateOf(false) }
    var cursorVisible by remember { mutableStateOf(true) }
    var imeCapture by remember { mutableStateOf(TextFieldValue(IME_SENTINEL, TextRange(1))) }

    fun tick() {
        if (hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    fun focusTerminalKeyboard() {
        runCatching { focusRequester.requestFocus() }
        keyboard?.show()
    }

    LaunchedEffect(Unit) {
        delay(120)
        focusTerminalKeyboard()
    }

    LaunchedEffect(snapshot.running) {
        while (snapshot.running) {
            delay(540)
            cursorVisible = !cursorVisible
        }
        cursorVisible = false
    }

    val renderedAnsi = remember(snapshot.output, cursorVisible, snapshot.running) {
        renderVt100Ansi(
            raw = snapshot.output.ifBlank { "Connecting to Linux PTY…" },
            showCursor = snapshot.running && cursorVisible
        )
    }

    LaunchedEffect(snapshot.output.length) {
        vScroll.animateScrollTo(vScroll.maxValue)
    }

    fun sendRawWithModifiers(ch: Char) {
        val payload = when {
            ctrlLatched -> toControlSequence(ch) ?: ch.toString()
            altLatched -> "\u001b$ch"
            else -> ch.toString()
        }
        ctrlLatched = false
        altLatched = false
        onSendInput(payload)
    }

    fun sendArrow(code: Char) {
        tick()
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.surface)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        // Compact Termux-style top toolbar
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(38.dp)) {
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
            IconButton(
                onClick = {
                    tick()
                    scope.launch {
                        val clip = clipboard.getClipEntry()?.clipData
                        val pasted = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
                        if (!pasted.isNullOrEmpty()) {
                            onSendInput(pasted.replace("\r\n", "\r").replace("\n", "\r"))
                        }
                    }
                },
                modifier = Modifier.size(36.dp)
            ) {
                Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste", tint = scheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = { tick(); focusTerminalKeyboard() }, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Rounded.Keyboard, contentDescription = "Keyboard", tint = scheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = { tick(); fontSizeSp = (fontSizeSp - 1f).coerceAtLeast(9f) }, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.TextDecrease, contentDescription = "Smaller font", tint = scheme.onSurfaceVariant, modifier = Modifier.size(17.dp))
            }
            IconButton(onClick = { tick(); fontSizeSp = (fontSizeSp + 1f).coerceAtMost(18f) }, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.TextIncrease, contentDescription = "Larger font", tint = scheme.onSurfaceVariant, modifier = Modifier.size(17.dp))
            }
            IconButton(onClick = { tick(); onRestart() }, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Restart shell", tint = scheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = { tick(); onStop() }, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Rounded.Stop, contentDescription = "Stop shell", tint = scheme.error, modifier = Modifier.size(18.dp))
            }
        }

        // Direct-type full-canvas ANSI VT100 viewport (tap anywhere to type directly into PTY)
        Surface(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            shape = RoundedCornerShape(16.dp),
            color = Color(0xFF0E1117)
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        focusTerminalKeyboard()
                    }
            ) {
                val estCols = ((maxWidth.value - 24f) / (fontSizeSp * 0.62f)).toInt().coerceIn(44, 180)
                val estRows = ((maxHeight.value - 24f) / (fontSizeSp * 1.42f)).toInt().coerceIn(14, 60)
                LaunchedEffect(estCols, estRows, snapshot.running) {
                    if (snapshot.running && (kotlin.math.abs(estCols - snapshot.cols) >= 4 || kotlin.math.abs(estRows - snapshot.rows) >= 3)) {
                        onResize(estCols, estRows)
                    }
                }

                // Hidden direct-keystroke IME bridge (sentinel-diff captures chars, Backspace, Enter, Ctrl/Alt chords)
                BasicTextField(
                    value = imeCapture,
                    onValueChange = { next ->
                        val t = next.text
                        if (t.isEmpty()) {
                            onSendInput("\u007f")
                        } else if (t != IME_SENTINEL) {
                            val delta = if (t.startsWith(IME_SENTINEL)) t.substring(1) else t
                            if (delta.isNotEmpty()) {
                                if (ctrlLatched) {
                                    val c = delta.first()
                                    val ctrl = toControlSequence(c)
                                    ctrlLatched = false
                                    altLatched = false
                                    if (ctrl != null) {
                                        onSendInput(ctrl)
                                    } else {
                                        onSendInput(delta.replace('\n', '\r'))
                                    }
                                } else if (altLatched) {
                                    altLatched = false
                                    onSendInput("\u001b" + delta.replace('\n', '\r'))
                                } else {
                                    onSendInput(delta.replace('\n', '\r'))
                                }
                            }
                        }
                        imeCapture = TextFieldValue(IME_SENTINEL, TextRange(1))
                    },
                    keyboardOptions = KeyboardOptions(
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.None
                    ),
                    cursorBrush = SolidColor(Color.Transparent),
                    textStyle = MaterialTheme.typography.bodySmall.copy(color = Color.Transparent),
                    modifier = Modifier
                        .size(1.dp)
                        .alpha(0f)
                        .focusRequester(focusRequester)
                        .onPreviewKeyEvent { ev ->
                            if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            when (ev.key) {
                                Key.Enter, Key.NumPadEnter -> { onSendInput("\r"); true }
                                Key.Backspace -> { onSendInput("\u007f"); true }
                                Key.Tab -> { onSendInput("\t"); true }
                                Key.Escape -> { onSendInput("\u001b"); true }
                                Key.DirectionUp -> { sendArrow('A'); true }
                                Key.DirectionDown -> { sendArrow('B'); true }
                                Key.DirectionRight -> { sendArrow('C'); true }
                                Key.DirectionLeft -> { sendArrow('D'); true }
                                else -> false
                            }
                        }
                )

                Box(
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

        // Termux-style 2x7 Extra Keys grid with chip backgrounds (every key streams directly to PTY)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                ExtraKeyChip("ESC", Modifier.weight(1f)) {
                    tick(); ctrlLatched = false; altLatched = false
                    onSendInput("\u001b")
                }
                ExtraKeyChip("/", Modifier.weight(1f)) {
                    tick(); sendRawWithModifiers('/')
                }
                ExtraKeyChip("-", Modifier.weight(1f)) {
                    tick(); sendRawWithModifiers('-')
                }
                ExtraKeyChip("HOME", Modifier.weight(1f)) {
                    tick(); ctrlLatched = false; altLatched = false
                    onSendInput("\u001b[H")
                }
                ExtraKeyChip("↑", Modifier.weight(1f)) { sendArrow('A') }
                ExtraKeyChip("END", Modifier.weight(1f)) {
                    tick(); ctrlLatched = false; altLatched = false
                    onSendInput("\u001b[F")
                }
                ExtraKeyChip("PGUP", Modifier.weight(1f)) {
                    tick(); ctrlLatched = false; altLatched = false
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
                    tick(); ctrlLatched = false; altLatched = false
                    onSendInput("\t")
                }
                ExtraKeyChip("CTRL", Modifier.weight(1f), active = ctrlLatched) {
                    tick(); ctrlLatched = !ctrlLatched
                }
                ExtraKeyChip("ALT", Modifier.weight(1f), active = altLatched) {
                    tick(); altLatched = !altLatched
                }
                ExtraKeyChip("←", Modifier.weight(1f)) { sendArrow('D') }
                ExtraKeyChip("↓", Modifier.weight(1f)) { sendArrow('B') }
                ExtraKeyChip("→", Modifier.weight(1f)) { sendArrow('C') }
                ExtraKeyChip("PGDN", Modifier.weight(1f)) {
                    tick(); ctrlLatched = false; altLatched = false
                    onSendInput("\u001b[6~")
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
        modifier = modifier.height(36.dp)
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
 * Stateful VT100/ANSI screen-line renderer with live cursor tracking:
 * - Honors \r, \n, \x08, \t
 * - Supports CSI m (16/bright/256/24-bit RGB SGR), CSI K (erase line), CSI 2J/3J (clear screen),
 *   CSI A/B/C/D/G (cursor movement), CSI P/@/X (in-place char delete/insert/erase)
 * - Renders an inverted blinking block cursor at the live (row, col)
 */
private fun renderVt100Ansi(raw: String, showCursor: Boolean): AnnotatedString {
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
            '\r' -> { col = 0; i++ }
            '\n' -> {
                row++
                if (row >= lines.size) lines.add(mutableListOf())
                col = 0
                i++
            }
            '\u0008' -> { if (col > 0) col--; i++ }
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
                        val p1 = params.substringBefore(';').toIntOrNull()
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
                                val mode = p1 ?: 0
                                val line = lines[row]
                                when (mode) {
                                    0 -> if (col < line.size) line.subList(col, line.size).clear()
                                    1 -> for (p in 0 until col.coerceAtMost(line.size)) line[p] = AnsiCell(' ', SpanStyle())
                                    2 -> { line.clear(); col = 0 }
                                }
                            }
                            'J' -> {
                                val mode = p1 ?: 0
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
                            'A' -> row = (row - (p1 ?: 1).coerceAtLeast(1)).coerceAtLeast(0)
                            'B' -> {
                                val target = row + (p1 ?: 1).coerceAtLeast(1)
                                while (lines.size <= target) lines.add(mutableListOf())
                                row = target
                            }
                            'C' -> col += (p1 ?: 1).coerceAtLeast(1)
                            'D' -> col = (col - (p1 ?: 1).coerceAtLeast(1)).coerceAtLeast(0)
                            'G' -> col = ((p1 ?: 1) - 1).coerceAtLeast(0)
                            'P' -> {
                                val count = (p1 ?: 1).coerceAtLeast(1)
                                val line = lines[row]
                                if (col < line.size) {
                                    val end = (col + count).coerceAtMost(line.size)
                                    line.subList(col, end).clear()
                                }
                            }
                            '@' -> {
                                val count = (p1 ?: 1).coerceAtLeast(1)
                                val line = lines[row]
                                while (line.size < col) line.add(AnsiCell(' ', SpanStyle()))
                                repeat(count) { line.add(col, AnsiCell(' ', SpanStyle())) }
                            }
                            'X' -> {
                                val count = (p1 ?: 1).coerceAtLeast(1)
                                val line = lines[row]
                                for (p in col until (col + count).coerceAtMost(line.size)) {
                                    line[p] = AnsiCell(' ', SpanStyle())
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
                if (ch >= ' ') putChar(ch, activeStyle())
                i++
            }
        }
    }

    val cursorStyle = SpanStyle(color = Color(0xFF0E1117), background = Color(0xFF79C0FF))

    return buildAnnotatedString {
        lines.forEachIndexed { lineIdx, cells ->
            if (lineIdx > 0) append('\n')
            val isCursorLine = showCursor && lineIdx == row
            val renderLen = if (isCursorLine) maxOf(cells.size, col + 1) else cells.size
            var idx = 0
            while (idx < renderLen) {
                if (isCursorLine && idx == col) {
                    val chAtCursor = if (idx < cells.size) cells[idx].ch else ' '
                    pushStyle(cursorStyle)
                    append(chAtCursor)
                    pop()
                    idx++
                    continue
                }
                val cellStyle = if (idx < cells.size) cells[idx].style else SpanStyle()
                val start = idx
                val chunk = buildString {
                    while (idx < renderLen && !(isCursorLine && idx == col)) {
                        val s = if (idx < cells.size) cells[idx].style else SpanStyle()
                        if (idx > start && s != cellStyle) break
                        append(if (idx < cells.size) cells[idx].ch else ' ')
                        idx++
                    }
                }
                if (cellStyle == SpanStyle()) {
                    append(chunk)
                } else {
                    pushStyle(cellStyle)
                    append(chunk)
                    pop()
                }
            }
        }
    }
}
