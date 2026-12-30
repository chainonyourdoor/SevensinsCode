package com.sevensins.code.ui.git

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
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Difference
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Refresh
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
import com.sevensins.code.data.GitCommitItem
import com.sevensins.code.data.GitDiffData
import com.sevensins.code.data.GitStatusData
import com.sevensins.code.ui.chat.DiffPill
import com.sevensins.code.ui.chat.UnifiedDiffView
import com.sevensins.code.ui.theme.JetBrainsMonoFamily
import com.sevensins.code.ui.theme.LocalStatusColors
import com.sevensins.code.ui.theme.expressivePanelBorder

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GitHubSheet(
    gitStatus: GitStatusData,
    gitCommits: List<GitCommitItem>,
    selectedDiff: GitDiffData?,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
    onLoadDiff: (String) -> Unit,
    onClearDiff: () -> Unit,
    onCommitAll: (String) -> Unit,
    onPush: () -> Unit,
    onPull: () -> Unit,
    onCloneRepo: (url: String, dirName: String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current
    var tab by remember { mutableIntStateOf(0) }
    var commitMessage by remember { mutableStateOf("") }
    var cloneUrl by remember { mutableStateOf("") }
    var cloneDir by remember { mutableStateOf("") }

    LaunchedEffect(Unit) { onRefresh() }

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
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Git & GitHub",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurface
                        )
                        if (gitStatus.isGit && gitStatus.branch.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = scheme.primaryContainer
                            ) {
                                Text(
                                    text = gitStatus.branch,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = JetBrainsMonoFamily,
                                    color = scheme.onPrimaryContainer,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = if (gitStatus.isGit) gitStatus.root.ifBlank { "Git repository" } else "Current directory is not a Git repository",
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
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Changes (${gitStatus.files.size})") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("History") })
                Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("Clone") })
            }

            when (tab) {
                0 -> {
                    if (!gitStatus.isGit) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = scheme.surfaceContainer,
                            border = expressivePanelBorder(),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Open a Git repository workspace or switch to the Clone tab to clone a repo into /root/workspace.",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(onClick = onPull, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Pull")
                            }
                            FilledTonalButton(onClick = onPush, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Push")
                            }
                        }

                        if (selectedDiff != null) {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = scheme.surfaceContainer,
                                border = expressivePanelBorder(),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(Icons.Rounded.Difference, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = selectedDiff.path,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontFamily = JetBrainsMonoFamily,
                                            color = scheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        IconButton(onClick = onClearDiff, modifier = Modifier.size(28.dp)) {
                                            Icon(Icons.Rounded.Close, contentDescription = "Close diff", modifier = Modifier.size(16.dp))
                                        }
                                    }
                                    UnifiedDiffView(selectedDiff.diff.ifBlank { "No diff output." })
                                }
                            }
                        } else if (gitStatus.files.isEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = scheme.surfaceContainer,
                                border = expressivePanelBorder(),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Rounded.Check, contentDescription = null, tint = statusColors.success, modifier = Modifier.size(18.dp))
                                    Text("Working tree is clean.", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                                }
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                items(gitStatus.files, key = { it.path }) { file ->
                                    Surface(
                                        onClick = { onLoadDiff(file.path) },
                                        shape = RoundedCornerShape(14.dp),
                                        color = scheme.surfaceContainer,
                                        border = expressivePanelBorder(),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = scheme.surfaceContainerHighest
                                            ) {
                                                Text(
                                                    text = file.status.trim().ifBlank { "M" },
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontFamily = JetBrainsMonoFamily,
                                                    color = scheme.primary,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                            Text(
                                                text = file.path,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontFamily = JetBrainsMonoFamily,
                                                color = scheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f)
                                            )
                                            if (file.added > 0 || file.deleted > 0) {
                                                DiffPill(file.added, file.deleted)
                                            }
                                        }
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedTextField(
                                    value = commitMessage,
                                    onValueChange = { commitMessage = it },
                                    placeholder = { Text("Commit message…") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(16.dp),
                                    modifier = Modifier.weight(1f)
                                )
                                Button(
                                    onClick = {
                                        if (commitMessage.isNotBlank()) {
                                            onCommitAll(commitMessage.trim())
                                            commitMessage = ""
                                        }
                                    },
                                    enabled = commitMessage.isNotBlank()
                                ) {
                                    Text("Commit")
                                }
                            }
                        }
                    }
                }

                1 -> {
                    if (gitCommits.isEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = scheme.surfaceContainer,
                            border = expressivePanelBorder(),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "No commits found for this workspace.",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().heightIn(max = 340.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(gitCommits, key = { it.hash }) { commit ->
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = scheme.surfaceContainer,
                                    border = expressivePanelBorder(),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.Top,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.History,
                                            contentDescription = null,
                                            tint = scheme.primary,
                                            modifier = Modifier.size(18.dp).padding(top = 2.dp)
                                        )
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(
                                                text = commit.subject,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                                color = scheme.onSurface,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${commit.hash} · ${commit.author} · ${commit.relativeTime}",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontFamily = JetBrainsMonoFamily,
                                                color = scheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                2 -> {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = scheme.surfaceContainer,
                        border = expressivePanelBorder(),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Rounded.Code, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(18.dp))
                                Text("Clone repository into /root/workspace", style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
                            }
                            OutlinedTextField(
                                value = cloneUrl,
                                onValueChange = { cloneUrl = it },
                                label = { Text("Repository URL (https:// or git@...)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = cloneDir,
                                onValueChange = { cloneDir = it },
                                label = { Text("Folder name (optional)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(
                                onClick = {
                                    if (cloneUrl.isNotBlank()) {
                                        onCloneRepo(cloneUrl.trim(), cloneDir.trim())
                                        cloneUrl = ""
                                        cloneDir = ""
                                        onDismiss()
                                    }
                                },
                                enabled = cloneUrl.isNotBlank(),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Clone & open workspace")
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}
