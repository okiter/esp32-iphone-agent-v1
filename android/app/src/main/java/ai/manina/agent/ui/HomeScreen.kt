// The Agent tab (ios/IPhoneAgent/UI/HomeView.swift): the character, what is ready, the run in progress or the last
// one, the task, saved intents, and Start pinned at the bottom.
package ai.manina.agent.ui

import ai.manina.agent.R
import ai.manina.agent.data.SavedIntent
import ai.manina.agent.preset.PresetIntent
import ai.manina.agent.preset.PresetRenderer
import ai.manina.agent.preset.RenderedPreset
import ai.manina.agent.run.Instruction
import ai.manina.agent.run.RunState
import ai.manina.agent.service.TaskBus
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.RadioButtonChecked
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale

class HomeActions(
    val start: (goal: String, steps: String, noBoard: Boolean) -> Unit,
    val stop: () -> Unit,
    val next: () -> Unit,
    val report: (ReportTarget) -> Unit,
    /** ▶ on a saved intent: its instruction and checklist, its steps, the run linked to it. */
    val startIntent: (SavedIntent) -> Unit,
    /** Launch a validated parameterized fixed business intent directly. */
    val startPreset: (RenderedPreset, Boolean) -> Unit = { _, _ -> },
    val answer: (String) -> Unit = {},
    val steer: (String) -> Unit = {},
    val pause: () -> Unit = {},
    /** Continue a finished run [runId] with the person's follow-up ("" = the same goal again). */
    val continueRun: (runId: String, followUp: String) -> Unit = { _, _ -> },
    /** Record me doing it (capture consent next), and its Stop / Cancel. */
    val record: () -> Unit = {},
    val stopRecording: () -> Unit = {},
    val cancelRecording: () -> Unit = {},
)

/** The first thing missing before a run, and what fixes it. */
data class Blocker(val text: Int, val fix: () -> Unit)

fun blocker(vm: AppViewModel): Blocker? = when {
    vm.demo -> null // nothing is needed for the scripted run
    !vm.disclosureAccepted -> Blocker(R.string.blocker_disclosure) { vm.push(Route.Setup(SetupPage.Welcome, true)) }
    // Your own model (Settings › Model) needs no Manina sign-in, nor Manina AI Free on an enrolled install.
    vm.credentials == null && !vm.freeEnrolled && !ai.manina.agent.model.ModelSettings.of((vm.getApplication<ai.manina.agent.App>()).store).ownModelReady ->
        if (ai.manina.agent.BuildConfig.ACCOUNTS) Blocker(R.string.blocker_sign_in) { vm.push(Route.Setup(SetupPage.Account, true)) }
        else Blocker(R.string.blocker_model) { vm.push(Route.Settings(SettingsPage.Model)) }
    needsAiConsent(vm) -> Blocker(R.string.blocker_ai_consent) { vm.push(Route.Settings(SettingsPage.Model)) }
    vm.boardAddress == null -> Blocker(R.string.blocker_board) { vm.push(Route.Setup(SetupPage.Board, true)) }
    vm.needsCalibration -> Blocker(R.string.blocker_calibrate) { vm.push(Route.Calibrate) }
    else -> null
}

/** A run on the person's own provider, whose host hasn't had their yes to screenshots and the task (AIConsent). */
fun needsAiConsent(vm: AppViewModel): Boolean {
    val store = vm.getApplication<ai.manina.agent.App>().store
    val m = ai.manina.agent.model.ModelSettings.of(store)
    return m.provider != ai.manina.agent.model.Provider.Manina && m.isConfigured(m.provider) &&
        !ai.manina.agent.model.AIConsent.of(store).granted(m.baseUrl())
}

