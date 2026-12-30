package com.sevensins.code.ui.files

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.NoteAdd
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sevensins.code.data.DirListingData
import com.sevensins.code.data.FilePreviewData
import com.sevensins.code.ui.theme.CodeColors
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
    onDeleteEntry: (String) -> Unit
) {
    var createDialogMode by remember { mutableStateOf<String?>(null) } // "file" | "dir"
    var newName by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(CodeColors.Bg)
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
                    .background(CodeColors.Surface)
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onCloseFile, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Close file", tint = CodeColors.TextPrimary)
                }
                Column(modifier = Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    Text(
                        text = openedFile.name + if (dirty) " *" else "",
                        color = CodeColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = openedFile.path,
                        color = CodeColors.TextMuted,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (!openedFile.isBinary) {
                    IconButton(
                        onClick = { onSaveFile(openedFile.path, editorText) },
                        enabled = dirty
                    ) {
                        Icon(
                            Icons.Rounded.Save,
                            contentDescription = "Save",
                            tint = if (dirty) CodeColors.Accent else CodeColors.TextMuted
                        )
                    }
                }
            }
            HorizontalDivider(color = CodeColors.Border)

            if (openedFile.isBinary || !openedFile.error.isNullOrBlank()) {
                Text(
                    text = openedFile.error ?: "Binary file (${openedFile.mimeType}, ${openedFile.size} bytes) cannot be edited as text.",
                    color = CodeColors.TextSecondary,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(16.dp)
                )
            } else {
                OutlinedTextField(
                    value = editorText,
                    onValueChange = { editorText = it },
                    textStyle = TextStyle(
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                        color = CodeColors.TextPrimary
                    ),
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(8.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = CodeColors.Border,
                        unfocusedBorderColor = CodeColors.Border,
                        focusedContainerColor = CodeColors.Surface,
                        unfocusedContainerColor = CodeColors.Surface
                    )
                )
            }
            return@Column
        }

        // Directory browser top bar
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
                Text("Workspace Files", color = CodeColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Text(
                    text = listing.current.ifBlank { "/root/workspace" },
                    color = CodeColors.TextMuted,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (!listing.parent.isNullOrBlank()) {
                IconButton(onClick = { onLoadDir(listing.parent) }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Rounded.ArrowUpward, contentDescription = "Parent folder", tint = CodeColors.TextSecondary, modifier = Modifier.size(18.dp))
                }
            }
            IconButton(onClick = { createDialogMode = "file"; newName = "" }, modifier = Modifier.size(34.dp)) {
                Icon(Icons.AutoMirrored.Rounded.NoteAdd, contentDescription = "New file", tint = CodeColors.TextSecondary, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = { createDialogMode = "dir"; newName = "" }, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.CreateNewFolder, contentDescription = "New folder", tint = CodeColors.TextSecondary, modifier = Modifier.size(18.dp))
            }
        }
        HorizontalDivider(color = CodeColors.Border)

        if (listing.quickPaths.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listing.quickPaths.forEach { qp ->
                    Surface(
                        onClick = { onLoadDir(qp.path) },
                        shape = RoundedCornerShape(8.dp),
                        color = CodeColors.SurfaceElevated,
                        border = BorderStroke(1.dp, CodeColors.Border)
                    ) {
                        Text(
                            text = qp.name,
                            color = CodeColors.Accent,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            items(listing.entries, key = { it.path }) { entry ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (entry.isDir) onLoadDir(entry.path) else onOpenFile(entry.path)
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (entry.isDir) Icons.Rounded.Folder else Icons.Rounded.Description,
                        contentDescription = null,
                        tint = if (entry.isDir) CodeColors.Accent else CodeColors.TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = entry.name,
                            color = CodeColors.TextPrimary,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (!entry.isDir) {
                            Text(
                                text = "${entry.size} B",
                                color = CodeColors.TextMuted,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.sp
                            )
                        }
                    }
                    IconButton(onClick = { onDeleteEntry(entry.path) }, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = CodeColors.TextMuted, modifier = Modifier.size(15.dp))
                    }
                }
            }
        }
    }

    if (createDialogMode != null) {
        val isDir = createDialogMode == "dir"
        AlertDialog(
            onDismissRequest = { createDialogMode = null },
            containerColor = CodeColors.SurfaceElevated,
            title = { Text(if (isDir) "New Folder" else "New File", color = CodeColors.TextPrimary) },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true,
                    placeholder = { Text(if (isDir) "folder-name" else "file.kt") },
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
                    val name = newName.trim()
                    if (name.isNotEmpty()) {
                        val parent = listing.current.ifBlank { "/root/workspace" }
                        if (isDir) onCreateDir(parent, name) else onCreateFile(parent, name)
                    }
                    createDialogMode = null
                }) {
                    Text("Create", color = CodeColors.Accent)
                }
            },
            dismissButton = {
                TextButton(onClick = { createDialogMode = null }) {
                    Text("Cancel", color = CodeColors.TextSecondary)
                }
            }
        )
    }
}
