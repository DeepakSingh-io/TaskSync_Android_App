package com.example.drive

import android.content.Context
import com.example.friends.FriendRecord
import com.google.firebase.Timestamp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Date
import java.util.concurrent.ConcurrentHashMap

/**
 * Device-local persistent store for data backed up strictly to the user's own Google Drive
 * (NEVER written to the Firebase server):
 * - User's profile picture (avatarBase64)
 * - One-time server-purge migration marker
 *
 * Legacy local friends helpers are retained only for seamless one-time upload of any previously
 * local contacts up to Cloud Firestore (`users/{uid}/friends`), after which the local file is cleared.
 */
object LocalUserDataStore {

    private const val PREFS_NAME = "mediachat_local_user_data_prefs"
    private const val KEY_PURGE_PREFIX = "server_purge_done_v1_"

    private val friendsFlows = ConcurrentHashMap<String, MutableStateFlow<List<FriendRecord>>>()
    private val fileLocks = ConcurrentHashMap<String, Any>()

    private fun safeId(userId: String): String =
        userId.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(80).ifBlank { "default" }

    private fun lockFor(userId: String): Any =
        fileLocks.getOrPut(safeId(userId)) { Any() }

    private fun friendsFile(context: Context, userId: String): File =
        File(context.applicationContext.filesDir, "local_friends_${safeId(userId)}.json")

    private fun avatarFile(context: Context, userId: String): File =
        File(context.applicationContext.filesDir, "local_avatar_${safeId(userId)}.txt")

    // --- SERVER PURGE MARKER ---

