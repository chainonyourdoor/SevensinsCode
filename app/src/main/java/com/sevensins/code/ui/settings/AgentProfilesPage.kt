package com.sevensins.code.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sevensins.code.data.AgentProfileDetail
import com.sevensins.code.data.AgentProfileSummary
import com.sevensins.code.data.PendingSkillProposal
import com.sevensins.code.data.ProfileMemoryItem
import com.sevensins.code.data.ProfileSkillItem
import com.sevensins.code.data.ProfilesOverviewData
import com.sevensins.code.ui.theme.BadgeTone
import com.sevensins.code.ui.theme.ExpressiveCard
import com.sevensins.code.ui.theme.ExpressiveIconBadge
import com.sevensins.code.ui.theme.ExpressiveNavRow
import com.sevensins.code.ui.theme.ExpressiveSectionLabel
import com.sevensins.code.ui.theme.FormActionCard
import com.sevensins.code.ui.theme.FormActionPill
import com.sevensins.code.ui.theme.FormFieldTitle
import com.sevensins.code.ui.theme.FormList
import com.sevensins.code.ui.theme.FormPrimaryButton
import com.sevensins.code.ui.theme.FormStatusChip
import com.sevensins.code.ui.theme.FormTextField
import com.sevensins.code.ui.theme.JetBrainsMonoFamily
import com.sevensins.code.ui.theme.LocalStatusColors
import com.sevensins.code.ui.theme.SettingsSegmentGap

internal enum class ProfileSubRoute {
    HUB,
    DETAIL,
    MEMORY,
    SKILLS
}

// ─── 1) Profiles Hub (Unified FormActionCard pill style matching Custom Provider) ─

@Composable
internal fun AgentProfilesHubPage(
    overview: ProfilesOverviewData,
    showCreateDialog: Boolean,
    onDismissCreateDialog: () -> Unit,
    onRefresh: () -> Unit,
    onCreateProfile: (name: String, description: String, autoLearnSkills: Boolean) -> Unit,
    onActivateProfile: (String) -> Unit,
    onOpenProfile: (String) -> Unit,
    onDeleteProfile: (String) -> Unit,
    onApproveSkill: (String) -> Unit,
    onDismissSkill: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current
    var confirmDelete by remember { mutableStateOf<AgentProfileSummary?>(null) }

    LaunchedEffect(Unit) { onRefresh() }

    confirmDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete Agent Profile?") },
            text = { Text("Delete '${target.name}' and its SOUL.md, AGENTS.md, memory, and skills from Linux?") },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteProfile(target.id)
                    confirmDelete = null
                }) { Text("Delete", color = scheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text("Cancel") }
            }
        )
    }

    if (showCreateDialog) {
        var newName by remember { mutableStateOf("") }
        var newDesc by remember { mutableStateOf("") }
        var newAutoLearn by remember { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = onDismissCreateDialog,
            title = { Text("New Agent Profile") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FormFieldTitle("Profile name")
                    FormTextField(newName, "e.g. Rust Systems Engineer") { newName = it }
                    FormFieldTitle("Description (optional)")
                    FormTextField(newDesc, "Short summary of this agent's role") { newDesc = it }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Auto-learn skills", style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
                            Text(
                                "Propose newly discovered skills for approval",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = newAutoLearn, onCheckedChange = { newAutoLearn = it })
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = newName.isNotBlank(),
                    onClick = {
                        onCreateProfile(newName.trim(), newDesc.trim(), newAutoLearn)
                        onDismissCreateDialog()
                    }
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = onDismissCreateDialog) { Text("Cancel") }
            }
        )
    }

    if (overview.pendingSkills.isNotEmpty()) {
        ExpressiveSectionLabel("Pending Learned Skills (${overview.pendingSkills.size})")
        Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
            overview.pendingSkills.forEachIndexed { idx, prop ->
                PendingSkillActionCard(
                    index = idx,
                    count = overview.pendingSkills.size,
                    proposal = prop,
                    onApprove = { onApproveSkill(prop.id) },
                    onDismiss = { onDismissSkill(prop.id) }
                )
            }
        }
    }

    ExpressiveSectionLabel("Profiles (${overview.profiles.size})")
    if (overview.profiles.isEmpty()) {
        ExpressiveCard {
            Text(
                text = "Loading agent profiles…",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp)
            )
        }
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
        overview.profiles.forEachIndexed { idx, prof ->
            val sub = buildString {
                if (prof.description.isNotBlank()) {
                    append(prof.description)
                    append(" · ")
                }
                append("${prof.memoriesCount} memory · ${prof.skillsCount} skill(s)")
            }
            FormActionCard(
                index = idx,
                count = overview.profiles.size,
                title = prof.name,
                subtitle = sub,
                subtitleMono = true,
                selected = prof.active,
                onClick = { onOpenProfile(prof.id) },
                trailingHeader = if (prof.active) {
                    {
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
                } else null,
                leftActions = {
                    if (!prof.active) {
                        FormActionPill(
                            icon = Icons.Rounded.Check,
                            label = "Activate",
                            tint = scheme.primary
                        ) { onActivateProfile(prof.id) }
                    }
                },
                rightActions = {
                    FormActionPill(
                        icon = Icons.Rounded.Edit,
                        label = "Configure",
                        tint = scheme.onSurface
                    ) { onOpenProfile(prof.id) }
                    if (overview.profiles.size > 1) {
                        FormActionPill(
                            icon = Icons.Rounded.Delete,
                            label = "Delete",
                            tint = scheme.error
                        ) { confirmDelete = prof }
                    }
                }
            )
        }
    }
}

