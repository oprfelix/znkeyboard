package dev.zain.znkeyboard

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.zain.znkeyboard.constants.TranslateStyle
import kotlin.math.roundToInt

/** The page's name; [onBack] on a page below the home page, [onOpenAbout] for the gear on it. */
@Composable
internal fun SettingsPageTitle(title: String, onBack: (() -> Unit)?, onOpenAbout: (() -> Unit)?) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
        onBack?.let {
            IconButton(onClick = it) {
                Icon(painterResource(R.drawable.ic_chevron_left_24), stringResource(R.string.action_back), tint = ZnKeyboardColors.OnSurface)
            }
        }
        Text(
            text = title,
            style = if (onBack == null) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = ZnKeyboardColors.OnSurface,
            modifier = Modifier.weight(1f).padding(start = if (onBack == null) 4.dp else 0.dp).semantics { heading() },
        )
        onOpenAbout?.let {
            IconButton(onClick = it) {
                Icon(painterResource(R.drawable.ic_toolbar_settings_24), stringResource(R.string.home_settings), tint = ZnKeyboardColors.OnSurface)
            }
        }
    }
}

/**
 * The next step still needed (turn the keyboard on, switch to it, add an API key), once a try of
 * translating, or one quiet line when all is ready. Refreshes when the window regains focus, back from the system's settings.
 */
@Composable
internal fun HomeStatus(
    providerName: String,
    aiConfigured: Boolean,
    aiEnabled: Boolean,
    onOpenAi: () -> Unit,
    onOpenGuide: () -> Unit,
    onOpenPractice: () -> Unit,
) {
    val context = LocalContext.current
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    var status by remember { mutableStateOf(readImeSetupStatus(context)) }
    LaunchedEffect(windowFocused) {
        if (windowFocused) status = readImeSetupStatus(context)
    }
    val ready = status.enabled && status.selected
    var practiceOffered by remember { mutableStateOf(KeyboardSettings.readPracticeOffered(context) || KeyboardSettings.readReadingTried(context)) }
    when {
        !status.enabled -> StatusCard(
            stringResource(R.string.home_off_title),
            stringResource(R.string.home_off_detail),
            stringResource(R.string.guide_open),
            onOpenGuide,
        )
        !ready -> StatusCard(
            stringResource(R.string.home_almost_title),
            stringResource(R.string.home_almost_detail),
            stringResource(R.string.home_almost_action),
            onOpenGuide,
        )
        !aiConfigured -> StatusCard(
            stringResource(R.string.home_no_key_title),
            stringResource(R.string.home_no_key_detail),
            stringResource(R.string.home_no_key_action),
            onOpenAi,
        )
        aiEnabled && !practiceOffered -> StatusCard(
            stringResource(R.string.practice_title),
            stringResource(R.string.practice_offer),
            stringResource(R.string.practice_action),
            // Offered once: whoever has seen it knows where translation is.
            onClick = {
                KeyboardSettings.savePracticeOffered(context)
                practiceOffered = true
                onOpenPractice()
            },
            offer = true,
        )
        else -> ReadyLine(providerName, onOpenAi)
    }
}

@Composable
private fun ReadyLine(providerName: String, onOpenAi: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.clip(CircleShape).clickable(onClick = onOpenAi).padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Box(Modifier.size(7.dp).background(ZnKeyboardColors.Success, CircleShape))
        Text(stringResource(R.string.home_ready, providerName), style = MaterialTheme.typography.bodyMedium, color = ZnKeyboardColors.Muted)
        LeadsChevron()
    }
}

/** What to do next, and the button that does it; [offer] for something that is not missing. */
@Composable
private fun StatusCard(title: String, detail: String, action: String, onClick: () -> Unit, offer: Boolean = false) {
    SettingsCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Icon(
                painterResource(if (offer) R.drawable.ic_translate_24 else R.drawable.ic_info_24),
                contentDescription = null,
                tint = if (offer) ZnKeyboardColors.Accent else ZnKeyboardColors.Warning,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = ZnKeyboardColors.Muted)
            }
            Button(onClick = onClick) { Text(action) }
        }
    }
}

@Composable
internal fun LeadsChevron() {
    Icon(
        painter = painterResource(R.drawable.ic_chevron_left_24),
        contentDescription = null,
        tint = ZnKeyboardColors.Muted.copy(alpha = 0.7f),
        modifier = Modifier.size(18.dp).rotate(180f),
    )
}

