package com.sevensins.code.ui.drawer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Difference
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sevensins.code.data.SessionSummary
import com.sevensins.code.ui.theme.JetBrainsMonoFamily
import com.sevensins.code.ui.theme.LocalStatusColors
import com.sevensins.code.ui.theme.expressivePanelBorder

@Composable
fun SessionDrawerContent(
    sessions: List<SessionSummary>,
    activeSessionId: String?,
    pinnedIds: Set<String>,
    archivedIds: Set<String>,
    cwd: String,
    gitChangesCount: Int,
    containerName: String,
    daemonUrl: String,
    onNewSession: () -> Unit,
    onSelectSession: (String) -> Unit,
    onRenameSession: (String, String) -> Unit,
    onTogglePin: (String) -> Unit,
    onToggleArchive: (String) -> Unit,
    onDeleteSession: (String) -> Unit,
    onOpenTerminal: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenChanges: () -> Unit,
    onOpenAutomations: () -> Unit,
    onOpenProviders: () -> Unit,
    onOpenSettings: () -> Unit,
    onSwitchContainer: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current
    var search by remember { mutableStateOf("") }
    var showArchived by rememberSaveable { mutableStateOf(false) }
    var toolsOpen by rememberSaveable { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<SessionSummary?>(null) }
    var renameValue by remember { mutableStateOf("") }

    val filtered = remember(sessions, search, showArchived, archivedIds) {
        val base = if (search.isNotBlank()) {
            sessions.filter {
                it.title.contains(search.trim(), ignoreCase = true) ||
                    it.cwd.contains(search.trim(), ignoreCase = true)
            }
        } else if (showArchived) {
            sessions.filter { it.sessionId in archivedIds }
        } else {
            sessions.filterNot { it.sessionId in archivedIds }
        }
        base
    }
    val pinnedList = remember(filtered, pinnedIds, showArchived, search) {
        if (showArchived || search.isNotBlank()) emptyList()
        else filtered.filter { it.sessionId in pinnedIds }
    }
    val regularList = remember(filtered, pinnedIds, showArchived, search) {
        if (showArchived || search.isNotBlank()) filtered
        else filtered.filterNot { it.sessionId in pinnedIds }
    }
    val archivedCount = remember(sessions, archivedIds) { sessions.count { it.sessionId in archivedIds } }

    ModalDrawerSheet(
        drawerContainerColor = scheme.surfaceContainerLow,
        modifier = Modifier
            .width(320.dp)
            .fillMaxHeight()
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Top bar: Search pill + New Chat tonal button
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "SevensinsCode",
                        style = MaterialTheme.typography.titleLarge,
                        color = scheme.onSurface
                    )
                    FilledTonalButton(
                        onClick = onNewSession,
                        shape = CircleShape
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("New chat")
                    }
                }

                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Search chats…") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    trailingIcon = {
                        if (search.isNotEmpty()) {
                            IconButton(onClick = { search = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear", modifier = Modifier.size(18.dp))
                            }
                        }
                    },
                    singleLine = true,
                    shape = CircleShape,
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedContainerColor = scheme.surfaceContainerHigh,
                        focusedContainerColor = scheme.surfaceContainerHigh,
                        unfocusedBorderColor = Color.Transparent
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                if (archivedCount > 0 && search.isBlank()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Surface(
                            onClick = { showArchived = false },
                            shape = CircleShape,
                            color = if (!showArchived) scheme.secondaryContainer else scheme.surfaceContainer
                        ) {
                            Text(
                                text = "Chats",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (!showArchived) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                        Surface(
                            onClick = { showArchived = true },
                            shape = CircleShape,
                            color = if (showArchived) scheme.secondaryContainer else scheme.surfaceContainer
                        ) {
                            Text(
                                text = "Archived ($archivedCount)",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (showArchived) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }

            // Session list
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (pinnedList.isNotEmpty()) {
                    item(key = "hdr_pinned") {
                        Text(
                            text = "Pinned",
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.primary,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    items(pinnedList, key = { "pin_${it.sessionId}" }) { session ->
                        SidebarSessionRow(
                            session = session,
                            selected = session.sessionId == activeSessionId,
                            pinned = true,
                            archived = session.sessionId in archivedIds,
                            onSelect = { onSelectSession(session.sessionId) },
                            onRename = { renameTarget = session; renameValue = session.title },
                            onTogglePin = { onTogglePin(session.sessionId) },
                            onToggleArchive = { onToggleArchive(session.sessionId) },
                            onDelete = { onDeleteSession(session.sessionId) }
                        )
                    }
                }

                if (regularList.isNotEmpty()) {
                    item(key = "hdr_recent") {
                        Text(
                            text = if (showArchived) "Archived" else "Recent",
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                    items(regularList, key = { it.sessionId }) { session ->
                        SidebarSessionRow(
                            session = session,
                            selected = session.sessionId == activeSessionId,
                            pinned = session.sessionId in pinnedIds,
                            archived = session.sessionId in archivedIds,
                            onSelect = { onSelectSession(session.sessionId) },
                            onRename = { renameTarget = session; renameValue = session.title },
                            onTogglePin = { onTogglePin(session.sessionId) },
                            onToggleArchive = { onToggleArchive(session.sessionId) },
                            onDelete = { onDeleteSession(session.sessionId) }
                        )
                    }
                }
            }

            // Collapsible Tools drawer panel + Bottom Controls
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val chevronTurn by animateFloatAsState(
                    targetValue = if (toolsOpen) 180f else 0f,
                    animationSpec = spring(0.65f, 500f),
                    label = "toolsChevron"
                )
                val panelShape = RoundedCornerShape(if (toolsOpen) 26.dp else 22.dp)
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = panelShape,
                    color = scheme.surfaceContainer,
                    border = expressivePanelBorder()
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { toolsOpen = !toolsOpen }
                                .heightIn(min = 52.dp)
                                .padding(start = 10.dp, end = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(scheme.primaryContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Widgets, null, Modifier.size(18.dp), tint = scheme.onPrimaryContainer)
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Tools", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = scheme.onSurface)
                                Text(
                                    text = if (gitChangesCount > 0) "$gitChangesCount file change(s)" else cwd.ifBlank { "/root/workspace" },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = scheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = null,
                                tint = scheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = chevronTurn }
                            )
                        }

                        AnimatedVisibility(
                            visible = toolsOpen,
                            enter = expandVertically(spring(0.75f, 420f)) + fadeIn(tween(180)),
                            exit = shrinkVertically(spring(0.9f, 700f)) + fadeOut(tween(120))
                        ) {
                            Column(
                                modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    SidebarToolTile("Terminal", Icons.Rounded.Terminal, Modifier.weight(1f), onOpenTerminal)
                                    SidebarToolTile(
                                        if (gitChangesCount > 0) "Changes ($gitChangesCount)" else "Changes",
                                        Icons.Rounded.Difference,
                                        Modifier.weight(1f),
                                        onOpenChanges
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    SidebarToolTile("Scheduled", Icons.Rounded.Schedule, Modifier.weight(1f), onOpenAutomations)
                                    SidebarToolTile("Models", Icons.Rounded.Tune, Modifier.weight(1f), onOpenProviders)
                                }
                                SidebarToolTile(
                                    title = "Workspace files",
                                    icon = Icons.Rounded.FolderOpen,
                                    modifier = Modifier.fillMaxWidth(),
                                    subtitle = cwd.ifBlank { "/root/workspace" },
                                    onClick = onOpenFiles
                                )
                            }
                        }
                    }
                }

                // Bottom Footer Row: Container Status Pill + Settings button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        onClick = onSwitchContainer,
                        shape = RoundedCornerShape(20.dp),
                        color = scheme.surfaceContainerHigh,
                        modifier = Modifier.weight(1f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.Dns, null, tint = statusColors.success, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = containerName.ifBlank { "Linux Container" },
                                    style = MaterialTheme.typography.labelLarge,
                                    color = scheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = daemonUrl.substringAfter("://").ifBlank { "Switch container" },
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = JetBrainsMonoFamily,
                                    color = scheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    Surface(
                        onClick = onOpenSettings,
                        shape = RoundedCornerShape(20.dp),
                        color = scheme.surfaceContainerHigh
                    ) {
                        Box(modifier = Modifier.padding(12.dp), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Settings, contentDescription = "Settings", tint = scheme.onSurface, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }

    if (renameTarget != null) {
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename chat") },
            text = {
                OutlinedTextField(
                    value = renameValue,
                    onValueChange = { renameValue = it },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val t = renameTarget
                    if (t != null && renameValue.isNotBlank()) onRenameSession(t.sessionId, renameValue.trim())
                    renameTarget = null
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SidebarSessionRow(
    session: SessionSummary,
    selected: Boolean,
    pinned: Boolean,
    archived: Boolean,
    onSelect: () -> Unit,
    onRename: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleArchive: () -> Unit,
    onDelete: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var menuOpen by remember { mutableStateOf(false) }

    Surface(
        onClick = onSelect,
        shape = RoundedCornerShape(18.dp),
        color = if (selected) scheme.secondaryContainer else Color.Transparent,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = session.title.ifBlank { "Untitled chat" },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (selected) scheme.onSecondaryContainer else scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (session.cwd.isNotBlank()) {
                    Text(
                        text = session.cwd,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMonoFamily,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Box {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = "Chat actions", tint = scheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Rename") },
                        leadingIcon = { Icon(Icons.Rounded.Edit, null, Modifier.size(18.dp)) },
                        onClick = { menuOpen = false; onRename() }
                    )
                    DropdownMenuItem(
                        text = { Text(if (pinned) "Unpin" else "Pin") },
                        leadingIcon = { Icon(Icons.Rounded.PushPin, null, Modifier.size(18.dp)) },
                        onClick = { menuOpen = false; onTogglePin() }
                    )
                    DropdownMenuItem(
                        text = { Text(if (archived) "Unarchive" else "Archive") },
                        leadingIcon = { Icon(Icons.Rounded.Archive, null, Modifier.size(18.dp)) },
                        onClick = { menuOpen = false; onToggleArchive() }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete", color = scheme.error) },
                        leadingIcon = { Icon(Icons.Rounded.Delete, null, Modifier.size(18.dp), tint = scheme.error) },
                        onClick = { menuOpen = false; onDelete() }
                    )
                }
            }
        }
    }
}

@Composable
private fun SidebarToolTile(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = scheme.surfaceContainerHigh,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(icon, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(18.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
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
