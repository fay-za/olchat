package com.olchat.app.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.olchat.app.domain.model.AvoidRepetition
import com.olchat.app.domain.model.GenerationResolver
import com.olchat.app.domain.model.GenerationSettings
import com.olchat.app.domain.model.ProviderCapabilities
import com.olchat.app.domain.model.RepetitionMode
import com.olchat.app.domain.model.ReplyLength
import com.olchat.app.domain.model.ResponseStyle
import com.olchat.app.ui.components.HelpLine
import com.olchat.app.ui.components.InfoButton
import com.olchat.app.ui.components.Pill
import com.olchat.app.ui.components.SectionHeader
import com.olchat.app.ui.components.SliderRow
import kotlin.math.roundToInt

/**
 * Beginner-friendly generation settings (section 5). Every control is driven by [caps], so a control is
 * only shown when the provider/model actually supports it, and every change is clamped to valid ranges.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GenerationSettingsPanel(
    settings: GenerationSettings,
    caps: ProviderCapabilities,
    onChange: (GenerationSettings) -> Unit,
    modifier: Modifier = Modifier,
    showReset: Boolean = true,
) {
    fun emit(s: GenerationSettings) = onChange(GenerationResolver.clamp(s, caps))
    var advanced by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxWidth()) {
        if (!caps.supportsTemperature && !caps.supportsTopP && caps.repetition == RepetitionMode.NONE) {
            HelpLine("This model handles creativity and repetition internally, so only reply length applies.")
        }

        // ----- Response style -----
        if (caps.supportsTemperature || caps.supportsTopP) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Response style", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                InfoButton("Response style", "A quick way to pick how the character writes. \"Balanced\" works well for most roleplay and character chat; \"Focused and consistent\" keeps replies steady; the creative styles add variety. Each preset is just a starting temperature and top-p value, and you can fine-tune them under Advanced.")
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ResponseStyle.presets.forEach { style ->
                    Pill(style.label, selected = settings.style == style) { emit(settings.withStyle(style)) }
                }
            }
            HelpLine(
                if (settings.style == ResponseStyle.CUSTOM) "Custom — you changed the advanced settings below. Pick a preset to go back to a one-tap style."
                else settings.style.description,
            )
        }

        // ----- Reply length -----
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
            Text("Reply length", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            InfoButton("Reply length", "Limits how long a single reply can get. \"Short\" is about 60 words, \"Medium\" about 130, \"Long\" about 260 and \"Very long\" about 450. Characters often stop earlier on their own — this is only the maximum.")
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ReplyLength.entries.forEach { len ->
                Pill("${len.label} · ${len.approxWords}", selected = settings.length == len) { emit(settings.withLength(len, caps)) }
            }
        }
        HelpLine("${settings.length.description} Max ${settings.maxTokens} tokens (${settings.length.approxWords}).")

        // ----- Creativity slider -----
        if (caps.supportsTemperature) {
            val range = caps.temperature
            val span = (range.max - range.min).coerceAtLeast(0.01f)
            val fraction = ((settings.temperature - range.min) / span).coerceIn(0f, 1f)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                Text("Creativity", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                InfoButton("Creativity", "Think of it as how tightly the character sticks to the most predictable next word. On \"Predictable\" the replies are steady and safe, like following a recipe. On \"Surprising\" the model picks less obvious words, which can be fun and vivid — or occasionally odd. \"Balanced\" is a sensible middle.")
            }
            Text("Predictable", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Slider(value = fraction, onValueChange = { v -> emit(settings.withCreativity(v, caps)) })
            Row(Modifier.fillMaxWidth()) { Text("Predictable", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f)); Text("Surprising", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            HelpLine("Low = steady and predictable. High = more varied and surprising (temperature ${"%.2f".format(settings.temperature)}).")
        }

        // ----- Avoid repeating itself -----
        if (caps.repetition != RepetitionMode.NONE) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                Text("Avoid repeating itself", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                InfoButton(
                    "Avoid repeating itself",
                    if (caps.repetition == RepetitionMode.REPEAT_PENALTY) "Models sometimes get stuck repeating the same words or phrases. This gently discourages words that already appeared in the reply. Low is a light touch; High pushes harder and can make the wording feel forced."
                    else "Models sometimes fall into a loop, repeating the same words or phrases. \"Frequency\" discourages repeating the same words, and \"presence\" nudges the model toward new topics. Low is subtle; High is strong and can make replies feel scattered.",
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AvoidRepetition.entries.forEach { mode ->
                    Pill(mode.label, selected = settings.avoidRepetition == mode) { emit(settings.withAvoidRepetition(mode, caps)) }
                }
            }
            HelpLine("Off lets the model repeat itself freely. Higher levels discourage loops more strongly.")
        }

        if (showReset) {
            TextButton(onClick = { onChange(GenerationSettings.RECOMMENDED) }, modifier = Modifier.padding(top = 2.dp)) { Text("Reset to recommended (Balanced)") }
        }

        // ----- Advanced -----
        TextButton(onClick = { advanced = !advanced }, modifier = Modifier.padding(top = 2.dp)) {
            Text(if (advanced) "Hide advanced settings ▲" else "Advanced settings ▼")
        }
        if (advanced) {
            Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                HelpLine("Raw parameters. Changing any of them switches the style label to \"Custom\". Values outside a provider's valid range are clamped automatically.")

                if (caps.supportsTemperature) {
                    SliderRow(
                        title = "Temperature", valueText = "%.2f".format(settings.temperature), value = settings.temperature, range = caps.temperature.min..caps.temperature.max,
                        onChange = { emit(settings.withTemperature(it)) },
                        description = "Randomness of the wording (${caps.temperature.min}–${caps.temperature.max} for this provider).",
                        infoText = "Temperature controls how adventurous the model is when picking the next word. 0 means it always picks the most likely word (repetitive but very consistent); higher values add randomness. 0.8 is a good default for character chat; above 1.2 replies can get chaotic.",
                    )
                }
                if (caps.supportsTopP) {
                    SliderRow(
                        title = "Top-p", valueText = "%.2f".format(settings.topP), value = settings.topP, range = caps.topP.min..caps.topP.max,
                        onChange = { emit(settings.withTopP(it)) },
                        description = "Chooses from the most likely words whose combined probability reaches this share.",
                        infoText = "Instead of considering every word in the vocabulary, the model only considers the smallest group of likely words whose chances add up to p. 0.9 is a common default; lower values keep replies focused, 1.0 considers everything.",
                    )
                }
                if (caps.topK != null) {
                    val k = settings.topK ?: 40
                    SliderRow(
                        title = "Top-k", valueText = "$k", value = k.toFloat(), range = caps.topK.min.toFloat()..minOf(caps.topK.max, 200).toFloat(),
                        onChange = { emit(settings.withTopK(it.roundToInt())) },
                        description = "Only the k most likely next words are considered (${caps.topK.min}–${caps.topK.max}).",
                        infoText = "Top-k limits the model to a fixed number of candidate words at each step. A small k (like 10) gives safe, focused text; 40 is a typical default.",
                    )
                }
                if (caps.repetition == RepetitionMode.REPEAT_PENALTY) {
                    val v = settings.repetitionPenalty ?: 1.0f
                    SliderRow(
                        title = "Repetition penalty", valueText = "%.2f".format(v), value = v, range = caps.repeatPenalty.min..caps.repeatPenalty.max,
                        onChange = { emit(settings.withRepetitionPenalty(if (it <= 1.0f) null else it)) },
                        description = "How strongly words that already appeared are discouraged (1.0 = off, ${caps.repeatPenalty.min}–${caps.repeatPenalty.max}).",
                        infoText = "Words the model has already used in this reply get their probability divided by this number. 1.0 means no penalty; 1.1–1.2 gently reduces repetition; very high values can make the text awkward.",
                    )
                }
                if (caps.repetition == RepetitionMode.FREQUENCY_PRESENCE) {
                    val f = settings.frequencyPenalty ?: 0f
                    SliderRow(
                        title = "Frequency penalty", valueText = "%.2f".format(f), value = f, range = caps.frequencyPenalty.min..caps.frequencyPenalty.max,
                        onChange = { emit(settings.withFrequencyPenalty(if (it == 0f) null else it)) },
                        description = "Penalty that grows each time a word is repeated (${caps.frequencyPenalty.min}–${caps.frequencyPenalty.max}).",
                        infoText = "Every time a word appears again in the reply, its chance of appearing once more is reduced a little. 0 is off; 0.3–0.8 is a useful range; negative values actually encourage repetition.",
                    )
                    val p = settings.presencePenalty ?: 0f
                    SliderRow(
                        title = "Presence penalty", valueText = "%.2f".format(p), value = p, range = caps.presencePenalty.min..caps.presencePenalty.max,
                        onChange = { emit(settings.withPresencePenalty(if (it == 0f) null else it)) },
                        description = "One-time penalty for any word that already appeared, which nudges toward new topics.",
                        infoText = "Unlike the frequency penalty, this is applied once per word that has appeared at all, no matter how often. 0 is off; 0.2–0.6 encourages the character to move on to new ideas.",
                    )
                }
                SliderRow(
                    title = "Max tokens", valueText = "${settings.maxTokens}",
                    value = settings.maxTokens.toFloat(), range = 50f..minOf(caps.maxTokens.max, 4000).toFloat(),
                    onChange = { emit(settings.withMaxTokens(it.roundToInt())) },
                    description = "Hard limit on the reply length (${caps.maxTokens.min}–${caps.maxTokens.max} tokens for this model; a token is roughly ¾ of a word).",
                    infoText = "The model stops once it has produced this many tokens. One token is about 3–4 characters of English. \"Medium\" (300) is a good default; raise it if replies get cut off.",
                )
                if (caps.supportsStopSequences) {
                    var stopsText by remember(settings.stopSequences) { mutableStateOf(settings.stopSequences.joinToString(", ")) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = stopsText, onValueChange = { stopsText = it }, modifier = Modifier.weight(1f),
                            label = { Text("Stop sequences (comma separated)") },
                            supportingText = { Text("The model stops as soon as it would write one of these. A word like END is rarely needed.") },
                        )
                        InfoButton("Stop sequences", "If the model is about to produce any of these exact strings, it stops right there and the text is not included. Useful for advanced setups that expect a certain marker; most chats don't need any.")
                    }
                    TextButton(onClick = {
                        val stops = stopsText.split(',').map { it.trim().replace("\\n", "\n") }.filter { it.isNotEmpty() }.take(4)
                        emit(settings.withStopSequences(stops))
                    }) { Text("Apply stop sequences") }
                }
                if (caps.supportsSeed) {
                    var seedText by remember(settings.seed) { mutableStateOf(settings.seed?.toString().orEmpty()) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = seedText, onValueChange = { seedText = it.filter { c -> c.isDigit() }.take(9) }, modifier = Modifier.weight(1f), singleLine = true,
                            label = { Text("Seed (empty = random)") },
                            supportingText = { Text("Same seed + same prompt = more repeatable replies.") },
                        )
                        TextButton(onClick = { emit(settings.withSeed(seedText.toIntOrNull())) }) { Text("Apply") }
                        InfoButton("Seed", "A seed is the starting number for the model's random choices. With the same seed, prompt and settings you get very similar replies each time — handy when testing a character. Leave it empty for normal, varied replies.")
                    }
                }
                Spacer(Modifier.height(4.dp))
                OutlinedButton(onClick = { onChange(GenerationSettings.RECOMMENDED) }, modifier = Modifier.fillMaxWidth()) { Text("Reset to recommended (Balanced)") }
            }
        }
    }
}
