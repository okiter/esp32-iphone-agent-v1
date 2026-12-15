package ai.manina.agent.preset

enum class ValidationError {
    REQUIRED,
    INVALID_INT,
    OUT_OF_RANGE,
    EMPTY_LIST,
    INVALID_CHOICE,
}

data class RenderedPreset(
    val presetId: String,
    val displayTitle: String,
    val goal: String,
    val steps: String,
    val maxSteps: Int,
    val pace: PaceProfile,
    val normalizedParams: Map<String, String>,
    val targetPackage: String? = null,
)

/** Validates user-supplied parameters and injects them into a fixed PresetIntent template. */
object PresetRenderer {
    fun validLines(raw: String): List<String> =
        raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()

    fun defaultValues(preset: PresetIntent): Map<String, String> =
        preset.params.associate { it.key to it.defaultValue }

    fun validate(preset: PresetIntent, rawValues: Map<String, String>): Map<String, ValidationError> {
        val errors = linkedMapOf<String, ValidationError>()
        for (spec in preset.params) {
            val raw = rawValues[spec.key].orEmpty()
            when (spec.type) {
                ParamType.TEXT -> {
                    if (spec.required && raw.trim().isEmpty()) {
                        errors[spec.key] = ValidationError.REQUIRED
                    }
                }
                ParamType.INT -> {
                    val trimmed = raw.trim()
                    if (trimmed.isEmpty()) {
                        if (spec.required) errors[spec.key] = ValidationError.REQUIRED
                    } else {
                        val n = trimmed.toIntOrNull()
                        when {
                            n == null -> errors[spec.key] = ValidationError.INVALID_INT
                            spec.min != null && n < spec.min -> errors[spec.key] = ValidationError.OUT_OF_RANGE
                            spec.max != null && n > spec.max -> errors[spec.key] = ValidationError.OUT_OF_RANGE
                        }
                    }
                }
                ParamType.MULTILINE_LIST -> {
                    val lines = validLines(raw)
                    if (spec.required && lines.isEmpty()) {
                        errors[spec.key] = ValidationError.EMPTY_LIST
                    }
                }
                ParamType.CHOICE -> {
                    val trimmed = raw.trim()
                    if (trimmed.isEmpty()) {
                        if (spec.required) errors[spec.key] = ValidationError.REQUIRED
                    } else if (spec.choices.isNotEmpty() && spec.choices.none { it.value == trimmed }) {
                        errors[spec.key] = ValidationError.INVALID_CHOICE
                    }
                }
            }
        }
        return errors
    }

    fun render(preset: PresetIntent, rawValues: Map<String, String>, zh: Boolean = true): RenderedPreset {
        val errs = validate(preset, rawValues)
        require(errs.isEmpty()) { "Invalid preset parameters for ${preset.id}: $errs" }

        val normalized = linkedMapOf<String, String>()
        val tokens = linkedMapOf<String, String>()

        for (spec in preset.params) {
            val raw = rawValues[spec.key] ?: spec.defaultValue
            when (spec.type) {
                ParamType.TEXT -> {
                    val v = raw.trim()
                    normalized[spec.key] = v
                    tokens[spec.key] = v
                }
                ParamType.INT -> {
                    val v = raw.trim().toInt().toString()
                    normalized[spec.key] = v
                    tokens[spec.key] = v
                }
                ParamType.MULTILINE_LIST -> {
                    val lines = validLines(raw)
                    val joined = lines.joinToString("\n")
                    normalized[spec.key] = joined
                    tokens[spec.key] = joined
                    tokens["${spec.key}_bulleted"] = lines.mapIndexed { idx, line -> "  ${idx + 1}. $line" }.joinToString("\n")
                    tokens["${spec.key}_count"] = lines.size.toString()
                }
                ParamType.CHOICE -> {
                    val v = raw.trim()
                    normalized[spec.key] = v
                    tokens[spec.key] = v
                }
            }
        }

        val pace = preset.paceParamKey
            ?.let { key -> PaceProfile.fromRaw(normalized[key]) }
            ?: PaceProfile.HUMAN_SLOW
        tokens["pace_label"] = pace.label(zh)
        tokens["pace_behavior"] = pace.desc(zh)

        val unitCount = preset.countParamKey?.let { normalized[it]?.toIntOrNull() } ?: 0
        val maxSteps = if (preset.countParamKey != null && preset.maxStepsPerUnit > 0) {
            maxOf(preset.maxStepsBase, 25 + unitCount * preset.maxStepsPerUnit)
        } else {
            preset.maxStepsBase
        }

        val title = substitute(preset.titleTemplate(zh), tokens).trim()
        val body = substitute(preset.promptTemplate, tokens).trim()
        val fullGoal = if (body.isEmpty()) title else "$title\n\n$body"
        val steps = substitute(preset.stepsTemplate, tokens).trim()

        return RenderedPreset(
            presetId = preset.id,
            displayTitle = title,
            goal = fullGoal,
            steps = steps,
            maxSteps = maxSteps,
            pace = pace,
            normalizedParams = normalized,
            targetPackage = preset.targetPackage,
        )
    }

    private fun substitute(template: String, tokens: Map<String, String>): String {
        if (template.isEmpty()) return ""
        return PLACEHOLDER.replace(template) { m ->
            val key = m.groupValues[1]
            tokens[key] ?: m.value
        }
    }

    private val PLACEHOLDER = Regex("""\{\{([A-Za-z0-9_]+)\}\}""")
}
