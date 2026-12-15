package ai.manina.agent.ui

import ai.manina.agent.R
import ai.manina.agent.data.SavedRun
import ai.manina.agent.preset.ParamSpec
import ai.manina.agent.preset.ParamType
import ai.manina.agent.preset.PresetIntent
import ai.manina.agent.preset.PresetRenderer
import ai.manina.agent.preset.RenderedPreset
import ai.manina.agent.preset.ValidationError
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
fun PresetIntentScreen(
    vm: AppViewModel,
    preset: PresetIntent,
    enabled: Boolean,
    onLaunch: (RenderedPreset, Boolean) -> Unit,
) {
    val zh = Locale.getDefault().language == "zh"
    val context = LocalContext.current
    val values = remember(preset.id) {
        mutableStateMapOf<String, String>().apply { putAll(vm.loadPresetParams(preset)) }
    }
    var errors by remember(preset.id) { mutableStateOf<Map<String, ValidationError>>(emptyMap()) }
    val block = blocker(vm)
    val recentRuns = vm.presetRuns(preset.id)

    fun launch(noBoard: Boolean) {
        val currentMap = values.toMap()
        val errs = PresetRenderer.validate(preset, currentMap)
        errors = errs
        if (errs.isNotEmpty()) return
        vm.savePresetParams(preset.id, currentMap)
        val rendered = PresetRenderer.render(preset, currentMap, zh)
        onLaunch(rendered, noBoard)
    }

    Column(Modifier.fillMaxSize().background(p.grouped)) {
        TitleBar(preset.name(zh), stringResource(R.string.tab_agent), onBack = vm::pop) {
            TextButton(onClick = {
                val defaults = vm.resetPresetParams(preset)
                values.clear()
                values.putAll(defaults)
                errors = emptyMap()
            }) {
                Text(stringResource(R.string.preset_reset_defaults), style = Type.subheadline, color = p.accent)
            }
        }

        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Column(
                Modifier.fillMaxWidth().padding(vertical = Space.m, horizontal = Space.l),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                Box(
                    Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)).background(intentTint(preset.color)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(intentIcon(preset.icon), null, tint = Color.White, modifier = Modifier.size(34.dp))
                }
                Text(preset.name(zh), style = Type.title2, color = p.ink, textAlign = TextAlign.Center)
                Text(preset.summary(zh), style = Type.footnote, color = p.muted, textAlign = TextAlign.Center)
                if (preset.targetApp.isNotBlank()) {
                    Text(stringResource(R.string.preset_target_app, preset.targetApp), style = Type.caption, color = p.accent)
                }
            }

            Section {
                ListRow(first = true) {
                    Icon(Icons.Filled.Lock, null, tint = p.accent, modifier = Modifier.size(18.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(R.string.preset_locked_title), style = Type.subheadline.copy(fontWeight = FontWeight.SemiBold), color = p.ink)
                        Text(stringResource(R.string.preset_locked_desc), style = Type.caption, color = p.muted)
                    }
                }
            }

            if (vm.miuiPopupsOff) {
                Section {
                    ListRow(onClick = { ai.manina.agent.run.Miui.openPermissions(context) }, first = true) {
                        Icon(Icons.Filled.ErrorOutline, null, tint = p.warning, modifier = Modifier.size(18.dp))
                        Text(stringResource(R.string.miui_popups_off), style = Type.footnote, color = p.accent, modifier = Modifier.weight(1f))
                    }
                }
            }

            preset.params.forEach { spec ->
                val value = values[spec.key].orEmpty()
                val err = errors[spec.key]
                ParamSection(
                    spec = spec,
                    value = value,
                    error = err,
                    zh = zh,
                    preset = preset,
                    onValueChange = { next ->
                        values[spec.key] = next
                        if (errors.containsKey(spec.key)) errors = errors - spec.key
                    },
                )
            }

            if (recentRuns.isNotEmpty()) {
                Section(stringResource(R.string.preset_recent_runs)) {
                    recentRuns.take(5).forEachIndexed { idx, r ->
                        PresetRunRow(r, first = idx == 0) { vm.push(Route.Review(r.id)) }
                    }
                }
            }

            BottomSpace()
        }

        BottomBar {
            val guideOnly = vm.boardAddress == null && vm.credentials != null && vm.disclosureAccepted && !needsAiConsent(vm)
            Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                BigButton(
                    text = stringResource(R.string.preset_launch),
                    icon = Icons.Filled.PlayArrow,
                    onClick = { launch(noBoard = false) },
                    enabled = enabled && block == null,
                    modifier = Modifier.weight(1f),
                )
                if (vm.boardAddress == null) {
                    TintedButton(
                        text = stringResource(R.string.preset_launch_guide),
                        icon = Icons.Filled.PanTool,
                        onClick = { launch(noBoard = true) },
                        enabled = enabled && guideOnly,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if (block != null) {
                Row(
                    Modifier.clickable(onClick = block.fix).padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.xs),
                ) {
                    Icon(Icons.Filled.ErrorOutline, null, tint = p.warning, modifier = Modifier.size(15.dp))
                    Text(stringResource(block.text), style = Type.footnote, color = p.warning)
                }
            }
        }
    }
}