@Composable
fun HomeScreen(vm: AppViewModel, run: RunState?, instruction: Instruction, instructionText: String, a: HomeActions) {
    val running = run?.status == "running"
    var renaming by remember { mutableStateOf(false) }
    val name = vm.agentName ?: stringResource(R.string.agent_name)
    val block = blocker(vm)
    val last = if (run == null) vm.runs.firstOrNull() else null
    Column(Modifier.fillMaxSize().background(p.grouped)) {
        TitleBar(name) {
            IconButton(onClick = { renaming = true }) {
                Icon(Icons.Filled.Edit, stringResource(R.string.rename_agent_a11y, name), tint = p.muted, modifier = Modifier.size(18.dp))
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Hero(vm, run, block, instruction, name)
            DemoBanner(vm)
            if (vm.miuiPopupsOff && vm.boardAddress != null && !running) MiuiPopupsHint()
            vm.notice?.let { Notice(it, vm.noticeOk) }
            if (running && run!!.help.isNotEmpty()) HelpPanel(run, run.steps.count { it.n > 0 }, a.answer)
            if (run != null) LiveSection(vm, run, running, instruction, instructionText, a)
            else if (last != null) LastRunSection(vm, last, a)
            PresetIntentSection(vm)
            Spacer(Modifier.heightIn(min = Space.l))
        }
        if (running || block != null) {
            BottomBar {
                if (running) Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    if (instruction.kind.isEmpty()) TintedButton(
                        stringResource(if (run!!.paused) R.string.resume else R.string.pause),
                        if (run.paused) Icons.Filled.PlayArrow else Icons.Filled.Pause, a.pause, modifier = Modifier.weight(1f),
                    )
                    BigButton(stringResource(R.string.stop), Icons.Filled.Stop, a.stop, tint = p.stop, modifier = Modifier.weight(1f))
                } else if (block != null) {
                    Row(
                        Modifier.clickable(onClick = block.fix).padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xs),
                    ) {
                        Icon(Icons.Filled.ErrorOutline, null, tint = p.warning, modifier = Modifier.size(15.dp))
                        Text(stringResource(block.text), style = Type.footnote, color = p.warning)
                    }
                }
            }
        }
    }
    if (renaming) RenameAgentDialog(name, onSave = { renaming = false; vm.renameAgent(it) }, onCancel = { renaming = false })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Hero(vm: AppViewModel, run: RunState?, block: Blocker?, instruction: Instruction, name: String) {
    val running = run?.status == "running"
    val mood = when {
        running && run!!.steps.isEmpty() -> Mood.Thinking
        running -> Mood.Acting
        run != null && outcome(run.status) == Outcome.Done -> Mood.Success
        run != null && outcome(run.status) == Outcome.Failed -> Mood.Failure
        vm.boardAddress == null && !vm.demo -> Mood.Sleeping
        else -> Mood.Idle
    }
    val greeting = when {
        running && instruction.kind.isNotEmpty() -> R.string.greet_help
        running && run!!.help.isNotEmpty() -> R.string.greet_help
        running && run!!.paused -> R.string.greet_paused
        running -> R.string.greet_working
        run != null && outcome(run.status) == Outcome.Done -> R.string.greet_done
        run != null && outcome(run.status) == Outcome.Failed -> R.string.greet_failed
        vm.demo -> R.string.demo_greet
        vm.boardAddress == null && vm.credentials != null -> R.string.greet_no_board
        block != null -> R.string.greet_setup
        else -> null
    }
    Column(Modifier.fillMaxWidth().padding(top = Space.s, bottom = Space.s), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.m)) {
        UpdateBanners(vm, busy = running)
        AgentFace(mood, Modifier.size(width = 128.dp, height = 143.dp))
        Text(
            if (greeting != null) stringResource(greeting) else stringResource(R.string.preset_home_hint),
            style = Type.subheadline, color = p.muted, textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = Space.xl),
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(Space.s), modifier = Modifier.padding(horizontal = Space.l)) {
            // iOS StatusChips order: Board, Screen Recording, (Mouse,) Pointer, Model. Android reads the board's input only
            // while connected, so there is no Mouse chip; the pointer needs calibrating in mouse mode only.
            StatusChip(stringResource(R.string.chip_board), Icons.Filled.Bluetooth, vm.boardAddress != null || vm.demo) {
                vm.push(Route.Setup(SetupPage.Board, true))
            }
            // Sharing starts with a task (Android asks then), so between runs this chip is not a fault (iOS).
            StatusChip(stringResource(R.string.chip_screen_recording), Icons.Filled.RadioButtonChecked, true) { vm.tab = Tab.Settings }
            if (vm.boardAddress != null && vm.pointerMode == "mouse" && !vm.demo) StatusChip(stringResource(R.string.chip_pointer), Icons.Filled.Mouse,
                vm.mouseCal != null) { vm.push(Route.Calibrate) }
            val signedOut = block?.text == R.string.blocker_sign_in || block?.text == R.string.blocker_model
            StatusChip(stringResource(R.string.chip_model), Icons.Filled.Psychology, (!signedOut && !needsAiConsent(vm)) || vm.demo) {
                if (signedOut && ai.manina.agent.BuildConfig.ACCOUNTS) vm.push(Route.Setup(SetupPage.Account, true)) else vm.push(Route.Settings(SettingsPage.Model))
            }
        }
        if (vm.boardAddress == null && !vm.demo && !running) DemoOffer(vm)
    }
}

