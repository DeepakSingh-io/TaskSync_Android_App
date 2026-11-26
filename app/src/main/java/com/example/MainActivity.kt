package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.auth.CloudSyncAccountManager
import com.example.auth.signOut
import com.example.auth.switchGoogleAccount
import com.example.ui.assignedAlarmKey
import com.example.data.NetworkMonitor
import com.example.data.SyncedTask
import com.example.data.TaskSyncRepository
import com.example.friends.ChatCryptoManager
import com.example.friends.FriendRepository
import com.example.notifications.SocialNotificationHelper
import com.example.ui.AlarmsScreen
import com.example.ui.AppDestination
import com.example.ui.AuthScreen
import com.example.ui.CallScreen
import com.example.ui.FloatingOngoingCallBar
import com.example.ui.FriendsScreen
import com.example.ui.FriendsViewModel
import com.example.ui.NotificationsSheet
import com.example.ui.ProfileScreen
import com.example.ui.SyncCenterScreen
import com.example.ui.TaskEditorSheet
import com.example.ui.TaskSyncViewModel
import com.example.ui.TasksScreen
import com.example.ui.UiState
import com.example.ui.VaultScreen
import com.example.ui.VaultViewModel
import com.example.ui.theme.AppThemeAccent
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.TaskSyncTheme
import com.example.ui.theme.ThemePreferenceStore
import com.example.vault.SafVaultFileManager
import com.example.vault.VaultCloudConfigRepository
import com.example.vault.VaultCryptoManager
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

private enum class ProfileSubScreen {
    NONE,
    SYNC
}

class MainActivity : ComponentActivity() {
    private val pendingOpenChatFriendUid = MutableStateFlow<String?>(null)
    private val pendingOpenCallId = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleNotificationIntent(intent)
        setContent {
            val context = LocalContext.current
            var selectedThemeMode by remember {
                mutableStateOf(ThemePreferenceStore.loadThemeMode(context))
            }
            var selectedAccent by remember {
                mutableStateOf(ThemePreferenceStore.loadAccent(context))
            }
            val openChatUid by pendingOpenChatFriendUid.collectAsStateWithLifecycle()
            val openCallId by pendingOpenCallId.collectAsStateWithLifecycle()

            TaskSyncTheme(
                themeMode = selectedThemeMode,
                accent = selectedAccent
            ) {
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
                    pendingOpenChatFriendUid = openChatUid,
                    onConsumedOpenChatIntent = { pendingOpenChatFriendUid.value = null },
                    pendingOpenCallId = openCallId,
                    onConsumedOpenCallIntent = { pendingOpenCallId.value = null }
                )
            }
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
        }
    }
}

