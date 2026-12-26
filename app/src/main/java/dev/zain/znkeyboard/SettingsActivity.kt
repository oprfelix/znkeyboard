package dev.zain.znkeyboard

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import dev.zain.znkeyboard.constants.UpdateDefaults
import dev.zain.znkeyboard.constants.AgentDefaults
import dev.zain.znkeyboard.constants.SettingsBackupDefaults
import dev.zain.znkeyboard.constants.SettingsShellDimensions
import dev.zain.znkeyboard.constants.SettingsUiDimensions
import dev.zain.znkeyboard.constants.SettingsUiTimings
import dev.zain.znkeyboard.ime.ClipboardHistoryStore
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsActivity : ComponentActivity() {
    /** Set by the update notification: open the update dialog. */
    private val showUpdateRequest = mutableStateOf(false)
    /** Set by the keyboard when translate needs an API key: open the AI page. */
    private val openAiRequest = mutableStateOf(false)

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        KeyboardSettings.migrateAgentProviders(this)
        KeyboardSettings.migrateSecondRowClipboard(this)
        KeyboardSettings.migrateSecondRowTools(this)
        showUpdateRequest.value = intent?.getBooleanExtra(EXTRA_SHOW_UPDATE, false) == true
        openAiRequest.value = intent?.getBooleanExtra(EXTRA_OPEN_AI, false) == true
        UpdateCheckJob.sync(this)
        UsageStats.markUsed(this)
        val appContext = applicationContext
        Thread({ UsageStats.pingIfDue(appContext) }, "ZnKeyboardUsagePing").start()
        // From the keyboard itself, the keyboard is on.
        val guide = savedInstanceState == null && !openAiRequest.value && OnboardingGate.shouldShow(this)
        // Not on the guide's first run: the next time the app is opened is soon enough.
        if (!guide && savedInstanceState == null) askForNotificationsOnce()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
        )
        // Content scrolls behind the floating pills, so no system scrim behind 3-button navigation either.
        window.isNavigationBarContrastEnforced = false

        setContent {
            ZnKeyboardTheme {
                val stateHolder = rememberSaveableStateHolder()
                var screen by rememberSaveable { mutableStateOf(if (guide) AppScreen.Guide else AppScreen.Settings) }
                fun closeGuide() {
                    OnboardingGate.markSeen(this)
                    screen = AppScreen.Settings
                }
                AnimatedContent(
                    targetState = screen,
                    transitionSpec = {
                        if (targetState != AppScreen.Settings) {
                            (slideInHorizontally { it } + fadeIn()) togetherWith (slideOutHorizontally { -it / 4 } + fadeOut())
                        } else {
                            (slideInHorizontally { -it / 4 } + fadeIn()) togetherWith (slideOutHorizontally { it } + fadeOut())
                        }
                    },
                    label = "settings-screen",
                ) { shown ->
                    when (shown) {
                        AppScreen.Shortcuts -> ShortcutsScreen(onBack = { screen = AppScreen.Settings })
                        AppScreen.Guide -> OnboardingScreen(
                            onDone = ::closeGuide,
                            onOpenAi = {
                                openAiRequest.value = true
                                closeGuide()
                            },
                            onPractice = {
                                KeyboardSettings.savePracticeOffered(this@SettingsActivity)
                                closeGuide()
                                screen = AppScreen.Practice
                            },
                        )
                        AppScreen.Practice -> PracticeScreen(onBack = { screen = AppScreen.Settings })
                        AppScreen.Settings -> stateHolder.SaveableStateProvider("settings") {
                            SettingsScreen(
                                onOpenShortcuts = { screen = AppScreen.Shortcuts },
                                onOpenGuide = { screen = AppScreen.Guide },
                                onOpenPractice = { screen = AppScreen.Practice },
                                showUpdateRequested = showUpdateRequest.value,
                                onShowUpdateHandled = { showUpdateRequest.value = false },
                                openAiRequested = openAiRequest.value,
                                onOpenAiHandled = { openAiRequest.value = false },
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_SHOW_UPDATE, false)) showUpdateRequest.value = true
        if (intent.getBooleanExtra(EXTRA_OPEN_AI, false)) openAiRequest.value = true
    }

    /** The daily update check tells about new versions in a notification; ask once whether that's OK. */
    private fun askForNotificationsOnce() {
        if (!KeyboardSettings.readUpdateAutoCheck(this)) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        val prefs = getSharedPreferences("update_prompts", MODE_PRIVATE)
        if (prefs.getBoolean("asked_notifications", false)) return
        prefs.edit().putBoolean("asked_notifications", true).apply()
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    companion object {
        const val EXTRA_SHOW_UPDATE = "dev.zain.znkeyboard.SHOW_UPDATE"
        const val EXTRA_OPEN_AI = "dev.zain.znkeyboard.OPEN_AI"
    }
}

private enum class AppScreen { Settings, Shortcuts, Guide, Practice }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(
    onOpenShortcuts: () -> Unit,
    onOpenGuide: () -> Unit,
    onOpenPractice: () -> Unit,
    showUpdateRequested: Boolean = false,
    onShowUpdateHandled: () -> Unit = {},
    openAiRequested: Boolean = false,
    onOpenAiHandled: () -> Unit = {},
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    var heightScale by remember { mutableFloatStateOf(KeyboardSettings.readHeightScale(context)) }
    var bottomPaddingDp by remember { mutableStateOf(KeyboardSettings.readBottomPaddingDp(context)) }
    var functionKeyBackgroundsEnabled by remember {
        mutableStateOf(KeyboardSettings.readFunctionKeyBackgroundsEnabled(context))
    }
    var agentModeEnabled by remember { mutableStateOf(KeyboardSettings.readAgentModeEnabled(context)) }
    var agentProviderType by remember { mutableStateOf(KeyboardSettings.readAgentProviderType(context)) }
    var agentApiBaseUrl by remember { mutableStateOf(KeyboardSettings.readAgentApiBaseUrl(context)) }
    var agentModel by remember { mutableStateOf(KeyboardSettings.readAgentModel(context)) }
    var agentTranslateTarget by remember { mutableStateOf(KeyboardSettings.readAgentTranslateTarget(context).code) }
    var agentReasoningMode by remember { mutableStateOf(KeyboardSettings.readAgentReasoningMode(context)) }
    var agentReasoningTextEnabled by remember { mutableStateOf(KeyboardSettings.readAgentReasoningTextEnabled(context)) }
    var agentApiKey by remember { mutableStateOf(KeyboardSettings.readAgentApiKey(context, agentProviderType)) }
    var agentApiKeyLocked by remember { mutableStateOf(KeyboardSettings.readAgentApiKeyLocked(context, agentProviderType)) }
    var clipboardHistoryCount by remember { mutableStateOf(ClipboardHistoryStore.read(context).size) }
    var backupPasswordDialogMode by remember { mutableStateOf<BackupPasswordDialogMode?>(null) }
    var pendingExportPassword by remember { mutableStateOf<String?>(null) }
    var pendingImportUri by remember { mutableStateOf<Uri?>(null) }
    var selectedDestinationId by rememberSaveable { mutableStateOf(SettingsDestination.Home.id) }
    val selectedDestination = SettingsDestination.entries.firstOrNull { it.id == selectedDestinationId }
        ?: SettingsDestination.Home
    val home = selectedDestination == SettingsDestination.Home
    BackHandler(enabled = !home) { selectedDestinationId = SettingsDestination.Home.id }
    val destinationScrollState = rememberSaveable(selectedDestinationId, saver = ScrollState.Saver) { ScrollState(0) }
    val scope = rememberCoroutineScope()
    val currentVersion = remember { UpdateChecker.currentVersion(context) }
    var latestRelease by remember { mutableStateOf(KeyboardSettings.readLatestRelease(context)) }
    var updateLastCheckedAt by remember { mutableLongStateOf(KeyboardSettings.readUpdateLastCheckedAt(context)) }
    var dismissedUpdateVersion by remember { mutableStateOf(KeyboardSettings.readDismissedUpdateVersion(context)) }
    var updateAutoCheck by remember { mutableStateOf(KeyboardSettings.readUpdateAutoCheck(context)) }
    var anonymousStats by remember { mutableStateOf(KeyboardSettings.readAnonymousStats(context)) }
    var checkingForUpdates by remember { mutableStateOf(false) }
    var shownRelease by remember { mutableStateOf<UpdateChecker.Release?>(null) }
    val availableRelease = latestRelease?.takeIf { UpdateChecker.isNewer(it.version, currentVersion) }

    /** [manual]: the user tapped Check, so report the outcome; automatic checks stay silent. */
    fun checkForUpdates(manual: Boolean) {
        if (checkingForUpdates) return
        checkingForUpdates = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { UpdateChecker.fetchLatest() } }
            checkingForUpdates = false
            result
                .onSuccess { release ->
                    val now = System.currentTimeMillis()
                    KeyboardSettings.saveLatestRelease(context, release, now)
                    latestRelease = release
                    updateLastCheckedAt = now
                    if (manual) {
                        if (UpdateChecker.isNewer(release.version, currentVersion)) {
                            shownRelease = release
                        } else {
                            Toast.makeText(context, context.getString(R.string.update_latest), Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                .onFailure {
                    if (manual) Toast.makeText(context, context.getString(R.string.update_failed), Toast.LENGTH_LONG).show()
                }
        }
    }

    LaunchedEffect(Unit) {
        val due = System.currentTimeMillis() - updateLastCheckedAt >= UpdateDefaults.AUTO_CHECK_INTERVAL_MS
        if (updateAutoCheck && due) checkForUpdates(manual = false)
    }

    // From the update notification.
    LaunchedEffect(openAiRequested) {
        if (openAiRequested) {
            selectedDestinationId = SettingsDestination.Ai.id
            onOpenAiHandled()
        }
    }

    LaunchedEffect(showUpdateRequested) {
        if (showUpdateRequested) {
            availableRelease?.let { shownRelease = it }
            onShowUpdateHandled()
        }
    }

    shownRelease?.let { release -> UpdateDialog(release, onDismiss = { shownRelease = null }) }

    fun refreshSettingsFromStorage() {
        val nextProviderType = KeyboardSettings.readAgentProviderType(context)
        heightScale = KeyboardSettings.readHeightScale(context)
        bottomPaddingDp = KeyboardSettings.readBottomPaddingDp(context)
        functionKeyBackgroundsEnabled = KeyboardSettings.readFunctionKeyBackgroundsEnabled(context)
        agentModeEnabled = KeyboardSettings.readAgentModeEnabled(context)
        agentProviderType = nextProviderType
        agentApiBaseUrl = KeyboardSettings.readAgentApiBaseUrl(context)
        agentModel = KeyboardSettings.readAgentModel(context)
        agentReasoningMode = KeyboardSettings.readAgentReasoningMode(context)
        agentReasoningTextEnabled = KeyboardSettings.readAgentReasoningTextEnabled(context)
        agentApiKey = KeyboardSettings.readAgentApiKey(context, nextProviderType)
        agentApiKeyLocked = KeyboardSettings.readAgentApiKeyLocked(context, nextProviderType)
        clipboardHistoryCount = ClipboardHistoryStore.read(context).size
    }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(SettingsBackupDefaults.MIME_TYPE),
    ) { uri ->
        val password = pendingExportPassword
        pendingExportPassword = null
        if (uri == null || password == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { writeEncryptedSettingsBackup(context, uri, password.toCharArray()) }
            }
            val message = result.fold(
                onSuccess = { context.getString(R.string.backup_exported) },
                onFailure = { error ->
                    localizedError(context, error.message) ?: context.getString(R.string.backup_export_failed)
                },
            )
            Toast.makeText(
                context,
                message,
                if (result.isSuccess) Toast.LENGTH_SHORT else Toast.LENGTH_LONG,
            ).show()
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        pendingImportUri = uri
        backupPasswordDialogMode = BackupPasswordDialogMode.Import
    }

    when (backupPasswordDialogMode) {
        BackupPasswordDialogMode.Export -> BackupPasswordDialog(
            mode = BackupPasswordDialogMode.Export,
            onDismiss = { backupPasswordDialogMode = null },
            onConfirm = { password ->
                backupPasswordDialogMode = null
                pendingExportPassword = password
                exportLauncher.launch(suggestedBackupFileName())
            },
        )

        BackupPasswordDialogMode.Import -> BackupPasswordDialog(
            mode = BackupPasswordDialogMode.Import,
            onDismiss = {
                backupPasswordDialogMode = null
                pendingImportUri = null
            },
            onConfirm = { password ->
                val uri = pendingImportUri
                backupPasswordDialogMode = null
                pendingImportUri = null
                if (uri != null) {
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching { restoreEncryptedSettingsBackup(context, uri, password.toCharArray()) }
                        }
                        result
                            .onSuccess { restoreResult ->
                                refreshSettingsFromStorage()
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.backup_restored, restoreResult.clipboardEntryCount),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                            .onFailure { error ->
                                Toast.makeText(
                                    context,
                                    localizedError(context, error.message) ?: context.getString(R.string.backup_import_failed),
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                    }
                }
            },
        )

        null -> Unit
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ZnKeyboardColors.Background),
    ) {
        // A faint warm wash behind the title, as on iOS.
        val washStart = ZnKeyboardColors.WashStart
        val washEnd = ZnKeyboardColors.WashEnd
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(SettingsShellDimensions.WASH_HEIGHT)
                .drawBehind {
                    // Both fade out within the box, so it has no visible lower edge.
                    drawRect(Brush.radialGradient(listOf(washStart, Color.Transparent), center = Offset.Zero, radius = size.height))
                    drawRect(Brush.radialGradient(listOf(washEnd, Color.Transparent), center = Offset(size.width, 0f), radius = size.height * 0.85f))
                },
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                // Pulls and bounces past the ends as on iOS, even when the page fits the screen.
                .bounceScroll()
                .verticalScroll(destinationScrollState, overscrollEffect = null)
                .pointerInput(focusManager) {
                    detectTapGestures(onTap = { focusManager.clearFocus() })
                }
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))
                .padding(
                    start = SettingsShellDimensions.CONTENT_HORIZONTAL_PADDING,
                    end = SettingsShellDimensions.CONTENT_HORIZONTAL_PADDING,
                    top = SettingsShellDimensions.TITLE_TOP_GAP,
                    bottom = SettingsShellDimensions.CONTENT_CLEARANCE +
                        if (home) SettingsShellDimensions.TRY_BAR_CLEARANCE else 0.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SettingsPageTitle(
                title = stringResource(selectedDestination.titleRes),
                onBack = { selectedDestinationId = SettingsDestination.Home.id }.takeUnless { home },
                onOpenAbout = { selectedDestinationId = SettingsDestination.About.id }.takeIf { home },
            )
            when (selectedDestination) {
                SettingsDestination.Home -> {
                    availableRelease?.takeIf { it.version != dismissedUpdateVersion }?.let { release ->
                        UpdateBanner(
                            version = release.version,
                            onView = { shownRelease = release },
                            onDismiss = {
                                KeyboardSettings.saveDismissedUpdateVersion(context, release.version)
                                dismissedUpdateVersion = release.version
                            },
                        )
                    }
                    HomeStatus(
                        providerName = providerLabel(agentProviderType),
                        aiConfigured = agentApiKey.isNotBlank(),
                        aiEnabled = agentModeEnabled,
                        onOpenAi = { selectedDestinationId = SettingsDestination.Ai.id },
                        onOpenGuide = onOpenGuide,
                        onOpenPractice = onOpenPractice,
                    )
                    LanguagesCard(
                        replyTarget = agentTranslateTarget,
                        onReplyTargetChange = {
                            agentTranslateTarget = it
                            KeyboardSettings.saveAgentTranslateTarget(context, it)
                        },
                    )
                    KeyboardLayoutSection()
                    HomeTiles(
                        aiValue = if (agentApiKey.isBlank()) stringResource(R.string.home_tile_ai_none) else providerLabel(agentProviderType),
                        heightScale = heightScale,
                        onOpen = { selectedDestinationId = it.id },
                    )
                }

                SettingsDestination.Ai -> CompositionLocalProvider(LocalSettingsOpen provides true) {
                    SettingsGroup(
                        label = null,
                        items = listOf(
                            {
                            AgentModeSection(
                                agentModeEnabled = agentModeEnabled,
                                agentProviderType = agentProviderType,
                                agentApiBaseUrl = agentApiBaseUrl,
                                agentModel = agentModel,
                                agentTranslateTarget = agentTranslateTarget,
                                agentReasoningMode = agentReasoningMode,
                                agentReasoningTextEnabled = agentReasoningTextEnabled,
                                agentApiKey = agentApiKey,
                                agentApiKeyLocked = agentApiKeyLocked,
                                onAgentModeEnabledChange = {
                                    agentModeEnabled = it
                                    KeyboardSettings.saveAgentModeEnabled(context, it)
                                },
                                onAgentProviderTypeChange = {
                                    agentProviderType = it
                                    KeyboardSettings.saveAgentProviderType(context, it)
                                    agentModel = KeyboardSettings.readAgentModel(context, it)
                                    agentApiKey = KeyboardSettings.readAgentApiKey(context, it)
                                    agentApiKeyLocked = KeyboardSettings.readAgentApiKeyLocked(context, it)
                                },
                                onAgentApiBaseUrlChange = {
                                    agentApiBaseUrl = it
                                    KeyboardSettings.saveAgentApiBaseUrl(context, it)
                                },
                                onAgentModelChange = {
                                    agentModel = it
                                    KeyboardSettings.saveAgentModel(context, it, agentProviderType)
                                },
                                onAgentTranslateTargetChange = {
                                    agentTranslateTarget = it
                                    KeyboardSettings.saveAgentTranslateTarget(context, it)
                                },
                                onAgentReasoningModeChange = {
                                    agentReasoningMode = it
                                    KeyboardSettings.saveAgentReasoningMode(context, it)
                                },
                                onAgentReasoningTextEnabledChange = {
                                    agentReasoningTextEnabled = it
                                    KeyboardSettings.saveAgentReasoningTextEnabled(context, it)
                                },
                                onAgentApiKeyChange = {
                                    agentApiKey = it
                                    KeyboardSettings.saveAgentApiKey(context, agentProviderType, it)
                                    if (it.isBlank() && agentApiKeyLocked) {
                                        agentApiKeyLocked = false
                                    }
                                },
                                onAgentApiKeyLockedChange = {
                                    agentApiKeyLocked = it
                                    KeyboardSettings.saveAgentApiKeyLocked(context, agentProviderType, it)
                                },
                            )
                            },
                            { VoiceInputSection() },
                        ),
                    )
                }

                SettingsDestination.Pinyin -> CompositionLocalProvider(LocalSettingsOpen provides true) { PinyinSection() }

                SettingsDestination.Phrases -> CompositionLocalProvider(LocalSettingsOpen provides true) { PhrasesSettingsSection() }

                SettingsDestination.Typing -> {
                    SettingsGroup(
                        label = stringResource(R.string.group_feel),
                        items = listOf(
                            { CompositionLocalProvider(LocalSettingsOpen provides true) { TypingFeelSection() } },
                            { AdaptiveTouchSection() },
                        ),
                    )
                    SettingsGroup(
                        label = stringResource(R.string.group_look),
                        items = listOf({ CompositionLocalProvider(LocalSettingsOpen provides true) { LookAndSizeSection(
                            heightScale = heightScale,
                            onHeightScaleChange = {
                                heightScale = it
                                KeyboardSettings.saveHeightScale(context, it)
                            },
                            bottomPaddingDp = bottomPaddingDp,
                            onBottomPaddingChange = {
                                bottomPaddingDp = it
                                KeyboardSettings.saveBottomPaddingDp(context, it)
                            },
                            functionKeyBackgroundsEnabled = functionKeyBackgroundsEnabled,
                            onFunctionKeyBackgroundsChange = {
                                functionKeyBackgroundsEnabled = it
                                KeyboardSettings.saveFunctionKeyBackgroundsEnabled(context, it)
                            },
                        ) } }, { ShortcutsSummaryCard(onOpen = onOpenShortcuts) }),
                    )
                }

                SettingsDestination.About -> {
                    AboutUpdateSection(
                        currentVersion = currentVersion,
                        availableRelease = availableRelease,
                        lastCheckedAt = updateLastCheckedAt,
                        checking = checkingForUpdates,
                        autoCheck = updateAutoCheck,
                        onAutoCheckChange = { enabled ->
                            updateAutoCheck = enabled
                            KeyboardSettings.saveUpdateAutoCheck(context, enabled)
                            UpdateCheckJob.sync(context)
                            if (enabled) checkForUpdates(manual = false)
                        },
                        onCheck = { checkForUpdates(manual = true) },
                        onView = { shownRelease = it },
                        anonymousStats = anonymousStats,
                        onAnonymousStatsChange = { enabled ->
                            anonymousStats = enabled
                            KeyboardSettings.saveAnonymousStats(context, enabled)
                            UpdateCheckJob.sync(context)
                        },
                    )

                    SettingsGroup(
                        label = stringResource(R.string.group_data),
                        items = listOf(
                            {
                                BackupRestoreSection(
                                    onExport = { backupPasswordDialogMode = BackupPasswordDialogMode.Export },
                                    onImport = { importLauncher.launch(BACKUP_IMPORT_MIME_TYPES) },
                                )
                            },
                            {
                                ClipboardHistorySettingsSection(
                                    entryCount = clipboardHistoryCount,
                                    onClearConfirmed = {
                                        ClipboardHistoryStore.clear(context)
                                        clipboardHistoryCount = 0
                                        Toast.makeText(context, context.getString(R.string.clipboard_cleared), Toast.LENGTH_SHORT).show()
                                    },
                                )
                            },
                        ),
                    )
                }
            }
        }

        // Content scrolls under the status bar; a short fade keeps the clock and icons readable.
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .windowInsetsTopHeight(WindowInsets.statusBars)
                // Only once content has scrolled under it, so the wash shows at rest.
                .graphicsLayer { alpha = (destinationScrollState.value / 48f).coerceIn(0f, 1f) }
                .background(ZnKeyboardColors.Background.copy(alpha = 0.94f)),
        )

        if (home) {
            TryTypingBar(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    // Above the keyboard once it is up, so a change can be tried without leaving the page.
                    .windowInsetsPadding(
                        WindowInsets.navigationBars.union(WindowInsets.ime).union(WindowInsets.displayCutout)
                            .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
                    )
                    .padding(horizontal = SettingsShellDimensions.CONTENT_HORIZONTAL_PADDING, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun ClipboardHistorySettingsSection(
    entryCount: Int,
    onClearConfirmed: () -> Unit,
) {
    var confirmingClear by remember { mutableStateOf(false) }

    SettingsSectionCard {
        SettingsSectionHeader(
            title = stringResource(R.string.clipboard_title),
            iconResId = R.drawable.ic_history_24,
            trailingText = "$entryCount/${ClipboardHistoryStore.MAX_HISTORY}",
        )

        Text(
            text = stringResource(R.string.clipboard_desc),
            color = ZnKeyboardColors.Muted,
            style = MaterialTheme.typography.bodySmall,
        )

        OutlinedButton(
            onClick = { confirmingClear = true },
            enabled = entryCount > 0,
            modifier = Modifier.fillMaxWidth(),
            // Clearing can't be undone, so it reads as destructive even before the dialog.
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.error.copy(alpha = if (entryCount > 0) 0.6f else 0.2f),
            ),
        ) {
            SettingsIconTextButtonContent(R.drawable.ic_delete_24, stringResource(R.string.clipboard_clear))
        }
    }

    if (confirmingClear) {
        AlertDialog(
            onDismissRequest = { confirmingClear = false },
            title = { Text(stringResource(R.string.clipboard_clear_confirm_title)) },
            text = {
                Text(pluralStringResource(R.plurals.clipboard_clear_confirm_text, entryCount, entryCount))
            },
            dismissButton = {
                TextButton(onClick = { confirmingClear = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingClear = false
                        onClearConfirmed()
                    },
                ) {
                    Text(
                        text = stringResource(R.string.action_clear),
                        color = ZnKeyboardColors.DeleteContent,
                    )
                }
            },
        )
    }
}

@Composable
private fun BackupRestoreSection(
    onExport: () -> Unit,
    onImport: () -> Unit,
) {
    SettingsSectionCard {
        SettingsSectionHeader(
            title = stringResource(R.string.backup_title),
            iconResId = R.drawable.ic_download_24,
            trailingText = stringResource(R.string.backup_encrypted),
        )

        Text(
            text = stringResource(R.string.backup_desc),
            color = ZnKeyboardColors.Muted,
            style = MaterialTheme.typography.bodySmall,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = onExport,
                modifier = Modifier.weight(1f),
            ) {
                SettingsIconTextButtonContent(R.drawable.ic_download_24, stringResource(R.string.action_export))
            }

            OutlinedButton(
                onClick = onImport,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = ZnKeyboardColors.OnSurface),
            ) {
                SettingsIconTextButtonContent(R.drawable.ic_upload_24, stringResource(R.string.action_import))
            }
        }
    }
}

internal enum class SettingsDestination(
    val id: String,
    @StringRes val titleRes: Int,
) {
    // As on iOS: everything used often on one page, what is set once a level down.
    Home("home", R.string.app_name),
    Ai("ai", R.string.home_tile_ai),
    Pinyin("pinyin", R.string.home_tile_pinyin),
    Phrases("phrases", R.string.home_tile_phrases),
    Typing("typing", R.string.home_tile_typing),
    About("about", R.string.home_settings),
}

private enum class BackupPasswordDialogMode {
    Export,
    Import,
}

@Composable
private fun BackupPasswordDialog(
    mode: BackupPasswordDialogMode,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val isExport = mode == BackupPasswordDialogMode.Export
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    val validationMessage = when {
        password.length < EncryptedBackupCodec.MIN_PASSWORD_LENGTH -> {
            stringResource(R.string.backup_password_too_short, EncryptedBackupCodec.MIN_PASSWORD_LENGTH)
        }

        isExport && password != confirmation -> stringResource(R.string.backup_password_mismatch)
        else -> null
    }

    fun dismiss() {
        password = ""
        confirmation = ""
        onDismiss()
    }

    fun submit() {
        if (validationMessage != null) return
        val submittedPassword = password
        password = ""
        confirmation = ""
        onConfirm(submittedPassword)
    }

    AlertDialog(
        onDismissRequest = ::dismiss,
        title = {
            Text(if (isExport) stringResource(R.string.backup_encrypt_title) else stringResource(R.string.backup_unlock_title))
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = if (isExport) {
                        stringResource(R.string.backup_export_prompt)
                    } else {
                        stringResource(R.string.backup_import_prompt)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(stringResource(R.string.backup_password)) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                if (isExport) {
                    OutlinedTextField(
                        value = confirmation,
                        onValueChange = { confirmation = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(stringResource(R.string.backup_password_confirm)) },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                }
                Text(
                    text = stringResource(R.string.backup_password_note),
                    color = ZnKeyboardColors.Muted,
                    style = MaterialTheme.typography.bodySmall,
                )
                validationMessage?.let { message ->
                    Text(
                        text = message,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = ::submit,
                enabled = validationMessage == null,
            ) {
                Text(if (isExport) stringResource(R.string.action_export) else stringResource(R.string.action_restore))
            }
        },
        dismissButton = {
            TextButton(onClick = ::dismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

/**
 * Hold space to dictate. Turning it on asks for the microphone here, since a keyboard can't show
 * the permission prompt itself.
 */
@Composable
private fun VoiceInputSection() {
    val context = LocalContext.current
    fun micGranted() = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    var enabled by remember { mutableStateOf(KeyboardSettings.readVoiceInputEnabled(context)) }
    // Gemini turns speech into text, so voice input waits for its key.
    var hasGeminiKey by remember { mutableStateOf(KeyboardSettings.readAgentApiKey(context, KeyboardSettings.AgentProviderType.Gemini).isNotBlank()) }
    var granted by remember { mutableStateOf(micGranted()) }
    // After "Don't allow" twice Android stops asking, so the switch alone can't turn voice on.
    var blocked by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { result ->
        granted = result
        if (result) {
            enabled = true
            KeyboardSettings.saveVoiceInputEnabled(context, true)
        } else {
            blocked = (context as? Activity)?.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) == false
        }
    }
    // The permission can be revoked in system settings while this screen is in the background.
    LifecycleResumeEffect(Unit) {
        granted = micGranted()
        hasGeminiKey = KeyboardSettings.readAgentApiKey(context, KeyboardSettings.AgentProviderType.Gemini).isNotBlank()
        if (granted) blocked = false
        onPauseOrDispose {}
    }

    SettingsSectionCard {
        SettingsSectionHeader(
            title = stringResource(R.string.voice_title),
            iconResId = R.drawable.ic_mic_24,
            subtitle = stringResource(R.string.voice_subtitle),
            trailingContent = {
                Switch(
                    checked = enabled && granted && hasGeminiKey,
                    enabled = hasGeminiKey,
                    onCheckedChange = { checked ->
                        if (checked && !granted) {
                            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        } else {
                            enabled = checked
                            KeyboardSettings.saveVoiceInputEnabled(context, checked)
                        }
                    },
                )
            },
        )
        if (!hasGeminiKey) {
            Text(
                text = stringResource(R.string.voice_needs_gemini),
                color = ZnKeyboardColors.Warning,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text(
            text = stringResource(R.string.voice_desc),
            color = ZnKeyboardColors.Muted,
            style = MaterialTheme.typography.bodySmall,
        )
        if (blocked && !granted) {
            Text(
                text = stringResource(R.string.voice_mic_blocked),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedButton(
                onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                    )
                },
                shape = SettingsCapsuleShape,
            ) {
                Text(stringResource(R.string.voice_open_app_settings))
            }
        }
    }
}

@Composable
private fun AgentModeSection(
    agentModeEnabled: Boolean,
    agentProviderType: KeyboardSettings.AgentProviderType,
    agentApiBaseUrl: String,
    agentModel: String,
    agentTranslateTarget: String,
    agentReasoningMode: KeyboardSettings.AgentReasoningMode,
    agentReasoningTextEnabled: Boolean,
    agentApiKey: String,
    agentApiKeyLocked: Boolean,
    onAgentModeEnabledChange: (Boolean) -> Unit,
    onAgentProviderTypeChange: (KeyboardSettings.AgentProviderType) -> Unit,
    onAgentApiBaseUrlChange: (String) -> Unit,
    onAgentModelChange: (String) -> Unit,
    onAgentTranslateTargetChange: (String) -> Unit,
    onAgentReasoningModeChange: (KeyboardSettings.AgentReasoningMode) -> Unit,
    onAgentReasoningTextEnabledChange: (Boolean) -> Unit,
    onAgentApiKeyChange: (String) -> Unit,
    onAgentApiKeyLockedChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val listingBaseUrl = agentProviderType.fixedBaseUrl ?: agentApiBaseUrl
    var listing by remember { mutableStateOf<ModelListing>(ModelListing.Idle) }
    // Set when the key is typed or pasted here, so a key that already worked when the page
    // opened doesn't turn back on a switch the user turned off.
    var keyEdited by remember { mutableStateOf(false) }
    val currentModeEnabled by rememberUpdatedState(agentModeEnabled)
    val currentModeEnabledChange by rememberUpdatedState(onAgentModeEnabledChange)

    // One /models request serves both the model picker and the key check.
    LaunchedEffect(agentProviderType, listingBaseUrl, agentApiKey) {
        if (listingBaseUrl.isBlank() || agentApiKey.isBlank()) {
            listing = ModelListing.Idle
            return@LaunchedEffect
        }
        listing = ModelListing.Loading
        delay(MODEL_LOAD_DEBOUNCE_MS)
        // The field keeps what was pasted, a trailing space or line break included; the key is
        // saved trimmed, and checked the same way.
        listing = withContext(Dispatchers.IO) { fetchModelOptions(baseUrl = listingBaseUrl, apiKey = agentApiKey.trim()) }
            .fold(
                onSuccess = { ModelListing.Loaded(it) },
                onFailure = { error ->
                    val message = if (error.isRegionRejection()) {
                        context.getString(R.string.gemini_region_unsupported)
                    } else {
                        error.message?.takeIf(String::isNotBlank)
                    }
                    ModelListing.Failed(message, error.isKeyRejection())
                },
            )
        if (listing is ModelListing.Loaded && keyEdited && agentApiKey.isNotBlank() && !currentModeEnabled) {
            currentModeEnabledChange(true)
            Toast.makeText(context, context.getString(R.string.api_key_enabled), Toast.LENGTH_SHORT).show()
        }
        keyEdited = false
    }

    CollapsibleSettingsSection(
        title = stringResource(R.string.ai_service_title),
        iconResId = R.drawable.ic_auto_awesome_24,
        summary = when {
            !agentModeEnabled -> stringResource(R.string.ai_service_off)
            agentApiKey.isBlank() -> stringResource(R.string.ai_service_no_key, agentProviderType.label)
            else -> "${agentProviderType.label} · $agentModel"
        },
        verticalSpacing = 14.dp,
    ) {
        SettingsSwitchRow(
            title = stringResource(R.string.rewrite_title),
            description = stringResource(R.string.rewrite_subtitle),
            checked = agentModeEnabled,
            onCheckedChange = onAgentModeEnabledChange,
        )

        ProviderTypeSelector(
            providerType = agentProviderType,
            onProviderTypeChange = onAgentProviderTypeChange,
        )

        // Only the OpenAI-compatible provider needs an address; the others have theirs built in.
        if (agentProviderType.fixedBaseUrl == null) {
            OutlinedTextField(
                shape = SettingsCapsuleShape,
                value = agentApiBaseUrl,
                onValueChange = onAgentApiBaseUrlChange,
                label = { Text(stringResource(R.string.api_base_url)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        // The key comes before the model: the model list loads with it.
        LockableSecretOutlinedTextField(
            value = agentApiKey,
            onValueChange = {
                keyEdited = true
                onAgentApiKeyChange(it)
            },
            label = stringResource(R.string.api_key),
            locked = agentApiKeyLocked,
            onLockedChange = onAgentApiKeyLockedChange,
            emptySupportingText = stringResource(R.string.api_key_empty),
            lockContentDescription = stringResource(R.string.api_key_lock),
            unlockContentDescription = stringResource(R.string.api_key_unlock),
        )
        if (agentApiKey.isNotBlank()) {
            ApiKeyCheckStatus(listing)
        }

        if (agentProviderType == KeyboardSettings.AgentProviderType.Gemini) {
            GeminiModelSelector(
                listing = listing,
                value = agentModel,
                onValueChange = onAgentModelChange,
            )
        } else {
            ModelSelectorField(
                apiBaseUrl = listingBaseUrl,
                listing = listing,
                value = agentModel,
                onValueChange = onAgentModelChange,
            )
        }

        // Gemini always runs with reasoning off; the other providers expose it.
        if (agentProviderType != KeyboardSettings.AgentProviderType.Gemini) {
            ReasoningControls(
                reasoningMode = agentReasoningMode,
                reasoningTextEnabled = agentReasoningTextEnabled,
                onReasoningModeChange = onAgentReasoningModeChange,
                onReasoningTextEnabledChange = onAgentReasoningTextEnabledChange,
            )
        }
    }
}

/** The provider's model list for the current endpoint and key; loading it is also the key check. */
private sealed interface ModelListing {
    /** Nothing to load yet: no key or no base URL. */
    data object Idle : ModelListing
    data object Loading : ModelListing
    data class Loaded(val models: List<ModelOption>) : ModelListing
    data class Failed(val message: String?, val keyRejected: Boolean) : ModelListing
}

/**
 * Providers answer a bad key with 401 or 403, Gemini with a 400 that names the key. Gemini's other
 * 400s (an unsupported region, a malformed request) are not the key's fault, nor is the network.
 */
private fun Throwable.isKeyRejection(): Boolean {
    if (this !is ProviderHttpException) return false
    return code == 401 || code == 403 || (code == 400 && detail.orEmpty().contains("api key", ignoreCase = true)) ||
        (code == 400 && detail.orEmpty().contains("API_KEY"))
}

/** Gemini is not offered where the request comes from: a network question, not the key's. */
private fun Throwable.isRegionRejection(): Boolean =
    this is ProviderHttpException && detail.orEmpty().contains("location is not supported", ignoreCase = true)

/** A status light under the key: a spinner while checking, then a green or red dot with a short line. */
@Composable
private fun ApiKeyCheckStatus(listing: ModelListing) {
    val checking = listing == ModelListing.Idle || listing == ModelListing.Loading
    val (text, color) = when (listing) {
        ModelListing.Idle, ModelListing.Loading -> stringResource(R.string.api_key_checking) to ZnKeyboardColors.Muted
        is ModelListing.Loaded -> stringResource(R.string.api_key_valid) to ZnKeyboardColors.Success
        is ModelListing.Failed -> if (listing.keyRejected) {
            stringResource(R.string.api_key_rejected) to MaterialTheme.colorScheme.error
        } else {
            stringResource(R.string.api_key_check_failed, listing.message ?: stringResource(R.string.models_failed)) to
                MaterialTheme.colorScheme.error
        }
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(start = 16.dp),
    ) {
        Box(modifier = Modifier.size(12.dp), contentAlignment = Alignment.Center) {
            if (checking) {
                CircularProgressIndicator(strokeWidth = 1.5.dp, color = color, modifier = Modifier.size(12.dp))
            } else {
                Box(modifier = Modifier.size(8.dp).background(color, CircleShape))
            }
        }
        Text(text = text, color = color, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ModelSelectorField(
    apiBaseUrl: String,
    listing: ModelListing,
    value: String,
    onValueChange: (String) -> Unit,
) {
    var fieldFocused by remember { mutableStateOf(false) }
    var suggestionsExpanded by remember { mutableStateOf(false) }
    var debouncedQuery by remember { mutableStateOf(value) }
    val modelOptions = (listing as? ModelListing.Loaded)?.models.orEmpty()
    val modelLoadStatus = when (listing) {
        ModelListing.Idle -> if (apiBaseUrl.isBlank()) stringResource(R.string.models_need_base_url) else ""
        ModelListing.Loading -> stringResource(R.string.models_loading)
        is ModelListing.Loaded -> if (listing.models.isEmpty()) {
            stringResource(R.string.models_none)
        } else {
            stringResource(R.string.models_loaded, listing.models.size)
        }
        is ModelListing.Failed -> listing.message ?: stringResource(R.string.models_failed)
    }

    LaunchedEffect(value, modelOptions) {
        delay(MODEL_QUERY_DEBOUNCE_MS)
        debouncedQuery = value
    }

    val filteredOptions = remember(modelOptions, debouncedQuery) {
        modelOptions.filterForQuery(debouncedQuery)
    }
    val showSuggestions = fieldFocused && suggestionsExpanded && filteredOptions.isNotEmpty()

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        OutlinedTextField(
            shape = SettingsCapsuleShape,
            value = value,
            onValueChange = {
                onValueChange(it)
                suggestionsExpanded = true
            },
            label = { Text(stringResource(R.string.model)) },
            singleLine = true,
            trailingIcon = {
                Text(
                    text = if (modelOptions.isEmpty()) stringResource(R.string.model_custom) else "${modelOptions.size}",
                    color = ZnKeyboardColors.Muted,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(end = 12.dp),
                )
            },
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { focusState ->
                    fieldFocused = focusState.isFocused
                    if (focusState.isFocused) suggestionsExpanded = true
                },
        )

            FloatingPickerMenu(
                menuWidth = maxWidth,
                expanded = showSuggestions,
                focusable = false,
                items = filteredOptions.map { option ->
                    PickerItem(
                        id = option.id,
                        title = option.id,
                        subtitle = option.name?.takeIf { it != option.id },
                    )
                },
                onDismissRequest = { suggestionsExpanded = false },
                onItemSelected = { item ->
                    suggestionsExpanded = false
                    onValueChange(item.id)
                },
            )
        }

        if (fieldFocused && suggestionsExpanded && modelOptions.isNotEmpty() && debouncedQuery.isNotBlank() && filteredOptions.isEmpty()) {
            Surface(
                color = ZnKeyboardColors.Key,
                shape = RoundedCornerShape(SECTION_CORNER_RADIUS),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(R.string.models_no_match),
                    color = ZnKeyboardColors.Muted,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                )
            }
        }

        if (modelLoadStatus.isNotEmpty()) {
            Text(
                text = modelLoadStatus,
                color = ZnKeyboardColors.Muted,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/** Gemini model picker: the two offered, as on iOS, the recommended one first. */
@Composable
private fun GeminiModelSelector(
    listing: ModelListing,
    value: String,
    onValueChange: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    // The key check reports failures; only a missing key needs a note.
    val loadStatus = if (listing == ModelListing.Idle) stringResource(R.string.gemini_need_key) else ""

    val recommended = AgentDefaults.DEFAULT_GEMINI_MODEL
    val recommendedSubtitle = stringResource(R.string.gemini_recommended_subtitle)
    val heliumSubtitle = stringResource(R.string.gemini_helium_subtitle)
    val items = AgentDefaults.GEMINI_MODELS.map { id ->
        PickerItem(id = id, title = id, subtitle = if (id == recommended) recommendedSubtitle else heliumSubtitle)
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            SettingsPickerLauncherButton(
                label = stringResource(R.string.model),
                value = if (value == recommended) stringResource(R.string.gemini_recommended_value, value) else value,
                onClick = { expanded = true },
            )
            FloatingPickerMenu(
                menuWidth = maxWidth,
                expanded = expanded,
                items = items,
                onDismissRequest = { expanded = false },
                onItemSelected = { item ->
                    expanded = false
                    onValueChange(item.id)
                },
                maxHeight = REASONING_PICKER_MAX_HEIGHT,
            )
        }
        if (loadStatus.isNotEmpty()) {
            Text(
                text = loadStatus,
                color = ZnKeyboardColors.Muted,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

/**
 * The two directions the keyboard translates, first on the page as on iOS: what the user writes
 * goes into [replyTarget]; what they copy to read comes out in the reading language.
 */
/** 翻译语言: what my replies and the messages I receive are translated into, as on iOS. */
@Composable
private fun LanguagesCard(replyTarget: String, onReplyTargetChange: (String) -> Unit) {
    val context = LocalContext.current
    var readingTarget by remember { mutableStateOf(KeyboardSettings.readReadingTarget(context).code) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsGroupLabel(stringResource(R.string.languages_title))
        SettingsCard {
            TranslateLanguageSelector(
                value = replyTarget,
                onValueChange = onReplyTargetChange,
                label = stringResource(R.string.languages_reply_short),
            )
            TranslateStyleRow()
            HorizontalDivider(color = ZnKeyboardColors.Divider, modifier = Modifier.padding(horizontal = 18.dp))
            TranslateLanguageSelector(
                value = readingTarget,
                onValueChange = {
                    readingTarget = it
                    KeyboardSettings.saveReadingTarget(context, it)
                },
                label = stringResource(R.string.languages_received_short),
            )
        }
    }
}

/** 翻译成 and the language in an accent capsule that opens the list; stored as the language code. */
@Composable
private fun TranslateLanguageSelector(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
) {
    var expanded by remember { mutableStateOf(false) }
    val language = AgentDefaults.TRANSLATE_LANGUAGES.firstOrNull { it.code == value }
        ?: AgentDefaults.DEFAULT_TRANSLATE_LANGUAGE
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(text = label, color = ZnKeyboardColors.Muted, style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = stringResource(R.string.languages_translate_to),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Box {
                Button(
                    onClick = { expanded = true },
                    shape = SettingsCapsuleShape,
                    contentPadding = PaddingValues(start = 18.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
                ) {
                    Text(
                        text = translateLanguageName(language),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                    Icon(
                        painter = painterResource(R.drawable.ic_expand_more_24),
                        contentDescription = null,
                        modifier = Modifier.padding(start = 4.dp).size(20.dp),
                    )
                }
                FloatingPickerMenu(
                    menuWidth = 260.dp,
                    expanded = expanded,
                    items = AgentDefaults.TRANSLATE_LANGUAGES.map { option ->
                        PickerItem(id = option.code, title = translateLanguageName(option), subtitle = option.code)
                    },
                    onDismissRequest = { expanded = false },
                    onItemSelected = { item ->
                        expanded = false
                        onValueChange(item.id)
                    },
                )
            }
        }
    }
}

@Composable
private fun FloatingPickerMenu(
    expanded: Boolean,
    items: List<PickerItem>,
    onDismissRequest: () -> Unit,
    onItemSelected: (PickerItem) -> Unit,
    modifier: Modifier = Modifier,
    focusable: Boolean = true,
    maxHeight: Dp = PICKER_MAX_HEIGHT,
    menuWidth: Dp = PICKER_MENU_WIDTH,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        properties = PopupProperties(focusable = focusable),
        shape = RoundedCornerShape(PICKER_CORNER_RADIUS),
        offset = DpOffset(0.dp, 6.dp),
        containerColor = ZnKeyboardColors.Surface,
        tonalElevation = 0.dp,
        shadowElevation = 8.dp,
        modifier = modifier
            .width(menuWidth)
            .background(Color.Transparent),
    ) {
        PickerListSurface(
            items = items,
            onItemSelected = onItemSelected,
            maxHeight = maxHeight,
        )
    }
}

@Composable
private fun PickerListSurface(
    items: List<PickerItem>,
    onItemSelected: (PickerItem) -> Unit,
    maxHeight: Dp,
) {
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .heightIn(max = maxHeight)
            .verticalScroll(scrollState)
            .padding(vertical = 8.dp),
    ) {
        items.forEachIndexed { index, item ->
            PickerListRow(item = item, onClick = { onItemSelected(item) })
            if (index != items.lastIndex) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(ZnKeyboardColors.Surface),
                )
            }
        }
    }
}

@Composable
private fun PickerListRow(
    item: PickerItem,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = item.title,
            color = ZnKeyboardColors.OnSurface,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        item.subtitle?.let { subtitle ->
            Text(
                text = subtitle,
                color = ZnKeyboardColors.Muted,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ProviderTypeSelector(
    providerType: KeyboardSettings.AgentProviderType,
    onProviderTypeChange: (KeyboardSettings.AgentProviderType) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        SettingsPickerLauncherButton(
            label = stringResource(R.string.provider),
            value = providerLabel(providerType),
            onClick = { expanded = true },
        )

        FloatingPickerMenu(
            menuWidth = maxWidth,
            expanded = expanded,
            items = KeyboardSettings.AgentProviderType.entries.map { option ->
                PickerItem(
                    id = option.id,
                    title = providerLabel(option),
                    subtitle = providerDescription(option),
                )
            },
            onDismissRequest = { expanded = false },
            onItemSelected = { item ->
                expanded = false
                KeyboardSettings.AgentProviderType.entries.firstOrNull { it.id == item.id }
                    ?.let(onProviderTypeChange)
            },
            maxHeight = PROVIDER_PICKER_MAX_HEIGHT,
        )
    }
}

@Composable
private fun ReasoningControls(
    reasoningMode: KeyboardSettings.AgentReasoningMode,
    reasoningTextEnabled: Boolean,
    onReasoningModeChange: (KeyboardSettings.AgentReasoningMode) -> Unit,
    onReasoningTextEnabledChange: (Boolean) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    // Most models need none of this; it stays folded under its current value until opened.
    var showAdvanced by rememberSaveable { mutableStateOf(false) }
    val showReasoningTextSwitch = reasoningMode != KeyboardSettings.AgentReasoningMode.Off

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(COMPACT_ITEM_CORNER_RADIUS))
                .clickable { showAdvanced = !showAdvanced }
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.reasoning_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = reasoningLabel(reasoningMode),
                color = ZnKeyboardColors.Muted,
                style = MaterialTheme.typography.bodyMedium,
            )
            Icon(
                painter = painterResource(R.drawable.ic_chevron_left_24),
                contentDescription = stringResource(if (showAdvanced) R.string.action_collapse else R.string.action_expand),
                tint = ZnKeyboardColors.Muted,
                modifier = Modifier.rotate(if (showAdvanced) 90f else 270f),
            )
        }
        if (!showAdvanced) return@Column
        Text(
            text = stringResource(R.string.reasoning_desc),
            color = ZnKeyboardColors.Muted,
            style = MaterialTheme.typography.bodySmall,
        )

        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = { expanded = true },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = ZnKeyboardColors.OnSurface),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    horizontalAlignment = Alignment.Start,
                ) {
                    Text(
                        text = stringResource(R.string.reasoning_mode),
                        color = ZnKeyboardColors.Muted,
                        style = MaterialTheme.typography.labelSmall,
                    )
                    Text(
                        text = reasoningLabel(reasoningMode),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }

            FloatingPickerMenu(
                menuWidth = maxWidth,
                expanded = expanded,
                items = KeyboardSettings.AgentReasoningMode.entries.map { option ->
                    PickerItem(
                        id = option.id,
                        title = reasoningLabel(option),
                        subtitle = reasoningDescription(option),
                    )
                },
                onDismissRequest = { expanded = false },
                onItemSelected = { item ->
                    expanded = false
                    KeyboardSettings.AgentReasoningMode.entries.firstOrNull { it.id == item.id }
                        ?.let(onReasoningModeChange)
                },
                maxHeight = REASONING_PICKER_MAX_HEIGHT,
            )
        }

        if (showReasoningTextSwitch) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.reasoning_text_title),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.reasoning_text_desc),
                        color = ZnKeyboardColors.Muted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(
                    checked = reasoningTextEnabled,
                    onCheckedChange = onReasoningTextEnabledChange,
                )
            }
        }
    }
}

private const val MODEL_LOAD_DEBOUNCE_MS = SettingsUiTimings.MODEL_LOAD_DEBOUNCE_MS
private const val MODEL_QUERY_DEBOUNCE_MS = SettingsUiTimings.MODEL_QUERY_DEBOUNCE_MS
private val BACKUP_IMPORT_MIME_TYPES = SettingsBackupDefaults.IMPORT_MIME_TYPES
private val PICKER_MENU_WIDTH = SettingsUiDimensions.PICKER_MENU_WIDTH
private val PICKER_MAX_HEIGHT = SettingsUiDimensions.PICKER_MAX_HEIGHT
private val PROVIDER_PICKER_MAX_HEIGHT = SettingsUiDimensions.PROVIDER_PICKER_MAX_HEIGHT
private val REASONING_PICKER_MAX_HEIGHT = SettingsUiDimensions.REASONING_PICKER_MAX_HEIGHT
private val SKIN_TONE_PICKER_MAX_HEIGHT = SettingsUiDimensions.SKIN_TONE_PICKER_MAX_HEIGHT
private val SECTION_CORNER_RADIUS = SettingsUiDimensions.SECTION_CORNER_RADIUS
private val COMPACT_ITEM_CORNER_RADIUS = SettingsUiDimensions.COMPACT_ITEM_CORNER_RADIUS
private val PICKER_CORNER_RADIUS = SettingsUiDimensions.PICKER_CORNER_RADIUS

/** 外观与尺寸: theme, key height, bottom space and the function-key fills, folded to one row. */
@Composable
private fun LookAndSizeSection(
    heightScale: Float,
    onHeightScaleChange: (Float) -> Unit,
    bottomPaddingDp: Int,
    onBottomPaddingChange: (Int) -> Unit,
    functionKeyBackgroundsEnabled: Boolean,
    onFunctionKeyBackgroundsChange: (Boolean) -> Unit,
) {
    CollapsibleSettingsSection(
        title = stringResource(R.string.layout_look_title),
        iconResId = R.drawable.ic_palette_24,
        summary = stringResource(
            R.string.layout_look_summary,
            (heightScale * 100f).roundToInt(),
            bottomPaddingDp,
        ),
    ) {
        KeyboardThemeSelector()

        LabeledSlider(
            title = stringResource(R.string.layout_key_height),
            valueLabel = "${(heightScale * 100f).roundToInt()}%",
            value = heightScale,
            valueRange = KeyboardSettings.MIN_HEIGHT_SCALE..KeyboardSettings.MAX_HEIGHT_SCALE,
            steps = 6,
            onValueChange = onHeightScaleChange,
            defaultLabel = "${(KeyboardSettings.DEFAULT_HEIGHT_SCALE * 100f).roundToInt()}%",
            isDefault = (heightScale * 100f).roundToInt() == (KeyboardSettings.DEFAULT_HEIGHT_SCALE * 100f).roundToInt(),
            onReset = { onHeightScaleChange(KeyboardSettings.DEFAULT_HEIGHT_SCALE) },
        )

        LabeledSlider(
            title = stringResource(R.string.layout_bottom_space),
            valueLabel = "$bottomPaddingDp dp",
            value = bottomPaddingDp.toFloat(),
            valueRange = KeyboardSettings.MIN_BOTTOM_PADDING_DP.toFloat()..KeyboardSettings.MAX_BOTTOM_PADDING_DP.toFloat(),
            steps = (KeyboardSettings.MAX_BOTTOM_PADDING_DP - KeyboardSettings.MIN_BOTTOM_PADDING_DP) / 4 - 1,
            onValueChange = { onBottomPaddingChange(KeyboardSettings.normalizeBottomPaddingDp((it / 4f).roundToInt() * 4)) },
            defaultLabel = "${KeyboardSettings.DEFAULT_BOTTOM_PADDING_DP} dp",
            isDefault = bottomPaddingDp == KeyboardSettings.DEFAULT_BOTTOM_PADDING_DP,
            onReset = { onBottomPaddingChange(KeyboardSettings.DEFAULT_BOTTOM_PADDING_DP) },
        )

        SettingsSwitchRow(
            title = stringResource(R.string.layout_modifier_bg_title),
            description = stringResource(R.string.layout_modifier_bg_desc),
            checked = functionKeyBackgroundsEnabled,
            onCheckedChange = onFunctionKeyBackgroundsChange,
        )
    }
}
