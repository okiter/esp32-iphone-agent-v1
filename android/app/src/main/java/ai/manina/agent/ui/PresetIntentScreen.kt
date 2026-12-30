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
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.text.style.TextOverflow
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
    var filterExpanded by remember(preset.id) { mutableStateOf(false) }
    var xhsFilterExpanded by remember(preset.id) { mutableStateOf(false) }
    var replyExpanded by remember(preset.id) { mutableStateOf(false) }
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

    fun updateParam(key: String, next: String) {
        values[key] = next
        if (errors.containsKey(key)) errors = errors - key
    }

    val filterSpecs = remember(preset) { preset.params.filter { it.group == "filter" } }
    val xhsFilterSpecs = remember(preset) { preset.params.filter { it.group == "xhs_filter" } }
    val replySpecs = remember(preset) { preset.params.filter { it.group == "reply" } }
    val topicSpec = remember(preset) { preset.params.firstOrNull { it.key == "topic_search" && it.type == ParamType.BOOL } }
    val keywordSpec = remember(preset) { preset.params.firstOrNull { it.key == "keyword" } }
    var renderedFilterGroup = false
    var renderedXhsFilterGroup = false
    var renderedReplyGroup = false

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
                when (spec.group) {
                    "filter" -> if (!renderedFilterGroup) {
                        renderedFilterGroup = true
                        CollapsibleFilterSection(
                            specs = filterSpecs,
                            values = values,
                            expanded = filterExpanded,
                            zh = zh,
                            onToggle = { filterExpanded = !filterExpanded },
                            onValueChange = ::updateParam,
                        )
                    }
                    "xhs_filter" -> if (!renderedXhsFilterGroup) {
                        renderedXhsFilterGroup = true
                        CollapsibleXhsFilterSection(
                            specs = xhsFilterSpecs,
                            values = values,
                            expanded = xhsFilterExpanded,
                            zh = zh,
                            onToggle = { xhsFilterExpanded = !xhsFilterExpanded },
                            onValueChange = ::updateParam,
                        )
                    }
                    "reply" -> if (!renderedReplyGroup) {
                        renderedReplyGroup = true
                        CollapsibleReplySection(
                            specs = replySpecs,
                            values = values,
                            errors = errors,
                            preset = preset,
                            expanded = replyExpanded,
                            zh = zh,
                            onToggle = { replyExpanded = !replyExpanded },
                            onValueChange = ::updateParam,
                        )
                    }
                    else -> if (spec.isVisible(values)) {
                        if (topicSpec != null && spec.key == topicSpec.key && keywordSpec != null) {
                            // Inline topic switch is rendered after the keyword text field below.
                        } else {
                            val value = values[spec.key].orEmpty()
                            val err = errors[spec.key]
                            ParamSection(
                                spec = spec,
                                value = value,
                                error = err,
                                zh = zh,
                                preset = preset,
                                onValueChange = { next -> updateParam(spec.key, next) },
                                toggleSpec = if (spec.key == "keyword") topicSpec else null,
                                toggleValue = topicSpec?.let { values[it.key] ?: it.defaultValue }.orEmpty(),
                                onToggleChange = { next -> topicSpec?.let { updateParam(it.key, next) } },
                            )
                        }
                    }
                }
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
private fun ExpandToggleChip(expanded: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onToggle).padding(horizontal = Space.s, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            stringResource(if (expanded) R.string.preset_collapse else R.string.preset_expand),
            style = Type.caption.copy(fontWeight = FontWeight.SemiBold),
            color = p.accent,
        )
        Icon(
            if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
            null,
            tint = p.accent,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun CollapsibleFilterSection(
    specs: List<ParamSpec>,
    values: Map<String, String>,
    expanded: Boolean,
    zh: Boolean,
    onToggle: () -> Unit,
    onValueChange: (String, String) -> Unit,
) {
    val activeCount = specs.count { (values[it.key] ?: it.defaultValue).trim().isNotEmpty() }
    Section(
        header = stringResource(R.string.preset_group_filter),
        trailing = { ExpandToggleChip(expanded = expanded, onToggle = onToggle) },
    ) {
        if (!expanded) {
            ListRow(onClick = onToggle, first = true) {
                Text(
                    text = if (activeCount == 0) stringResource(R.string.preset_filter_empty)
                    else stringResource(R.string.preset_filter_active_count, activeCount),
                    style = Type.footnote,
                    color = if (activeCount == 0) p.muted else p.accent,
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            specs.forEachIndexed { idx, spec ->
                val v = values[spec.key].orEmpty()
                ListRow(first = idx == 0) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(spec.label(zh), style = Type.caption.copy(fontWeight = FontWeight.SemiBold), color = p.muted)
                        BasicTextField(
                            value = v,
                            onValueChange = { onValueChange(spec.key, it) },
                            singleLine = true,
                            textStyle = Type.body.copy(color = p.ink),
                            cursorBrush = SolidColor(p.accent),
                            modifier = Modifier.fillMaxWidth(),
                            decorationBox = { inner ->
                                Box {
                                    if (v.isEmpty()) Text(spec.hint(zh), style = Type.subheadline, color = p.tertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    inner()
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CollapsibleXhsFilterSection(
    specs: List<ParamSpec>,
    values: Map<String, String>,
    expanded: Boolean,
    zh: Boolean,
    onToggle: () -> Unit,
    onValueChange: (String, String) -> Unit,
) {
    val nonDefault = specs.mapNotNull { spec ->
        val cur = (values[spec.key] ?: spec.defaultValue).ifEmpty { spec.defaultValue }
        if (cur != spec.defaultValue) cur else null
    }
    Section(
        header = stringResource(R.string.preset_group_xhs_filter),
        trailing = { ExpandToggleChip(expanded = expanded, onToggle = onToggle) },
    ) {
        if (!expanded) {
            ListRow(onClick = onToggle, first = true) {
                Text(
                    text = if (nonDefault.isEmpty()) stringResource(R.string.preset_xhs_filter_default)
                    else stringResource(R.string.preset_xhs_filter_custom, nonDefault.joinToString(" · ")),
                    style = Type.footnote.copy(fontWeight = if (nonDefault.isEmpty()) FontWeight.Normal else FontWeight.SemiBold),
                    color = if (nonDefault.isEmpty()) p.muted else p.accent,
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            specs.forEachIndexed { idx, spec ->
                val current = (values[spec.key] ?: spec.defaultValue).ifEmpty { spec.defaultValue }
                ListRow(first = idx == 0) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                        Text(spec.label(zh), style = Type.caption.copy(fontWeight = FontWeight.SemiBold), color = p.muted)
                        val rows = spec.choices.chunked(4)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            rows.forEach { rowChoices ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    rowChoices.forEach { choice ->
                                        val selected = current == choice.value
                                        val bg = if (selected) p.accent.copy(alpha = 0.14f) else p.fill
                                        val fg = if (selected) p.accent else p.ink
                                        Box(
                                            modifier = Modifier.weight(1f)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(bg)
                                                .then(
                                                    if (selected) Modifier.border(1.dp, p.accent.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                                                    else Modifier,
                                                )
                                                .clickable { onValueChange(spec.key, choice.value) }
                                                .padding(vertical = 7.dp, horizontal = 4.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                choice.label(zh),
                                                style = Type.caption.copy(fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal),
                                                color = fg,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    repeat(4 - rowChoices.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CollapsibleReplySection(
    specs: List<ParamSpec>,
    values: Map<String, String>,
    errors: Map<String, ValidationError>,
    preset: PresetIntent,
    expanded: Boolean,
    zh: Boolean,
    onToggle: () -> Unit,
    onValueChange: (String, String) -> Unit,
) {
    val switchSpec = specs.firstOrNull { it.key == "reply_customers" }
    val enabled = (values["reply_customers"] ?: switchSpec?.defaultValue ?: "false")
        .trim().equals("true", ignoreCase = true)
    val mappingKeys = PresetRenderer.replyKeywordMap(values["reply_keyword_map"].orEmpty())
        .map { it.first }
        .distinct()
        .joinToString(" / ")
        .ifEmpty { "—" }
    Section(
        header = stringResource(R.string.preset_group_reply),
        trailing = { ExpandToggleChip(expanded = expanded, onToggle = onToggle) },
    ) {
        if (!expanded) {
            ListRow(onClick = onToggle, first = true) {
                Text(
                    text = if (enabled) {
                        stringResource(R.string.preset_reply_on_summary, mappingKeys)
                    } else {
                        stringResource(R.string.preset_reply_off)
                    },
                    style = Type.footnote.copy(fontWeight = if (enabled) FontWeight.SemiBold else FontWeight.Normal),
                    color = if (enabled) p.accent else p.muted,
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            if (switchSpec != null) {
                ListRow(first = true) {
                    Text(
                        switchSpec.hint(zh).ifEmpty { switchSpec.label(zh) },
                        style = Type.body,
                        color = p.ink,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = enabled,
                        onCheckedChange = { onValueChange(switchSpec.key, if (it) "true" else "false") },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = p.accent,
                            checkedBorderColor = p.accent,
                            uncheckedThumbColor = Color.White,
                            uncheckedTrackColor = p.fill,
                            uncheckedBorderColor = p.fill,
                        ),
                    )
                }
            }
            specs.filter { it.key != "reply_customers" }.forEach { spec ->
                if (spec.isVisible(values)) {
                    ParamSection(
                        spec = spec,
                        value = values[spec.key].orEmpty(),
                        error = errors[spec.key],
                        zh = zh,
                        preset = preset,
                        onValueChange = { next -> onValueChange(spec.key, next) },
                    )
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
    toggleSpec: ParamSpec? = null,
    toggleValue: String = "",
    onToggleChange: (String) -> Unit = {},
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
        ValidationError.INVALID_FORMAT -> stringResource(R.string.preset_err_invalid_format)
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
                val isMultilineText = spec.key == "ai_prompt" || spec.key == "reply_keyword_map"
                if (toggleSpec != null) {
                    val checked = toggleValue.trim().equals("true", ignoreCase = true)
                    ListRow(first = true) {
                        Box(Modifier.weight(1f)) {
                            if (value.isEmpty()) Text(
                                spec.hint(zh),
                                style = Type.body,
                                color = p.tertiary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            BasicTextField(
                                value = value,
                                onValueChange = onValueChange,
                                singleLine = true,
                                textStyle = Type.body.copy(color = p.ink),
                                cursorBrush = SolidColor(p.accent),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Text(
                            toggleSpec.label(zh),
                            style = Type.footnote,
                            color = if (checked) p.accent else p.muted,
                            maxLines = 1,
                        )
                        Switch(
                            checked = checked,
                            onCheckedChange = { onToggleChange(if (it) "true" else "false") },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = p.accent,
                                checkedBorderColor = p.accent,
                                uncheckedThumbColor = Color.White,
                                uncheckedTrackColor = p.fill,
                                uncheckedBorderColor = p.fill,
                            ),
                        )
                    }
                } else {
                    Field(
                        value,
                        onValueChange,
                        spec.hint(zh),
                        single = !isMultilineText,
                        minHeight = if (isMultilineText) 104 else 44,
                    )
                }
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
            ParamType.CHOICE -> if (spec.uiStyle == "segmented") {
                ListRow(first = true) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                        spec.choices.forEach { choice ->
                            val selected = value == choice.value
                            val bg = if (selected) p.accent.copy(alpha = 0.14f) else p.fill
                            val fg = if (selected) p.accent else p.ink
                            Box(
                                modifier = Modifier.weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(bg)
                                    .then(
                                        if (selected) Modifier.border(1.2.dp, p.accent, RoundedCornerShape(10.dp))
                                        else Modifier,
                                    )
                                    .clickable { onValueChange(choice.value) }
                                    .padding(vertical = 10.dp, horizontal = 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    choice.label(zh),
                                    style = Type.footnote.copy(fontWeight = FontWeight.SemiBold),
                                    color = fg,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            } else {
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
            ParamType.BOOL -> {
                val checked = value.trim().equals("true", ignoreCase = true)
                ListRow(first = true) {
                    Text(
                        spec.hint(zh).ifEmpty { spec.label(zh) },
                        style = Type.body,
                        color = p.ink,
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = checked,
                        onCheckedChange = { onValueChange(if (it) "true" else "false") },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = p.accent,
                            checkedBorderColor = p.accent,
                            uncheckedThumbColor = Color.White,
                            uncheckedTrackColor = p.fill,
                            uncheckedBorderColor = p.fill,
                        ),
                    )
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