// ─── 2) Profile Detail Hub (Card Menus: SOUL.md dialog, AGENTS.md dialog, Memory page, Skills page) ─

@Composable
internal fun AgentProfileDetailPage(
    detail: AgentProfileDetail,
    pendingSkillsCount: Int,
    onUpdateMeta: (id: String, name: String, description: String, autoLearnSkills: Boolean) -> Unit,
    onSaveFile: (id: String, target: String, content: String) -> Unit,
    onOpenMemoryPage: () -> Unit,
    onOpenSkillsPage: () -> Unit
) {
    var nameDraft by remember(detail.id, detail.name) { mutableStateOf(detail.name) }
    var descDraft by remember(detail.id, detail.description) { mutableStateOf(detail.description) }
    var autoLearnDraft by remember(detail.id, detail.autoLearnSkills) { mutableStateOf(detail.autoLearnSkills) }
    var editingDoc by remember(detail.id) { mutableStateOf<String?>(null) } // "soul" | "agents" | null

    val metaDirty = nameDraft.trim() != detail.name || descDraft.trim() != detail.description
    val enabledMemCount = detail.memories.count { it.enabled }
    val enabledSkillCount = detail.skills.count { it.enabled }

    if (editingDoc != null) {
        val isSoul = editingDoc == "soul"
        ProfileMarkdownEditorDialog(
            title = if (isSoul) "SOUL.md" else "AGENTS.md",
            subtitle = if (isSoul) {
                "/var/lib/sevensinscode/profiles/${detail.id}/SOUL.md"
            } else {
                "/var/lib/sevensinscode/profiles/${detail.id}/AGENTS.md"
            },
            initialContent = if (isSoul) detail.soul else detail.agents,
            placeholder = if (isSoul) {
                "# SOUL.md\nDefine personality, tone, and principles…"
            } else {
                "# AGENTS.md\nDefine operating rules, coding workflow, and verification habits…"
            },
            onDismiss = { editingDoc = null },
            onSave = { content ->
                onSaveFile(detail.id, editingDoc!!, content)
                editingDoc = null
            }
        )
    }

    ExpressiveSectionLabel("Profile Identity")
    FormList {
        section("Profile name") {
            FormTextField(nameDraft, "Agent name") { nameDraft = it }
        }
        section("Description") {
            FormTextField(descDraft, "Short description of role") { descDraft = it }
        }
        switchRow(
            title = "Auto-learn skills",
            subtitle = "Propose newly learned reusable skills with an Add / Dismiss card in chat",
            checked = autoLearnDraft,
            onCheckedChange = {
                autoLearnDraft = it
                onUpdateMeta(detail.id, nameDraft.trim().ifBlank { detail.name }, descDraft.trim(), it)
            }
        )
        if (metaDirty) {
            footer {
                FormPrimaryButton(
                    label = "Save profile details",
                    icon = Icons.Rounded.Check,
                    enabled = nameDraft.isNotBlank(),
                    onClick = {
                        onUpdateMeta(detail.id, nameDraft.trim(), descDraft.trim(), autoLearnDraft)
                    }
                )
            }
        }
    }

    ExpressiveSectionLabel("Configuration")
    Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
        ExpressiveNavRow(
            index = 0,
            count = 4,
            title = "SOUL.md",
            subtitle = firstPreviewLine(detail.soul, "Tap to edit persona, voice & core principles"),
            icon = Icons.Rounded.Psychology,
            tone = BadgeTone.PRIMARY,
            badgeText = if (detail.soul.isBlank()) "Empty" else null,
            onClick = { editingDoc = "soul" }
        )
        ExpressiveNavRow(
            index = 1,
            count = 4,
            title = "AGENTS.md",
            subtitle = firstPreviewLine(detail.agents, "Tap to edit operating rules & coding workflow"),
            icon = Icons.Rounded.Description,
            tone = BadgeTone.SECONDARY,
            badgeText = if (detail.agents.isBlank()) "Empty" else null,
            onClick = { editingDoc = "agents" }
        )
        ExpressiveNavRow(
            index = 2,
            count = 4,
            title = "Memory",
            subtitle = if (detail.memories.isEmpty()) "No profile memories saved yet"
            else "$enabledMemCount enabled · ${detail.memories.size} total",
            icon = Icons.Rounded.BookmarkBorder,
            tone = BadgeTone.TERTIARY,
            badgeText = "${detail.memories.size}",
            onClick = onOpenMemoryPage
        )
        ExpressiveNavRow(
            index = 3,
            count = 4,
            title = "Skills",
            subtitle = if (detail.skills.isEmpty()) "No skills installed yet · auto-learn proposals appear here"
            else "$enabledSkillCount enabled · ${detail.skills.size} total",
            icon = Icons.Rounded.AutoAwesome,
            tone = BadgeTone.PRIMARY,
            badgeText = if (pendingSkillsCount > 0) "$pendingSkillsCount new" else "${detail.skills.size}",
            onClick = onOpenSkillsPage
        )
    }
}

