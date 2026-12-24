package dev.zain.znkeyboard

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.zain.znkeyboard.constants.OnboardingDefaults
import java.io.File
import kotlinx.coroutines.delay

/**
 * Whether the guide has been through its turn on this phone. Kept out of backups: a new phone
 * restores the settings, but its keyboard is off and needs the guide again.
 */
internal object OnboardingGate {
    private fun marker(context: Context) = File(context.noBackupFilesDir, "guide_seen")

    /** Someone already typing with the keyboard, updated from a version without the guide, never sees it. */
    fun shouldShow(context: Context): Boolean {
        if (marker(context).exists()) return false
        val status = readImeSetupStatus(context)
        if (status.enabled && status.selected) {
            markSeen(context)
            return false
        }
        return true
    }

    fun markSeen(context: Context) {
        runCatching { marker(context).createNewFile() }
    }
}

private enum class GuideStep { TurnOn, SwitchTo, Ready }

private fun ImeSetupStatus.step() = when {
    !enabled -> GuideStep.TurnOn
    !selected -> GuideStep.SwitchTo
    else -> GuideStep.Ready
}

/**
 * The guide for a new user, one thing on a page: turn the keyboard on, switch to it, done. The
 * page is whatever the system says is still missing, so it moves on by itself. The AI service is
 * offered at the end, never in the way of typing.
 */
@Composable
internal fun OnboardingScreen(onDone: () -> Unit, onOpenAi: () -> Unit, onPractice: () -> Unit) {
    val context = LocalContext.current
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    var status by remember { mutableStateOf(readImeSetupStatus(context)) }
    // Set on the way out, so coming back without the thing done can be told from never having gone.
    var wentToSettings by rememberSaveable { mutableStateOf(false) }
    var openedPicker by rememberSaveable { mutableStateOf(false) }
    var stillOff by rememberSaveable { mutableStateOf(false) }
    var stillOther by rememberSaveable { mutableStateOf(false) }
    val step = status.step()

    BackHandler(onBack = onDone)

    LaunchedEffect(windowFocused, wentToSettings) {
        if (windowFocused) {
            if (wentToSettings || openedPicker) {
                // The system writes the choice a moment after its window closes.
                delay(OnboardingDefaults.SETTLE_MS)
                status = readImeSetupStatus(context)
                stillOff = wentToSettings && !status.enabled
                stillOther = openedPicker && status.enabled && !status.selected
                wentToSettings = false
                openedPicker = false
            }
            while (true) {
                status = readImeSetupStatus(context)
                delay(OnboardingDefaults.POLL_MS)
            }
        } else if (wentToSettings) {
            // In the system's list: come back by itself once the keyboard is on.
            repeat((OnboardingDefaults.SETTINGS_TRIP_MS / OnboardingDefaults.POLL_MS).toInt()) {
                delay(OnboardingDefaults.POLL_MS)
                if (readImeSetupStatus(context).enabled) {
                    (context as? Activity)?.finishActivity(OnboardingDefaults.SETTINGS_REQUEST)
                    return@LaunchedEffect
                }
            }
        }
    }

    AnimatedContent(
        targetState = step,
        transitionSpec = {
            val side = if (targetState > initialState) 1 else -1
            (slideInHorizontally { side * it / 4 } + fadeIn()) togetherWith (slideOutHorizontally { -side * it / 4 } + fadeOut())
        },
        label = "guide-step",
    ) { shown ->
        when (shown) {
            GuideStep.TurnOn -> TurnOnPage(
                stillOff = stillOff,
                onOpenSettings = {
                    wentToSettings = true
                    openInputMethodSettings(context)
                },
                onLater = onDone,
            )
            GuideStep.SwitchTo -> SwitchPage(
                stillOther = stillOther,
                onChoose = {
                    openedPicker = true
                    context.getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
                },
                onLater = onDone,
            )
            GuideStep.Ready -> ReadyPage(onDone, onOpenAi, onPractice)
        }
    }
}

private fun openInputMethodSettings(context: Context) {
    val list = Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)
    try {
        // For a result only so that the guide can close it again.
        (context as? Activity)?.startActivityForResult(list, OnboardingDefaults.SETTINGS_REQUEST) ?: context.startActivity(list)
    } catch (_: ActivityNotFoundException) {
        context.startActivity(Intent(Settings.ACTION_SETTINGS))
    }
}

