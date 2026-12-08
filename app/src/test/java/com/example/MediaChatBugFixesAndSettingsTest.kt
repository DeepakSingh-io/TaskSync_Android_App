package com.example

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.auth.LogoutCleanupStore
import com.example.friends.CallSettingsStore
import com.example.friends.CommunicationPreferences
import com.example.friends.MediaAttachmentHelper
import com.example.friends.MediaShareQuality
import com.example.notifications.IncomingCallActionReceiver
import com.example.notifications.MediaChatMessagingService
import com.example.notifications.NotificationPreferences
import com.example.notifications.NotificationSettingsStore
import com.example.notifications.PushRoutingStateStore
import com.example.notifications.SocialNotificationHelper
import com.example.settings.AppSettingsStore
import com.example.settings.MediaDisplayResolution
import com.example.settings.ProfileVisibility
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MediaChatBugFixesAndSettingsTest {

    private lateinit var context: Application
    private lateinit var notificationManager: NotificationManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        // Grant POST_NOTIFICATIONS in Robolectric so SocialNotificationHelper posts notifications
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        // Reset shared prefs between tests
        listOf(
            "mediachat_logout_cleanup",
            "mediachat_push_routing_state",
            "task_sync_notification_settings",
            "task_sync_call_settings",
            "tasksync_app_settings_v2"
        ).forEach { name ->
            context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        }
        PushRoutingStateStore.foregroundActiveChatId = null
        PushRoutingStateStore.isAppUiInForeground = false
        notificationManager.cancelAll()
    }

    @Test
    fun offlineLogoutCleanupStore_marksAndClearsWithoutStoringPii() {
        assertFalse(LogoutCleanupStore.isCleanupPending(context))

        LogoutCleanupStore.markPendingCleanup(context, timestampMillis = 1_700_000_000_000L)
        assertTrue(LogoutCleanupStore.isCleanupPending(context))

        val prefs = context.getSharedPreferences("mediachat_logout_cleanup", Context.MODE_PRIVATE)
        assertEquals(setOf("pending_fcm_token_reset", "last_logout_timestamp"), prefs.all.keys)

        LogoutCleanupStore.clearPendingCleanup(context)
        assertFalse(LogoutCleanupStore.isCleanupPending(context))
    }

    @Test
    fun logout_clearsPushRoutingSessionStateAndBlocksSubsequentNotifications() {
        PushRoutingStateStore.setActiveSignedInUid(context, "user_a")
        PushRoutingStateStore.isAppUiInForeground = true
        PushRoutingStateStore.foregroundActiveChatId = "user_a_user_b"

        PushRoutingStateStore.clearSessionRoutingStateOnLogout(context)

        assertNull(PushRoutingStateStore.getActiveSignedInUid(context))
        assertFalse(PushRoutingStateStore.isAppUiInForeground)
        assertNull(PushRoutingStateStore.foregroundActiveChatId)

        val result = MediaChatMessagingService.handleIncomingFcmData(
            context = context,
            data = mapOf(
                "type" to MediaChatMessagingService.TYPE_CHAT_MESSAGE,
                "recipientUid" to "user_a",
                "senderUid" to "user_b",
                "senderName" to "Alex",
                "messageId" to "msg_after_logout",
                "preview" to "Should never show"
            ),
            nowMillis = 1_700_000_000_000L,
            signedInUidOverride = null
        )
        assertEquals("IGNORED_SIGNED_OUT", result)
        assertEquals(0, shadowOf(notificationManager).allNotifications.size)
    }

    @Test
    fun chatPushNotification_deliversOnce_deduplicates_andRespectsPreviewSetting() {
        PushRoutingStateStore.setActiveSignedInUid(context, "user_me")
        NotificationSettingsStore.save(
            context,
            NotificationPreferences(chatMessageAlerts = true, showMessagePreview = true)
        )

        val payload = mapOf(
            "type" to MediaChatMessagingService.TYPE_CHAT_MESSAGE,
            "recipientUid" to "user_me",
            "senderUid" to "friend_1",
            "senderName" to "Priya",
            "chatId" to "friend_1_user_me",
            "messageId" to "msg_001",
            "messageType" to "TEXT",
            "preview" to "See you at 6pm",
            "timestampMillis" to "1700000010000"
        )

        val first = MediaChatMessagingService.handleIncomingFcmData(
            context = context,
            data = payload,
            nowMillis = 1_700_000_010_000L,
            signedInUidOverride = "user_me"
        )
        assertEquals("NOTIFIED_CHAT", first)

        val notifications = shadowOf(notificationManager).allNotifications
        assertEquals(1, notifications.size)
        val notif = notifications.first()
        assertEquals("Priya", notif.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertEquals("See you at 6pm", notif.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())

        // Duplicate delivery of the exact same messageId must be suppressed
        val duplicate = MediaChatMessagingService.handleIncomingFcmData(
            context = context,
            data = payload,
            nowMillis = 1_700_000_011_000L,
            signedInUidOverride = "user_me"
        )
        assertEquals("IGNORED_DUPLICATE_MESSAGE", duplicate)

        // When previews are disabled, private content must be hidden
        NotificationSettingsStore.save(
            context,
            NotificationPreferences(chatMessageAlerts = true, showMessagePreview = false)
        )
        notificationManager.cancelAll()
        val hiddenResult = MediaChatMessagingService.handleIncomingFcmData(
            context = context,
            data = payload + mapOf("messageId" to "msg_002", "timestampMillis" to "1700000020000"),
            nowMillis = 1_700_000_020_000L,
            signedInUidOverride = "user_me"
        )
        assertEquals("NOTIFIED_CHAT", hiddenResult)
        val hiddenNotif = shadowOf(notificationManager).allNotifications.first()
        assertEquals("New encrypted message", hiddenNotif.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString())
    }

    @Test
    fun chatPushNotification_suppressesBlockedSender_wrongRecipient_andOpenForegroundChat() {
        PushRoutingStateStore.setActiveSignedInUid(context, "user_me")
        PushRoutingStateStore.updateBlockedUids(context, "user_me", setOf("blocked_uid"))

        val blocked = MediaChatMessagingService.handleIncomingFcmData(
            context = context,
            data = mapOf(
                "type" to MediaChatMessagingService.TYPE_CHAT_MESSAGE,
                "recipientUid" to "user_me",
                "senderUid" to "blocked_uid",
                "messageId" to "msg_blocked"
            ),
            signedInUidOverride = "user_me"
        )
        assertEquals("IGNORED_BLOCKED_SENDER", blocked)

        val wrongRecipient = MediaChatMessagingService.handleIncomingFcmData(
            context = context,
            data = mapOf(
                "type" to MediaChatMessagingService.TYPE_CHAT_MESSAGE,
                "recipientUid" to "someone_else",
                "senderUid" to "friend_1",
                "messageId" to "msg_other"
            ),
            signedInUidOverride = "user_me"
        )
        assertEquals("IGNORED_WRONG_RECIPIENT", wrongRecipient)

        PushRoutingStateStore.isAppUiInForeground = true
        PushRoutingStateStore.foregroundActiveChatId = "friend_1_user_me"
        val activeOpenChat = MediaChatMessagingService.handleIncomingFcmData(
            context = context,
            data = mapOf(
                "type" to MediaChatMessagingService.TYPE_CHAT_MESSAGE,
                "recipientUid" to "user_me",
                "senderUid" to "friend_1",
                "chatId" to "friend_1_user_me",
                "messageId" to "msg_open"
            ),
            signedInUidOverride = "user_me"
        )
        assertEquals("SUPPRESSED_OPEN_CHAT", activeOpenChat)
    }

    @Test
    fun incomingCallPush_deduplicates_handlesSilenceUnknown_staleMissed_andCancellation() {
        val now = 1_700_000_100_000L
        PushRoutingStateStore.setActiveSignedInUid(context, "user_me")
        PushRoutingStateStore.updateFriendUids(context, "user_me", setOf("friend_caller"))
        NotificationSettingsStore.save(context, NotificationPreferences(incomingCallAlerts = true))
        CallSettingsStore.saveCommunicationPreferences(
            context,
            CommunicationPreferences(allowIncomingCalls = true, silenceUnknownCallers = true)
        )

        // 1. Fresh incoming call from known friend
        val friendCall = MediaChatMessagingService.handleIncomingFcmData(
            context = context,
            data = mapOf(
                "type" to MediaChatMessagingService.TYPE_INCOMING_CALL,
                "calleeUid" to "user_me",
                "callId" to "call_101",
                "callerUid" to "friend_caller",
                "callerName" to "Sam",
                "callType" to "VIDEO",
                "createdAtMillis" to (now - 3_000L).toString()
            ),
            nowMillis = now,
            signedInUidOverride = "user_me"
        )
        assertEquals("NOTIFIED_CALL", friendCall)

        // 2. Duplicate callId is suppressed
        val dupCall = MediaChatMessagingService.handleIncomingFcmData(
            context = context,
            data = mapOf(
                "type" to MediaChatMessagingService.TYPE_INCOMING_CALL,
                "calleeUid" to "user_me",
                "callId" to "call_101",
                "callerUid" to "friend_caller",
                "callerName" to "Sam",
                "callType" to "VIDEO",
                "createdAtMillis" to (now - 2_000L).toString()
            ),
            nowMillis = now + 1_000L,
            signedInUidOverride = "user_me"
        )
        assertEquals("IGNORED_DUPLICATE_CALL", dupCall)

        // 3. Unknown caller is silenced when silenceUnknownCallers is enabled
        val unknownCall = MediaChatMessagingService.handleIncomingFcmData(
            context = context,
            data = mapOf(
                "type" to MediaChatMessagingService.TYPE_INCOMING_CALL,
                "calleeUid" to "user_me",
                "callId" to "call_unknown_102",
                "callerUid" to "stranger_99",
                "callerName" to "Unknown",
                "callType" to "AUDIO",
                "createdAtMillis" to (now - 1_000L).toString()
            ),
            nowMillis = now,
            signedInUidOverride = "user_me"
        )
        assertEquals("NOTIFIED_CALL_SILENCED_UNKNOWN", unknownCall)

        // 4. Stale call (> 50s old) posts Missed Call instead of ringing
        notificationManager.cancelAll()
        val staleCall = MediaChatMessagingService.handleIncomingFcmData(
            context = context,
            data = mapOf(
                "type" to MediaChatMessagingService.TYPE_INCOMING_CALL,
                "calleeUid" to "user_me",
                "callId" to "call_stale_103",
                "callerUid" to "friend_caller",
                "callerName" to "Sam",
                "callType" to "AUDIO",
                "createdAtMillis" to (now - 75_000L).toString()
            ),
            nowMillis = now,
            signedInUidOverride = "user_me"
        )
        assertEquals("STALE_CALL_MISSED", staleCall)
        assertTrue(PushRoutingStateStore.isCallTerminated(context, "call_stale_103", now))
        val missedNotif = shadowOf(notificationManager).getNotification(
            SocialNotificationHelper.missedCallNotificationId("call_stale_103")
        )
        assertNotNull(missedNotif)

        // 5. CALL_CANCELLED marks call terminated and posts a deduplicated Missed Call notification
        notificationManager.cancelAll()
        val cancelled = MediaChatMessagingService.handleIncomingFcmData(
            context = context,
            data = mapOf(
                "type" to MediaChatMessagingService.TYPE_CALL_CANCELLED,
                "calleeUid" to "user_me",
                "callId" to "call_101",
                "callerUid" to "friend_caller",
                "callerName" to "Sam",
                "callType" to "VIDEO"
            ),
            nowMillis = now + 5_000L,
            signedInUidOverride = "user_me"
        )
        assertEquals("HANDLED_MISSED_CALL", cancelled)
        assertTrue(PushRoutingStateStore.isCallTerminated(context, "call_101"))
        assertNotNull(
            shadowOf(notificationManager).getNotification(
                SocialNotificationHelper.missedCallNotificationId("call_101")
            )
        )
    }

    @Test
    fun incomingCallActionReceiver_cancelMarksCallTerminatedAndClearsNotification() {
        val callId = "call_action_500"
        SocialNotificationHelper.showIncomingCallNotification(
            context = context,
            callId = callId,
            callerUid = "caller_5",
            callerName = "Jordan",
            callType = com.example.friends.CallType.AUDIO
        )
        assertNotNull(shadowOf(notificationManager).getNotification(SocialNotificationHelper.callNotificationId(callId)))

        val receiver = IncomingCallActionReceiver()
        val cancelIntent = Intent(IncomingCallActionReceiver.ACTION_CANCEL_CALL).apply {
            putExtra(SocialNotificationHelper.EXTRA_OPEN_CALL_ID, callId)
        }
        receiver.onReceive(context, cancelIntent)

        assertTrue(PushRoutingStateStore.isCallTerminated(context, callId))
        assertNull(shadowOf(notificationManager).getNotification(SocialNotificationHelper.callNotificationId(callId)))
    }

    @Test
    fun notificationAndCallAndAppSettings_persistReorganizedFieldsCleanly() {
        val prefsBoth = NotificationPreferences(chatMessageAlerts = true, incomingCallAlerts = true)
        assertEquals(2, prefsBoth.activeCategoryCount)
        val prefsOne = NotificationPreferences(chatMessageAlerts = true, incomingCallAlerts = false)
        assertEquals(1, prefsOne.activeCategoryCount)

        CallSettingsStore.saveCommunicationPreferences(
            context,
            CommunicationPreferences(
                startAudioOnSpeaker = true,
                startVideoWithCameraEnabled = false,
                vibrateOnIncomingCall = false,
                silenceUnknownCallers = false,
                mediaShareQuality = MediaShareQuality.HIGH,
                preserveOriginalFilenames = false
            )
        )
        val reloadedComm = CallSettingsStore.loadCommunicationPreferences(context)
        assertTrue(reloadedComm.startAudioOnSpeaker)
        assertFalse(reloadedComm.startVideoWithCameraEnabled)
        assertFalse(reloadedComm.vibrateOnIncomingCall)
        assertFalse(reloadedComm.silenceUnknownCallers)
        assertEquals(MediaShareQuality.HIGH, reloadedComm.mediaShareQuality)
        assertFalse(reloadedComm.preserveOriginalFilenames)

        val updatedApp = AppSettingsStore.update(context) {
            it.copy(
                mediaDisplayResolution = MediaDisplayResolution.HIGH,
                profileVisibility = ProfileVisibility.SELECTED_FRIENDS,
                selectedProfileViewerUids = setOf("uid_1", "uid_2"),
                readReceiptsEnabled = false
            )
        }
        assertEquals(MediaDisplayResolution.HIGH, updatedApp.mediaDisplayResolution)
        assertEquals(ProfileVisibility.SELECTED_FRIENDS, updatedApp.profileVisibility)
        assertEquals(setOf("uid_1", "uid_2"), updatedApp.selectedProfileViewerUids)
        assertFalse(updatedApp.readReceiptsEnabled)

        val storage = AppSettingsStore.computeStorageBreakdown(context, "user_me")
        assertTrue(storage.totalManagedBytes >= 0L)
    }

    @Test
    fun mediaAttachmentHelper_honorsFilenamePreservation_andDoesNotModifyOriginalFile() {
        assertEquals(
            "Quarterly_Report.pdf",
            MediaAttachmentHelper.buildOutgoingFileName(
                originalName = "Quarterly_Report.pdf",
                mimeType = "application/pdf",
                preserveOriginalFilename = true,
                nowMillis = 12345L
            )
        )
        assertEquals(
            "document_12345.pdf",
            MediaAttachmentHelper.buildOutgoingFileName(
                originalName = "Quarterly_Report.pdf",
                mimeType = "application/pdf",
                preserveOriginalFilename = false,
                nowMillis = 12345L
            )
        )

        // Create a real JPEG on disk and verify prepareImagePayload leaves the original untouched
        val sourceFile = File(context.cacheDir, "original_camera_photo.jpg")
        val bmp = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888)
        FileOutputStream(sourceFile).use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 95, out)
        }
        bmp.recycle()
        val originalBytes = sourceFile.readBytes()

        val result = MediaAttachmentHelper.prepareImagePayload(
            context = context,
            uri = Uri.fromFile(sourceFile),
            mediaQuality = MediaShareQuality.DATA_SAVER,
            autoCompress = true,
            preserveOriginalFilename = false
        )
        assertTrue("Expected image preparation to succeed: ${result.exceptionOrNull()}", result.isSuccess)
        val payload = result.getOrThrow()
        assertTrue(payload.sizeBytes > 0L)
        assertTrue(payload.fileName.startsWith("photo_"))
        assertTrue(payload.fileName.endsWith(".jpg"))

        // Original file on disk must be byte-for-byte identical
        assertArrayEquals(originalBytes, sourceFile.readBytes())
        sourceFile.delete()
    }
}