    fun hasCompletedServerPurge(context: Context, userId: String): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean("$KEY_PURGE_PREFIX${safeId(userId)}", false)
    }

    fun markServerPurgeCompleted(context: Context, userId: String) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean("$KEY_PURGE_PREFIX${safeId(userId)}", true).apply()
    }

    // --- LOCAL PROFILE AVATAR (SYNCED TO GOOGLE DRIVE ONLY) ---

    fun loadAvatar(context: Context, userId: String): String? {
        if (userId.isBlank()) return null
        synchronized(lockFor(userId)) {
            val file = avatarFile(context, userId)
            if (!file.exists()) return null
            return runCatching { file.readText(Charsets.UTF_8).trim().ifBlank { null } }.getOrNull()
        }
    }

    fun saveAvatar(context: Context, userId: String, avatarBase64: String?) {
        if (userId.isBlank()) return
        synchronized(lockFor(userId)) {
            val file = avatarFile(context, userId)
            val cleaned = avatarBase64?.trim()?.take(120_000).orEmpty()
            if (cleaned.isBlank()) {
                runCatching { if (file.exists()) file.delete() }
            } else {
                runCatching {
                    val tmp = File(file.parentFile, "${file.name}.tmp")
                    tmp.writeText(cleaned, Charsets.UTF_8)
                    if (!tmp.renameTo(file)) {
                        file.writeText(cleaned, Charsets.UTF_8)
                        tmp.delete()
                    }
                }
            }
        }
    }

    // --- LOCAL ACCEPTED FRIENDS LIST (SYNCED TO GOOGLE DRIVE ONLY) ---

    fun observeFriends(context: Context, userId: String): StateFlow<List<FriendRecord>> {
        val key = safeId(userId)
        val flow = friendsFlows.getOrPut(key) {
            MutableStateFlow(readFriendsFromDisk(context, userId))
        }
        return flow.asStateFlow()
    }

    fun getFriends(context: Context, userId: String): List<FriendRecord> =
        observeFriends(context, userId).value

    fun upsertFriend(context: Context, userId: String, record: FriendRecord) {
        if (userId.isBlank() || record.friendUid.isBlank() || record.friendUid == userId) return
        synchronized(lockFor(userId)) {
            val current = readFriendsFromDisk(context, userId).associateBy { it.friendUid }.toMutableMap()
            val existing = current[record.friendUid]
            val merged = FriendRecord(
                id = record.friendUid,
                friendUid = record.friendUid,
                friendHandle = record.friendHandle.ifBlank { existing?.friendHandle.orEmpty() },
                friendName = record.friendName.ifBlank { existing?.friendName.orEmpty().ifBlank { "Chat" } },
                customNickname = record.customNickname.orEmpty().ifBlank { existing?.customNickname.orEmpty() },
                createdAt = record.createdAt ?: existing?.createdAt ?: Timestamp.now()
            )
            current[record.friendUid] = merged
            val sorted = current.values.sortedBy { it.friendName.lowercase() }
            writeFriendsToDisk(context, userId, sorted)
            emitFriends(userId, sorted)
        }
    }

    fun upsertFriends(context: Context, userId: String, incoming: List<FriendRecord>) {
        if (userId.isBlank() || incoming.isEmpty()) return
        synchronized(lockFor(userId)) {
            val current = readFriendsFromDisk(context, userId).associateBy { it.friendUid }.toMutableMap()
            var changed = false
            incoming.forEach { rec ->
                if (rec.friendUid.isBlank() || rec.friendUid == userId) return@forEach
                val existing = current[rec.friendUid]
                val merged = FriendRecord(
                    id = rec.friendUid,
                    friendUid = rec.friendUid,
                    friendHandle = rec.friendHandle.ifBlank { existing?.friendHandle.orEmpty() },
                    friendName = rec.friendName.ifBlank { existing?.friendName.orEmpty().ifBlank { "Chat" } },
                    customNickname = rec.customNickname.orEmpty().ifBlank { existing?.customNickname.orEmpty() },
                    createdAt = existing?.createdAt ?: rec.createdAt ?: Timestamp.now()
                )
                if (existing != merged) {
                    current[rec.friendUid] = merged
                    changed = true
                }
            }
            if (changed) {
                val sorted = current.values.sortedBy { it.friendName.lowercase() }
                writeFriendsToDisk(context, userId, sorted)
                emitFriends(userId, sorted)
            }
        }
    }

    fun renameFriend(context: Context, userId: String, friendUid: String, newNickname: String): Boolean {
        if (userId.isBlank() || friendUid.isBlank()) return false
        synchronized(lockFor(userId)) {
            val list = readFriendsFromDisk(context, userId)
            var found = false
            val updated = list.map { rec ->
                if (rec.friendUid == friendUid) {
                    found = true
                    rec.copy(customNickname = newNickname.trim().take(60))
                } else {
                    rec
                }
            }
            if (found) {
                writeFriendsToDisk(context, userId, updated)
                emitFriends(userId, updated)
            }
            return found
        }
    }

    fun removeFriends(context: Context, userId: String, friendUids: Collection<String>) {
        if (userId.isBlank() || friendUids.isEmpty()) return
        val removeSet = friendUids.toSet()
        synchronized(lockFor(userId)) {
            val list = readFriendsFromDisk(context, userId)
            val filtered = list.filterNot { it.friendUid in removeSet }
            if (filtered.size != list.size) {
                writeFriendsToDisk(context, userId, filtered)
                emitFriends(userId, filtered)
            }
        }
    }

    fun clearLocalFriends(context: Context, userId: String) {
        if (userId.isBlank()) return
        synchronized(lockFor(userId)) {
            runCatching { friendsFile(context, userId).delete() }
            emitFriends(userId, emptyList())
        }
    }

    fun clearAllLocalUserData(context: Context, userId: String) {
        if (userId.isBlank()) return
        synchronized(lockFor(userId)) {
            runCatching { friendsFile(context, userId).delete() }
            runCatching { avatarFile(context, userId).delete() }
            emitFriends(userId, emptyList())
        }
    }

    private fun emitFriends(userId: String, list: List<FriendRecord>) {
        val key = safeId(userId)
        friendsFlows.getOrPut(key) { MutableStateFlow(list) }.value = list
    }

    private fun readFriendsFromDisk(context: Context, userId: String): List<FriendRecord> {
        val file = friendsFile(context, userId)
        if (!file.exists()) return emptyList()
        return runCatching {
            val raw = file.readText(Charsets.UTF_8)
            if (raw.isBlank()) return emptyList()
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val uid = obj.optString("friendUid").trim()
                    if (uid.isBlank()) continue
                    val createdMs = obj.optLong("createdAtMillis", 0L)
                    add(
                        FriendRecord(
                            id = uid,
                            friendUid = uid,
                            friendHandle = obj.optString("friendHandle").trim(),
                            friendName = obj.optString("friendName").trim().ifBlank { "Chat" },
                            customNickname = obj.optString("customNickname").trim(),
                            createdAt = if (createdMs > 0L) Timestamp(Date(createdMs)) else null
                        )
                    )
                }
            }.sortedBy { it.friendName.lowercase() }
        }.getOrDefault(emptyList())
    }

    private fun writeFriendsToDisk(context: Context, userId: String, friends: List<FriendRecord>) {
        runCatching {
            val arr = JSONArray()
            friends.forEach { f ->
                arr.put(
                    JSONObject().apply {
                        put("friendUid", f.friendUid)
                        put("friendHandle", f.friendHandle)
                        put("friendName", f.friendName)
                        put("customNickname", f.customNickname)
                        put("createdAtMillis", f.createdAt?.toDate()?.time ?: System.currentTimeMillis())
                    }
                )
            }
            val file = friendsFile(context, userId)
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(arr.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(arr.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }
}
