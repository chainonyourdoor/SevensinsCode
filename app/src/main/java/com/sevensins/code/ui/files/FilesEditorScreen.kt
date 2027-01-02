package com.sevensins.code.ui.files

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.NoteAdd
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sevensins.code.data.DirListingData
import com.sevensins.code.data.FilePreviewData
import com.sevensins.code.ui.theme.FormTextField
import com.sevensins.code.ui.theme.JetBrainsMonoFamily

@Composable
fun FilesEditorScreen(
    listing: DirListingData,
    openedFile: FilePreviewData?,
    onBack: () -> Unit,
    onLoadDir: (String) -> Unit,
    onOpenFile: (String) -> Unit,
    onCloseFile: () -> Unit,
    onSaveFile: (path: String, content: String) -> Unit,
    onCreateFile: (parent: String, name: String) -> Unit,
    onCreateDir: (parent: String, name: String) -> Unit,
    onDeleteEntry: (String) -> Unit,
    onRenameEntry: (path: String, newName: String) -> Unit,
    onUseFolder: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var createDialogMode by remember { mutableStateOf<String?>(null) }
    var newName by remember { mutableStateOf("") }
    var renamePath by remember { mutableStateOf<String?>(null) }

    BackHandler(enabled = openedFile != null) {
        onCloseFile()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.surface)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        if (openedFile != null) {
            var editorText by remember(openedFile.path, openedFile.content) { mutableStateOf(openedFile.content) }
            val dirty = editorText != openedFile.content

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onCloseFile) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Close file", tint = scheme.onSurface)
                }
                Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    Text(
                        text = openedFile.name + if (dirty) " *" else "",
                        style = MaterialTheme.typography.titleMedium,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = openedFile.path,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.5.sp,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!openedFile.isBinary) {
                    IconButton(onClick = { onSaveFile(openedFile.path, editorText) }, enabled = dirty) {
                        Icon(
                            Icons.Rounded.Save,
                            contentDescription = "Save",
                            tint = if (dirty) scheme.primary else scheme.onSurfaceVariant
                        )
                    }
                }
            }
            HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.5f))

            if (openedFile.isBinary || !openedFile.error.isNullOrBlank()) {
                Text(
                    text = openedFile.error ?: "Binary file (${openedFile.mimeType}, ${openedFile.size} bytes).",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 12.sp,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp)
                )
            } else {
                OutlinedTextField(
                    value = editorText,
                    onValueChange = { editorText = it },
                    textStyle = TextStyle(
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 12.5.sp,
                        lineHeight = 18.5.sp,
                        color = scheme.onSurface
                    ),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxSize().padding(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = scheme.surfaceContainerLowest,
                        unfocusedContainerColor = scheme.surfaceContainerLowest,
                        focusedBorderColor = scheme.primary,
                        unfocusedBorderColor = Color.Transparent
                    )
                )
            }
            return@Column
        }

        // Directory Browser Header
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
                Text("Workspace files", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                Text(
                    text = listing.current.ifBlank { "/root/workspace" },
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (!listing.parent.isNullOrBlank()) {
                IconButton(onClick = { onLoadDir(listing.parent) }) {
                    Icon(Icons.Rounded.ArrowUpward, contentDescription = "Parent folder", tint = scheme.onSurfaceVariant)
                }
            }
            IconButton(onClick = { createDialogMode = "file"; newName = "" }) {
                Icon(Icons.AutoMirrored.Rounded.NoteAdd, contentDescription = "New file", tint = scheme.onSurfaceVariant)
            }
            IconButton(onClick = { createDialogMode = "dir"; newName = "" }) {
                Icon(Icons.Rounded.CreateNewFolder, contentDescription = "New folder", tint = scheme.onSurfaceVariant)
            }
        }

        if (listing.current.isNotBlank()) {
            FilledTonalButton(
                onClick = { onUseFolder(listing.current) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp)
            ) {
                Text("Use this folder as workspace")
            }
        }

        if (listing.quickPaths.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listing.quickPaths.forEach { qp ->
                    Surface(
                        onClick = { onLoadDir(qp.path) },
                        shape = CircleShape,
                        color = scheme.surfaceContainerHigh
                    ) {
                        Text(
                            text = qp.name,
                            style = MaterialTheme.typography.labelMedium,
                            color = scheme.primary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(listing.entries, key = { it.path }) { entry ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = scheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth().clickable {
                        if (entry.isDir) onLoadDir(entry.path) else onOpenFile(entry.path)
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (entry.isDir) Icons.Rounded.Folder else Icons.Rounded.Description,
                            contentDescription = null,
                            tint = if (entry.isDir) scheme.primary else scheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.name,
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!entry.isDir) {
                                Text(
                                    text = "${entry.size} B",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 10.5.sp,
                                    color = scheme.onSurfaceVariant
                                )
                            }
                        }
                        IconButton(
                            onClick = { renamePath = entry.path; newName = entry.path.substringAfterLast('/') },
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(Icons.Rounded.Edit, contentDescription = "Rename", tint = scheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                        }
                        IconButton(onClick = { onDeleteEntry(entry.path) }, modifier = Modifier.size(30.dp)) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = scheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }

    renamePath?.let { target ->
        AlertDialog(
            onDismissRequest = { renamePath = null },
            title = { Text("Rename") },
            text = { FormTextField(value = newName, placeholder = "new-name", mono = true) { newName = it } },
            confirmButton = {
                TextButton(onClick = {
                    val name = newName.trim()
                    if (name.isNotEmpty() && name != target.substringAfterLast('/')) onRenameEntry(target, name)
                    renamePath = null
                }) { Text("Rename") }
            },
            dismissButton = { TextButton(onClick = { renamePath = null }) { Text("Cancel") } }
        )
    }

    if (createDialogMode != null) {
        val isDir = createDialogMode == "dir"
        AlertDialog(
            onDismissRequest = { createDialogMode = null },
            title = { Text(if (isDir) "New folder" else "New file") },
            text = {
                FormTextField(
                    value = newName,
                    placeholder = if (isDir) "folder-name" else "file.kt",
                    mono = true
                ) { newName = it }
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = newName.trim()
                    if (name.isNotEmpty()) {
                        val parent = listing.current.ifBlank { "/root/workspace" }
                        if (isDir) onCreateDir(parent, name) else onCreateFile(parent, name)
                    }
                    createDialogMode = null
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { createDialogMode = null }) { Text("Cancel") }
            }
        )
    }
}
