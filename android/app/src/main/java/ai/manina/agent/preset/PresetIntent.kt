package ai.manina.agent.preset

import org.json.JSONArray
import org.json.JSONObject

/** Supported parameter types for fixed business intents. */
enum class ParamType {
    TEXT,
    INT,
    MULTILINE_LIST,
    CHOICE,
    BOOL,
    ;

    companion object {
        fun fromRaw(raw: String): ParamType = entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: TEXT
    }
}

data class ParamChoice(
    val value: String,
    val labelZh: String,
    val labelEn: String,
    val descZh: String = "",
    val descEn: String = "",
) {
    fun label(zh: Boolean): String = if (zh) labelZh else labelEn
    fun desc(zh: Boolean): String = if (zh) descZh else descEn

    fun toJson(): JSONObject = JSONObject()
        .put("value", value)
        .put("labelZh", labelZh)
        .put("labelEn", labelEn)
        .put("descZh", descZh)
        .put("descEn", descEn)

    companion object {
        fun fromJson(o: JSONObject): ParamChoice = ParamChoice(
            value = o.getString("value"),
            labelZh = o.optString("labelZh", o.getString("value")),
            labelEn = o.optString("labelEn", o.getString("value")),
            descZh = o.optString("descZh"),
            descEn = o.optString("descEn"),
        )
    }
}

data class ParamSpec(
    val key: String,
    val type: ParamType,
    val labelZh: String,
    val labelEn: String,
    val hintZh: String = "",
    val hintEn: String = "",
    val required: Boolean = true,
    val defaultValue: String = "",
    val min: Int? = null,
    val max: Int? = null,
    val choices: List<ParamChoice> = emptyList(),
    val group: String = "",
    val visibleWhenKey: String? = null,
    val visibleWhenValue: String? = null,
    /** Optional second visibility condition, ANDed with the first (e.g. reply switch on AND mode=fixed). */
    val visibleWhenKey2: String? = null,
    val visibleWhenValue2: String? = null,
    val uiStyle: String = "",
) {
    fun label(zh: Boolean): String = if (zh) labelZh else labelEn
    fun hint(zh: Boolean): String = if (zh) hintZh else hintEn

    fun isVisible(values: Map<String, String>): Boolean {
        val first = visibleWhenKey == null || (values[visibleWhenKey] ?: "") == (visibleWhenValue ?: "")
        val second = visibleWhenKey2 == null || (values[visibleWhenKey2] ?: "") == (visibleWhenValue2 ?: "")
        return first && second
    }

    fun toJson(): JSONObject = JSONObject()
        .put("key", key)
        .put("type", type.name)
        .put("labelZh", labelZh)
        .put("labelEn", labelEn)
        .put("hintZh", hintZh)
        .put("hintEn", hintEn)
        .put("required", required)
        .put("defaultValue", defaultValue)
        .put("min", min)
        .put("max", max)
        .put("choices", JSONArray().apply { choices.forEach { put(it.toJson()) } })
        .put("group", group)
        .put("visibleWhenKey", visibleWhenKey)
        .put("visibleWhenValue", visibleWhenValue)
        .put("visibleWhenKey2", visibleWhenKey2)
        .put("visibleWhenValue2", visibleWhenValue2)
        .put("uiStyle", uiStyle)

    companion object {
        fun fromJson(o: JSONObject): ParamSpec {
            fun optStr(k: String): String? = if (o.isNull(k)) null else o.optString(k).ifEmpty { null }
            val arr = o.optJSONArray("choices")
            val choiceList = (0 until (arr?.length() ?: 0)).map { ParamChoice.fromJson(arr!!.getJSONObject(it)) }
            return ParamSpec(
                key = o.getString("key"),
                type = ParamType.fromRaw(o.optString("type", "TEXT")),
                labelZh = o.optString("labelZh", o.getString("key")),
                labelEn = o.optString("labelEn", o.getString("key")),
                hintZh = o.optString("hintZh"),
                hintEn = o.optString("hintEn"),
                required = o.optBoolean("required", true),
                defaultValue = o.optString("defaultValue"),
                min = if (o.has("min") && !o.isNull("min")) o.optInt("min") else null,
                max = if (o.has("max") && !o.isNull("max")) o.optInt("max") else null,
                choices = choiceList,
                group = o.optString("group"),
                visibleWhenKey = optStr("visibleWhenKey"),
                visibleWhenValue = optStr("visibleWhenValue"),
                visibleWhenKey2 = optStr("visibleWhenKey2"),
                visibleWhenValue2 = optStr("visibleWhenValue2"),
                uiStyle = o.optString("uiStyle"),
            )
        }
    }
}