/** A problem worth a line: plain warning text, no card. */
@Composable
fun Notice(text: String, ok: Boolean = false) = Row(Modifier.fillMaxWidth().padding(horizontal = Space.xl, vertical = Space.xs),
    horizontalArrangement = Arrangement.spacedBy(Space.s)) {
    Icon(if (ok) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline, null, tint = if (ok) p.ok else p.warning, modifier = Modifier.size(17.dp).padding(top = 1.dp))
    Text(text, style = Type.footnote, color = p.muted)
}

/** Xiaomi only: a tap opens MIUI's permission page for this app (the run still works without it, slower). */
@Composable
private fun MiuiPopupsHint() {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().clickable { ai.manina.agent.run.Miui.openPermissions(context) }
        .padding(horizontal = Space.xl, vertical = Space.xs), horizontalArrangement = Arrangement.spacedBy(Space.s)) {
        Icon(Icons.Filled.ErrorOutline, null, tint = p.warning, modifier = Modifier.size(17.dp).padding(top = 1.dp))
        Text(stringResource(R.string.miui_popups_off), style = Type.footnote, color = p.accent)
    }
}

@Composable
private fun LiveSection(vm: AppViewModel, run: RunState, running: Boolean, instruction: Instruction, instructionText: String, a: HomeActions) {
    val context = LocalContext.current
    val summary = AppViewModel.describe(context, run)
    val lastStep = run.steps.lastOrNull { it.n > 0 && it.action != "done" } // the status line says done
    val frame = rememberFrame(lastStep?.let { TaskBus.shots[it.n] })
    Section(stringResource(if (running) R.string.now else R.string.last_run), trailing = {
        RunOptions(
            report = { a.report(ReportTarget(run.id, run.goal, lastStep?.n, lastStep?.let { "${it.op} ${it.text} ${it.value}".trim() } ?: summary)) },
            delete = if (running) null else ({ TaskBus.run.value = null; vm.deleteRun(run.id) }),
        )
    }) {
        Row(Modifier.fillMaxWidth().clickable(enabled = !running) { vm.push(Route.Review(run.id)) }.padding(Space.m),
            horizontalArrangement = Arrangement.spacedBy(Space.m)) {
            Thumb(frame, Modifier.size(width = 64.dp, height = 138.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                Text(run.goal, style = Type.headline, color = p.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (lastStep != null) Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Icon(stepIcon(lastStep.action), null, tint = p.muted, modifier = Modifier.size(17.dp).padding(top = 2.dp))
                    Text(stepLine(lastStep), style = Type.subheadline, color = p.muted, maxLines = 3)
                }
                if (running) {
                    LinearProgressIndicator({ (run.steps.size / 100f).coerceIn(0f, 1f) }, Modifier.fillMaxWidth(), color = p.accent, trackColor = p.fill)
                    Text(stringResource(R.string.step_n, run.steps.size), style = Type.caption, color = p.muted)
                } else {
                    OutcomeLabel(outcome(run.status))
                    if (run.status != "done") Text(summary, style = Type.footnote, color = p.muted)
                }
            }
        }
        if (running && instruction.kind.isNotEmpty()) ListRow {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.guide_title), style = Type.caption, color = p.muted)
                Text(instructionText, style = Type.headline, color = p.ink)
                Text(stringResource(R.string.guide_help), style = Type.footnote, color = p.muted)
            }
            Box(Modifier.width(120.dp)) { BigButton(stringResource(R.string.next), Icons.Filled.SkipNext, a.next) }
        }
    }
    if (run.status == "done" && run.answer.isNotEmpty()) ResultCard(run.answer)
}