@Composable
private fun TurnOnPage(stillOff: Boolean, onOpenSettings: () -> Unit, onLater: () -> Unit) {
    GuidePage(
        step = stringResource(R.string.guide_step, 1),
        title = stringResource(R.string.guide_turn_on),
        actions = {
            GuideButton(stringResource(R.string.guide_open), onOpenSettings)
            GuideLater(onLater)
        },
    ) {
        if (stillOff) GuideHint(stringResource(R.string.guide_still_off))
        GuideInstruction(stringResource(R.string.guide_find_switch))
        SwitchPicture()
        GuideInstruction(stringResource(R.string.guide_confirm))
        Text(stringResource(R.string.guide_confirm_detail), style = MaterialTheme.typography.bodyMedium, color = ZnKeyboardColors.Muted)
    }
}

@Composable
private fun SwitchPage(stillOther: Boolean, onChoose: () -> Unit, onLater: () -> Unit) {
    GuidePage(
        step = stringResource(R.string.guide_step, 2),
        title = stringResource(R.string.guide_switch),
        actions = {
            GuideButton(stringResource(R.string.guide_choose), onChoose)
            GuideLater(onLater)
        },
    ) {
        if (stillOther) GuideHint(stringResource(R.string.guide_still_other))
        GuideInstruction(stringResource(R.string.guide_choose_detail))
        PickerPicture()
        Text(stringResource(R.string.guide_choose_note), style = MaterialTheme.typography.bodyMedium, color = ZnKeyboardColors.Muted)
    }
}

/** Typing works. The AI service is an offer, and once it is connected, so is a try of it. */
@Composable
private fun ReadyPage(onDone: () -> Unit, onOpenAi: () -> Unit, onPractice: () -> Unit) {
    val context = LocalContext.current
    val hasKey = remember { KeyboardSettings.readAgentApiKey(context, KeyboardSettings.readAgentProviderType(context)).isNotBlank() }
    val canPractice = remember { hasKey && KeyboardSettings.readAgentModeEnabled(context) && !KeyboardSettings.readReadingTried(context) }
    GuidePage(
        step = null,
        title = stringResource(R.string.guide_ready),
        actions = { GuideButton(stringResource(R.string.guide_start), onDone) },
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(56.dp).background(ZnKeyboardColors.Success, CircleShape),
        ) {
            Icon(painterResource(R.drawable.ic_check_24), contentDescription = null, tint = Color.White, modifier = Modifier.size(32.dp))
        }
        Text(stringResource(R.string.guide_ready_detail), style = MaterialTheme.typography.titleMedium, color = ZnKeyboardColors.OnSurface)
        if (!hasKey) {
            GuideOffer(stringResource(R.string.guide_ai_title), stringResource(R.string.guide_ai_detail), onOpenAi)
        } else if (canPractice) {
            GuideOffer(stringResource(R.string.practice_title), stringResource(R.string.practice_offer), onPractice)
        }
    }
}

/** Copy a foreign message, translate it on the keyboard: done once, the feature is found. */
@Composable
internal fun PracticeScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    var text by rememberSaveable { mutableStateOf("") }
    var copied by rememberSaveable { mutableStateOf(false) }
    var copies by remember { mutableIntStateOf(0) }
    // Only a translation made here ends the page, so it can be opened again later.
    val before = remember { KeyboardSettings.readReadingCount(context) }
    var done by rememberSaveable { mutableStateOf(false) }
    // A message as a friend abroad might send it, in a language the user has translated.
    val sample = remember {
        val target = KeyboardSettings.readReadingTarget(context)
        OnboardingDefaults.SAMPLES.firstOrNull { isWorthReading(it, target) } ?: OnboardingDefaults.SAMPLES.first()
    }

    BackHandler(onBack = onBack)
    LaunchedEffect(Unit) {
        while (!done) {
            delay(OnboardingDefaults.POLL_MS)
            done = KeyboardSettings.readReadingCount(context) > before
        }
    }
    LaunchedEffect(copies) {
        if (copies > 0) {
            focus.requestFocus()
            keyboard?.show()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ZnKeyboardColors.Background)
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).union(WindowInsets.ime))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SettingsPageTitle(stringResource(R.string.practice_title), onBack = onBack, onOpenAbout = null)
        Text(stringResource(R.string.practice_message), style = MaterialTheme.typography.bodyMedium, color = ZnKeyboardColors.Muted)
        SettingsCard {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(16.dp),
            ) {
                Text(sample, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Button(onClick = {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(null, sample))
                    copied = true
                    copies++
                }) { Text(stringResource(if (copied) R.string.practice_copied else R.string.practice_copy)) }
            }
        }
        if (done) {
            Text(stringResource(R.string.practice_done), style = MaterialTheme.typography.bodyLarge, color = ZnKeyboardColors.Success)
            GuideButton(stringResource(R.string.practice_finish), onBack)
        } else {
            GuideInstruction(stringResource(if (copied) R.string.practice_tap_translate else R.string.practice_copy_first))
        }
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            placeholder = { Text(stringResource(R.string.practice_field)) },
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
    }
}