@Composable
fun AppContent(
    selectedThemeMode: AppThemeMode,
    onThemeModeChange: (AppThemeMode) -> Unit,
    selectedAccent: AppThemeAccent,
    onAccentChange: (AppThemeAccent) -> Unit,
    pendingOpenChatFriendUid: String?,
    onConsumedOpenChatIntent: () -> Unit,
    pendingOpenCallId: String?,
    onConsumedOpenCallIntent: () -> Unit
) {
    var currentUser by remember { mutableStateOf(Firebase.auth.currentUser) }
    var authStatusBanner by remember { mutableStateOf<String?>(null) }
    var authGracePopupMessage by remember { mutableStateOf<String?>(null) }
    val appScope = rememberCoroutineScope()

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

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
                pendingOpenChatFriendUid = pendingOpenChatFriendUid,
                onConsumedOpenChatIntent = onConsumedOpenChatIntent,
                pendingOpenCallId = pendingOpenCallId,
                onConsumedOpenCallIntent = onConsumedOpenCallIntent,
                onSetAuthBanner = { authStatusBanner = it },
                onSetAuthGracePopup = { authGracePopupMessage = it }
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
    pendingOpenChatFriendUid: String?,
    onConsumedOpenChatIntent: () -> Unit,
    pendingOpenCallId: String?,
    onConsumedOpenCallIntent: () -> Unit,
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
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    // Independent secondary FirebaseAuth strictly for Cloud Sync (Tasks & Projects).
    // When unset or matching main account, Cloud Sync uses the primary app account.
    val secondarySyncAuth = remember(context) { CloudSyncAccountManager.getSyncAuth(context) }
    var syncOverrideUser by remember(secondarySyncAuth) { mutableStateOf(secondarySyncAuth.currentUser) }
    DisposableEffect(secondarySyncAuth) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            syncOverrideUser = auth.currentUser
        }
        secondarySyncAuth.addAuthStateListener(listener)
        onDispose { secondarySyncAuth.removeAuthStateListener(listener) }
    }

    val isUsingSeparateSyncAccount = syncOverrideUser != null && syncOverrideUser?.uid != currentUserId
    val effectiveSyncUserId = if (isUsingSeparateSyncAccount) {
        syncOverrideUser!!.uid
    } else {
        currentUserId
    }
    val effectiveSyncDisplayName = if (isUsingSeparateSyncAccount) {
        syncOverrideUser?.displayName
    } else {
        userDisplayName
    }
    val effectiveSyncEmail = if (isUsingSeparateSyncAccount) {
        syncOverrideUser?.email
    } else {
        userEmail
    }

    val viewModel: TaskSyncViewModel = viewModel(
        key = "tasks_${effectiveSyncUserId}_${if (isUsingSeparateSyncAccount) "sep" else "main"}",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY]) {
                    "APPLICATION_KEY missing from CreationExtras"
                }
                val repo = if (isUsingSeparateSyncAccount) {
                    TaskSyncRepository(
                        db = CloudSyncAccountManager.getConfiguredSyncFirestore(app),
                        auth = CloudSyncAccountManager.getSyncAuth(app)
                    )
                } else {
                    TaskSyncRepository(
                        db = TaskSyncRepository.createConfiguredFirestore(app)
                    )
                }
                TaskSyncViewModel(
                    appContext = app,
                    repository = repo,
                    networkMonitor = NetworkMonitor(app),
                    currentUserId = effectiveSyncUserId
                )
            }
        }
    )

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
                    chatCrypto = ChatCryptoManager(app, currentUserId),
                    currentUserId = currentUserId,
                    displayNameHint = userDisplayName
                )
            }
        }
    )

    val tasksState by viewModel.tasksState.collectAsStateWithLifecycle()
    val projectsState by viewModel.projectsState.collectAsStateWithLifecycle()
    val syncStatus by viewModel.syncStatus.collectAsStateWithLifecycle()
    val armedTaskAlarmIds by viewModel.armedTaskAlarmIds.collectAsStateWithLifecycle()
    val isForceSyncing by viewModel.isForceSyncing.collectAsStateWithLifecycle()
    val syncLogs by viewModel.syncLogs.collectAsStateWithLifecycle()
    val selectedFilter by viewModel.selectedFilter.collectAsStateWithLifecycle()
    val selectedProjectId by viewModel.selectedProjectId.collectAsStateWithLifecycle()
    val searchQuery by viewModel.searchQuery.collectAsStateWithLifecycle()
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()

    val vaultState by vaultViewModel.uiState.collectAsStateWithLifecycle()
    val friendsActionState by friendsViewModel.actionState.collectAsStateWithLifecycle()
    val chatState by friendsViewModel.chatState.collectAsStateWithLifecycle()
    val friends by friendsViewModel.friends.collectAsStateWithLifecycle()
    val blockedUsers by friendsViewModel.blockedUsers.collectAsStateWithLifecycle()
    val accountExpiredDeleted by friendsViewModel.accountExpiredDeleted.collectAsStateWithLifecycle()
    val presences by friendsViewModel.presences.collectAsStateWithLifecycle()
    val chatSummaries by friendsViewModel.chatSummaries.collectAsStateWithLifecycle()
    val unreadFriendUids by friendsViewModel.unreadFriendUids.collectAsStateWithLifecycle()
    val unreadSendersCount by friendsViewModel.unreadSendersCount.collectAsStateWithLifecycle()
    val incomingRequests by friendsViewModel.incomingRequests.collectAsStateWithLifecycle()
    val outgoingRequests by friendsViewModel.outgoingRequests.collectAsStateWithLifecycle()
    val sharedItems by friendsViewModel.sharedItems.collectAsStateWithLifecycle()
    val outgoingSharedItems by friendsViewModel.outgoingSharedItems.collectAsStateWithLifecycle()
    val statuses by friendsViewModel.statuses.collectAsStateWithLifecycle()
    val seenStatusIds by friendsViewModel.seenStatusIds.collectAsStateWithLifecycle()
    val myStatusInteractions by friendsViewModel.myStatusInteractions.collectAsStateWithLifecycle()
    val likedFriendStatusIds by friendsViewModel.likedFriendStatusIds.collectAsStateWithLifecycle()
    val calls by friendsViewModel.calls.collectAsStateWithLifecycle()
    val callRecordings by friendsViewModel.callRecordings.collectAsStateWithLifecycle()
    val activeOrIncomingCall by friendsViewModel.activeOrIncomingCall.collectAsStateWithLifecycle()
    val liveCallState by friendsViewModel.liveCallState.collectAsStateWithLifecycle()
    val activeWebRtcManager by friendsViewModel.activeWebRtcManager.collectAsStateWithLifecycle()
    val callVideoResolution by friendsViewModel.callVideoResolution.collectAsStateWithLifecycle()

    LaunchedEffect(accountExpiredDeleted) {
        if (accountExpiredDeleted) {
            vaultViewModel.lockNow()
            CloudSyncAccountManager.resetToPrimaryAppAccount(context)
            onSetAuthBanner("Your account was permanently deleted after the 7-day grace period.")
            signOut(
                credentialManager = credentialManager,
                scope = appScope
            )
        }
    }

    // Automatically cancel local alarm if an assigned alarm task was deleted for everyone
    LaunchedEffect(sharedItems) {
        var canceledAny = false
        sharedItems.forEach { item ->
            if (item.deletedForEveryone && assignedAlarmKey(item.id) in armedTaskAlarmIds) {
                viewModel.cancelAssignedAlarm(item.id, item.title, silent = true)
                canceledAny = true
            }
        }
        if (canceledAny) {
            viewModel.refreshArmedAlarms()
        }
    }

    // Sync UI accent theme when cloud profile loads
    LaunchedEffect(friendsActionState.profile?.themeAccent) {
        val cloudAccentKey = friendsActionState.profile?.themeAccent
        if (!cloudAccentKey.isNullOrBlank()) {
            val cloudAccent = AppThemeAccent.fromKey(cloudAccentKey)
            if (cloudAccent != selectedAccent) {
                onAccentChange(cloudAccent)
            }
        }
    }

    // Expand ongoing call when returning from ongoing/incoming call notification
    LaunchedEffect(pendingOpenCallId) {
        if (!pendingOpenCallId.isNullOrBlank()) {
            friendsViewModel.expandCall()
            onConsumedOpenCallIntent()
        }
    }

    var currentDestination by remember { mutableStateOf(AppDestination.TASKS) }
    var profileSubScreen by remember { mutableStateOf(ProfileSubScreen.NONE) }
    var notificationsOpen by remember { mutableStateOf(false) }
    var editorOpen by remember { mutableStateOf(false) }
    var editingTask by remember { mutableStateOf<SyncedTask?>(null) }

    // Open specific friend's chat if launched from a chat notification tap
    LaunchedEffect(pendingOpenChatFriendUid, friends) {
        val targetUid = pendingOpenChatFriendUid
        if (!targetUid.isNullOrBlank() && friends.isNotEmpty()) {
            val match = friends.firstOrNull { it.friendUid == targetUid }
            if (match != null) {
                currentDestination = AppDestination.FRIENDS
                profileSubScreen = ProfileSubScreen.NONE
                friendsViewModel.openEncryptedChat(match)
                onConsumedOpenChatIntent()
            }
        }
    }

    val notificationCount = incomingRequests.size

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(snackbarMessage) {
        snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeSnackbar()
        }
    }

    LaunchedEffect(friendsActionState.message, friendsActionState.error, currentDestination) {
        if (currentDestination != AppDestination.FRIENDS) {
            val notice = friendsActionState.error ?: friendsActionState.message
            if (!notice.isNullOrBlank()) {
                snackbarHostState.showSnackbar(notice)
                friendsViewModel.clearNotices()
            }
        }
    }

    val openSyncInProfile: () -> Unit = {
        currentDestination = AppDestination.PROFILE
        profileSubScreen = ProfileSubScreen.SYNC
    }

    val performSignOut: () -> Unit = {
        vaultViewModel.lockNow()
        CloudSyncAccountManager.resetToPrimaryAppAccount(context)
        appScope.launch {
            friendsViewModel.setPresenceOfflineBeforeSignOut()
            signOut(
                credentialManager = credentialManager,
                scope = appScope
            )
        }
    }

    val performScheduleDeleteAccount: () -> Unit = {
        vaultViewModel.lockNow()
        CloudSyncAccountManager.resetToPrimaryAppAccount(context)
        appScope.launch {
            friendsViewModel.scheduleAccountDeletion()
                .onSuccess {
                    friendsViewModel.setPresenceOfflineBeforeSignOut()
                    onSetAuthBanner("Account scheduled for deletion in 7 days. Sign in within 7 days to cancel.")
                    onSetAuthGracePopup(
                        "Your account has been scheduled for deletion.\n\n" +
                            "Login Grace Period: You have 7 days to change your mind. If you log in again within 7 days, deletion will be cancelled automatically and your account will be restored. After 7 days without signing in, your account and all data will be permanently deleted."
                    )
                    signOut(
                        credentialManager = credentialManager,
                        scope = appScope
                    )
                }
                .onFailure { err ->
                    snackbarHostState.showSnackbar(
                        err.localizedMessage ?: "Couldn't schedule account deletion"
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
                friendsViewModel.setPresenceOfflineBeforeSignOut()
            },
            onSwitchSuccess = { switchedEmail ->
                val label = switchedEmail?.takeIf { it.isNotBlank() } ?: "new Google account"
                scope.launch { snackbarHostState.showSnackbar("Switched account to $label") }
            },
            onSwitchError = { err ->
                scope.launch { snackbarHostState.showSnackbar(err) }
            }
        )
    }

    val performChangeSyncAccount: () -> Unit = {
        CloudSyncAccountManager.switchCloudSyncAccount(
            context = context,
            credentialManager = credentialManager,
            scope = appScope,
            onSwitchSuccess = { switchedEmail, matchedMain ->
                val label = switchedEmail?.takeIf { it.isNotBlank() } ?: "Google account"
                val msg = if (matchedMain) {
                    "Cloud Sync is now using your main app account ($label)"
                } else {
                    "Cloud Sync switched to $label (Profile & Chats unchanged)"
                }
                scope.launch { snackbarHostState.showSnackbar(msg) }
            },
            onSwitchError = { err ->
                scope.launch { snackbarHostState.showSnackbar(err) }
            }
        )
    }

    val performResetSyncToAppAccount: () -> Unit = {
        CloudSyncAccountManager.resetToPrimaryAppAccount(context)
        scope.launch {
            snackbarHostState.showSnackbar("Cloud Sync reverted to main app account")
        }
    }

    BackHandler(
        enabled = profileSubScreen == ProfileSubScreen.NONE &&
            chatState.friend == null &&
            currentDestination != AppDestination.TASKS
    ) {
        currentDestination = AppDestination.TASKS
    }

    val navItems = listOf(
        Triple(
            AppDestination.TASKS,
            stringResource(R.string.nav_tasks),
            Pair(Icons.Filled.TaskAlt, Icons.Outlined.TaskAlt)
        ),
        Triple(
            AppDestination.ALARMS,
            stringResource(R.string.nav_alarms),
            Pair(Icons.Filled.Alarm, Icons.Outlined.Alarm)
        ),
        Triple(
            AppDestination.FRIENDS,
            stringResource(R.string.nav_friends),
            Pair(Icons.AutoMirrored.Filled.Chat, Icons.AutoMirrored.Outlined.Chat)
        ),
        Triple(
            AppDestination.STORAGE,
            stringResource(R.string.nav_storage),
            Pair(Icons.Filled.Memory, Icons.Outlined.Memory)
        ),
        Triple(
            AppDestination.PROFILE,
            stringResource(R.string.nav_profile),
            Pair(Icons.Filled.Settings, Icons.Outlined.Settings)
        )
    )

    val isFullScreenCallVisible = activeOrIncomingCall != null && !liveCallState.isMinimized
    val showChrome = chatState.friend == null &&
        !isFullScreenCallVisible &&
        !(currentDestination == AppDestination.PROFILE && profileSubScreen != ProfileSubScreen.NONE)

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.systemBars,
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useNavRail && showChrome) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                        navItems.forEach { (destination, label, icons) ->
                            val selected = currentDestination == destination
                            val badgeCount = when (destination) {
                                AppDestination.FRIENDS -> unreadSendersCount + notificationCount
                                AppDestination.PROFILE -> syncStatus.totalPendingCount
                                else -> 0
                            }
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    profileSubScreen = ProfileSubScreen.NONE
                                    currentDestination = destination
                                },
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
                            val selected = currentDestination == destination
                            val badgeCount = when (destination) {
                                AppDestination.FRIENDS -> unreadSendersCount + notificationCount
                                AppDestination.PROFILE -> syncStatus.totalPendingCount
                                else -> 0
                            }
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    profileSubScreen = ProfileSubScreen.NONE
                                    currentDestination = destination
                                },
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
                        when (currentDestination) {
                        AppDestination.TASKS -> {
                            TasksScreen(
                                currentUserId = currentUserId,
                                tasksState = tasksState,
                                projectsState = projectsState,
                                syncStatus = syncStatus,
                                armedTaskAlarmIds = armedTaskAlarmIds,
                                selectedFilter = selectedFilter,
                                selectedProjectId = selectedProjectId,
                                searchQuery = searchQuery,
                                friends = friends,
                                presences = presences,
                                incomingSharedItems = sharedItems,
                                outgoingSharedItems = outgoingSharedItems,
                                onSelectFilter = viewModel::selectFilter,
                                onSelectProjectFilter = viewModel::selectProjectFilter,
                                onClearProjectFilter = { viewModel.selectProjectFilter(null) },
                                onSearchQueryChange = viewModel::updateSearchQuery,
                                onClearAllFilters = viewModel::clearAllFilters,
                                onToggleTask = { synced ->
                                    viewModel.toggleTaskCompletion(
                                        taskId = synced.task.id,
                                        title = synced.task.title,
                                        newCompleted = !synced.task.completed
                                    )
                                },
                                onOpenTaskEditor = { task ->
                                    editingTask = task
                                    editorOpen = true
                                },
                                onDeleteTasks = { tasksToRemove ->
                                    tasksToRemove.forEach { target ->
                                        viewModel.deleteTask(target.task.id, target.task.title)
                                    }
                                },
                                onShareTasksToChats = { chosenFriends, sharedTasks ->
                                    chosenFriends.forEach { friend ->
                                        sharedTasks.forEach { syncedTask ->
                                            val task = syncedTask.task
                                            val isAlarm = task.id in armedTaskAlarmIds && task.dueDateMillis != null
                                            friendsViewModel.assignTaskToFriend(
                                                friend = friend,
                                                title = task.title,
                                                notes = task.description,
                                                priority = task.priorityEnum,
                                                taskKind = if (isAlarm) {
                                                    com.example.friends.AssignedTaskKind.ALARM
                                                } else {
                                                    com.example.friends.AssignedTaskKind.NORMAL
                                                },
                                                alarmTimeMillis = task.dueDateMillis
                                            )
                                        }
                                    }
                                },
                                onCreateProject = viewModel::createProject,
                                onUpdateProject = viewModel::updateProject,
                                onDeleteProject = viewModel::deleteProject,
                                onSaveAssignedTaskToMyTasks = { item ->
                                    viewModel.createTask(
                                        title = item.title,
                                        description = "Assigned by ${item.senderName} (${item.senderHandle})\n${item.notes}".trim(),
                                        priority = item.priorityEnum,
                                        projectId = "",
                                        dueDateMillis = item.alarmTimeMillis?.takeIf { it > 0L },
                                        tags = listOf("assigned"),
                                        checklist = emptyList(),
                                        ringAlarm = false
                                    )
                                },
                                onDeleteAssignedForMe = { item ->
                                    friendsViewModel.deleteAssignedTaskForMe(item)
                                    viewModel.refreshArmedAlarms()
                                },
                                onDeleteAssignedForEveryone = { item ->
                                    friendsViewModel.deleteAssignedTaskForEveryone(item)
                                    viewModel.refreshArmedAlarms()
                                },
                                onOpenSyncCenter = openSyncInProfile,
                                onToggleManualOffline = viewModel::setManualOfflineMode,
                                notificationCount = notificationCount,
                                onOpenNotifications = { notificationsOpen = true }
                            )
                        }

                        AppDestination.ALARMS -> {
                            AlarmsScreen(
                                currentUserId = currentUserId,
                                tasksState = tasksState,
                                armedTaskAlarmIds = armedTaskAlarmIds,
                                friends = friends,
                                presences = presences,
                                incomingSharedItems = sharedItems,
                                outgoingSharedItems = outgoingSharedItems,
                                notificationCount = notificationCount,
                                onOpenNotifications = { notificationsOpen = true },
                                onOpenTaskEditor = { task ->
                                    editingTask = task
                                    editorOpen = true
                                },
                                onCancelTaskAlarm = viewModel::cancelTaskAlarm,
                                onArmAssignedAlarm = { item, peerName ->
                                    val triggerMs = item.alarmTimeMillis ?: 0L
                                    viewModel.armAssignedAlarm(
                                        shareId = item.id,
                                        title = item.title,
                                        senderName = peerName,
                                        triggerAtMillis = triggerMs
                                    )
                                },
                                onCancelAssignedAlarm = { item ->
                                    viewModel.cancelAssignedAlarm(item.id, item.title)
                                },
                                onSaveAssignedAlarmAsTask = { item ->
                                    val triggerMs = item.alarmTimeMillis?.takeIf { it > 0L }
                                    viewModel.createTask(
                                        title = item.title,
                                        description = "Alarm task from ${item.senderName} (${item.senderHandle})\n${item.notes}".trim(),
                                        priority = item.priorityEnum,
                                        projectId = "",
                                        dueDateMillis = triggerMs,
                                        tags = listOf("assigned", "alarm"),
                                        checklist = emptyList(),
                                        ringAlarm = triggerMs != null && triggerMs > System.currentTimeMillis()
                                    )
                                },
                                onDeleteAssignedForMe = { item ->
                                    friendsViewModel.deleteAssignedTaskForMe(item)
                                    viewModel.refreshArmedAlarms()
                                },
                                onDeleteAssignedForEveryone = { item ->
                                    friendsViewModel.deleteAssignedTaskForEveryone(item)
                                    viewModel.refreshArmedAlarms()
                                },
                                onScheduleFeedback = { msg ->
                                    scope.launch { snackbarHostState.showSnackbar(msg) }
                                }
                            )
                        }

                        AppDestination.FRIENDS -> {
                            FriendsScreen(
                                currentUserId = currentUserId,
                                myDisplayName = friendsActionState.profile?.displayName?.takeIf { it.isNotBlank() }
                                    ?: userDisplayName?.takeIf { it.isNotBlank() }
                                    ?: "Me",
                                actionState = friendsActionState,
                                chatState = chatState,
                                friends = friends,
                                presences = presences,
                                chatSummaries = chatSummaries,
                                unreadFriendUids = unreadFriendUids,
                                unreadSendersCount = unreadSendersCount,
                                statuses = statuses,
                                seenStatusIds = seenStatusIds,
                                myStatusInteractions = myStatusInteractions,
                                likedFriendStatusIds = likedFriendStatusIds,
                                calls = calls,
                                callRecordings = callRecordings,
                                notificationCount = notificationCount,
                                onOpenNotifications = { notificationsOpen = true },
                                onSearchQueryChange = friendsViewModel::updateSearchQuery,
                                onSearchById = friendsViewModel::searchByUniqueId,
                                onSendRequest = friendsViewModel::sendRequest,
                                onRemoveFriends = friendsViewModel::removeFriends,
                                onBlockFriends = friendsViewModel::blockFriends,
                                onRenameFriend = friendsViewModel::renameFriend,
                                onClearFriendNickname = friendsViewModel::clearFriendNickname,
                                onOpenEncryptedChat = friendsViewModel::openEncryptedChat,
                                onCloseEncryptedChat = friendsViewModel::closeEncryptedChat,
                                onSendEncryptedMessage = friendsViewModel::sendEncryptedMessage,
                                onSendMediaAttachment = friendsViewModel::sendMediaAttachment,
                                onSendVoiceNote = { payload ->
                                    friendsViewModel.sendPreparedAudioAttachment(payload)
                                },
                                onDecryptAttachmentFile = friendsViewModel::decryptAttachmentToFile,
                                onUpdateChatPassphrase = friendsViewModel::updateChatPassphrase,
                                onDeleteChatMessagesForMe = friendsViewModel::deleteMessagesForMe,
                                onDeleteChatMessagesForEveryone = friendsViewModel::deleteMessagesForEveryone,
                                onPostMediaStatus = friendsViewModel::postMediaStatus,
                                onLoadStatusMediaFile = friendsViewModel::loadStatusMediaFile,
                                onDeleteStatus = friendsViewModel::deleteStatus,
                                onMarkStatusViewed = friendsViewModel::markStatusViewed,
                                onToggleStatusLike = friendsViewModel::toggleStatusLike,
                                onStartAudioCall = friendsViewModel::startAudioCall,
                                onStartVideoCall = friendsViewModel::startVideoCall,
                                onDeleteCallRecords = friendsViewModel::deleteCallRecords,
                                onDeleteCallRecordings = friendsViewModel::deleteCallRecordings,
                                onExportCallRecording = friendsViewModel::exportCallRecording
                            )
                        }

                        AppDestination.STORAGE -> {
                            VaultScreen(
                                uiState = vaultState,
                                onBack = null,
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
                                onDecryptForPreview = vaultViewModel::decryptForPreview,
                                onClosePreview = vaultViewModel::closePreviewAndWipeCache,
                                onRestoreToUri = vaultViewModel::restoreItemToUri,
                                onDeleteItem = vaultViewModel::deleteItem,
                                onCopyFeedback = { msg ->
                                    scope.launch { snackbarHostState.showSnackbar(msg) }
                                }
                            )
                        }

                        AppDestination.PROFILE -> {
                            when (profileSubScreen) {
                                ProfileSubScreen.SYNC -> {
                                    SyncCenterScreen(
                                        syncStatus = syncStatus,
                                        isForceSyncing = isForceSyncing,
                                        tasksState = tasksState,
                                        projectsState = projectsState,
                                        syncLogs = syncLogs,
                                        syncDisplayName = effectiveSyncDisplayName,
                                        syncEmail = effectiveSyncEmail,
                                        primaryAppEmail = userEmail,
                                        isUsingSeparateSyncAccount = isUsingSeparateSyncAccount,
                                        onToggleManualOffline = viewModel::setManualOfflineMode,
                                        onForceSyncNow = viewModel::forceSyncNow,
                                        onChangeSyncAccount = performChangeSyncAccount,
                                        onResetSyncToAppAccount = performResetSyncToAppAccount,
                                        onBack = { profileSubScreen = ProfileSubScreen.NONE }
                                    )
                                }

                                ProfileSubScreen.NONE -> {
                                    ProfileScreen(
                                        userDisplayName = friendsActionState.profile?.displayName?.takeIf { it.isNotBlank() }
                                            ?: userDisplayName,
                                        mailAccountName = userDisplayName,
                                        userEmail = userEmail,
                                        uniqueHandle = friendsActionState.profile?.handle,
                                        avatarBase64 = friendsActionState.profile?.avatarBase64,
                                        isLoadingHandle = friendsActionState.isLoadingProfile,
                                        isUpdatingAvatar = friendsActionState.isUpdatingProfile,
                                        showOnlineStatus = friendsActionState.profile?.showOnlineStatus ?: true,
                                        selectedThemeMode = selectedThemeMode,
                                        selectedAccent = selectedAccent,
                                        callVideoResolution = callVideoResolution,
                                        syncStatus = syncStatus,
                                        blockedUsers = blockedUsers,
                                        onUpdateDisplayName = friendsViewModel::updateProfileDisplayName,
                                        onUpdateAvatar = friendsViewModel::updateProfileAvatar,
                                        onToggleShowOnlineStatus = friendsViewModel::updateShowOnlineStatus,
                                        onSelectThemeMode = onThemeModeChange,
                                        onSelectThemeAccent = { accent ->
                                            onAccentChange(accent)
                                            friendsViewModel.updateThemeAccent(accent)
                                        },
                                        onSelectCallVideoResolution = friendsViewModel::setCallVideoResolution,
                                        onUnblockUser = friendsViewModel::unblockUser,
                                        onOpenSyncCenter = { profileSubScreen = ProfileSubScreen.SYNC },
                                        onCopySuccess = { msg ->
                                            scope.launch { snackbarHostState.showSnackbar(msg) }
                                        },
                                        onChangeAccount = performChangeAccount,
                                        onScheduleDeleteAccount = performScheduleDeleteAccount,
                                        onSignOut = performSignOut
                                    )
                                }
                            }
                        }
                    }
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

    if (editorOpen) {
        val projects = (projectsState as? UiState.Success)?.data?.map { it.project }.orEmpty()
        TaskEditorSheet(
            editingTask = editingTask,
            projects = projects,
            defaultProjectId = selectedProjectId,
            isOffline = !syncStatus.isEffectivelyOnline,
            onDismiss = {
                editorOpen = false
                editingTask = null
            },
            onSave = { title, description, completed, priority, projectId, dueDateMillis, tags, checklist, ringAlarm ->
                val current = editingTask?.task
                if (current == null) {
                    viewModel.createTask(
                        title = title,
                        description = description,
                        priority = priority,
                        projectId = projectId,
                        dueDateMillis = dueDateMillis,
                        tags = tags,
                        checklist = checklist,
                        ringAlarm = ringAlarm
                    )
                } else {
                    viewModel.updateTask(
                        taskId = current.id,
                        title = title,
                        description = description,
                        completed = completed,
                        priority = priority,
                        projectId = projectId,
                        dueDateMillis = dueDateMillis,
                        tags = tags,
                        checklist = checklist,
                        ringAlarm = ringAlarm
                    )
                }
                editorOpen = false
                editingTask = null
            }
        )
    }
}