@Composable
private fun ParamSection(
    spec: ParamSpec,
    value: String,
    error: ValidationError?,
    zh: Boolean,
    preset: PresetIntent,
    onValueChange: (String) -> Unit,
) {
    val trailing: (@Composable () -> Unit)? = if (spec.type == ParamType.MULTILINE_LIST) {
        {
            val count = PresetRenderer.validLines(value).size
            Text(stringResource(R.string.preset_valid_lines_count, count), style = Type.caption, color = p.accent)
        }
    } else null

    val footerText = when (error) {
        ValidationError.REQUIRED -> stringResource(R.string.preset_err_required)
        ValidationError.INVALID_INT -> stringResource(R.string.preset_err_invalid_int)
        ValidationError.OUT_OF_RANGE -> stringResource(R.string.preset_err_range, spec.min ?: 1, spec.max ?: 100)
        ValidationError.EMPTY_LIST -> stringResource(R.string.preset_err_empty_list)
        ValidationError.INVALID_CHOICE -> stringResource(R.string.preset_err_invalid_choice)
        null -> when {
            spec.key == preset.countParamKey && preset.maxStepsPerUnit > 0 -> {
                val n = value.trim().toIntOrNull()?.coerceIn(spec.min ?: 1, spec.max ?: 50) ?: 1
                val budget = maxOf(preset.maxStepsBase, 25 + n * preset.maxStepsPerUnit)
                stringResource(R.string.preset_max_steps_hint, budget)
            }
            spec.hint(zh).isNotEmpty() -> spec.hint(zh)
            else -> null
        }
    }

    Section(header = spec.label(zh), footer = if (error == null) footerText else null, trailing = trailing) {
        when (spec.type) {
            ParamType.TEXT -> {
                Field(value, onValueChange, spec.hint(zh), single = true)
            }
            ParamType.INT -> {
                val minVal = spec.min ?: 1
                val maxVal = spec.max ?: 100
                ListRow(first = true) {
                    IconButton(
                        onClick = {
                            val cur = value.trim().toIntOrNull() ?: minVal
                            onValueChange((cur - 1).coerceIn(minVal, maxVal).toString())
                        },
                        modifier = Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).background(p.fill),
                    ) {
                        Icon(Icons.Filled.Remove, null, tint = p.ink, modifier = Modifier.size(18.dp))
                    }
                    BasicTextField(
                        value = value,
                        onValueChange = { raw -> onValueChange(raw.filter { it.isDigit() }) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        textStyle = Type.headline.copy(color = p.ink, textAlign = TextAlign.Center),
                        cursorBrush = SolidColor(p.accent),
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = {
                            val cur = value.trim().toIntOrNull() ?: minVal
                            onValueChange((cur + 1).coerceIn(minVal, maxVal).toString())
                        },
                        modifier = Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).background(p.fill),
                    ) {
                        Icon(Icons.Filled.Add, null, tint = p.ink, modifier = Modifier.size(18.dp))
                    }
                }
            }
            ParamType.MULTILINE_LIST -> {
                Field(value, onValueChange, spec.hint(zh), single = false, minHeight = 104)
            }
            ParamType.CHOICE -> {
                spec.choices.forEachIndexed { idx, choice ->
                    val selected = value == choice.value
                    ListRow(onClick = { onValueChange(choice.value) }, first = idx == 0) {
                        Icon(
                            if (selected) Icons.Filled.RadioButtonChecked else Icons.Filled.RadioButtonUnchecked,
                            null,
                            tint = if (selected) p.accent else p.tertiary,
                            modifier = Modifier.size(20.dp),
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(choice.label(zh), style = Type.body, color = p.ink)
                            if (choice.desc(zh).isNotEmpty()) {
                                Text(choice.desc(zh), style = Type.caption, color = p.muted)
                            }
                        }
                    }
                }
            }
        }
    }
    if (error != null) {
        Text(
            text = footerText.orEmpty(),
            style = Type.caption,
            color = p.stop,
            modifier = Modifier.padding(horizontal = Space.xl),
        )
    }
}

@Composable
private fun PresetRunRow(r: SavedRun, first: Boolean, onClick: () -> Unit) = ListRow(onClick, first) {
    val ok = r.status == "done"
    Icon(if (ok) Icons.Filled.CheckCircle else Icons.Filled.Cancel, null, tint = if (ok) p.ok else p.stop, modifier = Modifier.size(20.dp))
    Text(
        DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(r.startedAt)),
        style = Type.body,
        color = p.ink,
        modifier = Modifier.weight(1f),
    )
    Text(duration(r.seconds), style = Type.body, color = p.muted)
    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = p.tertiary)
}
