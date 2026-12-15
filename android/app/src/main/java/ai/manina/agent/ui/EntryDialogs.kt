// Dialogs opened from outside the app: the quick task sheet (tiles, widget, shortcut, manina://quick) and the
// confirmation for a key handed over by manina.ai (manina://key).
package ai.manina.agent.ui

import ai.manina.agent.R
import ai.manina.agent.preset.PresetIntent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale

/**
 * Fixed business-intent picker opened from external quick shortcuts / tiles / widget.
 * Free-form text input is removed; picking an intent opens its parameter form.
 */
@Composable
fun QuickAskDialog(
    presets: List<PresetIntent>,
    onPickPreset: (PresetIntent) -> Unit,
    onClose: () -> Unit,
) {
    val zh = Locale.getDefault().language == "zh"
    Alert(
        title = stringResource(R.string.preset_quick_title),
        onDismiss = onClose,
        confirm = stringResource(R.string.cancel),
        onConfirm = onClose,
        dismiss = null,
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.preset_quick_msg), style = Type.footnote, color = p.muted)
                presets.forEach { preset ->
                    androidx.compose.foundation.layout.Row(
                        Modifier.fillMaxWidth().clickable { onPickPreset(preset) }.padding(vertical = 8.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Space.m),
                    ) {
                        SettingsIcon(intentIcon(preset.icon), intentTint(preset.color))
                        Column(Modifier.weight(1f)) {
                            Text(preset.name(zh), style = Type.body, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(preset.summary(zh), style = Type.caption, color = p.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        },
    )
}

/** iOS HandsyKeySheet: a key from a manina.ai link is used only after the person says so. */
@Composable
fun KeyOfferDialog(key: String, onUse: () -> Unit, onCancel: () -> Unit) =
    Alert(stringResource(R.string.entry_key_title), onCancel, stringResource(R.string.entry_key_use), onUse, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.entry_key_msg), style = Type.subheadline)
            Text("hsk_…" + key.takeLast(4), style = Type.footnote, color = p.muted)
        }
    })
