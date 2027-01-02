package com.sevensins.code.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.sevensins.code.data.StructuredMemoryData

/** What the agent remembers through its `memory` tool, editable by the user. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemorySheet(
    memories: List<StructuredMemoryData>,
    onAdd: (content: String, scope: String) -> Unit,
    onDelete: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var draft by remember { mutableStateOf("") }
    var projectOnly by remember { mutableStateOf(true) }
    val scheme = MaterialTheme.colorScheme

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.88f).padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Agent memory", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                placeholder = { Text("Something the agent should remember") },
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = projectOnly,
                    onClick = { projectOnly = !projectOnly },
                    label = { Text("This project only") }
                )
                Button(
                    enabled = draft.isNotBlank(),
                    onClick = {
                        onAdd(draft.trim(), if (projectOnly) "project" else "global")
                        draft = ""
                    }
                ) { Text("Save") }
            }
            if (memories.isEmpty()) {
                Text("Nothing saved yet.", color = scheme.onSurfaceVariant)
            }
            LazyColumn(modifier = Modifier.weight(1f)) {
                items(memories, key = { it.id }) { memory ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(memory.content, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "${memory.folder} · ${memory.scope}",
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant
                            )
                        }
                        IconButton(onClick = { onDelete(memory.id) }) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Delete memory")
                        }
                    }
                }
            }
        }
    }
}
