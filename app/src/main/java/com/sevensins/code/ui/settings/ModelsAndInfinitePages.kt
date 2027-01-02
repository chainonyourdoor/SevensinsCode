package com.sevensins.code.ui.settings

import android.content.ClipData
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AllInclusive
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DonutLarge
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Login
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sevensins.code.data.AgyAccountItem
import com.sevensins.code.data.AgyOAuthStateData
import com.sevensins.code.data.AgyOverviewData
import com.sevensins.code.data.AgyQuotaData
import com.sevensins.code.data.CustomProvider
import com.sevensins.code.data.EnvToolJobData
import com.sevensins.code.data.InfiniteDependencyItem
import com.sevensins.code.data.InfiniteOptionsData
import com.sevensins.code.data.InfiniteOverviewData
import com.sevensins.code.data.ProviderApiMode
import com.sevensins.code.data.ProviderCustomHeader
import com.sevensins.code.data.ProviderTestResult
import com.sevensins.code.ui.chat.AppLinearProgressIndicator
import com.sevensins.code.ui.chat.DotLoading
import com.sevensins.code.ui.theme.BadgeTone
import com.sevensins.code.ui.theme.ExpressiveCard
import com.sevensins.code.ui.theme.ExpressiveIconBadge
import com.sevensins.code.ui.theme.ExpressiveNavRow
import com.sevensins.code.ui.theme.ExpressiveSectionLabel
import com.sevensins.code.ui.theme.ExpressiveSegment
import com.sevensins.code.ui.theme.ExpressiveStatusPill
import com.sevensins.code.ui.theme.ExpressiveSwitchRow
import com.sevensins.code.ui.theme.FormActionPill
import com.sevensins.code.ui.theme.FormFieldTitle
import com.sevensins.code.ui.theme.FormList
import com.sevensins.code.ui.theme.FormSegmentBar
import com.sevensins.code.ui.theme.FormTextField
import com.sevensins.code.ui.theme.FormTonalButton
import com.sevensins.code.ui.theme.JetBrainsMonoFamily
import com.sevensins.code.ui.theme.LocalStatusColors
import com.sevensins.code.ui.theme.SettingsSegmentGap
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Locale

internal enum class ModelsSubRoute {
    HUB,
    AGY_ACCOUNTS,
    CUSTOM_PROVIDERS,
    PROVIDER_EDITOR,
    OPENCODE_INFINITE
}

// ─── Hub: Models & Providers (Agy Account -> Custom Provider -> OpenCode Infinite) ─

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ModelsProvidersHubPage(
    agyOverview: AgyOverviewData,
    providers: List<CustomProvider>,
    fallbackModels: List<String>,
    infinite: InfiniteOverviewData,
    infiniteJob: EnvToolJobData?,
    checkingInfiniteUpdates: Boolean,
    onOpenAgyAccounts: () -> Unit,
    onOpenCustomProviders: () -> Unit,
    onOpenInfiniteSetup: () -> Unit,
    onCheckInfiniteUpdates: () -> Unit,
    onRunInfiniteAction: (String) -> Unit,
    onSaveFallbackModels: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current
    var fallbackDraft by remember(fallbackModels) { mutableStateOf(fallbackModels.joinToString("\n")) }
    val activeJob = infiniteJob ?: infinite.job
    val showProgressCard = activeJob != null && (activeJob.status == "running" || activeJob.status == "error")
    val isBusy = activeJob?.status == "running"

    LaunchedEffect(Unit) {
        onCheckInfiniteUpdates()
    }

    val activeAgy = remember(agyOverview) {
        agyOverview.accounts.firstOrNull { it.active } ?: agyOverview.accounts.firstOrNull()
    }

    ExpressiveSectionLabel("Accounts & Providers")
    Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
        ExpressiveNavRow(
            index = 0,
            count = 2,
            title = "Agy Account",
            subtitle = when {
                !agyOverview.installed -> "Agy binary not installed · tap to install"
                activeAgy != null -> "${activeAgy.email} · ${agyOverview.accounts.size} account(s)"
                else -> "Sign in with Google or restore backup to use Antigravity models"
            },
            icon = Icons.Rounded.AccountCircle,
            tone = BadgeTone.TERTIARY,
            badgeText = if (agyOverview.accounts.isNotEmpty()) "${agyOverview.accounts.size}" else null,
            onClick = onOpenAgyAccounts
        )
        ExpressiveNavRow(
            index = 1,
            count = 2,
            title = "Custom Provider",
            subtitle = if (providers.isEmpty()) "Add OpenAI, Anthropic, Gemini or compatible API endpoints"
            else "${providers.size} provider(s) configured",
            icon = Icons.Rounded.Key,
            tone = BadgeTone.PRIMARY,
            badgeText = if (providers.isNotEmpty()) "${providers.size}" else null,
            onClick = onOpenCustomProviders
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        ExpressiveSectionLabel("Plugin")
        TextButton(
            onClick = onCheckInfiniteUpdates,
            enabled = !checkingInfiniteUpdates && !isBusy
        ) {
            if (checkingInfiniteUpdates) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(6.dp))
                Text("Checking…")
            } else {
                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Check updates")
            }
        }
    }

    val segCount = if (showProgressCard) 2 else 1
    Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
        ExpressiveSegment(
            index = 0,
            count = segCount,
            onClick = onOpenInfiniteSetup
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ExpressiveIconBadge(icon = Icons.Rounded.AllInclusive, tone = BadgeTone.SECONDARY)
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "OpenCode Infinite",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurface
                        )
                        val sub = when {
                            !infinite.installed -> "Free models + auto IP rotation (WARP, Tor, Proxy)"
                            infinite.sidecarRunning && infinite.status != null -> buildString {
                                append("Running · ${infinite.status.mode}")
                                if (infinite.status.ip.isNotBlank()) append(" · ${infinite.status.ip}")
                            }
                            else -> "Installed · ${infinite.models.size} free models · tap to configure"
                        }
                        Text(
                            text = sub,
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = scheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }

                if (infinite.installed && !infinite.installedVersion.isNullOrBlank()) {
                    val verText = if (infinite.updateAvailable && !infinite.latestVersion.isNullOrBlank()) {
                        "v${infinite.installedVersion} → v${infinite.latestVersion}"
                    } else {
                        "v${infinite.installedVersion}"
                    }
                    Text(
                        text = verText,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = if (infinite.updateAvailable) scheme.primary else scheme.onSurfaceVariant
                    )
                }

                // Plugin action buttons (same pattern as Linux Tools: Install / ✓ Latest / Update + Uninstall)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!infinite.installed) {
                        FilledTonalButton(
                            onClick = { onRunInfiniteAction("install") },
                            enabled = !isBusy,
                            shapes = ButtonDefaults.shapes()
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(if (isBusy) "Installing…" else "Install")
                        }
                    } else {
                        if (infinite.updateAvailable) {
                            Button(
                                onClick = { onRunInfiniteAction("update") },
                                enabled = !isBusy,
                                shapes = ButtonDefaults.shapes()
                            ) {
                                Icon(Icons.Rounded.ArrowUpward, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(if (isBusy) "Updating…" else "Update")
                            }
                        } else {
                            Surface(
                                shape = CircleShape,
                                color = statusColors.success.copy(alpha = 0.16f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = null,
                                        tint = statusColors.success,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = "Latest",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = statusColors.success
                                    )
                                }
                            }
                        }

                        Surface(
                            onClick = { if (!isBusy) onRunInfiniteAction("uninstall") },
                            shape = CircleShape,
                            color = scheme.surfaceContainerHigh
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Delete,
                                    contentDescription = "Uninstall",
                                    tint = scheme.error,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "Uninstall",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = scheme.error
                                )
                            }
                        }
                    }
                }
            }
        }

        if (showProgressCard && activeJob != null) {
            ExpressiveSegment(index = 1, count = segCount) {
                InfiniteLiveJobContent(activeJob = activeJob)
            }
        }
    }

    ExpressiveSectionLabel("Fallback Chain (Optional)")
    FormList {
        section("Fallback models") {
            FormTextField(
                value = fallbackDraft,
                placeholder = "provider_id/model_id (one per line)",
                mono = true,
                singleLine = false,
                minLines = 2,
                maxLines = 6
            ) { fallbackDraft = it }
        }
        footer {
            FormTonalButton(label = "Save fallback chain", onClick = { onSaveFallbackModels(fallbackDraft) })
        }
    }
}