@Composable
private fun LastRunSection(vm: AppViewModel, run: ai.manina.agent.data.SavedRun, a: HomeActions) {
    val cover = rememberFrame(run.cover, maxSide = 400)
    Section(stringResource(R.string.last_run), trailing = {
        RunOptions(report = { a.report(ReportTarget(run.id, run.goal, null, run.goal)) }, delete = { vm.deleteRun(run.id) })
    }) {
        Row(Modifier.fillMaxWidth().clickable { vm.push(Route.Review(run.id)) }.padding(Space.m),
            horizontalArrangement = Arrangement.spacedBy(Space.m)) {
            Thumb(cover, Modifier.size(width = 64.dp, height = 138.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                Text(run.goal.ifBlank { stringResource(R.string.untitled_run) }, style = Type.headline, color = p.ink, maxLines = 2)
                run.steps.lastOrNull { it.action != "done" }?.let { s ->
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                        Icon(stepIcon(s.action), null, tint = p.muted, modifier = Modifier.size(17.dp).padding(top = 2.dp))
                        Text(stepLine(s), style = Type.subheadline, color = p.muted, maxLines = 3)
                    }
                }
                OutcomeLabel(outcome(run.status))
                Text(relativeTime(run.startedAt), style = Type.caption, color = p.muted)
            }
        }
    }
    if (run.status == "done" && run.answer.isNotEmpty()) ResultCard(run.answer)
}

@Composable
private fun PresetIntentSection(vm: AppViewModel) {
    val zh = Locale.getDefault().language == "zh"
    Section(stringResource(R.string.preset_section_title), footer = stringResource(R.string.preset_section_footer)) {
        vm.presets.forEachIndexed { idx, preset ->
            val saved = vm.loadPresetParams(preset)
            val preview = presetPreview(preset, saved, zh)
            ListRow(onClick = { vm.push(Route.Preset(preset.id)) }, first = idx == 0) {
                SettingsIcon(intentIcon(preset.icon), intentTint(preset.color))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(preset.name(zh), style = Type.body, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(preview.ifBlank { preset.summary(zh) }, style = Type.caption, color = p.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = p.tertiary)
            }
        }
    }
}

private fun presetPreview(preset: PresetIntent, saved: Map<String, String>, zh: Boolean): String {
    val kw = saved["keyword"]?.trim().orEmpty()
    val cnt = saved["comment_count"]?.trim().orEmpty()
    val lines = saved["comments"]?.let { PresetRenderer.validLines(it).size } ?: 0
    return if (preset.id == ai.manina.agent.preset.PresetRegistry.XHS_SEARCH_COMMENT_ID && kw.isNotEmpty()) {
        if (zh) "关键词：$kw · 目标：${cnt}条 · 话术：${lines}条" else "Keyword: $kw · Target: $cnt · $lines templates"
    } else {
        preset.summary(zh)
    }
}

/** The Now / Last run header's ellipsis (iOS "Last run options": Delete run), plus Android's Report. */
@Composable
private fun RunOptions(report: () -> Unit, delete: (() -> Unit)?) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.size(28.dp)) {
            Icon(Icons.Filled.MoreHoriz, stringResource(R.string.last_run_options), tint = p.muted, modifier = Modifier.size(20.dp))
        }
        DropdownMenu(open, { open = false }, containerColor = p.surface) {
            MenuItem(stringResource(R.string.report), Icons.Filled.Flag) { open = false; report() }
            if (delete != null) MenuItem(stringResource(R.string.delete_run), Icons.Filled.Delete, destructive = true) { open = false; delete() }
        }
    }
}
