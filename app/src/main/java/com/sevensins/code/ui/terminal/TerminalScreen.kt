package com.sevensins.code.ui.terminal

import android.app.Activity
import android.graphics.Typeface
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.sevensins.code.ui.theme.JetBrainsMonoFamily
import com.sevensins.code.ui.theme.LocalStatusColors
import com.termux.terminal.TerminalColorScheme
import com.termux.terminal.TerminalColors
import com.termux.terminal.TerminalSession
import com.termux.terminal.TextStyle
import com.termux.view.TerminalView
import kotlinx.coroutines.delay

@Composable
fun TerminalScreen(
    containerName: String,
    cwd: String,
    initialCommand: String? = null,
    onConsumeInitialCommand: () -> Unit = {},
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current

    var fontSizePx by remember { mutableIntStateOf(30) }
    var ctrlLatched by remember { mutableStateOf(false) }
    var altLatched by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(true) }
    var activeSession by remember { mutableStateOf<TerminalSession?>(null) }
    var activeBackend by remember { mutableStateOf<NativeTerminalBackend?>(null) }

    val termBg = Color(0xFF0E1117).toArgb()
    val termFg = Color(0xFFE6EDF3).toArgb()
    val ansiPalette = remember { TerminalColorScheme().mDefaultColors }

    fun hideIme() {
        activity?.let { act ->
            WindowCompat.getInsetsController(act.window, act.window.decorView)
                .hide(WindowInsetsCompat.Type.ime())
        }
    }

    fun writeToTerminal(payload: String) {
        activeSession?.write(payload)
    }

    fun sendCharWithModifiers(ch: Char) {
        val payload = when {
            ctrlLatched -> toControlSequence(ch) ?: ch.toString()
            altLatched -> "\u001b$ch"
            else -> ch.toString()
        }
        ctrlLatched = false
        altLatched = false
        writeToTerminal(payload)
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
        writeToTerminal(seq)
    }

    LaunchedEffect(activeSession, initialCommand) {
        val sess = activeSession ?: return@LaunchedEffect
        val cmd = initialCommand?.takeIf { it.isNotBlank() }
        if (cmd != null) {
            delay(550)
            sess.write(cmd)
            onConsumeInitialCommand()
        } else if (cwd.isNotBlank() && cwd != "/root") {
            delay(450)
            val safeCwd = cwd.replace("'", "'\"'\"'")
            sess.write("cd '$safeCwd' && clear\n")
        }
    }

    DisposableEffect(containerName) {
        onDispose {
            activeSession?.finishIfRunning()
            activeSession = null
            activeBackend = null
            hideIme()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.surface)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        // Minimal clean top bar (back + title/cwd only)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = {
                    hideIme()
                    onBack()
                }
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = scheme.onSurface)
            }
            Column(modifier = Modifier.weight(1f).padding(start = 4.dp, end = 12.dp)) {
                Text("Terminal", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                Text(
                    text = (if (running) containerName.ifBlank { "root" } else "stopped") +
                        if (cwd.isNotBlank()) " · $cwd" else "",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = if (running) statusColors.success else scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Native Termux TerminalView hosted directly inside Compose
        Surface(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            shape = RoundedCornerShape(20.dp),
            color = Color(0xFF0E1117)
        ) {
            if (activity != null) {
                AndroidView(
                    factory = { ctx ->
                        TerminalView(ctx, null).apply {
                            setTextSize(fontSizePx)
                            setTypeface(Typeface.MONOSPACE)
                            keepScreenOn = true
                            isFocusableInTouchMode = true
                            setBackgroundColor(termBg)

                            val backend = NativeTerminalBackend(
                                terminal = this,
                                activity = activity,
                                initialFontSizePx = fontSizePx,
                                readCtrl = {
                                    val was = ctrlLatched
                                    if (was) ctrlLatched = false
                                    was
                                },
                                readAlt = {
                                    val was = altLatched
                                    if (was) altLatched = false
                                    was
                                },
                                onSessionFinished = { running = false },
                                onFontSizeChanged = { nextPx -> fontSizePx = nextPx }
                            )
                            val session = ContainerTerminalSession.create(backend, containerName)
                            attachSession(session)
                            setTerminalViewClient(backend)
                            activeSession = session
                            activeBackend = backend
                            running = true

                            post {
                                requestFocus()
                                listOfNotNull(
                                    mEmulator?.mColors?.mCurrentColors,
                                    TerminalColors.COLOR_SCHEME.mDefaultColors
                                ).forEach { arr ->
                                    ansiPalette.copyInto(arr, endIndex = 16)
                                    arr[TextStyle.COLOR_INDEX_FOREGROUND] = termFg
                                    arr[TextStyle.COLOR_INDEX_BACKGROUND] = termBg
                                    arr[TextStyle.COLOR_INDEX_CURSOR] = termFg
                                }
                                invalidate()
                                backend.showSoftInput()
                            }
                        }
                    },
                    update = { tv ->
                        tv.setTypeface(Typeface.MONOSPACE)
                        tv.setTextSize(fontSizePx)
                        activeBackend?.currentFontSizePx = fontSizePx.toFloat()
                        tv.onScreenUpdated()
                    },
                    modifier = Modifier.fillMaxSize().padding(6.dp)
                )
            }
        }

        // Termux 2x7 Extra Keys grid with MD3 Expressive chip backgrounds
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ExtraKeyChip("ESC", Modifier.weight(1f)) {
                    ctrlLatched = false; altLatched = false
                    writeToTerminal("\u001b")
                }
                ExtraKeyChip("/", Modifier.weight(1f)) { sendCharWithModifiers('/') }
                ExtraKeyChip("-", Modifier.weight(1f)) { sendCharWithModifiers('-') }
                ExtraKeyChip("HOME", Modifier.weight(1f)) {
                    ctrlLatched = false; altLatched = false
                    writeToTerminal("\u001b[H")
                }
                ExtraKeyChip("↑", Modifier.weight(1f)) { sendArrow('A') }
                ExtraKeyChip("END", Modifier.weight(1f)) {
                    ctrlLatched = false; altLatched = false
                    writeToTerminal("\u001b[F")
                }
                ExtraKeyChip("PGUP", Modifier.weight(1f)) {
                    ctrlLatched = false; altLatched = false
                    writeToTerminal("\u001b[5~")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ExtraKeyChip(
                    label = "TAB",
                    modifier = Modifier.weight(1f),
                    icon = Icons.Rounded.SwapHoriz
                ) {
                    ctrlLatched = false; altLatched = false
                    writeToTerminal("\t")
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
                    writeToTerminal("\u001b[6~")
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
        shape = RoundedCornerShape(if (active) 18.dp else 12.dp),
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