/** A page of the guide: where the user is, one title, what to do, and the actions at the bottom. */
@Composable
private fun GuidePage(
    step: String?,
    title: String,
    actions: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ZnKeyboardColors.Background)
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))
            .padding(horizontal = 24.dp),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 28.dp, bottom = 16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                step?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = ZnKeyboardColors.Muted) }
                Text(
                    title,
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold,
                    color = ZnKeyboardColors.OnSurface,
                    modifier = Modifier.semantics { heading() },
                )
            }
            content()
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(vertical = 8.dp), content = actions)
    }
}

@Composable
private fun GuideInstruction(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = ZnKeyboardColors.OnSurface)
}

@Composable
private fun GuideButton(title: String, onClick: () -> Unit) {
    Button(onClick = onClick, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun GuideLater(onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Text(stringResource(R.string.guide_later), style = MaterialTheme.typography.bodyLarge, color = ZnKeyboardColors.Muted)
    }
}

@Composable
private fun GuideHint(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(painterResource(R.drawable.ic_info_24), contentDescription = null, tint = ZnKeyboardColors.Warning)
        Text(text, style = MaterialTheme.typography.bodyLarge, color = ZnKeyboardColors.OnSurface)
    }
}

/** Something more to set up, for whoever wants it. */
@Composable
private fun GuideOffer(title: String, detail: String, onClick: () -> Unit) {
    SettingsCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Text(detail, style = MaterialTheme.typography.bodyMedium, color = ZnKeyboardColors.Muted)
            }
            LeadsChevron()
        }
    }
}

/** The keyboard's row in the system's list, its switch turning on as the user will do it. */
@Composable
private fun SwitchPicture() {
    var on by remember { mutableStateOf(false) }
    val label = stringResource(R.string.guide_switch_picture)
    LaunchedEffect(Unit) {
        while (true) {
            delay(if (on) OnboardingDefaults.PICTURE_ON_MS else OnboardingDefaults.PICTURE_OFF_MS)
            on = !on
        }
    }
    val track by animateColorAsState(if (on) ZnKeyboardColors.Success else ZnKeyboardColors.FunctionKey, label = "track")
    val knob by animateDpAsState(if (on) 23.dp else 3.dp, label = "knob")
    SettingsCard(Modifier.clearAndSetSemantics { contentDescription = label }) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text(stringResource(R.string.ime_name), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Box(Modifier.size(width = 50.dp, height = 30.dp).background(track, CircleShape)) {
                Box(Modifier.offset(x = knob, y = 3.dp).size(24.dp).background(Color.White, CircleShape))
            }
        }
    }
}

/** The system's keyboard picker with ZnKeyboard chosen. */
@Composable
private fun PickerPicture() {
    val label = stringResource(R.string.guide_choose_detail)
    SettingsCard(Modifier.clearAndSetSemantics { contentDescription = label }) {
        PickerRow(stringResource(R.string.guide_other_keyboard), picked = false)
        HorizontalDivider(color = ZnKeyboardColors.Divider, modifier = Modifier.padding(horizontal = 16.dp))
        Text(
            stringResource(R.string.ime_name),
            style = MaterialTheme.typography.bodySmall,
            color = ZnKeyboardColors.Accent,
            modifier = Modifier.padding(start = 16.dp, top = 12.dp),
        )
        PickerRow(stringResource(R.string.guide_picker_language), picked = true)
    }
}

@Composable
private fun PickerRow(name: String, picked: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 52.dp).padding(horizontal = 16.dp)) {
        Text(
            name,
            style = MaterialTheme.typography.bodyLarge,
            color = if (picked) ZnKeyboardColors.OnSurface else ZnKeyboardColors.Muted,
            modifier = Modifier.weight(1f),
        )
        if (picked) Icon(painterResource(R.drawable.ic_check_24), contentDescription = null, tint = ZnKeyboardColors.Accent)
    }
}
