package com.sevensins.code.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sevensins.code.data.AgentProfileDetail
import com.sevensins.code.data.AgentProfileSummary
import com.sevensins.code.data.PendingSkillProposal
import com.sevensins.code.data.ProfilesOverviewData
import com.sevensins.code.ui.theme.BadgeTone
import com.sevensins.code.ui.theme.ExpressiveCard
import com.sevensins.code.ui.theme.ExpressiveIconBadge
import com.sevensins.code.ui.theme.ExpressiveSectionLabel
import com.sevensins.code.ui.theme.FormFieldTitle
import com.sevensins.code.ui.theme.FormList
import com.sevensins.code.ui.theme.FormPrimaryButton
import com.sevensins.code.ui.theme.FormSegmentBar
import com.sevensins.code.ui.theme.FormStatusChip
import com.sevensins.code.ui.theme.FormTextField
import com.sevensins.code.ui.theme.FormTonalButton
import com.sevensins.code.ui.theme.JetBrainsMonoFamily
import com.sevensins.code.ui.theme.LocalStatusColors

@Composable
internal fun AgentProfilesHubPage(
    overview: ProfilesOverviewData,
    showCreateDialog: Boolean,
    onDismissCreateDialog: () -> Unit,
    onRefresh: () -> Unit,
    onCreateProfile: (name: String, description: String, autoLearnSkills: Boolean) -> Unit,
    onActivateProfile: (String) -> Unit,
    onEditProfile: (String) -> Unit,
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
            text = { Text("Delete '${target.name}' along with its SOUL.md, AGENTS.md, memory, and skills?") },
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
        FormList {
            overview.pendingSkills.forEach { prop ->
                section {
                    PendingSkillInlineRow(
                        proposal = prop,
                        onApprove = { onApproveSkill(prop.id) },
                        onDismiss = { onDismissSkill(prop.id) }
                    )
                }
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

    FormList {
        overview.profiles.forEach { prof ->
            section(
                selected = prof.active,
                onClick = { onEditProfile(prof.id) }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ExpressiveIconBadge(
                        icon = Icons.Rounded.SmartToy,
                        tone = if (prof.active) BadgeTone.PRIMARY else BadgeTone.SECONDARY
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = prof.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = scheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (prof.active) {
                                Surface(
                                    shape = CircleShape,
                                    color = statusColors.success.copy(alpha = 0.16f)
                                ) {
                                    Text(
                                        text = "Active",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = statusColors.success,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                        }
                        if (prof.description.isNotBlank()) {
                            Text(
                                text = prof.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = "${prof.memoriesCount} memory · ${prof.skillsCount} skill(s)" +
                                if (prof.autoLearnSkills) " · Auto-learn on" else " · Auto-learn off",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            color = scheme.onSurfaceVariant
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!prof.active) {
                        FormTonalButton(
                            label = "Activate",
                            icon = Icons.Rounded.Check,
                            modifier = Modifier.weight(1f),
                            onClick = { onActivateProfile(prof.id) }
                        )
                    }
                    FormTonalButton(
                        label = "Configure",
                        icon = Icons.Rounded.Edit,
                        modifier = Modifier.weight(1f),
                        onClick = { onEditProfile(prof.id) }
                    )
                    if (overview.profiles.size > 1) {
                        IconButton(onClick = { confirmDelete = prof }) {
                            Icon(Icons.Rounded.Delete, contentDescription = "Delete profile", tint = scheme.error)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AgentProfileEditorPage(
    detail: AgentProfileDetail,
    pendingSkills: List<PendingSkillProposal>,
    onUpdateMeta: (id: String, name: String, description: String, autoLearnSkills: Boolean) -> Unit,
    onSaveFile: (id: String, target: String, content: String) -> Unit,
    onAddMemory: (id: String, content: String) -> Unit,
    onDeleteMemory: (id: String, memId: String) -> Unit,
    onUpsertSkill: (id: String, slug: String?, name: String, description: String, content: String) -> Unit,
    onDeleteSkill: (id: String, slug: String) -> Unit,
    onApproveSkill: (String) -> Unit,
    onDismissSkill: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var tab by remember(detail.id) { mutableIntStateOf(0) }

    var nameDraft by remember(detail.id, detail.name) { mutableStateOf(detail.name) }
    var descDraft by remember(detail.id, detail.description) { mutableStateOf(detail.description) }
    var autoLearnDraft by remember(detail.id, detail.autoLearnSkills) { mutableStateOf(detail.autoLearnSkills) }
    var soulDraft by remember(detail.id, detail.soul) { mutableStateOf(detail.soul) }
    var agentsDraft by remember(detail.id, detail.agents) { mutableStateOf(detail.agents) }

    var newMemory by remember(detail.id) { mutableStateOf("") }
    var newSkillName by remember(detail.id) { mutableStateOf("") }
    var newSkillDesc by remember(detail.id) { mutableStateOf("") }
    var newSkillBody by remember(detail.id) { mutableStateOf("") }
    var expandedSkillSlug by remember(detail.id) { mutableStateOf<String?>(null) }

    FormSegmentBar(
        options = listOf(0 to "SOUL", 1 to "AGENTS", 2 to "Memory", 3 to "Skills"),
        selected = tab,
        onSelect = { tab = it }
    )

    when (tab) {
        0 -> {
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
                section("SOUL.md (Persona & Voice)") {
                    FormTextField(
                        value = soulDraft,
                        placeholder = "# SOUL.md\nDefine personality, tone, and principles…",
                        mono = true,
                        singleLine = false,
                        minLines = 10,
                        maxLines = 22
                    ) { soulDraft = it }
                }
                footer {
                    FormPrimaryButton(
                        label = "Save SOUL & Profile",
                        icon = Icons.Rounded.Check,
                        onClick = {
                            onUpdateMeta(detail.id, nameDraft.trim().ifBlank { detail.name }, descDraft.trim(), autoLearnDraft)
                            onSaveFile(detail.id, "soul", soulDraft)
                        }
                    )
                }
            }
        }

        1 -> {
            FormList {
                section("AGENTS.md (Operating Rules & Workflow)") {
                    FormTextField(
                        value = agentsDraft,
                        placeholder = "# AGENTS.md\nDefine coding rules, verification habits, and tool conventions…",
                        mono = true,
                        singleLine = false,
                        minLines = 12,
                        maxLines = 24
                    ) { agentsDraft = it }
                }
                footer {
                    FormPrimaryButton(
                        label = "Save AGENTS.md",
                        icon = Icons.Rounded.Check,
                        onClick = { onSaveFile(detail.id, "agents", agentsDraft) }
                    )
                }
            }
        }

        2 -> {
            FormList {
                section("Add profile memory") {
                    FormTextField(
                        value = newMemory,
                        placeholder = "Fact, preference, or standing instruction for this profile…",
                        singleLine = false,
                        minLines = 3,
                        maxLines = 6
                    ) { newMemory = it }
                }
                footer {
                    FormPrimaryButton(
                        label = "Add memory",
                        icon = Icons.Rounded.Add,
                        enabled = newMemory.isNotBlank(),
                        onClick = {
                            onAddMemory(detail.id, newMemory.trim())
                            newMemory = ""
                        }
                    )
                }
            }

            if (detail.memories.isNotEmpty()) {
                ExpressiveSectionLabel("Saved Profile Memory (${detail.memories.size})")
                FormList {
                    detail.memories.forEach { m ->
                        section {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = m.content,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = scheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = { onDeleteMemory(detail.id, m.id) }) {
                                    Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = scheme.error)
                                }
                            }
                        }
                    }
                }
            }
        }

        3 -> {
            val profilePending = pendingSkills.filter { it.profileId == detail.id }
            if (profilePending.isNotEmpty()) {
                ExpressiveSectionLabel("Awaiting Approval (${profilePending.size})")
                FormList {
                    profilePending.forEach { prop ->
                        section {
                            PendingSkillInlineRow(
                                proposal = prop,
                                onApprove = { onApproveSkill(prop.id) },
                                onDismiss = { onDismissSkill(prop.id) }
                            )
                        }
                    }
                }
            }

            ExpressiveSectionLabel("Installed Skills (${detail.skills.size})")
            if (detail.skills.isEmpty()) {
                ExpressiveCard {
                    Text(
                        text = "No skills in this profile yet. Add one below or approve skills learned during chat.",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            } else {
                FormList {
                    detail.skills.forEach { sk ->
                        val expanded = expandedSkillSlug == sk.slug
                        section(onClick = { expandedSkillSlug = if (expanded) null else sk.slug }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(sk.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = scheme.onSurface)
                                    if (sk.description.isNotBlank()) {
                                        Text(sk.description, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                                    }
                                }
                                Icon(
                                    imageVector = if (expanded) Icons.Rounded.KeyboardArrowDown else Icons.Rounded.KeyboardArrowUp,
                                    contentDescription = null,
                                    tint = scheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                                IconButton(onClick = { onDeleteSkill(detail.id, sk.slug) }) {
                                    Icon(Icons.Rounded.Delete, contentDescription = "Delete skill", tint = scheme.error, modifier = Modifier.size(18.dp))
                                }
                            }
                            if (expanded && sk.content.isNotBlank()) {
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
                        }
                    }
                }
            }

            ExpressiveSectionLabel("Add Skill Manually")
            FormList {
                section("Skill name") {
                    FormTextField(newSkillName, "e.g. Android Compose Release Checklist") { newSkillName = it }
                }
                section("Description") {
                    FormTextField(newSkillDesc, "When should the agent use this skill?") { newSkillDesc = it }
                }
                section("Instructions (SKILL.md)") {
                    FormTextField(
                        value = newSkillBody,
                        placeholder = "Step-by-step instructions, commands, or rules…",
                        mono = true,
                        singleLine = false,
                        minLines = 5,
                        maxLines = 14
                    ) { newSkillBody = it }
                }
                footer {
                    FormPrimaryButton(
                        label = "Add skill to profile",
                        icon = Icons.Rounded.Add,
                        enabled = newSkillName.isNotBlank() && newSkillBody.isNotBlank(),
                        onClick = {
                            onUpsertSkill(detail.id, null, newSkillName.trim(), newSkillDesc.trim(), newSkillBody.trim())
                            newSkillName = ""
                            newSkillDesc = ""
                            newSkillBody = ""
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun PendingSkillInlineRow(
    proposal: PendingSkillProposal,
    onApprove: () -> Unit,
    onDismiss: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    var previewOpen by remember(proposal.id) { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(16.dp))
            Text(
                text = "New skill has learned",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = scheme.primary,
                modifier = Modifier.weight(1f)
            )
            if (proposal.profileName.isNotBlank()) {
                FormStatusChip(proposal.profileName, ok = true)
            }
        }
        Text(
            text = proposal.name,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = scheme.onSurface
        )
        if (proposal.description.isNotBlank()) {
            Text(
                text = proposal.description,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant
            )
        }
        if (proposal.content.isNotBlank()) {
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
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FormTonalButton(
                label = "Dismiss",
                icon = Icons.Rounded.Close,
                modifier = Modifier.weight(1f),
                onClick = onDismiss
            )
            FormPrimaryButton(
                label = "Add",
                icon = Icons.Rounded.Add,
                modifier = Modifier.weight(1f),
                onClick = onApprove
            )
        }
    }
}
