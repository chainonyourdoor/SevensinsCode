package com.sevensins.code.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * FormKit — the single source for every settings / editor page.
 *
 * Usage (auto-indexed segmented sections, same look as "Add Provider"):
 *
 *   FormList {
 *       section("Profile Name") { FormTextField(name, "My Provider") { name = it } }
 *       section("Mode") { FormSegmentBar(listOf("a" to "A", "b" to "B"), mode) { mode = it } }
 *       switchRow("Enable thing", "Explains the thing", enabled) { enabled = it }
 *       footer { FormPrimaryButton("Save", onClick = { ... }) }
 *   }
 *
 * New pages should only compose these pieces — do not hand-roll cards / outlined fields.
 */

@Composable
fun FormFieldTitle(text: String, actions: @Composable () -> Unit = {}) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        actions()
    }
}

@Composable
fun FormTextField(
    value: String,
    placeholder: String,
    modifier: Modifier = Modifier,
    mono: Boolean = false,
    password: Boolean = false,
    reveal: Boolean = false,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = 8,
    onValueChange: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        singleLine = singleLine,
        minLines = if (singleLine) 1 else minLines,
        maxLines = if (singleLine) 1 else maxLines,
        textStyle = if (mono) {
            MaterialTheme.typography.bodyMedium.copy(fontFamily = JetBrainsMonoFamily, fontSize = 13.sp)
        } else {
            MaterialTheme.typography.bodyMedium
        },
        visualTransformation = if (password && !reveal) PasswordVisualTransformation() else VisualTransformation.None,
        shape = RoundedCornerShape(14.dp),
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = scheme.surfaceContainerHigh,
            focusedContainerColor = scheme.surfaceContainerHigh,
            unfocusedBorderColor = Color.Transparent
        ),
        modifier = modifier.fillMaxWidth()
    )
}

@Composable
fun <T> FormSegmentBar(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(scheme.surfaceContainerHigh)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        options.forEach { (value, label) ->
            val isSel = value == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(if (isSel) scheme.primaryContainer else Color.Transparent)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onSelect(value) }
                    .padding(vertical = 8.dp, horizontal = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isSel) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** Wrapping chip group for option sets that are too wide for [FormSegmentBar]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> FormChoiceChips(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        options.forEach { (value, label) ->
            val isSel = value == selected
            Surface(
                onClick = { onSelect(value) },
                shape = CircleShape,
                color = if (isSel) scheme.primaryContainer else scheme.surfaceContainerHigh
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (isSel) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }
        }
    }
}

@Composable
fun FormStatusChip(text: String, ok: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val statusColors = LocalStatusColors.current
    val tint = if (ok) statusColors.success else scheme.onSurfaceVariant
    Surface(
        shape = CircleShape,
        color = if (ok) statusColors.success.copy(alpha = 0.16f) else scheme.surfaceContainerHigh
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = JetBrainsMonoFamily,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
        )
    }
}

