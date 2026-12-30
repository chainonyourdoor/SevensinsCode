package com.sevensins.code.ui.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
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
    onRestart: () -> Unit,
    onStop: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current
    var cmd by remember { mutableStateOf("") }
    val scroll = rememberScrollState()

    LaunchedEffect(snapshot.output.length) {
        scroll.animateScrollTo(scroll.maxValue)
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
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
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
            IconButton(onClick = onRestart) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Restart shell", tint = scheme.onSurfaceVariant)
            }
            IconButton(onClick = onStop) {
                Icon(Icons.Rounded.Stop, contentDescription = "Stop shell", tint = scheme.error)
            }
        }

        // Terminal viewport
        Surface(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            shape = RoundedCornerShape(20.dp),
            color = scheme.surfaceContainerLowest
        ) {
            SelectionContainer(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scroll)
                    .padding(14.dp)
            ) {
                Text(
                    text = snapshot.output.ifBlank { "Connecting to Linux PTY…" },
                    color = scheme.onSurface,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 12.sp,
                    lineHeight = 17.5.sp
                )
            }
        }

        // Quick-key bar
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
                "Tab" to "\t",
                "Esc" to "\u001b",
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
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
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
