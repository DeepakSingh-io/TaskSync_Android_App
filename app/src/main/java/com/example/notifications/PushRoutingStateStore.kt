package com.example.notifications

import android.content.Context
import org.json.JSONObject

/**
 * Lightweight process-safe & cold-start-safe state cache used by [MediaChatMessagingService],
 * [IncomingCallActionReceiver], and [FriendsViewModel] so push notifications work reliably
 * even when the app UI is completely closed:
 *
 * - Knows which user UID is actively signed in (prevents stale/cross-account notification leaks).
 * - Knows blocked UIDs and accepted friend UIDs (enforces Blocked Users & Silence Unknown Callers
 *   immediately in background FCM handlers before UI opens).
 * - Deduplicates chat messages (by messageId + chatId/timestamp) and calls (by callId) across
 *   FCM push delivery and live Firestore snapshot listeners so duplicates NEVER appear.
 * - Tracks handled/declined/timed-out call IDs to prevent re-ringing dead call invitations.
 */
object PushRoutingStateStore {
    private const val PREFS_NAME = "mediachat_push_routing_state"
    private const val KEY_ACTIVE_UID = "active_signed_in_uid"
    private const val KEY_BLOCKED_UIDS_PREFIX = "blocked_uids_"
    private const val KEY_FRIEND_UIDS_PREFIX = "friend_uids_"
    private const val KEY_SEEN_MSG_IDS_PREFIX = "seen_msg_ids_"
    private const val KEY_NOTIFIED_CALL_IDS = "notified_call_ids_json"
    private const val KEY_TERMINATED_CALL_IDS = "terminated_call_ids_json"
    private const val KEY_MISSED_CALL_IDS = "missed_call_ids_json"

    private const val MAX_SEEN_MSG_IDS = 250
    private const val MAX_CALL_TRACK_ENTRIES = 120
    private const val CALL_TRACK_TTL_MS = 12L * 60L * 60L * 1000L

    @Volatile
    var foregroundActiveChatId: String? = null

    @Volatile
    var isAppUiInForeground: Boolean = false

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun setActiveSignedInUid(context: Context, uid: String?) {
        val editor = prefs(context).edit()
        if (uid.isNullOrBlank()) {
            editor.remove(KEY_ACTIVE_UID)
        } else {
            editor.putString(KEY_ACTIVE_UID, uid)
        }
        editor.apply()
    }

    fun getActiveSignedInUid(context: Context): String? =
        prefs(context).getString(KEY_ACTIVE_UID, null)?.takeIf { it.isNotBlank() }

    fun updateBlockedUids(context: Context, userId: String, blockedUids: Set<String>) {
        if (userId.isBlank()) return
        prefs(context).edit()
            .putStringSet("$KEY_BLOCKED_UIDS_PREFIX$userId", blockedUids.toSet())
            .apply()
    }

    fun isUserBlocked(context: Context, userId: String, candidateUid: String): Boolean {
        if (userId.isBlank() || candidateUid.isBlank()) return false
        val set = prefs(context).getStringSet("$KEY_BLOCKED_UIDS_PREFIX$userId", emptySet())
        return set != null && candidateUid in set
    }

    fun updateFriendUids(context: Context, userId: String, friendUids: Set<String>) {
        if (userId.isBlank()) return
        prefs(context).edit()
            .putStringSet("$KEY_FRIEND_UIDS_PREFIX$userId", friendUids.toSet())
            .apply()
    }

    fun isKnownFriend(context: Context, userId: String, candidateUid: String): Boolean {
        if (userId.isBlank() || candidateUid.isBlank()) return false
        val set = prefs(context).getStringSet("$KEY_FRIEND_UIDS_PREFIX$userId", null)
            ?: return true // If friend cache hasn't hydrated yet on fresh install, don't mistakenly treat friends as unknown
        return candidateUid in set
    }

    fun clearSessionRoutingStateOnLogout(context: Context) {
        foregroundActiveChatId = null
        isAppUiInForeground = false
        setActiveSignedInUid(context, null)
    }

