package com.sevensins.code.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sevensins.code.data.RequestLogItemData
import com.sevensins.code.data.UsageStatsBundle
import com.sevensins.code.data.UsageSummaryData
import com.sevensins.code.ui.theme.ExpressiveCard
import com.sevensins.code.ui.theme.ExpressiveSectionLabel
import com.sevensins.code.ui.theme.JetBrainsMonoFamily
import java.util.Locale

@Composable
fun StatsScreen(
    usage: UsageStatsBundle,
    requestLog: List<RequestLogItemData>,
    onBack: () -> Unit,
    onRefresh: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val byModel = requestLog.groupBy { it.modelId.ifBlank { "unknown" } }
        .mapValues { (_, list) -> list.sumOf { it.inputTokens + it.outputTokens } }
        .entries
        .sortedByDescending { it.value }
    val maxModelTokens = (byModel.firstOrNull()?.value ?: 1L).coerceAtLeast(1L)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(scheme.surface)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = scheme.onSurface)
            }
            Text("Usage & Stats", style = MaterialTheme.typography.titleLarge, color = scheme.onSurface, modifier = Modifier.weight(1f))
            IconButton(onClick = onRefresh) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = scheme.onSurfaceVariant)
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
            ExpressiveSectionLabel("Current Session")
            UsageSummaryCard(usage.session)

            ExpressiveSectionLabel("Lifetime Totals")
            UsageSummaryCard(usage.lifetime)

            if (byModel.isNotEmpty()) {
                ExpressiveSectionLabel("Tokens by Model (Recent 50)")
                ExpressiveCard {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        byModel.take(8).forEach { (model, tokens) ->
                            val frac = (tokens.toFloat() / maxModelTokens.toFloat()).coerceIn(0.05f, 1f)
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(model, fontFamily = JetBrainsMonoFamily, fontSize = 11.5.sp, color = scheme.onSurface)
                                    Text(formatCompactTokens(tokens), fontFamily = JetBrainsMonoFamily, fontSize = 11.5.sp, color = scheme.primary)
                                }
                                LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth().height(6.dp))
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun UsageSummaryCard(s: UsageSummaryData) {
    val scheme = MaterialTheme.colorScheme
    val cacheRatio = if (s.inputTokens > 0) ((s.cacheReadTokens * 100.0) / s.inputTokens) else 0.0
    ExpressiveCard {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatCell("Turns", "${s.turns}", Modifier.weight(1f))
                StatCell("Input", formatCompactTokens(s.inputTokens), Modifier.weight(1f))
                StatCell("Output", formatCompactTokens(s.outputTokens), Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatCell("Cache hit", String.format(Locale.US, "%.0f%%", cacheRatio), Modifier.weight(1f))
                StatCell("Avg TTFT", "${s.avgFirstTokenMs}ms", Modifier.weight(1f))
                StatCell("Speed", String.format(Locale.US, "%.1f t/s", s.avgTokensPerSec), Modifier.weight(1f))
            }
            Text(
                text = "Cached read tokens: ${formatCompactTokens(s.cacheReadTokens)}",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun StatCell(label: String, value: String, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, fontFamily = JetBrainsMonoFamily, color = scheme.onSurface)
    }
}

private fun formatCompactTokens(n: Long): String = when {
    n >= 1_000_000L -> String.format(Locale.US, "%.2fM", n / 1_000_000.0)
    n >= 1_000L -> String.format(Locale.US, "%.1fk", n / 1_000.0)
    else -> "$n"
}