// ─── 3) Dedicated Memory Sub-Page (Top-right Switch + Edit & Delete Pills) ──

@Composable
internal fun AgentProfileMemoryPage(
    detail: AgentProfileDetail,
    showAddDialog: Boolean,
    onDismissAddDialog: () -> Unit,
    onOpenAddDialog: () -> Unit,
    onAddMemory: (id: String, content: String) -> Unit,
    onUpdateMemory: (id: String, memId: String, content: String?, enabled: Boolean?) -> Unit,
    onDeleteMemory: (id: String, memId: String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var editingMemory by remember { mutableStateOf<ProfileMemoryItem?>(null) }
    var confirmDelete by remember { mutableStateOf<ProfileMemoryItem?>(null) }

    confirmDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete memory?") },
            text = { Text(target.content.take(180)) },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteMemory(detail.id, target.id)
                    confirmDelete = null
                }) { Text("Delete", color = scheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text("Cancel") }
            }
        )
    }

    if (showAddDialog || editingMemory != null) {
        val target = editingMemory
        var draft by remember(target?.id, showAddDialog) { mutableStateOf(target?.content.orEmpty()) }
        AlertDialog(
            onDismissRequest = {
                editingMemory = null
                onDismissAddDialog()
            },
            title = { Text(if (target == null) "Add Memory" else "Edit Memory") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FormFieldTitle("Synced directly to MEMORY.md on Linux")
                    FormTextField(
                        value = draft,
                        placeholder = "Fact, preference, or standing instruction…",
                        singleLine = false,
                        minLines = 4,
                        maxLines = 10
                    ) { draft = it }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = draft.isNotBlank(),
                    onClick = {
                        if (target == null) {
                            onAddMemory(detail.id, draft.trim())
                        } else {
                            onUpdateMemory(detail.id, target.id, draft.trim(), null)
                        }
                        editingMemory = null
                        onDismissAddDialog()
                    }
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = {
                    editingMemory = null
                    onDismissAddDialog()
                }) { Text("Cancel") }
            }
        )
    }

    if (detail.memories.isEmpty()) {
        ExpressiveCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ExpressiveIconBadge(icon = Icons.Rounded.BookmarkBorder, tone = BadgeTone.TERTIARY, size = 48.dp)
                Text("No memories in ${detail.name}", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                Text(
                    text = "Add persistent facts, preferences, or standing rules synced directly to Linux.",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                Button(onClick = onOpenAddDialog, shape = CircleShape) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add Memory")
                }
            }
        }
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
        detail.memories.forEachIndexed { idx, mem ->
            FormActionCard(
                index = idx,
                count = detail.memories.size,
                title = mem.content,
                subtitle = if (mem.enabled) "Active in prompts & MEMORY.md" else "Disabled (paused)",
                subtitleMono = true,
                enabledToggle = mem.enabled,
                onEnabledToggleChange = { checked ->
                    onUpdateMemory(detail.id, mem.id, null, checked)
                },
                rightActions = {
                    FormActionPill(
                        icon = Icons.Rounded.Edit,
                        label = "Edit",
                        tint = scheme.onSurface
                    ) { editingMemory = mem }
                    FormActionPill(
                        icon = Icons.Rounded.Delete,
                        label = "Delete",
                        tint = scheme.error
                    ) { confirmDelete = mem }
                }
            )
        }
    }
}

