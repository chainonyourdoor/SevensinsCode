package com.sevensins.code.ui.setup

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sevensins.code.data.AndroidStorageMode
import com.sevensins.code.data.DroidspacesContainer
import com.sevensins.code.data.DroidspacesStatus
import com.sevensins.code.ui.theme.CodeColors
import com.sevensins.code.ui.theme.JetBrainsMonoFamily

@Composable
fun ContainerSetupScreen(
    status: DroidspacesStatus,
    storageMode: AndroidStorageMode,
    daemonUrlOverride: String,
    onScan: () -> Unit,
    onSelectContainer: (String) -> Unit,
    onStorageModeChange: (AndroidStorageMode) -> Unit,
    onConnectContainer: (String) -> Unit,
    onConnectManual: (String, String) -> Unit
) {
    var showManual by remember { mutableStateOf(false) }
    var manualUrl by remember(daemonUrlOverride) { mutableStateOf(daemonUrlOverride.ifBlank { "http://127.0.0.1:8900" }) }
    var manualToken by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CodeColors.Bg)
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = CodeColors.AccentDim,
                    border = BorderStroke(1.dp, CodeColors.Accent.copy(alpha = 0.35f))
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Terminal,
                        contentDescription = null,
                        tint = CodeColors.Accent,
                        modifier = Modifier.padding(8.dp).size(20.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        text = "SevensinsCode",
                        color = CodeColors.TextPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Select any Droidspaces Linux container",
                        color = CodeColors.TextSecondary,
                        fontSize = 12.sp
                    )
                }
            }
            IconButton(onClick = onScan, enabled = !status.busy) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Rescan", tint = CodeColors.TextSecondary)
            }
        }

        Spacer(Modifier.height(14.dp))

        // Storage bind mode selector
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = CodeColors.Surface,
            border = BorderStroke(1.dp, CodeColors.Border)
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text(
                    text = "ANDROID STORAGE MOUNT (/mnt/android)",
                    color = CodeColors.TextMuted,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.5.sp
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        AndroidStorageMode.READ_ONLY to "Read-Only",
                        AndroidStorageMode.READ_WRITE to "Read-Write",
                        AndroidStorageMode.OFF to "Off"
                    ).forEach { (mode, label) ->
                        FilterChip(
                            selected = storageMode == mode,
                            onClick = { onStorageModeChange(mode) },
                            label = { Text(label, fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = CodeColors.AccentDim,
                                selectedLabelColor = CodeColors.Accent,
                                containerColor = CodeColors.SurfaceElevated,
                                labelColor = CodeColors.TextSecondary
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = storageMode == mode,
                                borderColor = CodeColors.Border,
                                selectedBorderColor = CodeColors.Accent.copy(alpha = 0.6f)
                            )
                        )
                    }
                }
            }
        }

        if (status.busy || status.statusMessage.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = CodeColors.SurfaceElevated,
                border = BorderStroke(1.dp, CodeColors.Border)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (status.busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = CodeColors.Accent
                        )
                        Spacer(Modifier.width(10.dp))
                    }
                    Text(
                        text = status.statusMessage.ifBlank { "Working…" },
                        color = CodeColors.TextSecondary,
                        fontSize = 12.5.sp
                    )
                }
            }
        }

        if (!status.error.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                color = CodeColors.DangerDim,
                border = BorderStroke(1.dp, CodeColors.Danger.copy(alpha = 0.5f))
            ) {
                Text(
                    text = status.error,
                    color = CodeColors.Danger,
                    fontSize = 12.5.sp,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 12.dp)
        ) {
            if (status.containers.isEmpty() && !status.busy) {
                item {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = CodeColors.Surface,
                        border = BorderStroke(1.dp, CodeColors.Border)
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = "No Droidspaces containers detected",
                                color = CodeColors.TextPrimary,
                                fontWeight = FontWeight.Medium,
                                fontSize = 14.sp
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Make sure root access is granted and at least one container exists in Droidspaces, or connect manually below.",
                                color = CodeColors.TextSecondary,
                                fontSize = 12.5.sp
                            )
                        }
                    }
                }
            }

            items(status.containers, key = { it.name }) { container ->
                ContainerCard(
                    container = container,
                    selected = container.name == status.selectedContainer,
                    onClick = { onSelectContainer(container.name) }
                )
            }

            item {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = if (showManual) "Hide manual daemon connection" else "Connect manually (URL + token)",
                    color = CodeColors.Accent,
                    fontSize = 12.5.sp,
                    modifier = Modifier
                        .clickable { showManual = !showManual }
                        .padding(vertical = 6.dp)
                )
                if (showManual) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = CodeColors.Surface,
                        border = BorderStroke(1.dp, CodeColors.Border)
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = manualUrl,
                                onValueChange = { manualUrl = it },
                                label = { Text("Daemon URL") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = CodeColors.Accent,
                                    unfocusedBorderColor = CodeColors.Border,
                                    focusedTextColor = CodeColors.TextPrimary,
                                    unfocusedTextColor = CodeColors.TextPrimary
                                )
                            )
                            OutlinedTextField(
                                value = manualToken,
                                onValueChange = { manualToken = it },
                                label = { Text("Bearer Token (/etc/sevensinscode/token)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = CodeColors.Accent,
                                    unfocusedBorderColor = CodeColors.Border,
                                    focusedTextColor = CodeColors.TextPrimary,
                                    unfocusedTextColor = CodeColors.TextPrimary
                                )
                            )
                            OutlinedButton(
                                onClick = { onConnectManual(manualUrl, manualToken) },
                                enabled = !status.busy && manualUrl.isNotBlank() && manualToken.isNotBlank(),
                                modifier = Modifier.fillMaxWidth(),
                                border = BorderStroke(1.dp, CodeColors.Accent)
                            ) {
                                Text("Connect Manually", color = CodeColors.Accent)
                            }
                        }
                    }
                }
            }
        }

        Button(
            onClick = { onConnectContainer(status.selectedContainer) },
            enabled = !status.busy && status.selectedContainer.isNotBlank(),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = CodeColors.Accent,
                contentColor = CodeColors.Bg
            )
        ) {
            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (status.selectedContainer.isNotBlank()) {
                    "Boot & Connect · ${status.selectedContainer}"
                } else {
                    "Select a Container"
                },
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun ContainerCard(
    container: DroidspacesContainer,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) CodeColors.SurfaceElevated else CodeColors.Surface,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) CodeColors.Accent else CodeColors.Border
        )
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Dns,
                contentDescription = null,
                tint = if (container.running) CodeColors.Success else CodeColors.TextMuted,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = container.name,
                        color = CodeColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.5.sp
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (container.running) CodeColors.Success else CodeColors.TextMuted)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (container.running) "running" else "stopped",
                        color = if (container.running) CodeColors.Success else CodeColors.TextMuted,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp
                    )
                }
                val meta = buildList {
                    if (container.os.isNotBlank()) add(container.os)
                    if (container.daemonPort != null) add("port ${container.daemonPort}") else add("auto-port 8900+")
                    if (container.storageMode != AndroidStorageMode.OFF) add("/mnt/android:${container.storageMode.wireName}")
                    if (container.natIp.isNotBlank()) add(container.natIp)
                }.joinToString(" · ")
                Spacer(Modifier.height(3.dp))
                Text(
                    text = meta,
                    color = CodeColors.TextSecondary,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp
                )
            }
        }
    }
}
