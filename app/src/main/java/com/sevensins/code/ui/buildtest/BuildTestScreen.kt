package com.sevensins.code.ui.buildtest

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sevensins.code.data.DirListingData
import com.sevensins.code.data.WorkspaceExecResult
import com.sevensins.code.ui.chat.StatusBadge
import com.sevensins.code.ui.theme.ExpressiveCard
import com.sevensins.code.ui.theme.ExpressiveSectionLabel
import com.sevensins.code.ui.theme.JetBrainsMonoFamily
import com.sevensins.code.ui.theme.LocalStatusColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BuildTestScreen(
    cwd: String,
    dirListing: DirListingData,
    running: Boolean,
    result: WorkspaceExecResult?,
    onBack: () -> Unit,
    onRunCommand: (String) -> Unit,
    onSendErrorToAgent: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current
    var customCmd by remember { mutableStateOf("") }

    val fileNames = remember(dirListing.entries) { dirListing.entries.map { it.name }.toSet() }
    val presets = remember(fileNames) {
        buildList {
            if ("Cargo.toml" in fileNames) {
                add("Cargo test" to "cargo test")
                add("Cargo build" to "cargo build")
                add("Cargo check" to "cargo check")
            }
            if ("build.gradle.kts" in fileNames || "build.gradle" in fileNames || "gradlew" in fileNames) {
                add("Gradle test" to "./gradlew test")
                add("Gradle assembleDebug" to "./gradlew assembleDebug")
            }
            if ("package.json" in fileNames) {
                add("npm test" to "npm test")
                add("npm run build" to "npm run build")
            }
            if ("pyproject.toml" in fileNames || "pytest.ini" in fileNames) {
                add("pytest" to "pytest")
            }
            if ("Makefile" in fileNames) {
                add("make" to "make")
                add("make test" to "make test")
            }
            if (isEmpty()) {
                add("git status" to "git status")
                add("ls -la" to "ls -la")
                add("cargo test" to "cargo test")
                add("npm test" to "npm test")
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.surface)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = scheme.onSurface)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Build & Test", style = MaterialTheme.typography.titleLarge, color = scheme.onSurface)
                Text(cwd.ifBlank { "/root/workspace" }, fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = scheme.onSurfaceVariant)
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            ExpressiveSectionLabel("Detected Presets")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                presets.forEach { (label, cmd) ->
                    FilledTonalButton(
                        onClick = { onRunCommand(cmd) },
                        enabled = !running,
                        shape = CircleShape
                    ) {
                        Icon(Icons.Rounded.PlayArrow, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(label)
                    }
                }
            }

            ExpressiveCard {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Custom command", style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(
                        value = customCmd,
                        onValueChange = { customCmd = it },
                        placeholder = { Text("e.g. cargo test --release") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = { if (customCmd.isNotBlank()) onRunCommand(customCmd.trim()) },
                        enabled = !running && customCmd.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                        shape = CircleShape
                    ) {
                        if (running) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = scheme.onPrimary)
                            Spacer(Modifier.width(8.dp))
                            Text("Running…")
                        } else {
                            Text("Run in Linux workspace")
                        }
                    }
                }
            }

            if (result != null) {
                ExpressiveCard {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                StatusBadge(
                                    text = if (result.ok) "PASS" else "FAIL (${result.exitCode})",
                                    color = if (result.ok) statusColors.success else scheme.error,
                                    bg = if (result.ok) statusColors.success.copy(alpha = 0.16f) else scheme.errorContainer
                                )
                                Text("${result.durationMs}ms", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, color = scheme.onSurfaceVariant)
                            }
                            if (!result.ok) {
                                FilledTonalButton(
                                    onClick = {
                                        val combined = (result.stderr + "\n" + result.stdout).trim().take(2500)
                                        onSendErrorToAgent("Fix this build/test failure (exit ${result.exitCode}):\n```\n$combined\n```")
                                    },
                                    shape = CircleShape
                                ) {
                                    Icon(Icons.Rounded.AutoFixHigh, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Fix with agent")
                                }
                            }
                        }

                        val output = buildString {
                            if (result.stdout.isNotBlank()) append(result.stdout.trimEnd())
                            if (result.stderr.isNotBlank()) {
                                if (isNotEmpty()) append("\n\n--- stderr ---\n")
                                append(result.stderr.trimEnd())
                            }
                        }.ifBlank { "(no output)" }

                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = scheme.surfaceContainerLowest
                        ) {
                            SelectionContainer {
                                Text(
                                    text = output,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.5.sp,
                                    lineHeight = 16.5.sp,
                                    color = scheme.onSurface,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
