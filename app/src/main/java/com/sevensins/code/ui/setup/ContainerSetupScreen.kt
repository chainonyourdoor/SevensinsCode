package com.sevensins.code.ui.setup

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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import com.sevensins.code.ui.theme.ExpressiveCard
import com.sevensins.code.ui.theme.ExpressiveSectionLabel
import com.sevensins.code.ui.theme.ExpressiveSegment
import com.sevensins.code.ui.theme.JetBrainsMonoFamily
import com.sevensins.code.ui.theme.LocalStatusColors
import com.sevensins.code.ui.theme.SettingsSegmentGap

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
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current
    var showManual by remember { mutableStateOf(false) }
    var manualUrl by remember(daemonUrlOverride) { mutableStateOf(daemonUrlOverride.ifBlank { "http://127.0.0.1:8900" }) }
    var manualToken by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.surface)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(scheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Terminal, contentDescription = null, tint = scheme.onPrimaryContainer, modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("SevensinsCode", style = MaterialTheme.typography.titleLarge, color = scheme.onSurface)
                    Text("Choose a Droidspaces Linux container", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                }
            }
            IconButton(onClick = onScan, enabled = !status.busy) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Rescan", tint = scheme.onSurfaceVariant)
            }
        }

        Spacer(Modifier.height(16.dp))

        ExpressiveCard {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Android storage mount (/mnt/android)", style = MaterialTheme.typography.labelLarge, color = scheme.primary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        AndroidStorageMode.READ_ONLY to "Read-Only",
                        AndroidStorageMode.READ_WRITE to "Read-Write",
                        AndroidStorageMode.OFF to "Off"
                    ).forEach { (mode, label) ->
                        FilterChip(
                            selected = storageMode == mode,
                            onClick = { onStorageModeChange(mode) },
                            label = { Text(label) }
                        )
                    }
                }
            }
        }

        if (status.busy || status.statusMessage.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = scheme.surfaceContainerHigh
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (status.busy) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(10.dp))
                    }
                    Text(status.statusMessage.ifBlank { "Working…" }, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                }
            }
        }

        if (!status.error.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = scheme.errorContainer
            ) {
                Text(
                    text = status.error,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onErrorContainer,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        ExpressiveSectionLabel("Linux Containers")

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap),
            contentPadding = PaddingValues(bottom = 14.dp)
        ) {
            if (status.containers.isEmpty() && !status.busy) {
                item {
                    ExpressiveCard {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("No Droidspaces containers found", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Grant root access or create a container in Droidspaces, or connect manually below.",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            itemsIndexed(status.containers, key = { _, c -> c.name }) { idx, container ->
                ExpressiveSegment(
                    index = idx,
                    count = status.containers.size,
                    selected = container.name == status.selectedContainer,
                    onClick = { onSelectContainer(container.name) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Rounded.Dns,
                            contentDescription = null,
                            tint = if (container.running) statusColors.success else scheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(container.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.width(8.dp))
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(if (container.running) statusColors.success else scheme.outline)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    if (container.running) "running" else "stopped",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.sp,
                                    color = if (container.running) statusColors.success else scheme.onSurfaceVariant
                                )
                            }
                            val meta = buildList {
                                if (container.os.isNotBlank()) add(container.os)
                                if (container.daemonPort != null) add("port ${container.daemonPort}") else add("auto-port 8900+")
                                if (container.storageMode != AndroidStorageMode.OFF) add("/mnt/android:${container.storageMode.wireName}")
                            }.joinToString(" · ")
                            Text(meta, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = scheme.onSurfaceVariant)
                        }
                    }
                }
            }

            item {
                Spacer(Modifier.height(10.dp))
                Text(
                    text = if (showManual) "Hide manual connection" else "Connect manually (URL + token)",
                    style = MaterialTheme.typography.labelLarge,
                    color = scheme.primary,
                    modifier = Modifier.clickable { showManual = !showManual }.padding(vertical = 6.dp, horizontal = 8.dp)
                )
                if (showManual) {
                    ExpressiveCard {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(value = manualUrl, onValueChange = { manualUrl = it }, label = { Text("Daemon URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedTextField(value = manualToken, onValueChange = { manualToken = it }, label = { Text("Bearer Token (/etc/sevensinscode/token)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            OutlinedButton(
                                onClick = { onConnectManual(manualUrl, manualToken) },
                                enabled = !status.busy && manualUrl.isNotBlank() && manualToken.isNotBlank(),
                                modifier = Modifier.fillMaxWidth(),
                                shape = CircleShape
                            ) { Text("Connect manually") }
                        }
                    }
                }
            }
        }

        Button(
            onClick = { onConnectContainer(status.selectedContainer) },
            enabled = !status.busy && status.selectedContainer.isNotBlank(),
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = CircleShape
        ) {
            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                if (status.selectedContainer.isNotBlank()) "Boot & Connect · ${status.selectedContainer}" else "Select a container",
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