/** Human-like pacing profiles used by RunLoop's HumanPacer. */
enum class PaceProfile(
    val raw: String,
    val labelZh: String,
    val labelEn: String,
    val descZh: String,
    val descEn: String,
    val minSettleMs: Long,
    val maxSettleMs: Long,
    val afterOpenExtraMs: Long,
    val afterTypeExtraMs: Long,
) {
    HUMAN_SLOW(
        raw = "human_slow",
        labelZh = "慢速拟人（推荐）",
        labelEn = "Human Slow (Recommended)",
        descZh = "步间 1.8–3.8s 随机停顿，打开 App 额外停 2.8s，打字后停 1.5s",
        descEn = "1.8–3.8s random delay, +2.8s after open, +1.5s after type",
        minSettleMs = 1_800L,
        maxSettleMs = 3_800L,
        afterOpenExtraMs = 2_800L,
        afterTypeExtraMs = 1_500L,
    ),
    STANDARD(
        raw = "standard",
        labelZh = "标准拟人",
        labelEn = "Standard Human",
        descZh = "步间 0.9–1.8s 随机停顿，打开 App 额外停 1.5s，打字后停 0.6s",
        descEn = "0.9–1.8s random delay, +1.5s after open, +0.6s after type",
        minSettleMs = 900L,
        maxSettleMs = 1_800L,
        afterOpenExtraMs = 1_500L,
        afterTypeExtraMs = 600L,
    ),
    ;

    fun label(zh: Boolean): String = if (zh) labelZh else labelEn
    fun desc(zh: Boolean): String = if (zh) descZh else descEn

    companion object {
        fun fromRaw(raw: String?): PaceProfile? = entries.firstOrNull { it.raw == raw }
    }
}

/**
 * A fixed, locked business intent template whose dynamic parameters are injected at runtime.
 * Prompt templates are immutable in user-facing UI and only accept validated parameter values.
 */
data class PresetIntent(
    val id: String,
    val nameZh: String,
    val nameEn: String,
    val summaryZh: String,
    val summaryEn: String,
    val icon: String,
    val color: String,
    val targetApp: String,
    val titleTemplateZh: String,
    val titleTemplateEn: String,
    val params: List<ParamSpec>,
    val promptTemplate: String,
    val stepsTemplate: String = "",
    val maxStepsBase: Int = 100,
    val maxStepsPerUnit: Int = 0,
    val countParamKey: String? = null,
    val paceParamKey: String? = null,
    /** Android package launched from the foreground right after capture consent (MIUI blocks background starts). */
    val targetPackage: String? = null,
) {
    fun name(zh: Boolean): String = if (zh) nameZh else nameEn
    fun summary(zh: Boolean): String = if (zh) summaryZh else summaryEn
    fun titleTemplate(zh: Boolean): String = if (zh) titleTemplateZh else titleTemplateEn

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("nameZh", nameZh)
        .put("nameEn", nameEn)
        .put("summaryZh", summaryZh)
        .put("summaryEn", summaryEn)
        .put("icon", icon)
        .put("color", color)
        .put("targetApp", targetApp)
        .put("titleTemplateZh", titleTemplateZh)
        .put("titleTemplateEn", titleTemplateEn)
        .put("params", JSONArray().apply { params.forEach { put(it.toJson()) } })
        .put("promptTemplate", promptTemplate)
        .put("stepsTemplate", stepsTemplate)
        .put("maxStepsBase", maxStepsBase)
        .put("maxStepsPerUnit", maxStepsPerUnit)
        .put("countParamKey", countParamKey)
        .put("paceParamKey", paceParamKey)
        .put("targetPackage", targetPackage)

    companion object {
        fun fromJson(o: JSONObject): PresetIntent {
            fun optStr(k: String): String? = if (o.isNull(k)) null else o.optString(k).ifEmpty { null }
            val pArr = o.optJSONArray("params")
            val pList = (0 until (pArr?.length() ?: 0)).map { ParamSpec.fromJson(pArr!!.getJSONObject(it)) }
            return PresetIntent(
                id = o.getString("id"),
                nameZh = o.optString("nameZh", o.getString("id")),
                nameEn = o.optString("nameEn", o.getString("id")),
                summaryZh = o.optString("summaryZh"),
                summaryEn = o.optString("summaryEn"),
                icon = o.optString("icon", "bolt.fill"),
                color = o.optString("color", "accent"),
                targetApp = o.optString("targetApp"),
                titleTemplateZh = o.optString("titleTemplateZh", o.optString("nameZh")),
                titleTemplateEn = o.optString("titleTemplateEn", o.optString("nameEn")),
                params = pList,
                promptTemplate = o.getString("promptTemplate"),
                stepsTemplate = o.optString("stepsTemplate"),
                maxStepsBase = o.optInt("maxStepsBase", 100),
                maxStepsPerUnit = o.optInt("maxStepsPerUnit", 0),
                countParamKey = optStr("countParamKey"),
                paceParamKey = optStr("paceParamKey"),
                targetPackage = optStr("targetPackage"),
            )
        }
    }
}
