// Alerts in the iOS app's manner: a title, one line why, Cancel and the action (red when it destroys something).
package ai.manina.agent.ui

import ai.manina.agent.R
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun Alert(
    title: String, onDismiss: () -> Unit, confirm: String, onConfirm: () -> Unit, dismiss: String? = stringResource(R.string.cancel),
    destructive: Boolean = false, confirmEnabled: Boolean = true, onDismissButton: (() -> Unit)? = null, text: (@Composable () -> Unit)? = null,
) = AlertDialog(
    onDismissRequest = onDismiss, containerColor = p.surface, titleContentColor = p.ink, textContentColor = p.muted,
    title = { Text(title, style = Type.headline) }, text = text,
    confirmButton = {
        TextButton(onClick = onConfirm, enabled = confirmEnabled) {
            Text(confirm, style = Type.body.copy(fontWeight = FontWeight.SemiBold), color = if (destructive) p.stop else if (confirmEnabled) p.accent else p.tertiary)
        }
    },
    dismissButton = dismiss?.let { { TextButton(onClick = onDismissButton ?: onDismiss) { Text(it, style = Type.body, color = p.accent) } } },
)

@Composable
internal fun fieldColors() = OutlinedTextFieldDefaults.colors(focusedBorderColor = p.accent, cursorColor = p.accent, focusedLabelColor = p.accent)

/** Before each task's system capture dialog: what will be sent. Cancel is not consent. */
@Composable
fun TaskConsentDialog(noBoard: Boolean, onStart: () -> Unit, onCancel: () -> Unit) =
    Alert(stringResource(R.string.task_consent_title), onCancel, stringResource(R.string.start), onStart, text = {
        Text(stringResource(if (noBoard) R.string.task_consent_guide else R.string.task_consent), style = Type.subheadline)
    })

@Composable
fun ConfirmDialog(message: String, action: String, onConfirm: () -> Unit, onCancel: () -> Unit) =
    Alert(message, onCancel, action, onConfirm, destructive = true)

@Composable
fun SaveIntentDialog(initial: String = "", onSave: (String) -> Unit, onCancel: () -> Unit) {
    var name by remember { mutableStateOf(initial) }
    Alert(stringResource(R.string.save_as_intent), onCancel, stringResource(R.string.save), { onSave(name.trim()) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.save_as_intent_msg), style = Type.subheadline)
            OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(stringResource(R.string.name)) }, colors = fieldColors())
        }
    })
}

/** The run's plan. */
@Composable
fun PlanDialog(plan: String, onClose: () -> Unit) =
    Alert(stringResource(R.string.plan), onClose, stringResource(R.string.close), onClose, dismiss = null,
        text = { Text(plan, style = Type.subheadline, color = p.ink, modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) })
