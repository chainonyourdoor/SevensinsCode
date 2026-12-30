package com.sevensins.code.ui.terminal

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sevensins.code.data.TerminalSnapshotData
import com.sevensins.code.ui.theme.CodeColors
import com.sevensins.code.ui.theme.JetBrainsMonoFamily

@Composable
fun TerminalScreen(
    snapshot: TerminalSnapshotData,
    onBack: () -> Unit,
    onSendInput: (String) -> Unit,
    onRestart: () -> Unit,
    onStop: () -> Unit
) {
    var cmd by remember { mutableStateOf("") }
    val scroll = rememberScrollState()

    LaunchedEffect(snapshot.output.length) {
        scroll.animateScrollTo(scroll.maxValue)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CodeColors.Bg)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CodeColors.Surface)
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(36.dp)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = CodeColors.TextPrimary)
            }
            Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text(
                    text = "Linux PTY Terminal",
                    color = CodeColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp
                )
                Text(
                    text = (if (snapshot.running) "running" else "stopped") +
                        if (snapshot.cwd.isNotBlank()) " · ${snapshot.cwd}" else "",
                    color = if (snapshot.running) CodeColors.Success else CodeColors.TextMuted,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.5.sp
                )
            }
            IconButton(onClick = onRestart, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Restart shell", tint = CodeColors.TextSecondary, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onStop, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.Stop, contentDescription = "Stop shell", tint = CodeColors.Danger, modifier = Modifier.size(18.dp))
            }
        }
        HorizontalDivider(color = CodeColors.Border)

        // Output viewport
        SelectionContainer(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(CodeColors.Bg)
                .verticalScroll(scroll)
                .padding(10.dp)
        ) {
            Text(
                text = snapshot.output.ifBlank { "Connecting to Linux PTY…" },
                color = CodeColors.TextPrimary,
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.5.sp,
                lineHeight = 16.5.sp
            )
        }

        HorizontalDivider(color = CodeColors.Border)

        // Quick key bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CodeColors.SurfaceMuted)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 6.dp),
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
                    shape = RoundedCornerShape(6.dp),
                    color = CodeColors.SurfaceElevated,
                    border = BorderStroke(1.dp, CodeColors.Border)
                ) {
                    Text(
                        text = label,
                        color = CodeColors.TextSecondary,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }

        // Command input bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(CodeColors.Surface)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = cmd,
                onValueChange = { cmd = it },
                placeholder = { Text("Enter shell command…", color = CodeColors.TextMuted, fontFamily = JetBrainsMonoFamily, fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.weight(1f),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = CodeColors.Accent,
                    unfocusedBorderColor = CodeColors.Border,
                    focusedContainerColor = CodeColors.Bg,
                    unfocusedContainerColor = CodeColors.Bg,
                    focusedTextColor = CodeColors.TextPrimary,
                    unfocusedTextColor = CodeColors.TextPrimary
                )
            )
            Spacer(Modifier.width(6.dp))
            Surface(
                onClick = {
                    onSendInput(cmd + "\n")
                    cmd = ""
                },
                shape = RoundedCornerShape(10.dp),
                color = CodeColors.Accent
            ) {
                Icon(
                    imageVector = Icons.Rounded.ArrowUpward,
                    contentDescription = "Run",
                    tint = CodeColors.Bg,
                    modifier = Modifier.padding(10.dp).size(18.dp)
                )
            }
        }
    }
}
