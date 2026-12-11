package com.example

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DonutLarge
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.DonutLarge
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.auth.signOut
import com.example.auth.switchGoogleAccount
import com.example.data.TaskSyncRepository
import com.example.friends.ChatCryptoManager
import com.example.friends.FriendRepository
import com.example.auth.LogoutCleanupStore
import com.example.friends.ServerStorageLimitDialog
import com.example.media.MediaRepository
import com.example.notifications.FcmTokenManager
import com.example.notifications.IncomingCallRingingService
import com.example.notifications.PushRoutingStateStore
import com.example.notifications.SocialNotificationHelper
import com.example.ui.AppDestination
import com.example.ui.AppLockOverlay
import com.example.ui.AuthScreen
import com.example.ui.CallScreen
import com.example.ui.FloatingOngoingCallBar
import com.example.ui.FriendsScreen
import com.example.ui.FriendsViewModel
import com.example.ui.MandatoryUpdateDialog
import com.example.ui.NotificationsSheet
import com.example.ui.ProfileScreen
import com.example.ui.VaultScreen
import com.example.ui.VaultViewModel
import com.example.ui.WhatsAppMainTab
import com.example.ui.theme.AppThemeAccent
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.TaskSyncTheme
import com.example.ui.theme.ThemePreferenceStore
import com.example.update.AppUpdateManager
import com.example.update.UpdateNotificationHelper
import com.example.vault.SafVaultFileManager
import com.example.vault.VaultCloudConfigRepository
import com.example.vault.VaultCryptoManager
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

private data class MiniActionNotice(
    val id: Long,
    val message: String,
    val isError: Boolean = false
)

private enum class ProfileSubScreen {
    NONE,
    VAULT
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

class MainActivity : ComponentActivity() {
    companion object {
        private const val KEY_SAVED_OPEN_CHAT_FRIEND_UID = "saved_open_chat_friend_uid"
    }