// ─── Sub-Page 1: Custom Provider List (Plain Segmented List: Test left, Edit & Delete right) ─

@Composable
internal fun CustomProvidersListPage(
    providers: List<CustomProvider>,
    onAddProvider: () -> Unit,
    onEditProvider: (CustomProvider) -> Unit,
    onDeleteProvider: (String) -> Unit,
    onTestProvider: suspend (String) -> ProviderTestResult,
    onQuickPickModels: (CustomProvider, List<String>) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current
    val scope = rememberCoroutineScope()
    var testingId by remember { mutableStateOf<String?>(null) }
    var testResult by remember { mutableStateOf<Pair<String, ProviderTestResult>?>(null) }
    var confirmDelete by remember { mutableStateOf<CustomProvider?>(null) }
    var quickPick by remember { mutableStateOf<Pair<CustomProvider, List<String>>?>(null) }

    confirmDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete Provider?") },
            text = { Text(target.name) },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteProvider(target.id)
                    confirmDelete = null
                }) { Text("Delete", color = scheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text("Cancel") }
            }
        )
    }

    quickPick?.let { (prov, discovered) ->
        ModelSearchPickerDialog(
            availableModels = discovered,
            initiallySelected = (prov.models + prov.defaultModel).filter { it.isNotBlank() }.distinct(),
            onDismiss = { quickPick = null },
            onConfirm = { picked ->
                onQuickPickModels(prov, picked)
                quickPick = null
            }
        )
    }

    if (providers.isEmpty()) {
        ExpressiveCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ExpressiveIconBadge(icon = Icons.Rounded.Key, tone = BadgeTone.PRIMARY, size = 48.dp)
                Text("No custom providers yet", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                Text(
                    text = "Add any OpenAI, Anthropic, Gemini, or compatible endpoint to use its models in chat.",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                Button(onClick = onAddProvider, shape = CircleShape) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add Provider")
                }
            }
        }
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
        providers.forEachIndexed { idx, prov ->
            val isTesting = testingId == prov.id
            val provTest = testResult?.takeIf { it.first == prov.id }?.second
            val modelCount = (prov.models + prov.defaultModel).filter { it.isNotBlank() }.distinct().size

            ExpressiveSegment(index = idx, count = providers.size) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = prov.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${prov.apiMode.label} · $modelCount model(s) · ${prov.baseUrl}",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // Bottom bar: Test on far left, Edit & Delete on far right (plain, no Active/Default)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FormActionPill(
                            icon = Icons.Rounded.Bolt,
                            label = if (isTesting) "Testing…" else "Test",
                            tint = scheme.primary,
                            containerColor = scheme.surfaceContainerHigh,
                            loading = isTesting,
                            enabled = !isTesting
                        ) {
                            testingId = prov.id
                            scope.launch {
                                val res = onTestProvider(prov.id)
                                testResult = prov.id to res
                                testingId = null
                            }
                        }

                        Spacer(Modifier.weight(1f))

                        FormActionPill(
                            icon = Icons.Rounded.Edit,
                            label = "Edit",
                            tint = scheme.onSurface,
                            containerColor = scheme.surfaceContainerHigh
                        ) { onEditProvider(prov) }

                        FormActionPill(
                            icon = Icons.Rounded.Delete,
                            label = "Delete",
                            tint = scheme.error,
                            containerColor = scheme.surfaceContainerHigh
                        ) { confirmDelete = prov }
                    }

                    if (provTest != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(scheme.surfaceContainerHigh)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = if (provTest.ok) {
                                    "OK (${provTest.latencyMs}ms · ${provTest.discoveredModels.size} models)"
                                } else {
                                    provTest.message.ifBlank { "Error HTTP ${provTest.statusCode}" }
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (provTest.ok) statusColors.success else scheme.error,
                                modifier = Modifier.weight(1f)
                            )
                            if (provTest.ok && provTest.discoveredModels.isNotEmpty()) {
                                Text(
                                    text = "Pick Models",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = scheme.primary,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable { quickPick = prov to provTest.discoveredModels }
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ─── Custom Provider Editor (Matches legacy ProviderEditorPage WITHOUT Presets) ─

private val managedHeaderNames = setOf(
    "authorization", "proxy-authorization", "x-api-key", "x-goog-api-key", "host", "content-type",
    "content-length", "connection", "transfer-encoding", "upgrade", "trailer", "anthropic-version"
)
private val headerTokenRegex = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]{1,256}")

private fun validateHeaders(rows: List<ProviderCustomHeader>): String? {
    val names = mutableSetOf<String>()
    for (row in rows) {
        val name = row.name.trim().lowercase()
        if (!headerTokenRegex.matches(row.name.trim())) return "Invalid header name"
        if (name in managedHeaderNames) return "App-managed header"
        if (!names.add(name)) return "Duplicate header name"
        if (row.value.length > 8192 || row.value.any { it !in ' '..'~' && it != '\t' }) {
            return "Header value must be one ASCII line"
        }
    }
    return null
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CustomProviderEditorPage(
    provider: CustomProvider?,
    onBack: () -> Unit,
    onDiscover: suspend (String?, ProviderApiMode, String, String, List<ProviderCustomHeader>) -> ProviderTestResult,
    onSave: (
        id: String?,
        name: String,
        mode: ProviderApiMode,
        baseUrl: String,
        apiKey: String,
        extraKeys: String,
        headers: List<ProviderCustomHeader>,
        models: List<String>,
        defaultModel: String
    ) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()

    var name by remember(provider?.id) { mutableStateOf(provider?.name.orEmpty()) }
    var mode by remember(provider?.id) { mutableStateOf(provider?.apiMode ?: ProviderApiMode.OPENAI_COMPATIBLE) }
    var url by remember(provider?.id) { mutableStateOf(provider?.baseUrl.orEmpty()) }
    var key by remember(provider?.id) { mutableStateOf("") }
    var extraKeys by remember(provider?.id) { mutableStateOf("") }
    var reveal by remember { mutableStateOf(false) }
    var headers by remember(provider?.id) { mutableStateOf(provider?.headers.orEmpty()) }
    var advanced by remember(provider?.id) { mutableStateOf(provider?.headers?.isNotEmpty() == true) }
    var models by remember(provider?.id) {
        mutableStateOf((provider?.models.orEmpty() + provider?.defaultModel.orEmpty()).filter { it.isNotBlank() }.distinct())
    }
    var defaultModel by remember(provider?.id) {
        mutableStateOf(provider?.defaultModel.orEmpty().ifBlank { models.firstOrNull().orEmpty() })
    }
    var modelInput by remember { mutableStateOf("") }
    var picker by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<ProviderTestResult?>(null) }
    var fetching by remember { mutableStateOf(false) }

    val invalidHeader = validateHeaders(headers)
    val changedEndpoint = provider != null && provider.baseUrl.trimEnd('/') != url.trim().trimEnd('/')
    val needsKey = changedEndpoint && provider.hasApiKey && key.isBlank()
    val validUrl = remember(url) {
        val value = url.trim()
        val parsed = value.toHttpUrlOrNull()
        parsed != null && (value.startsWith("https://") || value.startsWith("http://")) &&
            !value.substringAfter("://").startsWith('/') && '@' !in value.substringAfter("://").substringBefore('/') &&
            value.none { it.isWhitespace() || it.isISOControl() || it == '\\' } && parsed.username.isEmpty() &&
            parsed.password.isEmpty() && parsed.query == null && parsed.fragment == null
    }
    val family = if (mode == ProviderApiMode.OPENAI_RESPONSES) ProviderApiMode.OPENAI_COMPATIBLE else mode
    val catalog = remember(status, models) { (status?.discoveredModels.orEmpty() + models).distinct() }

    fun chooseModels(next: List<String>) {
        models = next
        if (defaultModel !in next) defaultModel = next.firstOrNull().orEmpty()
    }

    fun addManualModel() {
        val v = modelInput.trim()
        if (v.isNotEmpty()) {
            chooseModels((models + v).distinct())
            modelInput = ""
        }
    }

    if (picker) {
        ModelSearchPickerDialog(
            availableModels = catalog,
            initiallySelected = models,
            onDismiss = { picker = false },
            onConfirm = { picked ->
                chooseModels(picked)
                picker = false
            }
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
        // 1) Profile Name
        ExpressiveSegment(0, 5) {
            Column(modifier = Modifier.padding(horizontal = 15.dp, vertical = 13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FormFieldTitle("Profile Name")
                FormTextField(value = name, placeholder = "My Provider", onValueChange = { name = it })
            }
        }

        // 2) API Protocol
        ExpressiveSegment(1, 5) {
            Column(modifier = Modifier.padding(horizontal = 15.dp, vertical = 13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FormFieldTitle("API Protocol")
                FormSegmentBar(
                    options = listOf(
                        ProviderApiMode.OPENAI_COMPATIBLE to "OpenAI",
                        ProviderApiMode.ANTHROPIC_COMPATIBLE to "Anthropic",
                        ProviderApiMode.GEMINI_COMPATIBLE to "Gemini"
                    ),
                    selected = family,
                    onSelect = { next ->
                        if (next != family) {
                            status = null
                            mode = next
                        }
                    }
                )
                if (family == ProviderApiMode.OPENAI_COMPATIBLE) {
                    FormSegmentBar(
                        options = listOf(
                            ProviderApiMode.OPENAI_COMPATIBLE to "Chat Completions",
                            ProviderApiMode.OPENAI_RESPONSES to "Responses"
                        ),
                        selected = mode,
                        onSelect = { next ->
                            status = null
                            mode = next
                        }
                    )
                }
            }
        }

        // 3) Base URL
        ExpressiveSegment(2, 5) {
            Column(modifier = Modifier.padding(horizontal = 15.dp, vertical = 13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FormFieldTitle("Base URL")
                FormTextField(
                    value = url,
                    placeholder = "https://api.example.com/v1",
                    mono = true,
                    onValueChange = { next ->
                        status = null
                        if (url.trim().trimEnd('/') != next.trim().trimEnd('/')) {
                            key = ""
                            reveal = false
                        }
                        url = next
                    }
                )
                if (url.isNotBlank() && !validUrl) {
                    Text(
                        text = "Use an HTTP(S) URL without credentials, query or fragment.",
                        style = MaterialTheme.typography.bodySmall,
                        color = statusColors.warning
                    )
                }
            }
        }

        // 4) API Key
        ExpressiveSegment(3, 5) {
            Column(modifier = Modifier.padding(horizontal = 15.dp, vertical = 13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FormFieldTitle("API Key") {
                    IconButton(onClick = { reveal = !reveal }, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = if (reveal) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                            contentDescription = if (reveal) "Hide key" else "Show key",
                            tint = scheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = {
                            scope.launch {
                                val pasted = clipboard.getClipEntry()?.clipData?.getItemAt(0)?.text?.toString()?.trim().orEmpty()
                                if (pasted.isNotBlank()) {
                                    status = null
                                    key = pasted
                                    reveal = false
                                }
                            }
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste", tint = scheme.primary, modifier = Modifier.size(18.dp))
                    }
                }
                val hint = if (provider?.hasApiKey == true && !changedEndpoint) {
                    "Leave blank to keep saved key (${provider.apiKeyPreview})"
                } else {
                    "sk-… / AIza…"
                }
                FormTextField(
                    value = key,
                    placeholder = hint,
                    mono = true,
                    password = true,
                    reveal = reveal,
                    onValueChange = { status = null; key = it }
                )
                if (needsKey) {
                    Text("Enter a key for the new URL.", style = MaterialTheme.typography.bodySmall, color = statusColors.warning)
                }
                FormTextField(
                    value = extraKeys,
                    placeholder = "Extra rotation keys (optional, one per line)",
                    mono = true,
                    singleLine = false,
                    onValueChange = { extraKeys = it }
                )
            }
        }

        // 5) Model ID + Fetch Models
        ExpressiveSegment(4, 5) {
            Column(modifier = Modifier.padding(horizontal = 15.dp, vertical = 13.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FormFieldTitle("Model ID") {
                    FormActionPill(
                        icon = Icons.Rounded.CloudDownload,
                        label = if (fetching) "Fetching…" else "Fetch Models",
                        tint = scheme.onPrimaryContainer,
                        containerColor = scheme.primaryContainer,
                        enabled = !fetching && validUrl && !needsKey && invalidHeader == null,
                        loading = fetching
                    ) {
                        status = null
                        fetching = true
                        scope.launch {
                            val res = onDiscover(provider?.id, mode, url.trim(), key.trim(), headers)
                            status = res
                            if (res.ok && res.discoveredModels.isNotEmpty()) {
                                picker = true
                            }
                            fetching = false
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        FormTextField(
                            value = modelInput,
                            placeholder = defaultModel.ifBlank { "Enter a model ID" },
                            mono = true,
                            onValueChange = { modelInput = it }
                        )
                    }
                    if (modelInput.isNotBlank()) {
                        Surface(
                            onClick = { addManualModel() },
                            shape = CircleShape,
                            color = scheme.primary,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Rounded.Add, contentDescription = "Add model", tint = scheme.onPrimary, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }

                status?.let { res ->
                    Text(
                        text = "${res.message} (${res.latencyMs} ms)",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (res.ok) statusColors.success else scheme.error
                    )
                }

                if (models.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        models.forEach { m ->
                            val selected = m == defaultModel
                            Surface(
                                onClick = { defaultModel = m },
                                shape = CircleShape,
                                color = if (selected) scheme.primaryContainer else scheme.surfaceContainerHigh
                            ) {
                                Row(
                                    modifier = Modifier.padding(start = 11.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = m,
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 11.5.sp,
                                        color = if (selected) scheme.onPrimaryContainer else scheme.onSurface
                                    )
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Remove $m",
                                        tint = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clip(CircleShape)
                                            .clickable { chooseModels(models - m) }
                                    )
                                }
                            }
                        }
                    }
                }

                if (catalog.isNotEmpty()) {
                    FormFieldTitle("Tap a model to set default") {
                        FormActionPill(
                            icon = Icons.Rounded.Tune,
                            label = "${models.size}/${catalog.size}",
                            tint = scheme.onSurface,
                            containerColor = scheme.surfaceContainerHigh
                        ) { picker = true }
                    }
                }
            }
        }
    }

    // Custom Headers collapsible segment
    ExpressiveSegment(0, 1) {
        Column(modifier = Modifier.padding(horizontal = 15.dp, vertical = 13.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { advanced = !advanced },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Custom headers (${headers.size}/20)",
                    style = MaterialTheme.typography.titleSmall,
                    color = scheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (advanced) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowUp,
                    contentDescription = null,
                    tint = scheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }

            if (advanced) {
                headers.forEachIndexed { idx, row ->
                    fun updateRow(next: ProviderCustomHeader) {
                        status = null
                        headers = headers.toMutableList().apply { set(idx, next) }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Switch(checked = row.enabled, onCheckedChange = { updateRow(row.copy(enabled = it)) })
                            Text(
                                text = "Header ${idx + 1}",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f).padding(start = 8.dp)
                            )
                            FormActionPill(
                                icon = Icons.Rounded.Delete,
                                label = "Remove",
                                tint = scheme.error,
                                containerColor = scheme.surfaceContainerHigh
                            ) {
                                status = null
                                headers = headers.toMutableList().apply { removeAt(idx) }
                            }
                        }
                        FormTextField(value = row.name, placeholder = "X-Title", mono = true) { updateRow(row.copy(name = it)) }
                        FormTextField(value = row.value, placeholder = "SevensinsCode", mono = true) { updateRow(row.copy(value = it)) }
                    }
                }
                if (headers.size < 20) {
                    FormActionPill(
                        icon = Icons.Rounded.Add,
                        label = "Add header",
                        tint = scheme.primary,
                        containerColor = scheme.surfaceContainerHigh
                    ) {
                        status = null
                        headers = headers + ProviderCustomHeader("", "")
                    }
                }
            }
            if (invalidHeader != null) {
                Text(invalidHeader, style = MaterialTheme.typography.bodySmall, color = scheme.error)
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Button(
            onClick = {
                addManualModel()
                onSave(
                    provider?.id,
                    name.trim(),
                    mode,
                    url.trim(),
                    key.trim(),
                    extraKeys,
                    headers,
                    models,
                    defaultModel
                )
            },
            enabled = !fetching && validUrl && !needsKey && name.isNotBlank() && invalidHeader == null,
            shape = CircleShape,
            modifier = Modifier.weight(1f)
        ) {
            Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Save Provider")
        }
        TextButton(onClick = onBack) {
            Text("Cancel")
        }
    }
}

// ─── Sub-Page 2: OpenCode Infinite Setup Page ────────────────────────────────

private val INFINITE_TUNNEL_MODES = listOf(
    "WARP", "TOR",
    "PSIPHON", "PROXY",
    "SOCKS", "LANTERN",
    "MULLVAD", "WINDSCRIBE"
)

@Composable
private fun InfiniteLiveJobContent(activeJob: EnvToolJobData) {
    val scheme = MaterialTheme.colorScheme
    val isErr = activeJob.status == "error"
    val accent = if (isErr) scheme.error else scheme.primary
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isErr) scheme.errorContainer.copy(alpha = 0.35f) else scheme.surfaceContainerHigh)
            .padding(horizontal = 15.dp, vertical = 13.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                if (isErr) {
                    Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
                } else {
                    CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = accent)
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = "${activeJob.action.replaceFirstChar { it.uppercase() }} OpenCode Infinite",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isErr) scheme.error else scheme.onSurface
                )
                Text(
                    text = activeJob.phase.ifBlank { if (isErr) "Setup failed" else "Working…" },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isErr) scheme.error.copy(alpha = 0.9f) else scheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (!isErr) {
                Surface(
                    shape = CircleShape,
                    color = accent.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = "${(activeJob.progress * 100).toInt().coerceIn(0, 100)}%",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = accent,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
        }
        if (!isErr) {
            AppLinearProgressIndicator(
                progress = activeJob.progress.takeIf { it > 0.08f },
                color = accent,
                trackColor = scheme.outlineVariant.copy(alpha = 0.35f),
                modifier = Modifier.fillMaxWidth()
            )
        }
        val tailLines = activeJob.log.lines().filter { it.isNotBlank() }.takeLast(5).joinToString("\n")
        if (tailLines.isNotBlank()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = scheme.surfaceContainerLowest,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = tailLines,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.5.sp,
                    lineHeight = 15.sp,
                    color = if (isErr) scheme.error else scheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
private fun InfiniteDependenciesList(
    dependencies: List<InfiniteDependencyItem>,
    isBusy: Boolean,
    installed: Boolean,
    onRepair: () -> Unit
) {
    if (dependencies.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current
    val needsAttention = dependencies.any { (it.required && it.status != "ready") || it.status == "outdated" }

    Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
        dependencies.forEachIndexed { idx, dep ->
            val (badgeText, badgeFg, badgeBg) = when (dep.status) {
                "ready" -> Triple(
                    dep.version?.let { "v$it" } ?: "Ready",
                    statusColors.success,
                    statusColors.success.copy(alpha = 0.16f)
                )
                "outdated" -> Triple(
                    "Upgrade",
                    statusColors.warning,
                    statusColors.warning.copy(alpha = 0.16f)
                )
                else -> Triple(
                    if (dep.required) "Missing" else "Optional",
                    if (dep.required) scheme.error else scheme.onSurfaceVariant,
                    if (dep.required) scheme.errorContainer.copy(alpha = 0.7f) else scheme.surfaceContainerHigh
                )
            }
            ExpressiveSegment(index = idx, count = dependencies.size) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 15.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = when (dep.status) {
                            "ready" -> Icons.Rounded.CheckCircle
                            "outdated" -> Icons.Rounded.ArrowUpward
                            else -> Icons.Rounded.ErrorOutline
                        },
                        contentDescription = null,
                        tint = badgeFg,
                        modifier = Modifier.size(16.dp)
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = dep.name,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = scheme.onSurface
                        )
                        if (dep.detail.isNotBlank()) {
                            Text(
                                text = dep.detail,
                                style = MaterialTheme.typography.labelSmall,
                                color = scheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    ExpressiveStatusPill(
                        text = badgeText,
                        contentColor = badgeFg,
                        containerColor = badgeBg
                    )
                }
            }
        }
    }
    if (installed && needsAttention) {
        FilledTonalButton(
            onClick = onRepair,
            enabled = !isBusy,
            shape = CircleShape,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(if (isBusy) "Repairing…" else "Repair & Upgrade Dependencies")
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun OpenCodeInfiniteSetupPage(
    state: InfiniteOverviewData,
    job: EnvToolJobData?,
    onRefresh: () -> Unit,
    onRunAction: (String) -> Unit,
    onStartSidecar: () -> Unit,
    onStopSidecar: () -> Unit,
    onSetMode: (String) -> Unit,
    onNewIp: () -> Unit,
    onCheckIp: () -> Unit,
    onClearBurned: () -> Unit,
    onCancelRotation: () -> Unit,
    onAutoConnect: () -> Unit,
    onRefreshModels: () -> Unit,
    onSaveOptions: (InfiniteOptionsData) -> Unit,
    onResetDefaults: () -> Unit,
    onFetchProxyList: suspend (String) -> Result<String>,
    onLoadDiagnostics: suspend () -> Result<String>
) {
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()

    val depsNeedAttention = remember(state.dependencies) {
        state.dependencies.any { (it.required && it.status != "ready") || it.status == "outdated" }
    }
    var routesOpen by remember { mutableStateOf(false) }
    var showDependencies by remember(depsNeedAttention) { mutableStateOf(depsNeedAttention) }
    var showRoutingOptions by remember { mutableStateOf(false) }

    val liveOpts = state.status?.options ?: InfiniteOptionsData()
    var optAuto by remember(liveOpts) { mutableStateOf(liveOpts.auto) }
    var optRotateForever by remember(liveOpts) { mutableStateOf(liveOpts.rotateForever) }
    var optAutoResumeGoal by remember(liveOpts) { mutableStateOf(liveOpts.autoResumeGoal) }
    var optWarpStable by remember(liveOpts) { mutableStateOf(liveOpts.warpStable) }
    var optFailClosed by remember(liveOpts) { mutableStateOf(liveOpts.failClosed) }
    var optChainProxies by remember(liveOpts) { mutableStateOf(liveOpts.chainProxiesViaWarp) }
    var optAttempts by remember(liveOpts) { mutableIntStateOf(liveOpts.attempts.coerceIn(5, 50)) }
    var optCountry by remember(liveOpts) { mutableStateOf(liveOpts.country) }
    var optCustomProxies by remember(liveOpts) { mutableStateOf(liveOpts.custom) }
    var optRotateUrl by remember(liveOpts) { mutableStateOf(liveOpts.rotateUrl) }
    var optSocks by remember(liveOpts) { mutableStateOf(liveOpts.socks) }
    var proxyFetchUrl by remember { mutableStateOf("") }
    var fetchingProxies by remember { mutableStateOf(false) }
    var proxyFetchError by remember { mutableStateOf<String?>(null) }

    var diagnosticsText by remember { mutableStateOf("") }
    var loadingDiagnostics by remember { mutableStateOf(false) }

    val activeJob = job ?: state.job
    val isRotating = state.status?.rotating == true || state.status?.recovering == true
    val isBusy = state.busy || activeJob?.status == "running"

    LaunchedEffect(Unit) {
        onRefresh()
    }

    LaunchedEffect(isRotating) {
        while (isRotating) {
            delay(2500L)
            onRefresh()
        }
    }

    if (activeJob != null && (activeJob.status == "running" || activeJob.status == "error")) {
        ExpressiveCard {
            InfiniteLiveJobContent(activeJob = activeJob)
        }
    }

    if (!state.installed) {
        ExpressiveCard {
            Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ExpressiveIconBadge(icon = Icons.Rounded.AllInclusive, tone = BadgeTone.PRIMARY, size = 46.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("OpenCode Infinite", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = state.latestVersion?.let { "Latest v$it" } ?: "gitlab:jekooo/opencode-infinite",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.5.sp,
                            color = scheme.onSurfaceVariant
                        )
                    }
                }
                Text(
                    text = "Installs OpenCode CLI v2+, infinite-sidecar, wireproxy (WARP), Psiphon failover, and Tor automatically.",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant
                )
                Button(
                    onClick = { onRunAction("install") },
                    enabled = !isBusy,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (isBusy) "Installing…" else "Install OpenCode Infinite")
                }
            }
        }
        ExpressiveSectionLabel("Dependencies")
        InfiniteDependenciesList(
            dependencies = state.dependencies,
            isBusy = isBusy,
            installed = false,
            onRepair = { onRunAction("install") }
        )
        return
    }

    val st = state.status
    val activeMode = st?.mode?.uppercase(Locale.US).orEmpty()
    val activeChildRoute = st?.active?.uppercase(Locale.US).orEmpty()
    val isAutoMode = activeMode == "AUTO" && state.sidecarRunning
    val resolvedRouteName = when {
        !state.sidecarRunning -> "Engine Stopped"
        activeMode == "AUTO" && activeChildRoute.isNotBlank() && activeChildRoute != "AUTO" -> activeChildRoute
        activeMode == "NONE" -> "DIRECT"
        activeMode.isNotBlank() -> activeMode
        else -> "Standby"
    }
    val routeSubtitle = when {
        !state.sidecarRunning -> "Stopped"
        activeMode == "AUTO" -> "Auto failover"
        activeMode == "NONE" -> "Manual · Direct"
        activeMode.isNotBlank() -> "Manual · $activeMode"
        else -> "Standby"
    }
    val (pillLabel, pillColor) = when {
        isRotating -> "ROTATING" to scheme.primary
        state.sidecarRunning -> "LIVE" to statusColors.success
        else -> "STOPPED" to scheme.onSurfaceVariant
    }

    // 1. Unified Hero Status & Quick Actions Card
    ExpressiveCard {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ExpressiveIconBadge(
                    icon = Icons.Rounded.AllInclusive,
                    tone = if (state.sidecarRunning) BadgeTone.PRIMARY else BadgeTone.SECONDARY
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = resolvedRouteName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        ExpressiveStatusPill(
                            text = pillLabel,
                            contentColor = pillColor,
                            containerColor = pillColor.copy(alpha = 0.16f)
                        )
                    }
                    Text(
                        text = buildString {
                            val ip = st?.ip?.ifBlank { null }
                            if (state.sidecarRunning && ip != null) {
                                append("Exit $ip")
                                if (st.burned > 0) append(" · ${st.burned} spent")
                            } else if (state.sidecarRunning) {
                                append("Gate ${st?.gate ?: state.gateUrl}")
                            } else {
                                append("Tap Start or select a route below")
                            }
                        },
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (state.sidecarRunning) {
                    FormActionPill(
                        icon = Icons.Rounded.Stop,
                        label = "Stop",
                        tint = scheme.error,
                        containerColor = scheme.surfaceContainerHigh,
                        enabled = !isBusy
                    ) { onStopSidecar() }
                } else {
                    FormActionPill(
                        icon = Icons.Rounded.PlayArrow,
                        label = "Start",
                        tint = scheme.primary,
                        containerColor = scheme.primaryContainer,
                        enabled = !isBusy
                    ) { onStartSidecar() }
                }
            }

            if (isBusy || isRotating) {
                val liveLine = when {
                    isRotating && !st?.message.isNullOrBlank() -> st?.message.orEmpty()
                    !state.busyAction.isNullOrBlank() -> state.busyAction.orEmpty()
                    else -> "Working…"
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(scheme.surfaceContainerHigh)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DotLoading(dotSize = 4.dp, color = scheme.primary)
                        Text(
                            text = liveLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (isRotating || state.sidecarRunning) {
                            Text(
                                text = "Cancel",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.error,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { onCancelRotation() }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    AppLinearProgressIndicator(
                        color = scheme.primary,
                        trackColor = scheme.outlineVariant.copy(alpha = 0.35f),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            } else if (!st?.message.isNullOrBlank()) {
                Text(
                    text = st?.message.orEmpty(),
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 11.sp,
                    color = scheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FormActionPill(
                    icon = Icons.Rounded.Sync,
                    label = "New IP",
                    tint = scheme.primary,
                    containerColor = scheme.surfaceContainerHigh,
                    loading = state.busyAction?.contains("exit IP", ignoreCase = true) == true,
                    enabled = !isBusy
                ) { onNewIp() }

                FormActionPill(
                    icon = Icons.Rounded.Public,
                    label = "Check IP",
                    tint = scheme.onSurface,
                    containerColor = scheme.surfaceContainerHigh,
                    loading = state.busyAction?.contains("Checking", ignoreCase = true) == true,
                    enabled = !isBusy
                ) { onCheckIp() }

                Spacer(Modifier.weight(1f))

                FormActionPill(
                    icon = Icons.Rounded.Delete,
                    label = if ((st?.burned ?: 0) > 0) "Clear (${st?.burned})" else "Clear",
                    tint = if ((st?.burned ?: 0) > 0) scheme.error else scheme.onSurfaceVariant,
                    containerColor = scheme.surfaceContainerHigh,
                    enabled = !isBusy && state.sidecarRunning
                ) { onClearBurned() }
            }
        }
    }

    // 2. Expandable Route Card (dedicated Auto toggle pill in header; clean concrete routes in 2D grid)
    ExpressiveSectionLabel("Route")
    val routeChevronTurn by animateFloatAsState(
        targetValue = if (routesOpen) 180f else 0f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "routeChevron"
    )
    val routeCardRadius by animateDpAsState(
        targetValue = if (routesOpen) 22.dp else 26.dp,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "routeCardRadius"
    )
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(routeCardRadius),
        color = scheme.surfaceContainerHigh
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { routesOpen = !routesOpen }
                    .heightIn(min = 56.dp)
                    .padding(start = 10.dp, end = 12.dp),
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
                    Icon(Icons.Rounded.Public, null, Modifier.size(18.dp), tint = scheme.onPrimaryContainer)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Connection Route",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface
                    )
                    Text(
                        text = routeSubtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    onClick = {
                        if (!isBusy) {
                            if (isAutoMode) onAutoConnect() else onSetMode("AUTO")
                        }
                    },
                    shape = CircleShape,
                    color = if (isAutoMode) scheme.primaryContainer else scheme.surfaceContainerLow
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = if (isAutoMode) Icons.Rounded.Sync else Icons.Rounded.Bolt,
                            contentDescription = null,
                            tint = if (isAutoMode) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (isAutoMode) "Auto" else "Use Auto",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isAutoMode) scheme.onPrimaryContainer else scheme.onSurface
                        )
                    }
                }
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = scheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = routeChevronTurn }
                )
            }

            AnimatedVisibility(
                visible = routesOpen,
                enter = expandVertically(spring(0.75f, 420f)) + fadeIn(tween(180)),
                exit = shrinkVertically(spring(0.9f, 700f)) + fadeOut(tween(120))
            ) {
                val outer = 16.dp
                val inner = 4.dp
                val gridGap = 3.dp
                val rows = INFINITE_TUNNEL_MODES.chunked(2)
                Column(
                    modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 2.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(gridGap)
                ) {
                    rows.forEachIndexed { rowIdx, rowModes ->
                        val isFirstRow = rowIdx == 0
                        Row(horizontalArrangement = Arrangement.spacedBy(gridGap)) {
                            rowModes.forEachIndexed { colIdx, m ->
                                val isLeft = colIdx == 0
                                val isRight = colIdx == rowModes.lastIndex
                                val tileShape = RoundedCornerShape(
                                    topStart = if (isFirstRow && isLeft) outer else inner,
                                    topEnd = if (isFirstRow && isRight) outer else inner,
                                    bottomStart = inner,
                                    bottomEnd = inner
                                )
                                val isPinned = activeMode == m && state.sidecarRunning
                                val isAutoChild = isAutoMode && activeChildRoute == m
                                val isOn = isPinned || isAutoChild
                                Surface(
                                    onClick = { if (!isBusy) onSetMode(m) },
                                    shape = tileShape,
                                    color = if (isPinned) scheme.primaryContainer else scheme.surfaceContainerLow,
                                    modifier = Modifier.weight(1f).height(46.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = m,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = if (isOn) FontWeight.SemiBold else FontWeight.Medium,
                                            color = if (isPinned) scheme.onPrimaryContainer else scheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (isOn) {
                                            ExpressiveStatusPill(
                                                text = "ON",
                                                contentColor = if (isPinned) scheme.onPrimaryContainer else statusColors.success,
                                                containerColor = if (isPinned) {
                                                    scheme.onPrimaryContainer.copy(alpha = 0.16f)
                                                } else {
                                                    statusColors.success.copy(alpha = 0.2f)
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Full-width bottom segment for DIRECT (no proxy) so the 2D grid stays perfectly balanced
                    val isDirectPinned = activeMode == "NONE" && state.sidecarRunning
                    val isDirectChild = isAutoMode && (activeChildRoute == "NONE" || activeChildRoute == "DIRECT")
                    val isDirectOn = isDirectPinned || isDirectChild
                    Surface(
                        onClick = { if (!isBusy) onSetMode("NONE") },
                        shape = RoundedCornerShape(
                            topStart = inner,
                            topEnd = inner,
                            bottomStart = outer,
                            bottomEnd = outer
                        ),
                        color = if (isDirectPinned) scheme.primaryContainer else scheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth().height(46.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "DIRECT",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = if (isDirectOn) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (isDirectPinned) scheme.onPrimaryContainer else scheme.onSurface
                                )
                                Text(
                                    text = "No tunnel",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isDirectPinned) scheme.onPrimaryContainer.copy(alpha = 0.78f) else scheme.onSurfaceVariant
                                )
                            }
                            if (isDirectOn) {
                                ExpressiveStatusPill(
                                    text = "ON",
                                    contentColor = if (isDirectPinned) scheme.onPrimaryContainer else statusColors.success,
                                    containerColor = if (isDirectPinned) {
                                        scheme.onPrimaryContainer.copy(alpha = 0.16f)
                                    } else {
                                        statusColors.success.copy(alpha = 0.2f)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // 3. Runtime & Models (Clean 2-row segmented block)
    val readyDeps = state.dependencies.count { it.status == "ready" }
    val totalDeps = state.dependencies.size
    ExpressiveSectionLabel("Runtime & Catalog")
    Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
        ExpressiveSegment(0, 2) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Free Models Catalog", style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
                    Text(
                        text = "${state.models.size} model(s) synced to Chat Model Picker",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant
                    )
                }
                FormActionPill(
                    icon = Icons.Rounded.Refresh,
                    label = "Sync",
                    tint = scheme.primary,
                    containerColor = scheme.surfaceContainerHigh,
                    loading = state.busyAction?.contains("Syncing", ignoreCase = true) == true,
                    enabled = !isBusy
                ) { onRefreshModels() }
            }
        }

        ExpressiveSegment(1, 2, onClick = { showDependencies = !showDependencies }) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = if (depsNeedAttention) Icons.Rounded.ErrorOutline else Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = if (depsNeedAttention) statusColors.warning else statusColors.success,
                    modifier = Modifier.size(18.dp)
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Dependencies", style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
                    Text(
                        text = if (depsNeedAttention) "$readyDeps/$totalDeps ready · repair available"
                        else "$readyDeps/$totalDeps ready",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (depsNeedAttention) statusColors.warning else scheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = if (showDependencies) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = scheme.onSurfaceVariant
                )
            }
        }
    }

    if (showDependencies) {
        InfiniteDependenciesList(
            dependencies = state.dependencies,
            isBusy = isBusy,
            installed = true,
            onRepair = { onRunAction("repair") }
        )
    }

    // 4. Advanced Routing & Proxies (Collapsible)
    ExpressiveSectionLabel("Advanced")
    Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
        ExpressiveSegment(0, 2, onClick = { showRoutingOptions = !showRoutingOptions }) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(Icons.Rounded.Tune, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(20.dp))
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Rotation & Proxy Lists", style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
                    Text(
                        text = (if (optAuto) "Auto-rotate ON" else "Auto-rotate OFF") +
                            " · $optAttempts attempts" +
                            if (optCountry.isNotBlank()) " · $optCountry" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = if (showRoutingOptions) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = scheme.onSurfaceVariant
                )
            }
        }

        ExpressiveSegment(1, 2) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("Sidecar Diagnostics", style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
                        Text(
                            text = "Inspect probe status & recent IP history",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant
                        )
                    }
                    if (diagnosticsText.isNotBlank()) {
                        IconButton(
                            onClick = {
                                scope.launch {
                                    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("infinite-diag", diagnosticsText)))
                                }
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy diagnostics", tint = scheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                        }
                    }
                    FormActionPill(
                        icon = Icons.Rounded.Bolt,
                        label = if (loadingDiagnostics) "Loading…" else "Inspect",
                        tint = scheme.primary,
                        containerColor = scheme.surfaceContainerHigh,
                        loading = loadingDiagnostics,
                        enabled = !loadingDiagnostics
                    ) {
                        loadingDiagnostics = true
                        scope.launch {
                            onLoadDiagnostics()
                                .onSuccess { diagnosticsText = it }
                                .onFailure { diagnosticsText = it.message ?: "Failed" }
                            loadingDiagnostics = false
                        }
                    }
                }
                if (diagnosticsText.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = scheme.surfaceContainerLowest,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        SelectionContainer {
                            Text(
                                text = diagnosticsText,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.5.sp,
                                lineHeight = 15.sp,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showRoutingOptions) {
        Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
            ExpressiveSwitchRow(0, 6, "Auto-rotate on free limit", "Rotate exit IP and retry automatically on 429 limit", optAuto) { optAuto = it }
            ExpressiveSwitchRow(1, 6, "Rotate until it works", "Keep rotating until a clean exit answers", optRotateForever) { optRotateForever = it }
            ExpressiveSwitchRow(2, 6, "Goal auto-resume", "Automatically resume paused /goal runs", optAutoResumeGoal) { optAutoResumeGoal = it }
            ExpressiveSwitchRow(3, 6, "Reinforced WARP", "Stable WARP profile for strict networks", optWarpStable) { optWarpStable = it }
            ExpressiveSwitchRow(4, 6, "Fail closed", "Block direct fallback if all routes fail", optFailClosed) { optFailClosed = it }
            ExpressiveSwitchRow(5, 6, "Chain proxies via WARP", "Route HTTP proxies through WARP tunnel", optChainProxies) { optChainProxies = it }
        }

        FormList {
            section("Rotation attempts") {
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Attempts before giving up", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface, modifier = Modifier.weight(1f))
                    IconButton(onClick = { optAttempts = (optAttempts - 5).coerceAtLeast(5) }) {
                        Icon(Icons.Rounded.Remove, contentDescription = "Decrease")
                    }
                    Text("$optAttempts", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.SemiBold)
                    IconButton(onClick = { optAttempts = (optAttempts + 5).coerceAtMost(50) }) {
                        Icon(Icons.Rounded.Add, contentDescription = "Increase")
                    }
                }
            }
            section("Country code (optional)") {
                FormTextField(value = optCountry, placeholder = "e.g. US, SG", mono = true) { optCountry = it }
            }
            section("SOCKS5 proxy (optional)") {
                FormTextField(value = optSocks, placeholder = "socks5://127.0.0.1:1080", mono = true) { optSocks = it }
            }
            section("Proxy rotate webhook URL (optional)") {
                FormTextField(value = optRotateUrl, placeholder = "https://…", mono = true) { optRotateUrl = it }
            }
            section("Custom HTTP proxies") {
                FormTextField(
                    value = optCustomProxies,
                    placeholder = "One proxy per line",
                    mono = true,
                    singleLine = false,
                    minLines = 3,
                    maxLines = 8
                ) { optCustomProxies = it }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FormTextField(
                        value = proxyFetchUrl,
                        placeholder = "Fetch proxy list URL",
                        mono = true,
                        modifier = Modifier.weight(1f)
                    ) { proxyFetchUrl = it }
                    FilledTonalButton(
                        onClick = {
                            if (proxyFetchUrl.isNotBlank() && !fetchingProxies) {
                                fetchingProxies = true
                                proxyFetchError = null
                                scope.launch {
                                    onFetchProxyList(proxyFetchUrl.trim())
                                        .onSuccess { list ->
                                            optCustomProxies = list
                                            proxyFetchUrl = ""
                                        }
                                        .onFailure { proxyFetchError = it.message }
                                    fetchingProxies = false
                                }
                            }
                        },
                        enabled = proxyFetchUrl.isNotBlank() && !fetchingProxies,
                        shape = CircleShape
                    ) { Text(if (fetchingProxies) "…" else "Fetch") }
                }
                if (!proxyFetchError.isNullOrBlank()) {
                    Text(proxyFetchError.orEmpty(), style = MaterialTheme.typography.bodySmall, color = scheme.error)
                }
            }
            footer {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            onSaveOptions(
                                InfiniteOptionsData(
                                    auto = optAuto,
                                    rotateForever = optRotateForever,
                                    autoResumeGoal = optAutoResumeGoal,
                                    warpStable = optWarpStable,
                                    failClosed = optFailClosed,
                                    chainProxiesViaWarp = optChainProxies,
                                    attempts = optAttempts,
                                    country = optCountry.trim(),
                                    custom = optCustomProxies.trim(),
                                    rotateUrl = optRotateUrl.trim(),
                                    socks = optSocks.trim()
                                )
                            )
                        },
                        enabled = !isBusy,
                        shape = CircleShape,
                        modifier = Modifier.weight(1f)
                    ) { Text("Save options") }
                    OutlinedButton(onClick = onResetDefaults, enabled = !isBusy, shape = CircleShape) { Text("Defaults") }
                }
            }
        }
    }
}

// ─── Shared Helpers ──────────────────────────────────────────────────────────

@Composable
private fun ModelSearchPickerDialog(
    availableModels: List<String>,
    initiallySelected: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (List<String>) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(initiallySelected.toSet()) }
    val filtered = remember(availableModels, query) {
        val q = query.trim().lowercase(Locale.US)
        if (q.isEmpty()) availableModels
        else availableModels.filter { it.lowercase(Locale.US).contains(q) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Select Models (${selected.size})") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search models…") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    singleLine = true,
                    shape = CircleShape,
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedContainerColor = scheme.surfaceContainerHigh,
                        focusedContainerColor = scheme.surfaceContainerHigh,
                        unfocusedBorderColor = Color.Transparent
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                    items(filtered, key = { it }) { model ->
                        val checked = model in selected
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    selected = if (checked) selected - model else selected + model
                                }
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { isChecked ->
                                    selected = if (isChecked) selected + model else selected - model
                                }
                            )
                            Text(
                                text = model,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 12.sp,
                                color = scheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(availableModels.filter { it in selected } + selected.filter { it !in availableModels }) }) {
                Text("Confirm")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

// ─── Sub-Page 0: Agy Account (Signed-in Segmented List + Usage + Logout + Add Dialog) ─

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun AgyAccountsPage(
    overview: AgyOverviewData,
    agyJob: EnvToolJobData?,
    checkingUpdates: Boolean,
    oauth: AgyOAuthStateData,
    quota: AgyQuotaData,
    showAddDialog: Boolean,
    onDismissAddDialog: () -> Unit,
    onOpenAddDialog: () -> Unit,
    onRefresh: (Boolean) -> Unit,
    onRunBinaryAction: (String) -> Unit,
    onSwitchAccount: (String) -> Unit,
    onLogoutAccount: (String) -> Unit,
    onFetchUsage: (String?) -> Unit,
    onStartOAuth: () -> Unit,
    onSubmitOAuthCode: (String) -> Unit,
    onCancelOAuth: () -> Unit,
    onBackupVault: () -> Unit,
    onRestoreVault: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current
    var confirmLogout by remember { mutableStateOf<AgyAccountItem?>(null) }
    var confirmUninstall by remember { mutableStateOf(false) }
    var showQuotaSheet by remember { mutableStateOf(false) }
    var quotaTargetProfileId by remember { mutableStateOf<String?>(null) }
    val activeJob = agyJob ?: overview.job
    val showProgressCard = activeJob != null && (activeJob.status == "running" || activeJob.status == "error")
    val isBusy = activeJob?.status == "running"

    LaunchedEffect(Unit) {
        onRefresh(true)
    }

    if (confirmUninstall) {
        AlertDialog(
            onDismissRequest = { confirmUninstall = false },
            title = { Text("Remove Agy Binary?") },
            text = { Text("Removes only the standalone agy binary from this container. Your signed-in account backup stays preserved.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmUninstall = false
                    onRunBinaryAction("uninstall")
                }) { Text("Uninstall", color = scheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmUninstall = false }) { Text("Cancel") }
            }
        )
    }

    confirmLogout?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmLogout = null },
            title = { Text("Logout Account?") },
            text = { Text("Sign out ${target.email} from this container?") },
            confirmButton = {
                TextButton(onClick = {
                    onLogoutAccount(target.id)
                    confirmLogout = null
                }) { Text("Logout", color = scheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmLogout = null }) { Text("Cancel") }
            }
        )
    }

    if (showAddDialog) {
        AddAgyAccountDialog(
            oauth = oauth,
            installed = overview.installed,
            onStartOAuth = onStartOAuth,
            onSubmitOAuthCode = onSubmitOAuthCode,
            onCancelOAuth = onCancelOAuth,
            onRestoreVault = {
                onDismissAddDialog()
                onRestoreVault()
            },
            onDismiss = {
                if (oauth.active) onCancelOAuth()
                onDismissAddDialog()
            }
        )
    }

    if (showQuotaSheet) {
        AgyQuotaBottomSheet(
            quota = quota,
            onRefresh = { onFetchUsage(quotaTargetProfileId) },
            onDismiss = { showQuotaSheet = false }
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        ExpressiveSectionLabel("Agy Binary")
        TextButton(
            onClick = { onRefresh(true) },
            enabled = !checkingUpdates && !isBusy
        ) {
            if (checkingUpdates) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(6.dp))
                Text("Checking…")
            } else {
                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Check updates")
            }
        }
    }

    val binSegCount = if (showProgressCard) 2 else 1
    Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
        ExpressiveSegment(index = 0, count = binSegCount) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ExpressiveIconBadge(
                        icon = Icons.Rounded.Bolt,
                        tone = if (overview.installed) BadgeTone.PRIMARY else BadgeTone.SECONDARY
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Standalone agy binary",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurface
                        )
                        Text(
                            text = if (overview.installed) {
                                "Installed in /usr/local/bin/agy · idle when not using Agy models"
                            } else {
                                "Required only when using Agy models (0 overhead when idle)"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant
                        )
                    }
                }

                if (overview.installed && !overview.installedVersion.isNullOrBlank()) {
                    val verText = if (overview.updateAvailable && !overview.latestVersion.isNullOrBlank()) {
                        "v${overview.installedVersion} → v${overview.latestVersion}"
                    } else {
                        "v${overview.installedVersion}"
                    }
                    Text(
                        text = verText,
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = if (overview.updateAvailable) scheme.primary else scheme.onSurfaceVariant
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!overview.installed) {
                        FormActionPill(
                            icon = Icons.Rounded.Download,
                            label = if (isBusy) "Installing…" else "Install binary",
                            tint = scheme.primary,
                            containerColor = scheme.surfaceContainerHigh,
                            loading = isBusy,
                            enabled = !isBusy
                        ) { onRunBinaryAction("install") }
                    } else {
                        if (overview.updateAvailable) {
                            FormActionPill(
                                icon = Icons.Rounded.ArrowUpward,
                                label = if (isBusy) "Updating…" else "Update",
                                tint = scheme.primary,
                                containerColor = scheme.surfaceContainerHigh,
                                loading = isBusy,
                                enabled = !isBusy
                            ) { onRunBinaryAction("update") }
                        } else {
                            Surface(
                                shape = CircleShape,
                                color = statusColors.success.copy(alpha = 0.16f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = null,
                                        tint = statusColors.success,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = "Latest",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = statusColors.success
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.weight(1f))

                        FormActionPill(
                            icon = Icons.Rounded.Delete,
                            label = "Uninstall",
                            tint = scheme.error,
                            containerColor = scheme.surfaceContainerHigh,
                            enabled = !isBusy
                        ) { confirmUninstall = true }
                    }
                }
            }
        }

        if (showProgressCard && activeJob != null) {
            val isErr = activeJob.status == "error"
            ExpressiveSegment(index = 1, count = binSegCount) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (isErr) scheme.errorContainer.copy(alpha = 0.45f) else scheme.surfaceContainerHigh)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (isErr) {
                            Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = scheme.error, modifier = Modifier.size(16.dp))
                        } else {
                            CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp, color = scheme.primary)
                        }
                        Text(
                            text = "${activeJob.action.replaceFirstChar { it.uppercase() }} agy binary · ${activeJob.phase}",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isErr) scheme.error else scheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        if (!isErr) {
                            Text(
                                text = "${(activeJob.progress * 100).toInt()}%",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                color = scheme.primary
                            )
                        }
                    }
                    if (!isErr) {
                        if (activeJob.progress <= 0.1f) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        } else {
                            LinearProgressIndicator(
                                progress = { activeJob.progress },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    val tailLines = activeJob.log.lines().filter { it.isNotBlank() }.takeLast(4).joinToString("\n")
                    if (tailLines.isNotBlank()) {
                        Text(
                            text = tailLines,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.5.sp,
                            lineHeight = 14.sp,
                            color = scheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    if (overview.accounts.isEmpty()) {
        ExpressiveCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ExpressiveIconBadge(icon = Icons.Rounded.AccountCircle, tone = BadgeTone.TERTIARY, size = 48.dp)
                Text("No Agy account signed in", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                Text(
                    text = "Sign in with Google or restore an existing Agy backup ZIP to use Gemini Neon, Carbon, Helium, and Claude 5.5 models.",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onOpenAddDialog,
                        enabled = overview.installed,
                        shapes = ButtonDefaults.shapes()
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Add Account")
                    }
                    OutlinedButton(onClick = onRestoreVault, shape = CircleShape) {
                        Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Restore ZIP")
                    }
                }
            }
        }
        return
    }

    ExpressiveSectionLabel("Signed-In Accounts (${overview.accounts.size})")
    Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
        overview.accounts.forEachIndexed { idx, acct ->
            ExpressiveSegment(
                index = idx,
                count = overview.accounts.size,
                selected = acct.active,
                onClick = { if (!acct.active) onSwitchAccount(acct.id) }
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        ExpressiveIconBadge(
                            icon = Icons.Rounded.AccountCircle,
                            tone = if (acct.active) BadgeTone.PRIMARY else BadgeTone.SECONDARY
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = acct.email,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (acct.active) "Active account · ${overview.modelsCount} model(s) ready"
                                else "Tap to switch active account",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (acct.active) statusColors.success else scheme.onSurfaceVariant
                            )
                        }
                        if (acct.active) {
                            Surface(
                                shape = CircleShape,
                                color = statusColors.success.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = "Active",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = statusColors.success,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FormActionPill(
                            icon = Icons.Rounded.DonutLarge,
                            label = "Usage",
                            tint = scheme.primary,
                            containerColor = scheme.surfaceContainerHigh
                        ) {
                            quotaTargetProfileId = acct.id
                            onFetchUsage(acct.id)
                            showQuotaSheet = true
                        }

                        Spacer(Modifier.weight(1f))

                        FormActionPill(
                            icon = Icons.AutoMirrored.Rounded.Logout,
                            label = "Logout",
                            tint = scheme.error,
                            containerColor = scheme.surfaceContainerHigh
                        ) {
                            confirmLogout = acct
                        }
                    }
                }
            }
        }
    }

    OutlinedButton(
        onClick = onBackupVault,
        modifier = Modifier.fillMaxWidth(),
        shape = CircleShape
    ) {
        Icon(Icons.Rounded.Backup, contentDescription = null, modifier = Modifier.size(17.dp))
        Spacer(Modifier.width(8.dp))
        Text("Backup Accounts (ZIP)")
    }
}