    /**
     * Atomically marks a message notification as delivered. Returns `true` if this message
     * should be notified (first time seen), or `false` if it was already notified via FCM or Firestore.
     */
    @Synchronized
    fun markMessageNotifiedIfNew(
        context: Context,
        userId: String,
        chatId: String,
        messageId: String?,
        timestampMillis: Long
    ): Boolean {
        if (userId.isBlank() || chatId.isBlank()) return false

        // 1. Check messageId deduplication if available
        val cleanMsgId = messageId?.trim().orEmpty()
        if (cleanMsgId.isNotEmpty()) {
            val key = "$KEY_SEEN_MSG_IDS_PREFIX$userId"
            val existing = prefs(context).getStringSet(key, emptySet())?.toMutableSet() ?: mutableSetOf()
            if (cleanMsgId in existing) {
                return false
            }
            existing.add(cleanMsgId)
            val bounded = if (existing.size > MAX_SEEN_MSG_IDS) {
                existing.toList().takeLast(MAX_SEEN_MSG_IDS).toSet()
            } else {
                existing
            }
            prefs(context).edit().putStringSet(key, bounded).apply()
        }

        // 2. Check & advance per-chat timestamp watermark shared with NotificationSettingsStore
        if (timestampMillis > 0L) {
            val lastMap = NotificationSettingsStore.loadLastNotifiedChatTimestamps(context, userId)
            val prevTs = lastMap[chatId] ?: 0L
            if (cleanMsgId.isEmpty() && timestampMillis <= prevTs) {
                return false
            }
            if (timestampMillis > prevTs) {
                NotificationSettingsStore.markChatNotifiedUpTo(context, userId, chatId, timestampMillis)
            }
        }
        return true
    }

    /**
     * Returns true if this incoming call ID has NOT been notified or terminated yet, and marks it notified.
     */
    @Synchronized
    fun markIncomingCallNotifiedIfNew(
        context: Context,
        callId: String,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (callId.isBlank()) return false
        val terminated = readTimestampMap(context, KEY_TERMINATED_CALL_IDS, nowMillis)
        if (terminated.containsKey(callId)) return false
        val notified = readTimestampMap(context, KEY_NOTIFIED_CALL_IDS, nowMillis)
        if (notified.containsKey(callId)) return false
        notified[callId] = nowMillis
        writeTimestampMap(context, KEY_NOTIFIED_CALL_IDS, notified)
        return true
    }

    @Synchronized
    fun isCallTerminated(
        context: Context,
        callId: String,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (callId.isBlank()) return false
        return readTimestampMap(context, KEY_TERMINATED_CALL_IDS, nowMillis).containsKey(callId)
    }

    @Synchronized
    fun markCallTerminated(
        context: Context,
        callId: String,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        if (callId.isBlank()) return
        val map = readTimestampMap(context, KEY_TERMINATED_CALL_IDS, nowMillis)
        map[callId] = nowMillis
        writeTimestampMap(context, KEY_TERMINATED_CALL_IDS, map)
    }

    @Synchronized
    fun markMissedCallNotifiedIfNew(
        context: Context,
        callId: String,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (callId.isBlank()) return false
        val map = readTimestampMap(context, KEY_MISSED_CALL_IDS, nowMillis)
        if (map.containsKey(callId)) return false
        map[callId] = nowMillis
        writeTimestampMap(context, KEY_MISSED_CALL_IDS, map)
        return true
    }

    private fun readTimestampMap(
        context: Context,
        key: String,
        nowMillis: Long
    ): MutableMap<String, Long> {
        val raw = prefs(context).getString(key, null) ?: return mutableMapOf()
        val result = mutableMapOf<String, Long>()
        runCatching {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                val ts = obj.optLong(id, 0L)
                if (id.isNotBlank() && ts > 0L && (nowMillis - ts) <= CALL_TRACK_TTL_MS) {
                    result[id] = ts
                }
            }
        }
        return result
    }

    private fun writeTimestampMap(
        context: Context,
        key: String,
        map: Map<String, Long>
    ) {
        val trimmed = if (map.size > MAX_CALL_TRACK_ENTRIES) {
            map.entries.sortedByDescending { it.value }.take(MAX_CALL_TRACK_ENTRIES).associate { it.key to it.value }
        } else {
            map
        }
        val obj = JSONObject()
        trimmed.forEach { (id, ts) -> obj.put(id, ts) }
        prefs(context).edit().putString(key, obj.toString()).apply()
    }
}
