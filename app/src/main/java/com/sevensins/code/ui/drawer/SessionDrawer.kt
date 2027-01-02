package com.sevensins.code.ui.drawer

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Difference
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.QueryStats
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Unarchive
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sevensins.code.R
import com.sevensins.code.data.SavedAnswerItem
import com.sevensins.code.data.SessionSummary
import com.sevensins.code.ui.theme.ExpressiveSegment
import com.sevensins.code.ui.theme.ExpressiveStatusPill
import com.sevensins.code.ui.theme.FormTextField
import com.sevensins.code.ui.theme.JetBrainsMonoFamily
import com.sevensins.code.ui.theme.LocalStatusColors
import com.sevensins.code.ui.theme.SettingsSegmentGap

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun SessionDrawerContent(
    drawerOpen: Boolean,
    sessions: List<SessionSummary>,
    activeSessionId: String?,
    connected: Boolean,
    connecting: Boolean,
    pinnedIds: Set<String>,
    archivedIds: Set<String>,
    savedAnswers: List<SavedAnswerItem>,
    cwd: String,
    gitChangesCount: Int,
    containerName: String,
    daemonUrl: String,
    onNewSession: () -> Unit,
    onRefreshSessions: () -> Unit,
    onSelectSession: (String) -> Unit,
    onRenameSession: (String, String) -> Unit,
    onTogglePin: (String) -> Unit,
    onToggleArchive: (String) -> Unit,
    onDeleteSession: (String) -> Unit,
    onDeleteSavedAnswer: (String) -> Unit,
    onOpenTerminal: () -> Unit,
    onOpenBuildTest: () -> Unit,
    onOpenStats: () -> Unit,
    onOpenFiles: () -> Unit,
    onOpenWorkspaces: () -> Unit,
    onOpenGit: () -> Unit,
    onOpenChanges: () -> Unit,
    onOpenAutomations: () -> Unit,
    onOpenSettings: () -> Unit,
    onSwitchContainer: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var search by remember { mutableStateOf("") }
    var isSearchEditing by remember { mutableStateOf(false) }
    val searchFocusRequester = remember { FocusRequester() }
    // 0 = Chats, 1 = Saved, 2 = Archived
    var viewTab by rememberSaveable { mutableIntStateOf(0) }
    var toolsOpen by rememberSaveable { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<SessionSummary?>(null) }
    var renameValue by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<SessionSummary?>(null) }
    var selectedSessionIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmBatchDelete by remember { mutableStateOf(false) }

    // Prevent keyboard from auto-opening when drawer opens or closes; clear selection on close
    LaunchedEffect(drawerOpen) {
        if (!drawerOpen) {
            isSearchEditing = false
            selectedSessionIds = emptySet()
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        } else {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
    }

    LaunchedEffect(viewTab, search) {
        selectedSessionIds = emptySet()
    }

    LaunchedEffect(isSearchEditing) {
        if (isSearchEditing) {
            runCatching { searchFocusRequester.requestFocus() }
            keyboardController?.show()
        }
    }

    val visibleSessions = remember(sessions, search, viewTab, pinnedIds, archivedIds) {
        val base = if (search.isNotBlank()) {
            val q = search.trim()
            sessions.filter {
                it.title.contains(q, ignoreCase = true) ||
                    it.cwd.contains(q, ignoreCase = true)
            }
        } else if (viewTab == 2) {
            sessions.filter { it.sessionId in archivedIds }
        } else {
            sessions.filterNot { it.sessionId in archivedIds }
        }
        val (pinned, rest) = base.partition { it.sessionId in pinnedIds }
        pinned + rest
    }
    val archivedCount = remember(sessions, archivedIds) { sessions.count { it.sessionId in archivedIds } }

    ModalDrawerSheet(
        drawerContainerColor = scheme.surfaceContainerLow,
        modifier = Modifier.width(316.dp).fillMaxHeight()
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Brand Header + Full-width New Chat CTA + Tap-to-Edit Search Pill
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(scheme.primaryContainer),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_launcher_monochrome),
                            contentDescription = "SevensinsCode",
                            tint = scheme.onPrimaryContainer,
                            modifier = Modifier
                                .size(30.dp)
                                .graphicsLayer {
                                    scaleX = 1.45f
                                    scaleY = 1.45f
                                }
                        )
                    }
                    Text(
                        text = "SevensinsCode",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    val isLive = connected || connecting
                    ExpressiveStatusPill(
                        text = if (isLive) "LIVE" else "OFFLINE",
                        contentColor = if (isLive) scheme.onPrimaryContainer else scheme.onErrorContainer,
                        containerColor = if (isLive) scheme.primaryContainer else scheme.errorContainer
                    )
                }

                Button(
                    onClick = onNewSession,
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("New chat", fontWeight = FontWeight.SemiBold)
                }

                // Tap-to-edit search bar (never auto-focuses or auto-opens keyboard on drawer open)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .clip(CircleShape)
                        .background(scheme.surfaceContainerHigh)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { isSearchEditing = true }
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (isSearchEditing) {
                            if (search.isEmpty()) {
                                Text(
                                    text = "Search chats…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = scheme.onSurfaceVariant
                                )
                            }
                            BasicTextField(
                                value = search,
                                onValueChange = { search = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = scheme.onSurface),
                                cursorBrush = SolidColor(scheme.primary),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(searchFocusRequester)
                            )
                        } else {
                            Text(
                                text = search.ifBlank { "Search chats…" },
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (search.isBlank()) scheme.onSurfaceVariant else scheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (search.isNotEmpty() || isSearchEditing) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Clear search",
                            tint = scheme.onSurfaceVariant,
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .clickable {
                                    search = ""
                                    isSearchEditing = false
                                    focusManager.clearFocus(force = true)
                                    keyboardController?.hide()
                                }
                        )
                    }
                }
            }

            // Rounded Chat Container Card (matches Tools style with inverted surfaces + swipeable Chat <-> Archived header)
            val isSelecting = selectedSessionIds.isNotEmpty()
            val singleSelectedSession = remember(selectedSessionIds, visibleSessions) {
                if (selectedSessionIds.size == 1) {
                    val onlyId = selectedSessionIds.first()
                    visibleSessions.firstOrNull { it.sessionId == onlyId }
                } else null
            }
            val inArchivedTab = viewTab == 2 && search.isBlank()
            val availableTabs = remember(savedAnswers.size) {
                if (savedAnswers.isNotEmpty()) listOf(0, 2, 1) else listOf(0, 2)
            }
            val switchHeaderTab: (Int) -> Unit = { delta ->
                val idx = availableTabs.indexOf(viewTab).let { if (it < 0) 0 else it }
                val nextIdx = (idx + delta).mod(availableTabs.size)
                viewTab = availableTabs[nextIdx]
            }

            Surface(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp),
                shape = RoundedCornerShape(24.dp),
                color = scheme.surfaceContainerHigh
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Header inside Chat card: swipe or tap title to switch Chat <-> Archived (and Saved)
                    var headerDragAccum by remember { mutableStateOf(0f) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .then(
                                if (!isSelecting && search.isBlank()) {
                                    Modifier
                                        .pointerInput(availableTabs, viewTab) {
                                            detectHorizontalDragGestures(
                                                onDragStart = { headerDragAccum = 0f },
                                                onHorizontalDrag = { _, dragAmount ->
                                                    headerDragAccum += dragAmount
                                                },
                                                onDragEnd = {
                                                    if (headerDragAccum <= -36f) {
                                                        switchHeaderTab(1)
                                                    } else if (headerDragAccum >= 36f) {
                                                        switchHeaderTab(-1)
                                                    }
                                                    headerDragAccum = 0f
                                                }
                                            )
                                        }
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null
                                        ) { switchHeaderTab(1) }
                                } else Modifier
                            )
                            .padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        if (isSelecting) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    onClick = { selectedSessionIds = emptySet() },
                                    shape = CircleShape,
                                    color = scheme.surfaceContainerLow,
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Clear selection",
                                            tint = scheme.onSurface,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = "${selectedSessionIds.size} selected",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = scheme.primary
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                if (singleSelectedSession != null) {
                                    Surface(
                                        onClick = {
                                            renameTarget = singleSelectedSession
                                            renameValue = singleSelectedSession.title
                                            selectedSessionIds = emptySet()
                                        },
                                        shape = CircleShape,
                                        color = scheme.surfaceContainerLow,
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Rounded.Edit,
                                                contentDescription = "Rename chat",
                                                tint = scheme.onSurface,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                                Surface(
                                    onClick = {
                                        val ids = selectedSessionIds.toList()
                                        selectedSessionIds = emptySet()
                                        ids.forEach { onToggleArchive(it) }
                                    },
                                    shape = CircleShape,
                                    color = scheme.surfaceContainerLow,
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = if (inArchivedTab) Icons.Rounded.Unarchive else Icons.Rounded.Archive,
                                            contentDescription = if (inArchivedTab) "Unarchive selected" else "Archive selected",
                                            tint = scheme.primary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                Surface(
                                    onClick = {
                                        if (selectedSessionIds.size > 1) {
                                            confirmBatchDelete = true
                                        } else {
                                            val ids = selectedSessionIds.toList()
                                            selectedSessionIds = emptySet()
                                            ids.forEach { onDeleteSession(it) }
                                        }
                                    },
                                    shape = CircleShape,
                                    color = scheme.errorContainer,
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Rounded.Delete,
                                            contentDescription = "Delete selected",
                                            tint = scheme.onErrorContainer,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        } else {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(scheme.surfaceContainerLow),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = when {
                                            viewTab == 1 && search.isBlank() -> Icons.Rounded.Bookmark
                                            viewTab == 2 && search.isBlank() -> Icons.Rounded.Archive
                                            else -> Icons.Rounded.ChatBubbleOutline
                                        },
                                        contentDescription = null,
                                        tint = scheme.primary,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    AnimatedContent(
                                        targetState = when {
                                            viewTab == 1 && search.isBlank() -> "Saved"
                                            viewTab == 2 && search.isBlank() -> if (archivedCount > 0) "Archived ($archivedCount)" else "Archived"
                                            else -> "Chat"
                                        },
                                        transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(120)) },
                                        label = "drawerChatHeaderTitle"
                                    ) { titleText ->
                                        Text(
                                            text = titleText,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = scheme.onSurface,
                                            maxLines = 1
                                        )
                                    }
                                    if (search.isBlank()) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            availableTabs.forEach { tabId ->
                                                val selectedDot = tabId == viewTab
                                                Box(
                                                    modifier = Modifier
                                                        .height(4.dp)
                                                        .width(if (selectedDot) 14.dp else 5.dp)
                                                        .clip(CircleShape)
                                                        .background(
                                                            if (selectedDot) scheme.primary else scheme.onSurfaceVariant.copy(alpha = 0.35f)
                                                        )
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            Surface(
                                onClick = onRefreshSessions,
                                shape = CircleShape,
                                color = scheme.surfaceContainerLow,
                                modifier = Modifier.size(34.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = "Refresh chats",
                                        tint = scheme.onSurfaceVariant,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Inner Chat / Saved List
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(start = 10.dp, end = 10.dp, bottom = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(if (viewTab == 1 && search.isBlank()) SettingsSegmentGap else 5.dp)
                    ) {
                        if (viewTab == 1 && search.isBlank()) {
                            itemsIndexed(savedAnswers, key = { _, it -> it.id }) { idx, item ->
                                ExpressiveSegment(index = idx, count = savedAnswers.size) {
                                    Row(
                                        modifier = Modifier
                                            .background(scheme.surfaceContainerLow)
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Icon(Icons.Rounded.Bookmark, null, tint = scheme.primary, modifier = Modifier.size(16.dp).padding(top = 2.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Column(
                                            modifier = Modifier.weight(1f).clickable {
                                                if (item.sessionId.isNotBlank()) onSelectSession(item.sessionId)
                                            }
                                        ) {
                                            Text(item.sessionTitle, style = MaterialTheme.typography.labelMedium, color = scheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(item.content, style = MaterialTheme.typography.bodySmall, color = scheme.onSurface, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                        }
                                        IconButton(onClick = { onDeleteSavedAnswer(item.id) }, modifier = Modifier.size(28.dp)) {
                                            Icon(Icons.Rounded.Delete, contentDescription = "Remove", tint = scheme.onSurfaceVariant, modifier = Modifier.size(15.dp))
                                        }
                                    }
                                }
                            }
                        } else {
                            if (visibleSessions.isEmpty()) {
                                item(key = "empty_chats") {
                                    Text(
                                        text = if (inArchivedTab) "No archived chats" else "No chats yet",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = scheme.onSurfaceVariant,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 14.dp)
                                    )
                                }
                            } else {
                                itemsIndexed(visibleSessions, key = { _, it -> it.sessionId }) { _, session ->
                                    val isChecked = session.sessionId in selectedSessionIds
                                    val toggleChecked = {
                                        selectedSessionIds = if (isChecked) {
                                            selectedSessionIds - session.sessionId
                                        } else {
                                            selectedSessionIds + session.sessionId
                                        }
                                    }
                                    SidebarSessionPillRow(
                                        session = session,
                                        active = session.sessionId == activeSessionId,
                                        pinned = session.sessionId in pinnedIds,
                                        archived = session.sessionId in archivedIds,
                                        selecting = isSelecting,
                                        checked = isChecked,
                                        onSelect = {
                                            if (isSelecting) toggleChecked() else onSelectSession(session.sessionId)
                                        },
                                        onLongPress = toggleChecked,
                                        onToggleArchive = { onToggleArchive(session.sessionId) },
                                        onRequestDelete = { deleteTarget = session }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Bottom Tools Panel (inverted surfaces: elevated card + recessed 2D segmented grid, no workspace subtitle)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val chevronTurn by animateFloatAsState(
                    targetValue = if (toolsOpen) 180f else 0f,
                    animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                    label = "toolsChevron"
                )
                val toolsCornerRadius by animateDpAsState(
                    targetValue = if (toolsOpen) 22.dp else 26.dp,
                    animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                    label = "toolsCornerRadius"
                )
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(toolsCornerRadius),
                    color = scheme.surfaceContainerHigh
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { toolsOpen = !toolsOpen }
                                .heightIn(min = 52.dp)
                                .padding(start = 10.dp, end = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(scheme.primaryContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Widgets, null, Modifier.size(18.dp), tint = scheme.onPrimaryContainer)
                            }
                            Text(
                                text = "Tools",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowUp,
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
                            val outer = 16.dp
                            val inner = 4.dp
                            val gridGap = 3.dp
                            Column(
                                modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 2.dp, bottom = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(gridGap)
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(gridGap)) {
                                    SidebarToolSegmentTile(
                                        title = "Terminal",
                                        icon = Icons.Rounded.Terminal,
                                        shape = RoundedCornerShape(topStart = outer, topEnd = inner, bottomStart = inner, bottomEnd = inner),
                                        modifier = Modifier.weight(1f),
                                        onClick = onOpenTerminal
                                    )
                                    SidebarToolSegmentTile(
                                        title = "Build & test",
                                        icon = Icons.Rounded.Build,
                                        shape = RoundedCornerShape(topStart = inner, topEnd = outer, bottomStart = inner, bottomEnd = inner),
                                        modifier = Modifier.weight(1f),
                                        onClick = onOpenBuildTest
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(gridGap)) {
                                    SidebarToolSegmentTile(
                                        title = "Scheduled",
                                        icon = Icons.Rounded.Schedule,
                                        shape = RoundedCornerShape(inner),
                                        modifier = Modifier.weight(1f),
                                        onClick = onOpenAutomations
                                    )
                                    SidebarToolSegmentTile(
                                        title = if (gitChangesCount > 0) "Changes ($gitChangesCount)" else "Changes",
                                        icon = Icons.Rounded.Difference,
                                        shape = RoundedCornerShape(inner),
                                        modifier = Modifier.weight(1f),
                                        onClick = onOpenChanges
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(gridGap)) {
                                    SidebarToolSegmentTile(
                                        title = "Usage stats",
                                        icon = Icons.Rounded.QueryStats,
                                        shape = RoundedCornerShape(inner),
                                        modifier = Modifier.weight(1f),
                                        onClick = onOpenStats
                                    )
                                    SidebarToolSegmentTile(
                                        title = "Git & GitHub",
                                        icon = Icons.Rounded.Code,
                                        shape = RoundedCornerShape(inner),
                                        modifier = Modifier.weight(1f),
                                        onClick = onOpenGit
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(gridGap)) {
                                    SidebarToolSegmentTile(
                                        title = "Workspaces",
                                        icon = Icons.Rounded.Computer,
                                        shape = RoundedCornerShape(topStart = inner, topEnd = inner, bottomStart = outer, bottomEnd = inner),
                                        modifier = Modifier.weight(1f),
                                        onClick = onOpenWorkspaces
                                    )
                                    SidebarToolSegmentTile(
                                        title = "Files",
                                        icon = Icons.Rounded.FolderOpen,
                                        shape = RoundedCornerShape(topStart = inner, topEnd = inner, bottomStart = inner, bottomEnd = outer),
                                        modifier = Modifier.weight(1f),
                                        onClick = onOpenFiles
                                    )
                                }
                            }
                        }
                    }
                }

                // Symmetrically aligned Container pill + Settings circle (matched 52dp height)
                Row(
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        onClick = onSwitchContainer,
                        shape = CircleShape,
                        color = scheme.surfaceContainerHigh,
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    ) {
                        Row(
                            modifier = Modifier.fillMaxHeight().padding(start = 8.dp, end = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(statusColors.success.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Dns, null, tint = statusColors.success, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(10.dp))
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
                        shape = CircleShape,
                        color = scheme.surfaceContainerHigh,
                        modifier = Modifier.size(52.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Settings, contentDescription = "Settings", tint = scheme.onSurface, modifier = Modifier.size(21.dp))
                        }
                    }
                }
            }
        }
    }

    if (deleteTarget != null) {
        val target = deleteTarget!!
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete chat?") },
            text = { Text("\"${target.title.ifBlank { "Untitled chat" }}\" will be removed permanently.") },
            confirmButton = {
                TextButton(onClick = {
                    deleteTarget = null
                    onDeleteSession(target.sessionId)
                }) { Text("Delete", color = scheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Cancel") }
            }
        )
    }

    if (confirmBatchDelete) {
        AlertDialog(
            onDismissRequest = { confirmBatchDelete = false },
            title = { Text("Delete ${selectedSessionIds.size} chats?") },
            text = { Text("Selected chat sessions will be removed permanently.") },
            confirmButton = {
                TextButton(onClick = {
                    val ids = selectedSessionIds.toList()
                    selectedSessionIds = emptySet()
                    confirmBatchDelete = false
                    ids.forEach { onDeleteSession(it) }
                }) { Text("Delete", color = scheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmBatchDelete = false }) { Text("Cancel") }
            }
        )
    }

    if (renameTarget != null) {
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename chat") },
            text = { FormTextField(value = renameValue, placeholder = "Chat title") { renameValue = it } },
            confirmButton = {
                TextButton(onClick = {
                    val t = renameTarget
                    if (t != null && renameValue.isNotBlank()) onRenameSession(t.sessionId, renameValue.trim())
                    renameTarget = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun SidebarSessionPillRow(
    session: SessionSummary,
    active: Boolean,
    pinned: Boolean,
    archived: Boolean,
    selecting: Boolean,
    checked: Boolean,
    onSelect: () -> Unit,
    onLongPress: () -> Unit,
    onToggleArchive: () -> Unit,
    onRequestDelete: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val dismissState = rememberSwipeToDismissBoxState()

    LaunchedEffect(dismissState.currentValue) {
        when (dismissState.currentValue) {
            SwipeToDismissBoxValue.StartToEnd -> {
                onToggleArchive()
                dismissState.snapTo(SwipeToDismissBoxValue.Settled)
            }
            SwipeToDismissBoxValue.EndToStart -> {
                dismissState.snapTo(SwipeToDismissBoxValue.Settled)
                onRequestDelete()
            }
            SwipeToDismissBoxValue.Settled -> Unit
        }
    }

    val containerColor = when {
        checked -> scheme.primaryContainer
        active -> scheme.secondaryContainer
        else -> scheme.surfaceContainerLow
    }
    val titleColor = when {
        checked -> scheme.onPrimaryContainer
        active -> scheme.onSecondaryContainer
        else -> scheme.onSurface
    }
    val rowShape = if (active && session.cwd.isNotBlank()) RoundedCornerShape(18.dp) else CircleShape

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = !selecting,
        enableDismissFromEndToStart = !selecting,
        backgroundContent = {
            val dir = dismissState.dismissDirection
            when (dir) {
                SwipeToDismissBoxValue.StartToEnd -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(rowShape)
                            .background(scheme.secondaryContainer)
                            .padding(horizontal = 18.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = if (archived) Icons.Rounded.Unarchive else Icons.Rounded.Archive,
                                contentDescription = if (archived) "Unarchive" else "Archive",
                                tint = scheme.onSecondaryContainer,
                                modifier = Modifier.size(17.dp)
                            )
                            Text(
                                text = if (archived) "Unarchive" else "Archive",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.onSecondaryContainer
                            )
                        }
                    }
                }
                SwipeToDismissBoxValue.EndToStart -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(rowShape)
                            .background(scheme.errorContainer)
                            .padding(horizontal = 18.dp),
                        contentAlignment = Alignment.CenterEnd
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Delete",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.onErrorContainer
                            )
                            Icon(
                                imageVector = Icons.Rounded.Delete,
                                contentDescription = "Delete",
                                tint = scheme.onErrorContainer,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
                SwipeToDismissBoxValue.Settled -> Box(modifier = Modifier.fillMaxSize())
            }
        }
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(rowShape)
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onSelect,
                    onLongClick = onLongPress
                ),
            shape = rowShape,
            color = containerColor
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = if (active && session.cwd.isNotBlank()) 52.dp else 42.dp)
                    .padding(
                        start = if (selecting) 12.dp else 14.dp,
                        end = 14.dp,
                        top = if (active && session.cwd.isNotBlank()) 9.dp else 8.dp,
                        bottom = if (active && session.cwd.isNotBlank()) 9.dp else 8.dp
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (selecting) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = if (checked) "Selected" else "Not selected",
                        tint = if (checked) scheme.primary else scheme.outlineVariant,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (pinned) {
                            Icon(
                                Icons.Rounded.PushPin,
                                contentDescription = "Pinned",
                                tint = scheme.primary,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                        Text(
                            text = session.title.ifBlank { "Untitled chat" },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (active || checked) FontWeight.SemiBold else FontWeight.Medium,
                            color = titleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (active && session.cwd.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = scheme.surfaceContainerLow.copy(alpha = 0.72f)
                        ) {
                            Text(
                                text = session.cwd,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.5.sp,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SidebarToolSegmentTile(
    title: String,
    icon: ImageVector,
    shape: Shape,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = shape,
        color = scheme.surfaceContainerLow,
        modifier = modifier.height(46.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(icon, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(17.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