// ─── 4) Dedicated Skills Sub-Page (Top-right Switch + Preview / Edit / Delete Pills) ─

@Composable
internal fun AgentProfileSkillsPage(
    detail: AgentProfileDetail,
    pendingSkills: List<PendingSkillProposal>,
    showAddDialog: Boolean,
    onDismissAddDialog: () -> Unit,
    onOpenAddDialog: () -> Unit,
    onUpsertSkill: (id: String, slug: String?, name: String, description: String, content: String) -> Unit,
    onToggleSkill: (id: String, slug: String, enabled: Boolean) -> Unit,
    onDeleteSkill: (id: String, slug: String) -> Unit,
    onApproveSkill: (String) -> Unit,
    onDismissSkill: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var editingSkill by remember { mutableStateOf<ProfileSkillItem?>(null) }
    var confirmDelete by remember { mutableStateOf<ProfileSkillItem?>(null) }
    var previewSlug by remember { mutableStateOf<String?>(null) }

    confirmDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete skill?") },
            text = { Text("Remove '${target.name}' (SKILL.md) from ${detail.name} on Linux?") },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteSkill(detail.id, target.slug)
                    confirmDelete = null
                }) { Text("Delete", color = scheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) { Text("Cancel") }
            }
        )
    }

    if (showAddDialog || editingSkill != null) {
        val target = editingSkill
        var sName by remember(target?.slug, showAddDialog) { mutableStateOf(target?.name.orEmpty()) }
        var sDesc by remember(target?.slug, showAddDialog) { mutableStateOf(target?.description.orEmpty()) }
        var sBody by remember(target?.slug, showAddDialog) { mutableStateOf(target?.content.orEmpty()) }

        AlertDialog(
            onDismissRequest = {
                editingSkill = null
                onDismissAddDialog()
            },
            title = { Text(if (target == null) "Add Skill" else "Edit Skill") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FormFieldTitle("Skill name")
                    FormTextField(sName, "e.g. Android Compose Release") { sName = it }
                    FormFieldTitle("Description")
                    FormTextField(sDesc, "When should the agent apply this skill?") { sDesc = it }
                    FormFieldTitle("Instructions (SKILL.md)")
                    FormTextField(
                        value = sBody,
                        placeholder = "Step-by-step reusable instructions…",
                        mono = true,
                        singleLine = false,
                        minLines = 6,
                        maxLines = 14
                    ) { sBody = it }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = sName.isNotBlank() && sBody.isNotBlank(),
                    onClick = {
                        onUpsertSkill(detail.id, target?.slug, sName.trim(), sDesc.trim(), sBody.trim())
                        editingSkill = null
                        onDismissAddDialog()
                    }
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = {
                    editingSkill = null
                    onDismissAddDialog()
                }) { Text("Cancel") }
            }
        )
    }

    val profilePending = pendingSkills.filter { it.profileId == detail.id }
    if (profilePending.isNotEmpty()) {
        ExpressiveSectionLabel("Awaiting Approval (${profilePending.size})")
        Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
            profilePending.forEachIndexed { idx, prop ->
                PendingSkillActionCard(
                    index = idx,
                    count = profilePending.size,
                    proposal = prop,
                    onApprove = { onApproveSkill(prop.id) },
                    onDismiss = { onDismissSkill(prop.id) }
                )
            }
        }
    }

    if (detail.skills.isEmpty()) {
        ExpressiveCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ExpressiveIconBadge(icon = Icons.Rounded.AutoAwesome, tone = BadgeTone.PRIMARY, size = 48.dp)
                Text("No skills in ${detail.name}", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                Text(
                    text = "Add reusable skills manually or approve newly learned skills suggested during chat.",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                Button(onClick = onOpenAddDialog, shape = CircleShape) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add Skill")
                }
            }
        }
        return
    }

    ExpressiveSectionLabel("Installed Skills (${detail.skills.size})")
    Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
        detail.skills.forEachIndexed { idx, sk ->
            val previewing = previewSlug == sk.slug
            FormActionCard(
                index = idx,
                count = detail.skills.size,
                title = sk.name,
                subtitle = sk.description.ifBlank { sk.slug },
                enabledToggle = sk.enabled,
                onEnabledToggleChange = { checked ->
                    onToggleSkill(detail.id, sk.slug, checked)
                },
                bodyExtra = if (previewing && sk.content.isNotBlank()) {
                    {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = scheme.surfaceContainerHigh,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = sk.content,
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 11.sp,
                                lineHeight = 16.sp,
                                color = scheme.onSurface,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                } else null,
                leftActions = {
                    FormActionPill(
                        icon = if (previewing) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                        label = if (previewing) "Hide" else "Preview",
                        tint = scheme.primary
                    ) { previewSlug = if (previewing) null else sk.slug }
                },
                rightActions = {
                    FormActionPill(
                        icon = Icons.Rounded.Edit,
                        label = "Edit",
                        tint = scheme.onSurface
                    ) { editingSkill = sk }
                    FormActionPill(
                        icon = Icons.Rounded.Delete,
                        label = "Delete",
                        tint = scheme.error
                    ) { confirmDelete = sk }
                }
            )
        }
    }
}

