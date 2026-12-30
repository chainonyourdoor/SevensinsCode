package com.sevensins.code.ui.workspace

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sevensins.code.data.DirListingData
import com.sevensins.code.data.SshHostData
import com.sevensins.code.ui.theme.JetBrainsMonoFamily
import com.sevensins.code.ui.theme.expressivePanelBorder

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceSwitcherSheet(
    currentCwd: String,
    workspaceProjects: DirListingData,
    sshHosts: List<SshHostData>,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
    onSwitchWorkspace: (String) -> Unit,
    onCreateWorkspace: (String) -> Unit,
    onUpsertSshHost: (name: String, host: String, port: Int, user: String, remotePath: String, identityFile: String) -> Unit,
    onDeleteSshHost: (String) -> Unit,
    onTestSshHost: (String) -> Unit,
    onOpenSshTerminal: (SshHostData) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var tab by remember { mutableIntStateOf(0) }
    var showCreateFolder by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }
    var showAddSsh by remember { mutableStateOf(false) }
    var sshName by remember { mutableStateOf("") }
    var sshHost by remember { mutableStateOf("") }
    var sshPort by remember { mutableStateOf("22") }
    var sshUser by remember { mutableStateOf("root") }
    var sshRemotePath by remember { mutableStateOf("") }
    var sshIdentityFile by remember { mutableStateOf("") }

    LaunchedEffect(Unit) { onRefresh() }

    val localDirs = remember(workspaceProjects) {
        workspaceProjects.entries.filter { it.isDir }.sortedBy { it.name.lowercase() }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = scheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Workspaces & SSH",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface
                    )
                    Text(
                        text = currentCwd.ifBlank { "/root/workspace" },
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMonoFamily,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = scheme.onSurfaceVariant)
                }
            }

            PrimaryTabRow(selectedTabIndex = tab, containerColor = scheme.surfaceContainerLow) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Local (${localDirs.size})") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("SSH Remotes (${sshHosts.size})") })
            }

            if (tab == 0) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = { showCreateFolder = true },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("New workspace")
                    }
                    OutlinedButton(
                        onClick = {
                            onSwitchWorkspace("/root/workspace")
                            onDismiss()
                        }
                    ) {
                        Text("Root")
                    }
                }

                if (localDirs.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = scheme.surfaceContainer,
                        border = expressivePanelBorder(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "No project folders in /root/workspace yet. Create one or clone a repository from Git & GitHub.",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(localDirs, key = { it.path }) { entry ->
                            val isActive = currentCwd.trimEnd('/') == entry.path.trimEnd('/')
                            Surface(
                                onClick = {
                                    onSwitchWorkspace(entry.path)
                                    onDismiss()
                                },
                                shape = RoundedCornerShape(18.dp),
                                color = if (isActive) scheme.secondaryContainer else scheme.surfaceContainer,
                                border = expressivePanelBorder(),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Icon(
                                        imageVector = if (isActive) Icons.Rounded.FolderOpen else Icons.Rounded.Folder,
                                        contentDescription = null,
                                        tint = if (isActive) scheme.primary else scheme.onSurfaceVariant,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = entry.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = scheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = entry.path,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = JetBrainsMonoFamily,
                                            color = scheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (isActive) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = "Active",
                                            tint = scheme.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                Button(
                    onClick = { showAddSsh = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add SSH remote host")
                }

                if (sshHosts.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = scheme.surfaceContainer,
                        border = expressivePanelBorder(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "No SSH hosts saved. Add a remote Linux server or VPS to test connectivity and launch interactive SSH inside the terminal.",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(sshHosts, key = { it.id }) { host ->
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = scheme.surfaceContainer,
                                border = expressivePanelBorder(),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Computer,
                                            contentDescription = null,
                                            tint = scheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = host.name.ifBlank { host.host },
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = scheme.onSurface
                                            )
                                            Text(
                                                text = "${host.user}@${host.host}:${host.port}" +
                                                    if (host.remotePath.isNotBlank()) " · ${host.remotePath}" else "",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontFamily = JetBrainsMonoFamily,
                                                color = scheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        IconButton(onClick = { onDeleteSshHost(host.id) }, modifier = Modifier.size(30.dp)) {
                                            Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = scheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedButton(
                                            onClick = { onTestSshHost(host.id) },
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Test")
                                        }
                                        FilledTonalButton(
                                            onClick = {
                                                onDismiss()
                                                onOpenSshTerminal(host)
                                            },
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(Icons.Rounded.Terminal, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Terminal")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }

    if (showCreateFolder) {
        AlertDialog(
            onDismissRequest = { showCreateFolder = false },
            title = { Text("Create workspace") },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    label = { Text("Folder name inside /root/workspace") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val clean = newFolderName.trim()
                    if (clean.isNotEmpty()) {
                        onCreateWorkspace(clean)
                        newFolderName = ""
                        showCreateFolder = false
                        onDismiss()
                    }
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateFolder = false }) { Text("Cancel") }
            }
        )
    }

    if (showAddSsh) {
        AlertDialog(
            onDismissRequest = { showAddSsh = false },
            title = { Text("Add SSH remote") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = sshName, onValueChange = { sshName = it }, label = { Text("Display name") }, singleLine = true)
                    OutlinedTextField(value = sshHost, onValueChange = { sshHost = it }, label = { Text("Host / IP") }, singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = sshUser,
                            onValueChange = { sshUser = it },
                            label = { Text("User") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = sshPort,
                            onValueChange = { sshPort = it.filter { ch -> ch.isDigit() } },
                            label = { Text("Port") },
                            singleLine = true,
                            modifier = Modifier.width(88.dp)
                        )
                    }
                    OutlinedTextField(value = sshRemotePath, onValueChange = { sshRemotePath = it }, label = { Text("Remote path (optional)") }, singleLine = true)
                    OutlinedTextField(value = sshIdentityFile, onValueChange = { sshIdentityFile = it }, label = { Text("Identity file path (optional)") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (sshHost.isNotBlank()) {
                        onUpsertSshHost(
                            sshName.trim().ifBlank { sshHost.trim() },
                            sshHost.trim(),
                            sshPort.toIntOrNull() ?: 22,
                            sshUser.trim().ifBlank { "root" },
                            sshRemotePath.trim(),
                            sshIdentityFile.trim()
                        )
                        sshName = ""; sshHost = ""; sshPort = "22"; sshUser = "root"; sshRemotePath = ""; sshIdentityFile = ""
                        showAddSsh = false
                    }
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showAddSsh = false }) { Text("Cancel") }
            }
        )
    }
}
