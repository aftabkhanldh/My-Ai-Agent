package me.rerere.rikkahub.ui.pages.setting

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.rikkahub.data.datastore.ModelPriceEntry
import me.rerere.rikkahub.ui.components.nav.BackButton
import me.rerere.rikkahub.ui.components.ui.CardGroup
import me.rerere.rikkahub.ui.theme.CustomColors
import me.rerere.rikkahub.utils.plus
import org.koin.androidx.compose.koinViewModel
import kotlin.math.roundToInt

@Composable
fun SettingAgentGuardPage(vm: SettingVM = koinViewModel()) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    var newPattern by remember { mutableStateOf("") }
    var newInputPrice by remember { mutableStateOf("1.0") }
    var newCachedPrice by remember { mutableStateOf("0.25") }
    var newOutputPrice by remember { mutableStateOf("3.0") }
    var bridgeOverride by remember(settings.agentV2Config.bridgeUrlOverride) {
        mutableStateOf(settings.agentV2Config.bridgeUrlOverride)
    }
    var sensitivePackagesText by remember(settings.agentV2Config.sensitivePackages) {
        mutableStateOf(settings.agentV2Config.sensitivePackages.joinToString(", "))
    }

    val liveGlass = me.rerere.rikkahub.ui.theme.LocalLiveAnimeEnabled.current
    me.rerere.rikkahub.ui.theme.RuakScaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text("Agent Guard & V2") },
                navigationIcon = { BackButton() },
                scrollBehavior = scrollBehavior,
                modifier = Modifier.statusBarsPadding(),
                windowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
                colors = if (liveGlass) TopAppBarDefaults.topAppBarColors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                    scrolledContainerColor = me.rerere.rikkahub.ui.theme.ruakGlassSurfaceColor(0.75f),
                ) else CustomColors.topBarColors,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = CustomColors.topBarColors.containerColor,
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = innerPadding + PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item("loop_caps") {
                CardGroup(title = { Text("Loop & Cost Protection") }) {
                    formItem {
                        Text("Max tool steps per turn: ${settings.agentMaxSteps}", style = MaterialTheme.typography.titleSmall)
                        Slider(
                            value = settings.agentMaxSteps.toFloat(),
                            onValueChange = { v -> vm.updateSettings { it.copy(agentMaxSteps = v.roundToInt().coerceIn(5, 40)) } },
                            valueRange = 5f..40f,
                            steps = 34,
                        )
                    }
                    formItem {
                        Text("Max read-only streak: ${settings.agentMaxReadStreak}", style = MaterialTheme.typography.titleSmall)
                        Slider(
                            value = settings.agentMaxReadStreak.toFloat(),
                            onValueChange = { v -> vm.updateSettings { it.copy(agentMaxReadStreak = v.roundToInt().coerceIn(2, 20)) } },
                            valueRange = 2f..20f,
                            steps = 17,
                        )
                    }
                    formItem {
                        Text(
                            "Token cap per turn: ${settings.agentMaxTokensPerTurn / 1000}K",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Slider(
                            value = settings.agentMaxTokensPerTurn.toFloat(),
                            onValueChange = { v -> vm.updateSettings { it.copy(agentMaxTokensPerTurn = (v / 10_000f).roundToInt() * 10_000) } },
                            valueRange = 30_000f..500_000f,
                        )
                    }
                    formItem {
                        Text(
                            "Cost cap per turn: $${"%.2f".format(settings.agentMaxCostPerTurnUsd)}",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Slider(
                            value = settings.agentMaxCostPerTurnUsd,
                            onValueChange = { v -> vm.updateSettings { it.copy(agentMaxCostPerTurnUsd = v.coerceIn(0.05f, 10f)) } },
                            valueRange = 0.05f..10f,
                        )
                    }
                    formItem {
                        Text(
                            "Compaction threshold: ${settings.agentCompactThresholdTokens / 1000}K tokens",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Slider(
                            value = settings.agentCompactThresholdTokens.toFloat(),
                            onValueChange = { v -> vm.updateSettings { it.copy(agentCompactThresholdTokens = (v / 5_000f).roundToInt() * 5_000) } },
                            valueRange = 15_000f..120_000f,
                        )
                    }
                }
            }

            item("fallback_policy") {
                CardGroup(title = { Text("Fallback Policy") }) {
                    formItem {
                        Text(
                            "When primary hits quota or fails:",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("ASK" to "Ask first", "AUTO_TIGHT" to "Auto (tight)", "AUTO_NORMAL" to "Auto (normal)").forEach { (key, label) ->
                                FilterChip(
                                    selected = settings.agentFallbackPolicy == key,
                                    onClick = { vm.updateSettings { it.copy(agentFallbackPolicy = key) } },
                                    label = { Text(label) },
                                )
                            }
                        }
                    }
                    formItem {
                        Text("Fallback models (checked order)", style = MaterialTheme.typography.titleSmall)
                        val allModels = settings.providers.flatMap { p -> p.models.map { p.name to it } }
                        if (allModels.isEmpty()) {
                            Text("Configure at least one provider first.", style = MaterialTheme.typography.bodySmall)
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                allModels.take(12).forEach { (providerName, model) ->
                                    val idStr = model.id.toString()
                                    val checked = idStr in settings.agentV2Config.fallbackModelIds
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Checkbox(
                                            checked = checked,
                                            onCheckedChange = { isChecked ->
                                                vm.updateSettings { s ->
                                                    val next = if (isChecked) {
                                                        (s.agentV2Config.fallbackModelIds + idStr).distinct()
                                                    } else {
                                                        s.agentV2Config.fallbackModelIds - idStr
                                                    }
                                                    s.copy(agentV2Config = s.agentV2Config.copy(fallbackModelIds = next))
                                                }
                                            },
                                        )
                                        Text("${model.displayName} ($providerName)", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item("model_prices") {
                CardGroup(title = { Text("Custom Model Prices ($ / 1M tokens)") }) {
                    settings.agentV2Config.modelPrices.forEach { entry ->
                        formItem {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(entry.modelPattern, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "In $${entry.inputPerMillionUsd} · Cached $${entry.cachedInputPerMillionUsd} · Out $${entry.outputPerMillionUsd}",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                OutlinedButton(onClick = {
                                    vm.updateSettings { s ->
                                        s.copy(
                                            agentV2Config = s.agentV2Config.copy(
                                                modelPrices = s.agentV2Config.modelPrices - entry
                                            )
                                        )
                                    }
                                }) { Text("Remove") }
                            }
                        }
                    }
                    formItem {
                        OutlinedTextField(
                            value = newPattern,
                            onValueChange = { newPattern = it },
                            label = { Text("Model pattern (e.g. gpt-4o)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = newInputPrice,
                                onValueChange = { newInputPrice = it },
                                label = { Text("In") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = newCachedPrice,
                                onValueChange = { newCachedPrice = it },
                                label = { Text("Cache") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = newOutputPrice,
                                onValueChange = { newOutputPrice = it },
                                label = { Text("Out") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Button(
                            onClick = {
                                val p = newPattern.trim()
                                val inP = newInputPrice.toDoubleOrNull() ?: return@Button
                                val cacheP = newCachedPrice.toDoubleOrNull() ?: 0.0
                                val outP = newOutputPrice.toDoubleOrNull() ?: return@Button
                                if (p.isEmpty()) return@Button
                                vm.updateSettings { s ->
                                    s.copy(
                                        agentV2Config = s.agentV2Config.copy(
                                            modelPrices = s.agentV2Config.modelPrices + ModelPriceEntry(p, inP, cacheP, outP)
                                        )
                                    )
                                }
                                newPattern = ""
                            },
                            modifier = Modifier.padding(top = 4.dp),
                        ) { Text("Add price") }
                    }
                }
            }

            item("voice_codespace_v2") {
                CardGroup(title = { Text("Voice, Bridge & Device Safety") }) {
                    formItem {
                        Text("Live Mode input locale", style = MaterialTheme.typography.titleSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("en-IN" to "Hinglish (en-IN)", "hi-IN" to "Hindi (hi-IN)").forEach { (loc, label) ->
                                FilterChip(
                                    selected = settings.agentV2Config.voiceInputLocale == loc,
                                    onClick = {
                                        vm.updateSettings { s ->
                                            s.copy(agentV2Config = s.agentV2Config.copy(voiceInputLocale = loc))
                                        }
                                    },
                                    label = { Text(label) },
                                )
                            }
                        }
                    }
                    formItem {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Interrupt by voice (barge-in)", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Default OFF (Tap only). Turn ON only after testing with headset/echo canceller.",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            Switch(
                                checked = settings.agentV2Config.voiceBargeIn,
                                onCheckedChange = { enabled ->
                                    vm.updateSettings { s ->
                                        s.copy(agentV2Config = s.agentV2Config.copy(voiceBargeIn = enabled))
                                    }
                                },
                            )
                        }
                    }
                    formItem {
                        OutlinedTextField(
                            value = bridgeOverride,
                            onValueChange = { bridgeOverride = it },
                            label = { Text("Bridge URL override (optional)") },
                            placeholder = { Text("https://... (Tailscale / port override)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(onClick = {
                            vm.updateSettings { s ->
                                s.copy(agentV2Config = s.agentV2Config.copy(bridgeUrlOverride = bridgeOverride.trim()))
                            }
                        }) { Text("Save URL override") }
                    }
                    formItem {
                        OutlinedTextField(
                            value = sensitivePackagesText,
                            onValueChange = { sensitivePackagesText = it },
                            label = { Text("Blocked sensitive packages (comma-separated)") },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(onClick = {
                            val list = sensitivePackagesText.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                            vm.updateSettings { s ->
                                s.copy(agentV2Config = s.agentV2Config.copy(sensitivePackages = list))
                            }
                        }) { Text("Save blocked packages") }
                    }
                }
            }
        }
    }
}
