package com.sevensins.code.ui.drawer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sevensins.code.data.SessionSummary
import com.sevensins.code.ui.theme.CodeColors
import com.sevensins.code.ui.theme.JetBrainsMonoFamily

@Composable
fun SessionDrawerContent(
    sessions: List<SessionSummary>,
    activeSessionId: String?,
    containerName: String,
    daemonUrl: String,
    onNewSession: () -> Unit,
    onSelectSession: (String) -> Unit,
    onRenameSession: (String, String) -> Unit,
    onDeleteSession: (String) -> Unit,
    onSwitchContainer: () -> Unit
) {
    var search by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<SessionSummary?>(null) }
    var renameValue by remember { mutableStateOf("") }

    val filtered = remember(sessions, search) {
        if (search.isBlank()) sessions
        else sessions.filter {
            it.title.contains(search, ignoreCase = true) || it.cwd.contains(search, ignoreCase = true)
        }
    }

    ModalDrawerSheet(
        drawerContainerColor = CodeColors.Surface,
        modifier = Modifier.width(300.dp).fillMaxHeight()
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .statusBarsPadding()
                .padding(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Sessions",
                    color = CodeColors.TextPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp
                )
                Button(
                    onClick = onNewSession,
                    colors = ButtonDefaults.buttonColors(containerColor = CodeColors.Accent, contentColor = CodeColors.Bg),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("New", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(Modifier.height(10.dp))

            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("Filter sessions…", fontSize = 12.5.sp, color = CodeColors.TextMuted) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = CodeColors.Accent,
                    unfocusedBorderColor = CodeColors.Border,
                    focusedContainerColor = CodeColors.Bg,
                    unfocusedContainerColor = CodeColors.Bg,
                    focusedTextColor = CodeColors.TextPrimary,
                    unfocusedTextColor = CodeColors.TextPrimary
                )
            )

            Spacer(Modifier.height(10.dp))

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(filtered, key = { it.sessionId }) { session ->
                    val selected = session.sessionId == activeSessionId
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelectSession(session.sessionId) },
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) CodeColors.SurfaceElevated else CodeColors.Bg.copy(alpha = 0.4f),
                        border = BorderStroke(1.dp, if (selected) CodeColors.Accent.copy(alpha = 0.7f) else CodeColors.Border)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = session.title.ifBlank { "Untitled session" },
                                    color = CodeColors.TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (session.cwd.isNotBlank()) {
                                    Text(
                                        text = session.cwd,
                                        color = CodeColors.TextMuted,
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 10.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    renameTarget = session
                                    renameValue = session.title
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Rounded.Edit, contentDescription = "Rename", tint = CodeColors.TextMuted, modifier = Modifier.size(14.dp))
                            }
                            IconButton(
                                onClick = { onDeleteSession(session.sessionId) },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = CodeColors.TextMuted, modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = CodeColors.Border, modifier = Modifier.padding(vertical = 8.dp))

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onSwitchContainer),
                shape = RoundedCornerShape(10.dp),
                color = CodeColors.SurfaceElevated,
                border = BorderStroke(1.dp, CodeColors.Border)
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Dns, contentDescription = null, tint = CodeColors.Success, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = containerName.ifBlank { "Droidspaces Container" },
                            color = CodeColors.TextPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = daemonUrl.ifBlank { "Tap to switch container" },
                            color = CodeColors.TextMuted,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp
                        )
                    }
                }
            }
        }
    }

    if (renameTarget != null) {
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = CodeColors.SurfaceElevated,
            title = { Text("Rename Session", color = CodeColors.TextPrimary) },
            text = {
                OutlinedTextField(
                    value = renameValue,
                    onValueChange = { renameValue = it },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CodeColors.Accent,
                        unfocusedBorderColor = CodeColors.Border,
                        focusedTextColor = CodeColors.TextPrimary,
                        unfocusedTextColor = CodeColors.TextPrimary
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = renameTarget
                    if (target != null && renameValue.isNotBlank()) {
                        onRenameSession(target.sessionId, renameValue.trim())
                    }
                    renameTarget = null
                }) {
                    Text("Save", color = CodeColors.Accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text("Cancel", color = CodeColors.TextSecondary)
                }
            }
        )
    }
}