// ─── Shared Dialogs & Helpers ───────────────────────────────────────────────

@Composable
private fun ProfileMarkdownEditorDialog(
    title: String,
    subtitle: String,
    initialContent: String,
    placeholder: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var draft by remember(title, initialContent) { mutableStateOf(initialContent) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title)
                Text(
                    text = subtitle,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.5.sp,
                    color = scheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FormTextField(
                    value = draft,
                    placeholder = placeholder,
                    mono = true,
                    singleLine = false,
                    minLines = 10,
                    maxLines = 20
                ) { draft = it }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(draft) }) { Text("Save") }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (draft.isNotBlank()) {
                    TextButton(onClick = { draft = "" }) { Text("Clear", color = scheme.error) }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}

@Composable
private fun PendingSkillActionCard(
    index: Int,
    count: Int,
    proposal: PendingSkillProposal,
    onApprove: () -> Unit,
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var previewOpen by remember(proposal.id) { mutableStateOf(false) }

    FormActionCard(
        index = index,
        count = count,
        title = proposal.name,
        subtitle = proposal.description.ifBlank { "New skill has learned" },
        trailingHeader = {
            FormStatusChip("New skill", ok = true)
        },
        bodyExtra = if (proposal.content.isNotBlank()) {
            {
                Text(
                    text = if (previewOpen) "Hide instructions" else "Preview instructions",
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.primary,
                    modifier = Modifier.clickable { previewOpen = !previewOpen }
                )
                if (previewOpen) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = scheme.surfaceContainerHigh,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = proposal.content,
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            color = scheme.onSurface,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        } else null,
        leftActions = {
            FormActionPill(
                icon = Icons.Rounded.Close,
                label = "Dismiss",
                tint = scheme.onSurfaceVariant
            ) { onDismiss() }
        },
        rightActions = {
            FormActionPill(
                icon = Icons.Rounded.Add,
                label = "Add",
                tint = scheme.primary
            ) { onApprove() }
        }
    )
}

private fun firstPreviewLine(markdown: String, fallback: String): String {
    val line = markdown
        .lines()
        .map { it.trim() }
        .firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
        ?.removePrefix("- ")
        ?.trim()
    return if (line.isNullOrBlank()) fallback else line
}