@Composable
private fun AddAgyAccountDialog(
    oauth: AgyOAuthStateData,
    installed: Boolean,
    onStartOAuth: () -> Unit,
    onSubmitOAuthCode: (String) -> Unit,
    onCancelOAuth: () -> Unit,
    onRestoreVault: () -> Unit,
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val clipboard = LocalClipboard.current
    val uriHandler = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var codeInput by remember { mutableStateOf("") }
    var startedOnce by remember { mutableStateOf(false) }

    LaunchedEffect(oauth.active, oauth.error) {
        if (oauth.active) {
            startedOnce = true
        } else if (startedOnce && oauth.error.isNullOrBlank()) {
            onDismiss()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Agy Account") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (!oauth.active) {
                    Text(
                        text = "Sign in with Google to authorize Antigravity CLI, or restore a saved accounts backup ZIP.",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant
                    )
                    Button(
                        onClick = onStartOAuth,
                        enabled = installed,
                        modifier = Modifier.fillMaxWidth(),
                        shape = CircleShape
                    ) {
                        Icon(Icons.Rounded.Login, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Sign in with Google")
                    }
                    HorizontalDivider()
                    OutlinedButton(
                        onClick = onRestoreVault,
                        modifier = Modifier.fillMaxWidth(),
                        shape = CircleShape
                    ) {
                        Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Restore Backup ZIP")
                    }
                } else {
                    if (oauth.authUrl.isNullOrBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(
                                text = oauth.statusMessage.ifBlank { "Generating Google sign-in link…" },
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant
                            )
                        }
                    } else {
                        Text(
                            text = "1. Open the link below and sign in with your Google account.\n2. Copy the authorization code (or full redirect URL) and paste it here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { runCatching { uriHandler.openUri(oauth.authUrl) } },
                                modifier = Modifier.weight(1f),
                                shape = CircleShape
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Open Browser")
                            }
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("agy-oauth-url", oauth.authUrl)))
                                    }
                                },
                                shape = CircleShape
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy link", modifier = Modifier.size(16.dp))
                            }
                        }

                        FormFieldTitle("Authorization code") {
                            IconButton(
                                onClick = {
                                    scope.launch {
                                        val pasted = clipboard.getClipEntry()?.clipData?.getItemAt(0)?.text?.toString()?.trim().orEmpty()
                                        if (pasted.isNotBlank()) codeInput = pasted
                                    }
                                },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Rounded.ContentPaste, contentDescription = "Paste", tint = scheme.primary, modifier = Modifier.size(18.dp))
                            }
                        }
                        FormTextField(
                            value = codeInput,
                            placeholder = "Paste code or callback URL…",
                            mono = true
                        ) { codeInput = it }

                        Button(
                            onClick = { onSubmitOAuthCode(codeInput) },
                            enabled = codeInput.isNotBlank() && !oauth.verifying,
                            modifier = Modifier.fillMaxWidth(),
                            shape = CircleShape
                        ) {
                            if (oauth.verifying) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = scheme.onPrimary)
                                Spacer(Modifier.width(8.dp))
                                Text("Verifying…")
                            } else {
                                Text("Verify & Sign In")
                            }
                        }
                    }

                    if (oauth.statusMessage.isNotBlank() && !oauth.authUrl.isNullOrBlank()) {
                        Text(
                            text = oauth.statusMessage,
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant
                        )
                    }
                }

                if (!oauth.error.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = scheme.errorContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = oauth.error,
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onErrorContainer,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (oauth.active) {
                TextButton(onClick = {
                    onCancelOAuth()
                    onDismiss()
                }) { Text("Cancel Login") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgyQuotaBottomSheet(
    quota: AgyQuotaData,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = scheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Agy Usage", style = MaterialTheme.typography.titleLarge, color = scheme.onSurface)
                    val meta = listOfNotNull(
                        quota.email?.takeIf { it.isNotBlank() },
                        quota.tier?.takeIf { it.isNotBlank() }
                    ).joinToString(" · ")
                    if (meta.isNotBlank()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(onClick = onRefresh, enabled = !quota.loading) {
                    if (quota.loading) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh usage", tint = scheme.onSurfaceVariant)
                    }
                }
            }

            if (quota.loading && quota.rows.isEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.2.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Checking Agy quota…", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                }
            }

            if (!quota.error.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = scheme.errorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = quota.error,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onErrorContainer,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            if (!quota.loading && quota.rows.isEmpty() && quota.error.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = scheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "No usage data returned yet. Tap refresh to check again.",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }

            val grouped = remember(quota.rows) { quota.rows.groupBy { it.group } }
            grouped.forEach { (groupName, rows) ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ExpressiveSectionLabel(groupName)
                    Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
                        rows.forEachIndexed { idx, row ->
                            val pct = row.percent
                            val barColor = when {
                                row.disabled || (pct != null && pct <= 15) -> scheme.error
                                pct != null && pct <= 35 -> statusColors.warning
                                else -> scheme.primary
                            }
                            ExpressiveSegment(index = idx, count = rows.size) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 15.dp, vertical = 13.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = row.label,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Medium,
                                            color = scheme.onSurface,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Surface(
                                            shape = CircleShape,
                                            color = barColor.copy(alpha = 0.16f)
                                        ) {
                                            Text(
                                                text = row.remaining,
                                                fontFamily = JetBrainsMonoFamily,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = barColor,
                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                                            )
                                        }
                                    }

                                    if (pct != null) {
                                        LinearProgressIndicator(
                                            progress = { (pct.coerceIn(0, 100) / 100f) },
                                            color = barColor,
                                            trackColor = scheme.surfaceContainerHighest,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(6.dp)
                                                .clip(CircleShape)
                                        )
                                    }

                                    val resetInfo = row.resetAt?.takeIf { it.isNotBlank() }
                                        ?: row.description?.takeIf { it.isNotBlank() }
                                    if (!resetInfo.isNullOrBlank()) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Schedule,
                                                contentDescription = null,
                                                tint = scheme.onSurfaceVariant,
                                                modifier = Modifier.size(13.dp)
                                            )
                                            Text(
                                                text = resetInfo,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = scheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    if (!row.description.isNullOrBlank() && !row.resetAt.isNullOrBlank() && row.description != row.resetAt) {
                                        Text(
                                            text = row.description,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = scheme.onSurfaceVariant.copy(alpha = 0.85f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