/** How what the user writes should sound once translated. */
@Composable
internal fun TranslateStyleRow() {
    val context = LocalContext.current
    var style by remember { mutableStateOf(KeyboardSettings.readTranslateStyle(context)) }
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 16.dp),
    ) {
        TranslateStyle.entries.forEach { option ->
            val picked = option == style
            Text(
                text = stringResource(styleLabel(option)),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Normal,
                color = if (picked) ZnKeyboardColors.Accent else ZnKeyboardColors.Muted,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(if (picked) ZnKeyboardColors.AccentSoft else ZnKeyboardColors.Key)
                    .selectable(selected = picked, role = Role.RadioButton) {
                        style = option
                        KeyboardSettings.saveTranslateStyle(context, option)
                    }
                    .padding(vertical = 9.dp),
            )
        }
    }
}

private fun styleLabel(style: TranslateStyle): Int = when (style) {
    TranslateStyle.Auto -> R.string.style_auto
    TranslateStyle.Casual -> R.string.style_casual
    TranslateStyle.Business -> R.string.style_business
    TranslateStyle.Polite -> R.string.style_polite
    TranslateStyle.Concise -> R.string.style_concise
}

/** A tile for each thing set now and then; each leads to its own page. */
@Composable
internal fun HomeTiles(aiValue: String, heightScale: Float, onOpen: (SettingsDestination) -> Unit) {
    val context = LocalContext.current
    val fuzzy = remember { KeyboardSettings.readPinyinFuzzyRules(context).size }
    val phrases = remember { PhrasesStore.read(context).size }
    val theme = remember { KeyboardSettings.readKeyboardTheme(context) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile(R.drawable.ic_translate_24, stringResource(R.string.home_tile_ai), aiValue, Modifier.weight(1f)) { onOpen(SettingsDestination.Ai) }
            Tile(
                R.drawable.ic_keyboard_24,
                stringResource(R.string.home_tile_pinyin),
                stringResource(R.string.home_tile_pinyin_value, fuzzy),
                Modifier.weight(1f),
            ) { onOpen(SettingsDestination.Pinyin) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile(
                R.drawable.ic_toolbar_phrases_24,
                stringResource(R.string.home_tile_phrases),
                stringResource(R.string.home_tile_phrases_value, phrases),
                Modifier.weight(1f),
            ) { onOpen(SettingsDestination.Phrases) }
            Tile(
                R.drawable.ic_palette_24,
                stringResource(R.string.home_tile_typing),
                stringResource(R.string.home_tile_typing_value, themeLabel(theme), (heightScale * 100).roundToInt()),
                Modifier.weight(1f),
            ) { onOpen(SettingsDestination.Typing) }
        }
    }
}

@Composable
private fun Tile(icon: Int, title: String, value: String, modifier: Modifier, onClick: () -> Unit) {
    SettingsCard(modifier) {
        Column(modifier = Modifier.fillMaxWidth().heightIn(min = 112.dp).clickable(onClick = onClick).padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(icon), contentDescription = null, tint = ZnKeyboardColors.Accent, modifier = Modifier.size(24.dp))
                Spacer(Modifier.weight(1f))
                LeadsChevron()
            }
            Spacer(Modifier.weight(1f).heightIn(min = 14.dp))
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            Text(value, style = MaterialTheme.typography.bodySmall, color = ZnKeyboardColors.Muted, maxLines = 1)
        }
    }
}

/** A field to try the keyboard in, always at hand on the home page. */
@Composable
internal fun TryTypingBar(modifier: Modifier = Modifier) {
    var text by rememberSaveable { mutableStateOf("") }
    val shape = RoundedCornerShape(18.dp)
    Surface(
        shape = shape,
        color = ZnKeyboardColors.Surface,
        border = BorderStroke(0.5.dp, ZnKeyboardColors.Divider),
        shadowElevation = 6.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        TextField(
            value = text,
            onValueChange = { text = it },
            placeholder = { Text(stringResource(R.string.home_try)) },
            maxLines = 3,
            shape = shape,
            trailingIcon = {
                if (text.isNotEmpty()) {
                    IconButton(onClick = { text = "" }) {
                        Icon(painterResource(R.drawable.ic_close_24), stringResource(R.string.action_clear), tint = ZnKeyboardColors.Muted)
                    }
                } else {
                    Icon(painterResource(R.drawable.ic_keyboard_24), contentDescription = null, tint = ZnKeyboardColors.Accent)
                }
            },
            colors = TextFieldDefaults.colors(
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                unfocusedPlaceholderColor = ZnKeyboardColors.Muted,
                focusedPlaceholderColor = ZnKeyboardColors.Muted,
            ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