    private val pendingOpenChatFriendUid = MutableStateFlow<String?>(null)
    private val pendingOpenCallId = MutableStateFlow<String?>(null)
    private val pendingAutoAnswerCall = MutableStateFlow(false)
    private val pendingOpenAppUpdates = MutableStateFlow(false)
    private val appLockRequired = MutableStateFlow(false)
    private var lastPausedMillis: Long = 0L
    private var activeOpenChatFriendUid: String? = null

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        activeOpenChatFriendUid?.takeIf { it.isNotBlank() }?.let { uid ->
            outState.putString(KEY_SAVED_OPEN_CHAT_FRIEND_UID, uid)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val initialSettings = com.example.settings.AppSettingsStore.ensureLoaded(applicationContext)
        if (initialSettings.appLockEnabled) {
            appLockRequired.value = true
        }
        handleNotificationIntent(intent)
        if (pendingOpenChatFriendUid.value.isNullOrBlank()) {
            val restoredChatUid = savedInstanceState?.getString(KEY_SAVED_OPEN_CHAT_FRIEND_UID)
            if (!restoredChatUid.isNullOrBlank()) {
                pendingOpenChatFriendUid.value = restoredChatUid
            }
        }
        setContent {
            val context = LocalContext.current
            var selectedThemeMode by remember {
                mutableStateOf(ThemePreferenceStore.loadThemeMode(context))
            }
            var selectedAccent by remember {
                mutableStateOf(ThemePreferenceStore.loadAccent(context))
            }
            val appSettings by com.example.settings.AppSettingsStore.settingsFlow.collectAsStateWithLifecycle()
            val isAppLocked by appLockRequired.collectAsStateWithLifecycle()
            val openChatUid by pendingOpenChatFriendUid.collectAsStateWithLifecycle()
            val openCallId by pendingOpenCallId.collectAsStateWithLifecycle()
            val autoAnswerCall by pendingAutoAnswerCall.collectAsStateWithLifecycle()
            val openAppUpdates by pendingOpenAppUpdates.collectAsStateWithLifecycle()

            TaskSyncTheme(
                themeMode = selectedThemeMode,
                accent = selectedAccent,
                appSettings = appSettings
            ) {
                val screenReaderActive =
                    com.example.settings.AppSettingsStore.isSystemScreenReaderActive(context)
                CompositionLocalProvider(com.example.ui.LocalScreenReaderMode provides screenReaderActive) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        // Always keep AppContent mounted underneath AppLockOverlay so backgrounding
                        // or unlocking NEVER tears down an open chat or resets navigation state.
                        AppContent(
                            selectedThemeMode = selectedThemeMode,
                            onThemeModeChange = { mode ->
                                selectedThemeMode = mode
                                ThemePreferenceStore.saveThemeMode(context, mode)
                            },
                            selectedAccent = selectedAccent,
                            onAccentChange = { accent ->
                                selectedAccent = accent
                                ThemePreferenceStore.saveAccent(context, accent)
                            },
                            appSettings = appSettings,
                            onUpdateAppSettings = { transform ->
                                com.example.settings.AppSettingsStore.update(context, transform)
                            },
                            pendingOpenChatFriendUid = openChatUid,
                            onConsumedOpenChatIntent = { pendingOpenChatFriendUid.value = null },
                            pendingOpenCallId = openCallId,
                            onConsumedOpenCallIntent = { pendingOpenCallId.value = null },
                            pendingAutoAnswerCall = autoAnswerCall,
                            onConsumedAutoAnswerCall = { pendingAutoAnswerCall.value = false },
                            pendingOpenAppUpdates = openAppUpdates,
                            onConsumedOpenAppUpdatesIntent = { pendingOpenAppUpdates.value = false },
                            onActiveChatFriendUidChanged = { uid -> activeOpenChatFriendUid = uid }
                        )

                        if (isAppLocked && appSettings.appLockEnabled) {
                            AppLockOverlay(
                                onUnlocked = {
                                    lastPausedMillis = 0L
                                    appLockRequired.value = false
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        PushRoutingStateStore.isAppUiInForeground = false
        if (!appLockRequired.value) {
            lastPausedMillis = System.currentTimeMillis()
        }
    }

    override fun onStart() {
        super.onStart()
        PushRoutingStateStore.isAppUiInForeground = true
        com.example.friends.AppCallRuntime.onAppForegrounded()
        if (com.example.ui.AppLockGuard.consumeExternalFlowSuppression()) {
            lastPausedMillis = 0L
            return
        }
        val settings = com.example.settings.AppSettingsStore.current(applicationContext)
        if (settings.appLockEnabled && !appLockRequired.value && lastPausedMillis > 0L) {
            appLockRequired.value = true
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNotificationIntent(intent)
    }

    private fun handleNotificationIntent(intent: Intent?) {
        val friendUid = intent?.getStringExtra(SocialNotificationHelper.EXTRA_OPEN_CHAT_FRIEND_UID)
        if (!friendUid.isNullOrBlank()) {
            pendingOpenChatFriendUid.value = friendUid
        }
        val callId = intent?.getStringExtra(SocialNotificationHelper.EXTRA_OPEN_CALL_ID)
        if (!callId.isNullOrBlank()) {
            pendingOpenCallId.value = callId
            IncomingCallRingingService.stopRinging(applicationContext)
            if (intent.getBooleanExtra(SocialNotificationHelper.EXTRA_AUTO_ANSWER_CALL, false)) {
                pendingAutoAnswerCall.value = true
            }
        }
        if (intent?.getBooleanExtra(UpdateNotificationHelper.EXTRA_OPEN_APP_UPDATES, false) == true) {
            pendingOpenAppUpdates.value = true
        }
    }
}

@Composable
fun AppContent(
    selectedThemeMode: AppThemeMode,
    onThemeModeChange: (AppThemeMode) -> Unit,
    selectedAccent: AppThemeAccent,
    onAccentChange: (AppThemeAccent) -> Unit,
    appSettings: com.example.settings.AppSettings,
    onUpdateAppSettings: ((com.example.settings.AppSettings) -> com.example.settings.AppSettings) -> Unit,
    pendingOpenChatFriendUid: String?,
    onConsumedOpenChatIntent: () -> Unit,
    pendingOpenCallId: String?,
    onConsumedOpenCallIntent: () -> Unit,
    pendingAutoAnswerCall: Boolean = false,
    onConsumedAutoAnswerCall: () -> Unit = {},
    pendingOpenAppUpdates: Boolean = false,
    onConsumedOpenAppUpdatesIntent: () -> Unit = {},
    onActiveChatFriendUidChanged: (String?) -> Unit = {}
) {
    val context = LocalContext.current
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }
    var authStatusBanner by remember { mutableStateOf<String?>(null) }
    var authGracePopupMessage by remember { mutableStateOf<String?>(null) }
    val appScope = rememberCoroutineScope()

    val updateState by AppUpdateManager.state.collectAsStateWithLifecycle()
    val pendingInstallConfirm by AppUpdateManager.pendingInstallConfirmationIntent.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        AppUpdateManager.maybeRunLaunchAutoUpdateCheck(context)
    }

    LaunchedEffect(pendingInstallConfirm) {
        val confirmIntent = pendingInstallConfirm ?: return@LaunchedEffect
        com.example.ui.AppLockGuard.beginExternalFlow()
        runCatching {
            val activity = context.findActivity()
            if (activity != null) {
                activity.startActivity(confirmIntent)
            } else {
                context.startActivity(confirmIntent)
            }
        }
        AppUpdateManager.consumePendingInstallConfirmationIntent()
    }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            val nextUser = auth.currentUser
            if (currentUser?.uid != nextUser?.uid || (currentUser == null) != (nextUser == null)) {
                currentUser = nextUser
            }
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        val user = currentUser
        if (user == null) {
            AuthScreen(
                onAuthSuccess = {
                    authStatusBanner = null
                    authGracePopupMessage = null
                    currentUser = Firebase.auth.currentUser
                },
                statusBannerMessage = authStatusBanner,
                onDismissStatusBanner = { authStatusBanner = null },
                gracePopupMessage = authGracePopupMessage,
                onDismissGracePopup = { authGracePopupMessage = null }
            )
        } else {
            val uid = user.uid
            key(uid) {
                AuthenticatedWorkspace(
                    currentUserId = uid,
                    userDisplayName = user.displayName,
                    userEmail = user.email,
                    appScope = appScope,
                    selectedThemeMode = selectedThemeMode,
                    onThemeModeChange = onThemeModeChange,
                    selectedAccent = selectedAccent,
                    onAccentChange = onAccentChange,
                    appSettings = appSettings,
                    onUpdateAppSettings = onUpdateAppSettings,
                    pendingOpenChatFriendUid = pendingOpenChatFriendUid,
                    onConsumedOpenChatIntent = onConsumedOpenChatIntent,
                    pendingOpenCallId = pendingOpenCallId,
                    onConsumedOpenCallIntent = onConsumedOpenCallIntent,
                    pendingAutoAnswerCall = pendingAutoAnswerCall,
                    onConsumedAutoAnswerCall = onConsumedAutoAnswerCall,
                    pendingOpenAppUpdates = pendingOpenAppUpdates,
                    onConsumedOpenAppUpdatesIntent = onConsumedOpenAppUpdatesIntent,
                    onActiveChatFriendUidChanged = onActiveChatFriendUidChanged,
                    onLocalSignedOut = {
                        onActiveChatFriendUidChanged(null)
                        currentUser = null
                    },
                    onSetAuthBanner = { authStatusBanner = it },
                    onSetAuthGracePopup = { authGracePopupMessage = it }
                )
            }
        }

        if (updateState.isMandatoryBlocking && updateState.activeManifest != null) {
            MandatoryUpdateDialog(
                updateState = updateState,
                selectedAccent = selectedAccent
            )
        }
    }
}

@Composable
private fun AuthenticatedWorkspace(
    currentUserId: String,
    userDisplayName: String?,
    userEmail: String?,
    appScope: CoroutineScope,
    selectedThemeMode: AppThemeMode,
    onThemeModeChange: (AppThemeMode) -> Unit,
    selectedAccent: AppThemeAccent,
    onAccentChange: (AppThemeAccent) -> Unit,
    appSettings: com.example.settings.AppSettings,
    onUpdateAppSettings: ((com.example.settings.AppSettings) -> com.example.settings.AppSettings) -> Unit,
    pendingOpenChatFriendUid: String?,
    onConsumedOpenChatIntent: () -> Unit,
    pendingOpenCallId: String?,
    onConsumedOpenCallIntent: () -> Unit,
    pendingAutoAnswerCall: Boolean,
    onConsumedAutoAnswerCall: () -> Unit,
    pendingOpenAppUpdates: Boolean,
    onConsumedOpenAppUpdatesIntent: () -> Unit,
    onActiveChatFriendUidChanged: (String?) -> Unit,
    onLocalSignedOut: () -> Unit,
    onSetAuthBanner: (String?) -> Unit,
    onSetAuthGracePopup: (String?) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }

    // Request POST_NOTIFICATIONS runtime permission on Android 13+ so chat & call alerts appear
    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

    LaunchedEffect(currentUserId) {
        SocialNotificationHelper.ensureChannels(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            val startupPrefs = context.applicationContext.getSharedPreferences(
                "mediachat_startup_prefs",
                Context.MODE_PRIVATE
            )
            val alreadyAskedOnce = startupPrefs.getBoolean("notif_perm_requested_once", false)
            if (!granted && !alreadyAskedOnce) {
                startupPrefs.edit().putBoolean("notif_perm_requested_once", true).apply()
                com.example.ui.AppLockGuard.beginExternalFlow()
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    val documentMediaRepository = remember(context) {
        MediaRepository(context.applicationContext)
    }

    val vaultViewModel: VaultViewModel = viewModel(
        key = "vault_$currentUserId",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val db = TaskSyncRepository.createConfiguredFirestore(app)
                val crypto = VaultCryptoManager(app, currentUserId)
                val safManager = SafVaultFileManager(app, currentUserId, crypto)
                VaultViewModel(
                    cryptoManager = crypto,
                    fileManager = safManager,
                    cloudConfigRepository = VaultCloudConfigRepository(db),
                    currentUserId = currentUserId
                )
            }
        }
    )

    val friendsViewModel: FriendsViewModel = viewModel(
        key = "friends_$currentUserId",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val db = TaskSyncRepository.createConfiguredFirestore(app)
                FriendsViewModel(
                    appContext = app,
                    repository = FriendRepository(db),
                    groupRepository = com.example.friends.GroupChatRepository(db),
                    chatCrypto = ChatCryptoManager(app, currentUserId),
                    currentUserId = currentUserId,
                    displayNameHint = userDisplayName
                )
            }
        }
    )

    val vaultState by vaultViewModel.uiState.collectAsStateWithLifecycle()
    val friendsActionState by friendsViewModel.actionState.collectAsStateWithLifecycle()
    val chatState by friendsViewModel.chatState.collectAsStateWithLifecycle()
    val groupChatState by friendsViewModel.groupChatState.collectAsStateWithLifecycle()
    val friends by friendsViewModel.friends.collectAsStateWithLifecycle()
    val groups by friendsViewModel.groups.collectAsStateWithLifecycle()
    val blockedUsers by friendsViewModel.blockedUsers.collectAsStateWithLifecycle()
    val accountExpiredDeleted by friendsViewModel.accountExpiredDeleted.collectAsStateWithLifecycle()
    val presences by friendsViewModel.presences.collectAsStateWithLifecycle()
    val chatSummaries by friendsViewModel.chatSummaries.collectAsStateWithLifecycle()
    val lastMessagePreviews by friendsViewModel.lastMessagePreviews.collectAsStateWithLifecycle()
    val lastReactionPreviews by friendsViewModel.lastReactionPreviews.collectAsStateWithLifecycle()
    val unreadFriendUids by friendsViewModel.unreadFriendUids.collectAsStateWithLifecycle()
    val unreadSendersCount by friendsViewModel.unreadSendersCount.collectAsStateWithLifecycle()
    val incomingRequests by friendsViewModel.incomingRequests.collectAsStateWithLifecycle()
    val outgoingRequests by friendsViewModel.outgoingRequests.collectAsStateWithLifecycle()
    val storageLimitPopup by friendsViewModel.storageLimitPopup.collectAsStateWithLifecycle()
    val statuses by friendsViewModel.statuses.collectAsStateWithLifecycle()
    val seenStatusIds by friendsViewModel.seenStatusIds.collectAsStateWithLifecycle()
    val myStatusInteractions by friendsViewModel.myStatusInteractions.collectAsStateWithLifecycle()
    val likedFriendStatusIds by friendsViewModel.likedFriendStatusIds.collectAsStateWithLifecycle()
    val calls by friendsViewModel.calls.collectAsStateWithLifecycle()
    val activeOrIncomingCall by friendsViewModel.activeOrIncomingCall.collectAsStateWithLifecycle()
    val liveCallState by friendsViewModel.liveCallState.collectAsStateWithLifecycle()
    val activeWebRtcManager by friendsViewModel.activeWebRtcManager.collectAsStateWithLifecycle()
    val callVideoResolution by friendsViewModel.callVideoResolution.collectAsStateWithLifecycle()
    val communicationPreferences by friendsViewModel.communicationPreferences.collectAsStateWithLifecycle()

    LaunchedEffect(accountExpiredDeleted) {
        if (accountExpiredDeleted) {
            vaultViewModel.lockNow()
            friendsViewModel.clearSessionStateImmediatelyForLogout()
            onSetAuthBanner("Your account was permanently deleted after the 7-day grace period.")
            signOut(
                credentialManager = credentialManager,
                scope = appScope,
                onSignOutComplete = onLocalSignedOut
            )
        }
    }

    // Expand ongoing call when returning from ongoing/incoming call notification
    LaunchedEffect(pendingOpenCallId) {
        if (!pendingOpenCallId.isNullOrBlank()) {
            friendsViewModel.expandCall()
            onConsumedOpenCallIntent()
        }
    }

    var currentDestinationName by rememberSaveable { mutableStateOf(AppDestination.CHATS.name) }
    val currentDestination = remember(currentDestinationName) {
        runCatching { AppDestination.valueOf(currentDestinationName) }.getOrDefault(AppDestination.CHATS)
    }
    val setCurrentDestination: (AppDestination) -> Unit = { dest ->
        currentDestinationName = dest.name
    }
    var profileSubScreen by remember { mutableStateOf(ProfileSubScreen.NONE) }
    var pendingOpenAccountProfile by remember { mutableStateOf(false) }
    var accountProfileReturnDestination by remember { mutableStateOf<AppDestination?>(null) }
    var notificationsOpen by remember { mutableStateOf(false) }

    // Keep MainActivity's saved instance state synced with the currently open chat
    LaunchedEffect(chatState.friend?.friendUid) {
        onActiveChatFriendUidChanged(chatState.friend?.friendUid)
    }

    // Instantly lock the Private Vault whenever leaving Settings -> Vault
    LaunchedEffect(currentDestination, profileSubScreen) {
        if (!(currentDestination == AppDestination.SETTINGS && profileSubScreen == ProfileSubScreen.VAULT)) {
            vaultViewModel.lockNow()
        }
        if (currentDestination != AppDestination.SETTINGS && !pendingOpenAccountProfile) {
            accountProfileReturnDestination = null
        }
    }

    // Open specific friend's chat if launched from a chat notification tap
    LaunchedEffect(pendingOpenChatFriendUid, friends) {
        val targetUid = pendingOpenChatFriendUid
        if (!targetUid.isNullOrBlank() && friends.isNotEmpty()) {
            val match = friends.firstOrNull { it.friendUid == targetUid }
            if (match != null) {
                setCurrentDestination(AppDestination.CHATS)
                profileSubScreen = ProfileSubScreen.NONE
                friendsViewModel.openEncryptedChat(match)
                onConsumedOpenChatIntent()
            }
        }
    }

    // Open Settings -> App Updates if launched from an update notification tap
    LaunchedEffect(pendingOpenAppUpdates) {
        if (pendingOpenAppUpdates) {
            friendsViewModel.closeEncryptedChat()
            profileSubScreen = ProfileSubScreen.NONE
            setCurrentDestination(AppDestination.SETTINGS)
        }
    }

    val notificationCount = incomingRequests.size
    val newFriendStatusCount = remember(statuses, seenStatusIds, currentUserId) {
        statuses.count { it.authorUid != currentUserId && it.id !in seenStatusIds }
    }

    // Single compact floating notification per action, auto-dismissing after 5 seconds
    var activeMiniNotice by remember { mutableStateOf<MiniActionNotice?>(null) }
    var miniNoticeJob by remember { mutableStateOf<Job?>(null) }
    val showMiniNotice: (String, Boolean) -> Unit = { rawMessage, isError ->
        val clean = rawMessage.trim()
        if (clean.isNotBlank()) {
            miniNoticeJob?.cancel()
            val notice = MiniActionNotice(
                id = System.nanoTime(),
                message = clean,
                isError = isError
            )
            activeMiniNotice = notice
            miniNoticeJob = scope.launch {
                delay(5_000L)
                if (activeMiniNotice?.id == notice.id) {
                    activeMiniNotice = null
                }
            }
        }
    }

    LaunchedEffect(friendsActionState.message, friendsActionState.error) {
        val err = friendsActionState.error
        val msg = friendsActionState.message
        if (!err.isNullOrBlank()) {
            showMiniNotice(err, true)
            friendsViewModel.clearNotices()
        } else if (!msg.isNullOrBlank()) {
            showMiniNotice(msg, false)
            friendsViewModel.clearNotices()
        }
    }

    // Offline-first Logout: clears all local auth/session/UI state immediately without
    // waiting for Firebase or server responses, navigates straight to Login, and schedules
    // deferred FCM token invalidation via WorkManager when offline or remote cleanup fails.
    val performSignOut: () -> Unit = {
        val previousUid = currentUserId
        val appCtx = context.applicationContext
        vaultViewModel.lockNow()
        friendsViewModel.clearSessionStateImmediatelyForLogout()

        val onlineNow = LogoutCleanupStore.isNetworkConnected(appCtx)
        if (onlineNow) {
            // Best-effort bounded remote cleanup running strictly in background; never blocks UI logout
            appScope.launch(Dispatchers.IO) {
                val presenceOk = friendsViewModel.setPresenceOfflineBeforeSignOut(timeoutMillis = 450L)
                val tokenRemoved = withTimeoutOrNull(650L) {
                    FcmTokenManager.unregisterCurrentDeviceTokenBestEffort(appCtx, previousUid)
                    true
                } ?: false
                if (!presenceOk || !tokenRemoved) {
                    LogoutCleanupStore.scheduleDeferredCleanup(appCtx)
                }
            }
        } else {
            LogoutCleanupStore.scheduleDeferredCleanup(appCtx)
        }

        signOut(
            credentialManager = credentialManager,
            scope = appScope,
            onSignOutComplete = onLocalSignedOut
        )
    }

    val performScheduleDeleteAccount: () -> Unit = {
        vaultViewModel.lockNow()
        appScope.launch {
            friendsViewModel.scheduleAccountDeletion()
                .onSuccess {
                    friendsViewModel.setPresenceOfflineBeforeSignOut(timeoutMillis = 600L)
                    friendsViewModel.clearSessionStateImmediatelyForLogout()
                    onSetAuthBanner("Account scheduled for deletion in 7 days. Sign in within 7 days to cancel.")
                    onSetAuthGracePopup(
                        "Your account has been scheduled for deletion.\n\n" +
                            "Login Grace Period: You have 7 days to change your mind. If you log in again within 7 days, deletion will be cancelled automatically and your account will be restored. After 7 days without signing in, your account and all data will be permanently deleted."
                    )
                    signOut(
                        credentialManager = credentialManager,
                        scope = appScope,
                        onSignOutComplete = onLocalSignedOut
                    )
                }
                .onFailure { err ->
                    showMiniNotice(
                        err.localizedMessage ?: "Couldn't schedule account deletion",
                        true
                    )
                }
        }
    }

    val performChangeAccount: () -> Unit = {
        switchGoogleAccount(
            context = context,
            credentialManager = credentialManager,
            scope = appScope,
            beforeSwitch = {
                vaultViewModel.lockNow()
                friendsViewModel.setPresenceOfflineBeforeSignOut(timeoutMillis = 450L)
                friendsViewModel.clearSessionStateImmediatelyForLogout()
            },
            onSwitchSuccess = { switchedEmail ->
                val label = switchedEmail?.takeIf { it.isNotBlank() } ?: "new Google account"
                showMiniNotice("Switched account to $label", false)
            },
            onSwitchError = { err ->
                showMiniNotice(err, true)
            }
        )
    }

    BackHandler(
        enabled = profileSubScreen == ProfileSubScreen.NONE &&
            chatState.friend == null &&
            vaultState.activeMediaItem == null &&
            currentDestination != AppDestination.CHATS
    ) {
        setCurrentDestination(AppDestination.CHATS)
    }

    // WhatsApp-style main bottom navigation: Chats, Status, Calls, Settings
    val navItems = listOf(
        Triple(
            AppDestination.CHATS,
            stringResource(R.string.nav_friends),
            Pair(Icons.AutoMirrored.Filled.Chat, Icons.AutoMirrored.Outlined.Chat)
        ),
        Triple(
            AppDestination.STATUS,
            stringResource(R.string.nav_status),
            Pair(Icons.Filled.DonutLarge, Icons.Outlined.DonutLarge)
        ),
        Triple(
            AppDestination.CALLS,
            stringResource(R.string.nav_calls),
            Pair(Icons.Filled.Call, Icons.Outlined.Call)
        ),
        Triple(
            AppDestination.SETTINGS,
            stringResource(R.string.nav_profile),
            Pair(Icons.Filled.Settings, Icons.Outlined.Settings)
        )
    )

    val isFullScreenCallVisible = activeOrIncomingCall != null && !liveCallState.isMinimized
    val isFullScreenVideoCallVisible = isFullScreenCallVisible &&
        activeOrIncomingCall?.callTypeEnum == com.example.friends.CallType.VIDEO
    val isVaultMediaActive = currentDestination == AppDestination.SETTINGS &&
        profileSubScreen == ProfileSubScreen.VAULT &&
        vaultState.activeMediaItem != null
    val isMediaPlayerActive = isVaultMediaActive
    val showChrome = chatState.friend == null &&
        groupChatState.group == null &&
        !isFullScreenCallVisible &&
        !(currentDestination == AppDestination.SETTINGS && profileSubScreen != ProfileSubScreen.NONE)

    val pagerState = rememberPagerState(
        initialPage = AppDestination.CHATS.ordinal
    ) { AppDestination.entries.size }
    var pagerScrollJob by remember { mutableStateOf<Job?>(null) }
    val latestDestination by rememberUpdatedState(currentDestination)

    val navigateToDestination: (AppDestination) -> Unit = { targetDest ->
        profileSubScreen = ProfileSubScreen.NONE
        setCurrentDestination(targetDest)
        val targetIndex = targetDest.ordinal
        pagerScrollJob?.cancel()
        pagerScrollJob = scope.launch {
            if (pagerState.currentPage == targetIndex && abs(pagerState.currentPageOffsetFraction) <= 0.001f) {
                return@launch
            }
            val distance = abs(pagerState.currentPage - targetIndex)
            if (appSettings.reducedAnimations || distance > 1) {
                pagerState.scrollToPage(targetIndex)
            } else {
                pagerState.animateScrollToPage(
                    page = targetIndex,
                    animationSpec = tween(
                        durationMillis = 135,
                        easing = FastOutSlowInEasing
                    )
                )
                if (pagerState.currentPage != targetIndex || abs(pagerState.currentPageOffsetFraction) > 0.001f) {
                    pagerState.scrollToPage(targetIndex)
                }
            }
        }
    }

    // Immediate nav bar highlight: tracks swipe targetPage live instead of waiting for settle.
    val activeNavDestination = if (pagerState.isScrollInProgress) {
        AppDestination.entries.getOrElse(pagerState.targetPage) { currentDestination }
    } else {
        currentDestination
    }

    // Single-source-of-truth pager settle watcher: syncs destination once scrolling finishes
    // and immediately snaps away any fractional offset so slides can never get stuck between tabs.
    LaunchedEffect(pagerState) {
        snapshotFlow {
            Triple(
                pagerState.isScrollInProgress,
                pagerState.settledPage,
                pagerState.currentPageOffsetFraction
            )
        }.collect { (scrolling, settledPage, offsetFraction) ->
            if (!scrolling) {
                val settledDest = AppDestination.entries.getOrNull(settledPage)
                if (settledDest != null && settledDest != latestDestination) {
                    profileSubScreen = ProfileSubScreen.NONE
                    setCurrentDestination(settledDest)
                }
                if (abs(offsetFraction) > 0.001f) {
                    pagerState.scrollToPage(settledPage)
                }
            }
        }
    }

    // Keeps pager aligned when currentDestination changes from deep links or BackHandler.
    LaunchedEffect(currentDestination) {
        val target = currentDestination.ordinal
        if (!pagerState.isScrollInProgress &&
            (pagerState.currentPage != target || abs(pagerState.currentPageOffsetFraction) > 0.001f)
        ) {
            pagerScrollJob?.cancel()
            if (appSettings.reducedAnimations || abs(pagerState.currentPage - target) > 1) {
                pagerState.scrollToPage(target)
            } else {
                pagerState.animateScrollToPage(
                    page = target,
                    animationSpec = tween(
                        durationMillis = 135,
                        easing = FastOutSlowInEasing
                    )
                )
            }
        }
    }

    // If a chat, call, or sub-screen opens mid-swipe and disables userScrollEnabled, snap cleanly.
    LaunchedEffect(showChrome) {
        if (!showChrome && (pagerState.isScrollInProgress || abs(pagerState.currentPageOffsetFraction) > 0.001f)) {
            pagerScrollJob?.cancel()
            pagerState.scrollToPage(currentDestination.ordinal)
        }
    }

    val pagerFlingBehavior = PagerDefaults.flingBehavior(
        state = pagerState,
        pagerSnapDistance = PagerSnapDistance.atMost(1),
        snapPositionalThreshold = 0.22f,
        snapAnimationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessHigh
        )
    )

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.drawWithContent {
                if (!isFullScreenVideoCallVisible) {
                    drawContent()
                }
            },
            contentWindowInsets = if (isMediaPlayerActive) WindowInsets(0, 0, 0, 0) else WindowInsets.systemBars,
            containerColor = MaterialTheme.colorScheme.background,
            bottomBar = {
                if (!useNavRail && showChrome) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 2.dp,
                        shadowElevation = 4.dp,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            modifier = Modifier
                                .fillMaxWidth()
                                .windowInsetsPadding(WindowInsets.navigationBars)
                                .height(68.dp)
                                .padding(horizontal = 6.dp)
                        ) {
                            navItems.forEach { (destination, label, icons) ->
                                val selected = activeNavDestination == destination
                                val badgeCount = when (destination) {
                                    AppDestination.CHATS -> unreadSendersCount + notificationCount
                                    AppDestination.STATUS -> newFriendStatusCount
                                    else -> 0
                                }
                                val pillWidth by animateDpAsState(
                                    targetValue = if (selected) 58.dp else 0.dp,
                                    animationSpec = tween(durationMillis = 90, easing = FastOutSlowInEasing),
                                    label = "nav_pill_w_${destination.name}"
                                )
                                val contentTint by animateColorAsState(
                                    targetValue = if (selected) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    animationSpec = tween(durationMillis = 80),
                                    label = "nav_tint_${destination.name}"
                                )
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .clickable { navigateToDestination(destination) }
                                        .testTag("nav_${destination.name.lowercase()}")
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.height(30.dp)
                                    ) {
                                        if (pillWidth > 0.dp) {
                                            Box(
                                                modifier = Modifier
                                                    .width(pillWidth)
                                                    .height(30.dp)
                                                    .background(
                                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                                        shape = CircleShape
                                                    )
                                            )
                                        }
                                        BadgedBox(
                                            badge = {
                                                if (badgeCount > 0) {
                                                    Badge(
                                                        containerColor = MaterialTheme.colorScheme.tertiary,
                                                        contentColor = MaterialTheme.colorScheme.onTertiary
                                                    ) {
                                                        Text("$badgeCount")
                                                    }
                                                }
                                            }
                                        ) {
                                            Icon(
                                                imageVector = if (selected) icons.first else icons.second,
                                                contentDescription = label,
                                                tint = contentTint,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.onSurface
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
            ) {
                if (useNavRail && showChrome) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        navItems.forEach { (destination, label, icons) ->
                            val selected = activeNavDestination == destination
                            val badgeCount = when (destination) {
                                AppDestination.CHATS -> unreadSendersCount + notificationCount
                                AppDestination.STATUS -> newFriendStatusCount
                                else -> 0
                            }
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateToDestination(destination) },
                                icon = {
                                    BadgedBox(
                                        badge = {
                                            if (badgeCount > 0) {
                                                Badge(
                                                    containerColor = MaterialTheme.colorScheme.tertiary,
                                                    contentColor = MaterialTheme.colorScheme.onTertiary
                                                ) {
                                                    Text("$badgeCount")
                                                }
                                            }
                                        }
                                    ) {
                                        Icon(
                                            imageVector = if (selected) icons.first else icons.second,
                                            contentDescription = label
                                        )
                                    }
                                },
                                label = { Text(label) },
                                modifier = Modifier.testTag("nav_${destination.name.lowercase()}")
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f).fillMaxSize()) {
                    // Persistent floating call banner when minimized so user can use all app features
                    val minimizedCall = activeOrIncomingCall
                    if (minimizedCall != null && liveCallState.isMinimized) {
                        val miniPeerUid = if (minimizedCall.calleeUid == currentUserId) {
                            minimizedCall.callerUid
                        } else {
                            minimizedCall.calleeUid
                        }
                        val miniResolvedName = friends.firstOrNull { it.friendUid == miniPeerUid }
                            ?.resolvedDisplayName(presences[miniPeerUid])
                            ?: presences[miniPeerUid]?.displayName
                        FloatingOngoingCallBar(
                            call = minimizedCall,
                            currentUserId = currentUserId,
                            liveState = liveCallState,
                            onExpand = friendsViewModel::expandCall,
                            onToggleMute = friendsViewModel::toggleCallMute,
                            onCut = {
                                if (minimizedCall.calleeUid == currentUserId &&
                                    minimizedCall.statusEnum == com.example.friends.CallStatus.RINGING
                                ) {
                                    friendsViewModel.declineCall(minimizedCall.id)
                                } else {
                                    friendsViewModel.endCall(minimizedCall.id)
                                }
                            },
                            resolvedPeerName = miniResolvedName,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                        HorizontalPager(
                            state = pagerState,
                            key = { AppDestination.entries[it].name },
                            userScrollEnabled = showChrome,
                            beyondViewportPageCount = 2,
                            flingBehavior = pagerFlingBehavior,
                            modifier = Modifier.fillMaxSize()
                        ) { page ->
                            val pageDestination = AppDestination.entries[page]
                            val isActivePage = currentDestination == pageDestination
                            when (pageDestination) {
                                AppDestination.CHATS,
                                AppDestination.STATUS,
                                AppDestination.CALLS -> {
                                    val activeSection = when (pageDestination) {
                                        AppDestination.STATUS -> WhatsAppMainTab.STATUS
                                        AppDestination.CALLS -> WhatsAppMainTab.CALLS
                                        else -> WhatsAppMainTab.CHATS
                                    }
                                    FriendsScreen(
                                        activeSection = activeSection,
                                        isActivePage = isActivePage,
                                        currentUserId = currentUserId,
                                        myDisplayName = friendsActionState.profile?.displayName?.takeIf { it.isNotBlank() }
                                            ?: userDisplayName?.takeIf { it.isNotBlank() }
                                            ?: "Me",
                                        actionState = friendsActionState,
                                        chatState = chatState,
                                        friends = friends,
                                        presences = presences,
                                        chatSummaries = chatSummaries,
                                        lastMessagePreviews = lastMessagePreviews,
                                        lastReactionPreviews = lastReactionPreviews,
                                        unreadFriendUids = unreadFriendUids,
                                        unreadSendersCount = unreadSendersCount,
                                        statuses = statuses,
                                        seenStatusIds = seenStatusIds,
                                        myStatusInteractions = myStatusInteractions,
                                        likedFriendStatusIds = likedFriendStatusIds,
                                        calls = calls,
                                        notificationCount = notificationCount,
                                        onOpenNotifications = { notificationsOpen = true },
                                        onUpdateMyAvatar = friendsViewModel::updateProfileAvatar,
                                        onUpdateMyDisplayName = friendsViewModel::updateProfileDisplayName,
                                        onOpenAccountProfile = {
                                            accountProfileReturnDestination = pageDestination
                                            pendingOpenAccountProfile = true
                                            navigateToDestination(AppDestination.SETTINGS)
                                        },
                                        onOpenSettings = {
                                            accountProfileReturnDestination = null
                                            navigateToDestination(AppDestination.SETTINGS)
                                        },
                                        onSearchQueryChange = friendsViewModel::updateSearchQuery,
                                        onSearchById = friendsViewModel::searchByUniqueId,
                                        onSendRequest = friendsViewModel::sendRequest,
                                        onRemoveFriends = friendsViewModel::removeFriends,
                                        onBlockFriends = friendsViewModel::blockFriends,
                                        onRenameFriend = friendsViewModel::renameFriend,
                                        onClearFriendNickname = friendsViewModel::clearFriendNickname,
                                        onOpenEncryptedChat = friendsViewModel::openEncryptedChat,
                                        onCloseEncryptedChat = friendsViewModel::closeEncryptedChat,
                                        onSendEncryptedMessage = { text, replyTo ->
                                            friendsViewModel.sendEncryptedMessage(text, replyTo)
                                        },
                                        onReactToChatMessage = friendsViewModel::reactToMessage,
                                        onForwardChatMessages = { msgs, targets ->
                                            friendsViewModel.forwardMessages(msgs, targets) { msg ->
                                                showMiniNotice(msg, false)
                                            }
                                        },
                                        onSendMediaAttachment = friendsViewModel::sendMediaAttachment,
                                        onCancelMediaUpload = friendsViewModel::cancelMediaUpload,
                                        onSendVoiceNote = { payload ->
                                            friendsViewModel.sendPreparedAudioAttachment(payload)
                                        },
                                        onDecryptAttachmentFile = friendsViewModel::decryptAttachmentToFileWithProgress,
                                        onDeleteChatMessagesForMe = friendsViewModel::deleteMessagesForMe,
                                        onDeleteChatMessagesForEveryone = friendsViewModel::deleteMessagesForEveryone,
                                        onPostMediaStatus = friendsViewModel::postMediaStatus,
                                        onLoadStatusMediaFile = friendsViewModel::loadStatusMediaFile,
                                        onEditTextStatus = friendsViewModel::editTextStatus,
                                        onDeleteStatus = friendsViewModel::deleteStatus,
                                        onMarkStatusViewed = friendsViewModel::markStatusViewed,
                                        onToggleStatusLike = friendsViewModel::toggleStatusLike,
                                        onStartAudioCall = friendsViewModel::startAudioCall,
                                        onStartVideoCall = friendsViewModel::startVideoCall,
                                        onDeleteCallRecords = friendsViewModel::deleteCallRecords,
                                        groups = groups,
                                        groupChatState = groupChatState,
                                        onCreateGroup = friendsViewModel::createGroup,
                                        onOpenGroupChat = friendsViewModel::openGroupChat,
                                        onCloseGroupChat = friendsViewModel::closeGroupChat,
                                        onSendGroupMessage = friendsViewModel::sendGroupMessage,
                                        onSendGroupMediaAttachment = friendsViewModel::sendGroupMediaAttachment,
                                        onDownloadGroupAttachment = friendsViewModel::downloadGroupAttachment,
                                        onDeleteGroupMessage = friendsViewModel::deleteGroupMessage,
                                        onAddPeopleToGroup = friendsViewModel::addPeopleToGroup,
                                        onRemoveGroupMember = friendsViewModel::removeMemberFromGroup,
                                        onRenameGroup = friendsViewModel::renameGroup,
                                        onLeaveGroup = friendsViewModel::leaveGroup,
                                        onFeedback = { msg -> showMiniNotice(msg, false) }
                                    )
                                }

                                AppDestination.SETTINGS -> {
                                    when (profileSubScreen) {
                                    ProfileSubScreen.VAULT -> {
                                        BackHandler(enabled = isActivePage && vaultState.activeMediaItem == null) {
                                            vaultViewModel.lockNow()
                                            profileSubScreen = ProfileSubScreen.NONE
                                        }
                                        VaultScreen(
                                            uiState = vaultState,
                                            onBack = {
                                                vaultViewModel.lockNow()
                                                profileSubScreen = ProfileSubScreen.NONE
                                            },
                                            onBeginExternalPicker = vaultViewModel::beginExternalPickerSession,
                                            onEndExternalPicker = vaultViewModel::endExternalPickerSession,
                                            onGrantStorageFolder = vaultViewModel::configurePersistentFolder,
                                            onUseAppPrivateStorage = vaultViewModel::useAppPrivateStorage,
                                            onCreatePassword = vaultViewModel::createVaultPassword,
                                            onAcknowledgeRecoveryKey = vaultViewModel::acknowledgeRecoveryKey,
                                            onUnlock = vaultViewModel::unlockVault,
                                            onRecoverWithRecoveryKey = vaultViewModel::recoverWithRecoveryKey,
                                            onChangePassword = vaultViewModel::changePassword,
                                            onRegenerateRecoveryKey = vaultViewModel::regenerateRecoveryKey,
                                            onEmergencyReset = vaultViewModel::emergencyResetVault,
                                            onLockNow = vaultViewModel::lockNow,
                                            onSelectCategory = vaultViewModel::selectCategory,
                                            onImportFiles = vaultViewModel::importFiles,
                                            onImportFolder = vaultViewModel::importFolder,
                                            onOpenItemInMedia = vaultViewModel::openItemInAppMedia,
                                            onClosePreview = vaultViewModel::closePreviewAndWipeCache,
                                            onDecryptItemsForShare = vaultViewModel::decryptItemsForShare,
                                            onDownloadToUri = vaultViewModel::downloadItemToUri,
                                            onRenameItem = vaultViewModel::renameItem,
                                            onRestoreToUri = vaultViewModel::restoreItemToUri,
                                            onDeleteItem = vaultViewModel::deleteItem,
                                            onDeleteItems = vaultViewModel::deleteItems,
                                            onReadTextDocument = documentMediaRepository::readTextDocument,
                                            onOpenPdfDescriptor = documentMediaRepository::openPdfFileDescriptor,
                                            onCopyFeedback = { msg ->
                                                showMiniNotice(msg, false)
                                            }
                                        )
                                    }

                                    ProfileSubScreen.NONE -> {
                                        ProfileScreen(
                                            isActivePage = isActivePage,
                                            currentUserId = currentUserId,
                                            userDisplayName = friendsActionState.profile?.displayName?.takeIf { it.isNotBlank() }
                                                ?: userDisplayName,
                                            mailAccountName = userDisplayName,
                                            userEmail = userEmail,
                                            uniqueHandle = friendsActionState.profile?.handle,
                                            chatPublicKeyB64 = friendsActionState.profile?.chatPublicKey,
                                            avatarBase64 = friendsActionState.profile?.avatarBase64,
                                            isLoadingHandle = friendsActionState.isLoadingProfile,
                                            isUpdatingAvatar = friendsActionState.isUpdatingProfile,
                                            showOnlineStatus = friendsActionState.profile?.showOnlineStatus ?: true,
                                            selectedThemeMode = selectedThemeMode,
                                            selectedAccent = selectedAccent,
                                            appSettings = appSettings,
                                            callVideoResolution = callVideoResolution,
                                            communicationPreferences = communicationPreferences,
                                            calls = calls,
                                            friends = friends,
                                            presences = presences,
                                            vaultState = vaultState,
                                            blockedUsers = blockedUsers,
                                            onUpdateAppSettings = { transform ->
                                                val prev = appSettings
                                                val next = transform(prev)
                                                onUpdateAppSettings { next }
                                                if (next.dataSaverEnabled != prev.dataSaverEnabled) {
                                                    friendsViewModel.syncDataSaverPrefToServer(
                                                        dataSaverEnabled = next.dataSaverEnabled
                                                    )
                                                }
                                                if (
                                                    next.readReceiptsEnabled != prev.readReceiptsEnabled ||
                                                    next.vaultAutoLockTimeout != prev.vaultAutoLockTimeout
                                                ) {
                                                    friendsViewModel.syncAccountPreferencesToServer(
                                                        readReceiptsEnabled = next.readReceiptsEnabled,
                                                        vaultAutoLockTimeout = next.vaultAutoLockTimeout
                                                    )
                                                }
                                                if (
                                                    next.autoUpdateChecksEnabled != prev.autoUpdateChecksEnabled ||
                                                    next.wifiOnlyUpdatesEnabled != prev.wifiOnlyUpdatesEnabled
                                                ) {
                                                    com.example.update.AppUpdateManager.schedulePeriodicAutoUpdateCheck(
                                                        context = context,
                                                        enabled = next.autoUpdateChecksEnabled,
                                                        wifiOnly = next.wifiOnlyUpdatesEnabled
                                                    )
                                                }
                                            },
                                            onUpdateDisplayName = friendsViewModel::updateProfileDisplayName,
                                            onUpdateAvatar = friendsViewModel::updateProfileAvatar,
                                            onToggleShowOnlineStatus = friendsViewModel::updateShowOnlineStatus,
                                            onSelectThemeMode = onThemeModeChange,
                                            onSelectThemeAccent = { accent ->
                                                onAccentChange(accent)
                                                friendsViewModel.updateThemeAccent(accent)
                                            },
                                            onSelectCallVideoResolution = friendsViewModel::setCallVideoResolution,
                                            onUpdateCommunicationPreferences = friendsViewModel::updateCommunicationPreferences,
                                            onUnblockUser = friendsViewModel::unblockUser,
                                            onOpenStorageTab = { profileSubScreen = ProfileSubScreen.VAULT },
                                            onLockVaultNow = vaultViewModel::lockNow,
                                            onCopySuccess = { msg -> showMiniNotice(msg, false) },
                                            onResetAllSettings = {
                                                com.example.settings.AppSettingsStore.resetAllSettingsToDefaults(context)
                                                onThemeModeChange(AppThemeMode.SYSTEM)
                                                onAccentChange(AppThemeAccent.TEAL)
                                                friendsViewModel.updateThemeAccent(AppThemeAccent.TEAL)
                                                friendsViewModel.resetCallMediaSettingsToDefaults()
                                                friendsViewModel.syncAccountPreferencesToServer(
                                                    readReceiptsEnabled = true,
                                                    vaultAutoLockTimeout = com.example.settings.VaultAutoLockTimeout.ONE_MIN
                                                )
                                                com.example.update.AppUpdateManager.schedulePeriodicAutoUpdateCheck(
                                                    context = context,
                                                    enabled = true,
                                                    wifiOnly = false
                                                )
                                            },
                                            onChangeAccount = performChangeAccount,
                                            onScheduleDeleteAccount = performScheduleDeleteAccount,
                                            onSignOut = performSignOut,
                                            onRetryLoadProfile = friendsViewModel::ensureProfile,
                                            openAppUpdatesTrigger = pendingOpenAppUpdates,
                                            onConsumedOpenAppUpdates = onConsumedOpenAppUpdatesIntent,
                                            openAccountProfileTrigger = pendingOpenAccountProfile,
                                            onConsumedOpenAccountProfile = {
                                                pendingOpenAccountProfile = false
                                            },
                                            onExitAccountProfileOverride = accountProfileReturnDestination?.let { returnDest ->
                                                {
                                                    accountProfileReturnDestination = null
                                                    navigateToDestination(returnDest)
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                        }
                    }
                }
            }
        }

        // Single 5-second auto-dismissing mini notification pill (strictly one per action)
        AnimatedVisibility(
            visible = activeMiniNotice != null,
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(
                    start = 16.dp,
                    end = 16.dp,
                    bottom = if (!useNavRail && showChrome) 92.dp else 20.dp
                )
        ) {
            val notice = activeMiniNotice
            if (notice != null) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (notice.isError) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        MaterialTheme.colorScheme.inverseSurface
                    },
                    contentColor = if (notice.isError) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.inverseOnSurface
                    },
                    shadowElevation = 6.dp,
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (notice.isError) {
                            MaterialTheme.colorScheme.error.copy(alpha = 0.35f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
                        }
                    ),
                    modifier = Modifier
                        .widthIn(max = 420.dp)
                        .clickable { activeMiniNotice = null }
                        .testTag("mini_action_notification")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = if (notice.isError) {
                                Icons.Filled.ErrorOutline
                            } else {
                                Icons.Filled.CheckCircle
                            },
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = notice.message,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // Full-screen Real-Time WebRTC Incoming / Active Audio & Video Call Overlay (hidden when minimized)
        val expandedCall = activeOrIncomingCall
        if (expandedCall != null && !liveCallState.isMinimized) {
            val peerUid = if (expandedCall.calleeUid == currentUserId) expandedCall.callerUid else expandedCall.calleeUid
            val resolvedPeerName = friends.firstOrNull { it.friendUid == peerUid }
                ?.resolvedDisplayName(presences[peerUid])
                ?: presences[peerUid]?.displayName
            CallScreen(
                call = expandedCall,
                currentUserId = currentUserId,
                peerAvatarBase64 = presences[peerUid]?.avatarBase64,
                liveState = liveCallState,
                webRtcManager = activeWebRtcManager,
                onPermissionsUpdated = friendsViewModel::onCallPermissionsUpdated,
                onAccept = friendsViewModel::acceptCall,
                onDecline = friendsViewModel::declineCall,
                onEnd = friendsViewModel::endCall,
                onMinimize = friendsViewModel::minimizeCall,
                onToggleMute = friendsViewModel::toggleCallMute,
                onToggleSpeaker = friendsViewModel::toggleCallSpeaker,
                onToggleCamera = friendsViewModel::toggleCallCamera,
                onSwitchCamera = friendsViewModel::switchCallCamera,
                onToggleNoiseCancellation = friendsViewModel::toggleCallNoiseCancellation,
                onToggleRecording = friendsViewModel::toggleCallRecording,
                onCameraPermissionDenied = friendsViewModel::onCallCameraPermissionDenied,
                autoAnswerCall = pendingAutoAnswerCall,
                onAutoAnswerConsumed = onConsumedAutoAnswerCall,
                resolvedPeerName = resolvedPeerName,
                modifier = Modifier.fillMaxSize()
            )
        }
    }

    if (notificationsOpen) {
        NotificationsSheet(
            incomingRequests = incomingRequests,
            onAcceptRequest = friendsViewModel::acceptRequest,
            onRejectRequest = friendsViewModel::rejectRequest,
            onDismiss = { notificationsOpen = false }
        )
    }

    storageLimitPopup?.let { alert ->
        ServerStorageLimitDialog(
            alert = alert,
            onDismiss = friendsViewModel::dismissStorageLimitPopup
        )
    }
}