@Composable
fun FormPrimaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth(),
    enabled: Boolean = true,
    icon: ImageVector? = null
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        modifier = modifier.heightIn(min = 52.dp)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun FormTonalButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth(),
    enabled: Boolean = true,
    icon: ImageVector? = null,
    destructive: Boolean = false
) {
    val scheme = MaterialTheme.colorScheme
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        colors = if (destructive) {
            ButtonDefaults.filledTonalButtonColors(
                containerColor = scheme.errorContainer,
                contentColor = scheme.onErrorContainer
            )
        } else {
            ButtonDefaults.filledTonalButtonColors()
        },
        modifier = modifier.heightIn(min = 48.dp)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

class FormScope internal constructor() {
    internal val items = mutableListOf<@Composable (Int, Int) -> Unit>()
    internal var footerContent: (@Composable ColumnScope.() -> Unit)? = null

    /** A titled segment. [onClick] makes the whole segment tappable (list rows). */
    fun section(
        title: String? = null,
        onClick: (() -> Unit)? = null,
        selected: Boolean = false,
        actions: @Composable () -> Unit = {},
        content: @Composable ColumnScope.() -> Unit
    ) {
        items.add { index, count ->
            ExpressiveSegment(index = index, count = count, onClick = onClick, selected = selected) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 15.dp, vertical = 13.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (title != null) FormFieldTitle(title, actions)
                    content()
                }
            }
        }
    }

    fun switchRow(
        title: String,
        subtitle: String? = null,
        checked: Boolean,
        onCheckedChange: (Boolean) -> Unit
    ) {
        items.add { index, count ->
            ExpressiveSwitchRow(index, count, title, subtitle, checked, onCheckedChange)
        }
    }

    /** Escape hatch: render any segment-shaped composable with its computed index / count. */
    fun custom(content: @Composable (index: Int, count: Int) -> Unit) {
        items.add(content)
    }

    /** Buttons rendered under the segment list (like "Save Provider"). */
    fun footer(content: @Composable ColumnScope.() -> Unit) {
        footerContent = content
    }
}

@Composable
fun FormList(modifier: Modifier = Modifier, build: FormScope.() -> Unit) {
    val scope = FormScope().apply(build)
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (scope.items.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentGap)) {
                val total = scope.items.size
                scope.items.forEachIndexed { index, item -> item(index, total) }
            }
        }
        val footer = scope.footerContent
        if (footer != null) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { footer() }
        }
    }
}

/*
 * Unified Action Card & Compact Pill Buttons (matches Custom Provider style everywhere).
 * Use FormActionPill + FormActionCard for every list card that has actions (Test, Usage,
 * Activate, Preview, Edit, Delete, Logout, Start/Stop) so button sizing & layout stay identical.
 */

@Composable
fun FormActionPill(
    icon: ImageVector,
    label: String,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    enabled: Boolean = true,
    loading: Boolean = false,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .heightIn(min = 34.dp)
            .clip(CircleShape)
            .background(containerColor)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (loading) {
            CircularProgressIndicator(strokeWidth = 1.8.dp, color = tint, modifier = Modifier.size(13.dp))
        } else {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun FormActionCard(
    index: Int,
    count: Int,
    title: String,
    subtitle: String? = null,
    subtitleMono: Boolean = false,
    subtitleMaxLines: Int = 2,
    selected: Boolean = false,
    onClick: (() -> Unit)? = null,
    trailingHeader: (@Composable () -> Unit)? = null,
    enabledToggle: Boolean? = null,
    onEnabledToggleChange: ((Boolean) -> Unit)? = null,
    bodyExtra: (@Composable ColumnScope.() -> Unit)? = null,
    leftActions: (@Composable RowScope.() -> Unit)? = null,
    rightActions: (@Composable RowScope.() -> Unit)? = null
) {
    val scheme = MaterialTheme.colorScheme
    ExpressiveSegment(index = index, count = count, selected = selected, onClick = onClick) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (enabledToggle == false) scheme.onSurface.copy(alpha = 0.55f) else scheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            fontFamily = if (subtitleMono) JetBrainsMonoFamily else null,
                            fontSize = if (subtitleMono) 11.sp else 12.5.sp,
                            style = MaterialTheme.typography.bodySmall,
                            color = scheme.onSurfaceVariant,
                            maxLines = subtitleMaxLines,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (trailingHeader != null) {
                    trailingHeader()
                }
                if (enabledToggle != null && onEnabledToggleChange != null) {
                    Switch(checked = enabledToggle, onCheckedChange = onEnabledToggleChange)
                }
            }

            if (bodyExtra != null) {
                bodyExtra()
            }

            if (leftActions != null || rightActions != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (leftActions != null) leftActions()
                    Spacer(Modifier.weight(1f))
                    if (rightActions != null) rightActions()
                }
            }
        }
    }
}
