package ai.manina.agent.preset

import ai.manina.agent.data.KeyValues
import org.json.JSONObject

/** Persists the last injected parameter values per preset ID so users do not re-type on every run. */
class PresetParamStore(private val kv: KeyValues) {
    fun load(preset: PresetIntent): Map<String, String> {
        val defaults = PresetRenderer.defaultValues(preset).toMutableMap()
        val raw = kv.string(keyFor(preset.id)) ?: return defaults
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return defaults
        for (spec in preset.params) {
            if (json.has(spec.key) && !json.isNull(spec.key)) {
                defaults[spec.key] = json.optString(spec.key)
            }
        }
        return defaults
    }

    fun save(presetId: String, values: Map<String, String>) {
        val json = JSONObject()
        values.forEach { (k, v) -> json.put(k, v) }
        kv.putString(keyFor(presetId), json.toString())
    }

    fun reset(preset: PresetIntent): Map<String, String> {
        kv.putString(keyFor(preset.id), null)
        return PresetRenderer.defaultValues(preset)
    }

    private fun keyFor(presetId: String): String = "preset_params_$presetId"
}
