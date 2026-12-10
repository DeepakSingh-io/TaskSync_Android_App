package com.example.settings

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import com.example.friends.ChatMessageType
import com.example.friends.UserDirectoryEntry
import com.example.friends.UserPresence

/**
 * Network transport classification used for Wi-Fi vs. Mobile Data auto-download
 * and background-data enforcement.
 */
enum class ActiveNetworkKind {
    OFFLINE,
    WIFI_OR_UNMETERED,
    MOBILE_OR_METERED
}

/**
 * Snapshot of the device's current network & Android OS Data Saver state.
 */
data class DeviceNetworkState(
    val networkKind: ActiveNetworkKind,
    val isAndroidBackgroundDataRestricted: Boolean
)

/**
 * Evaluates and enforces Profile Visibility (`EVERYONE`, `MUTUAL_FRIENDS`, `SELECTED_FRIENDS`)
 * consistently across the Firestore data-access layer (`user_directory`, `user_presence`,
 * `account_preferences`) and local view models.
 */
object ProfileVisibilityPolicy {

    const val MAX_SELECTED_VIEWERS = 100

    fun normalizeSelectedViewers(
        ownerUid: String,
        selectedViewerUids: Collection<String>
    ): List<String> {
        return selectedViewerUids
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() && it != ownerUid }
            .distinct()
            .take(MAX_SELECTED_VIEWERS)
            .toList()
    }

    /**
     * Computes the exact `viewerUids` written to `user_presence/{ownerUid}` so Firestore rules
     * enforce who can read live online status, last-seen, and profile updates server-side.
     */
    fun computePresenceViewerUids(
        ownerUid: String,
        visibility: ProfileVisibility,
        friendUids: Collection<String>,
        selectedViewerUids: Collection<String>
    ): List<String> {
        if (ownerUid.isBlank()) return emptyList()
        val distinctFriends = friendUids
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() && it != ownerUid }
            .distinct()
            .toList()

        val permittedPeers = when (visibility) {
            ProfileVisibility.EVERYONE,
            ProfileVisibility.MUTUAL_FRIENDS -> distinctFriends
            ProfileVisibility.SELECTED_FRIENDS -> {
                val allowedSet = normalizeSelectedViewers(ownerUid, selectedViewerUids).toSet()
                distinctFriends.filter { it in allowedSet }
            }
        }
        return (listOf(ownerUid) + permittedPeers).distinct().take(MAX_SELECTED_VIEWERS)
    }

    /**
     * Data-access layer defense-in-depth gate verifying whether [viewerUid] is permitted to view
     * [targetUid]'s profile details under [visibility] and [selectedViewerUids].
     */
    fun canViewProfile(
        viewerUid: String,
        targetUid: String,
        visibility: ProfileVisibility,
        isMutualFriend: Boolean,
        selectedViewerUids: Collection<String>
    ): Boolean {
        if (viewerUid.isBlank() || targetUid.isBlank()) return false
        if (viewerUid == targetUid) return true
        return when (visibility) {
            ProfileVisibility.EVERYONE -> true
            ProfileVisibility.MUTUAL_FRIENDS -> isMutualFriend
            ProfileVisibility.SELECTED_FRIENDS -> viewerUid in selectedViewerUids
        }
    }

    fun canViewDirectoryEntry(
        viewerUid: String,
        entry: UserDirectoryEntry,
        isMutualFriend: Boolean
    ): Boolean {
        return canViewProfile(
            viewerUid = viewerUid,
            targetUid = entry.uid,
            visibility = ProfileVisibility.fromRaw(entry.profileVisibility),
            isMutualFriend = isMutualFriend,
            selectedViewerUids = entry.selectedProfileViewerUids
        )
    }

    fun canViewPresence(
        viewerUid: String,
        presence: UserPresence,
        isMutualFriend: Boolean
    ): Boolean {
        if (viewerUid.isBlank() || presence.uid.isBlank()) return false
        if (viewerUid == presence.uid) return true
        if (presence.viewerUids.isNotEmpty() && viewerUid !in presence.viewerUids) {
            return false
        }
        return canViewProfile(
            viewerUid = viewerUid,
            targetUid = presence.uid,
            visibility = ProfileVisibility.fromRaw(presence.profileVisibility),
            isMutualFriend = isMutualFriend,
            selectedViewerUids = presence.viewerUids
        )
    }
}

/**
 * Governs non-essential background network usage (`allowBackgroundData`) while respecting
 * Android's system Data Saver restriction and never breaking essential authentication,
 * security checks, or incoming call delivery.
 */
object BackgroundDataPolicy {

    @Volatile
    var networkStateProvider: (Context) -> DeviceNetworkState = ::readDeviceNetworkState

    fun readDeviceNetworkState(context: Context): DeviceNetworkState {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return DeviceNetworkState(ActiveNetworkKind.OFFLINE, false)

        val activeNetwork = cm.activeNetwork
            ?: return DeviceNetworkState(ActiveNetworkKind.OFFLINE, false)
        val caps = cm.getNetworkCapabilities(activeNetwork)
            ?: return DeviceNetworkState(ActiveNetworkKind.OFFLINE, false)

        val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        if (!hasInternet) {
            return DeviceNetworkState(ActiveNetworkKind.OFFLINE, false)
        }

        val isWifiOrEthernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        val isMetered = cm.isActiveNetworkMetered ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) && !isWifiOrEthernet

        val kind = if (isWifiOrEthernet && !cm.isActiveNetworkMetered) {
            ActiveNetworkKind.WIFI_OR_UNMETERED
        } else if (isMetered) {
            ActiveNetworkKind.MOBILE_OR_METERED
        } else {
            ActiveNetworkKind.WIFI_OR_UNMETERED
        }

        val androidRestricted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isMetered) {
            cm.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
        } else {
            false
        }

        return DeviceNetworkState(
            networkKind = kind,
            isAndroidBackgroundDataRestricted = androidRestricted
        )
    }

    /**
     * Returns true when non-essential background work (periodic update checks, periodic chat
     * summary polling, background presence heartbeats) is permitted.
     *
     * Essential foreground sessions, Firebase Auth token refreshes, security verification,
     * and OS-delivered high-priority incoming call signaling remain exempt so calls and
     * authentication are never broken.
     */
    fun isNonEssentialBackgroundDataAllowed(
        context: Context,
        settings: AppSettings = AppSettingsStore.ensureLoaded(context)
    ): Boolean {
        return evaluateNonEssentialBackgroundData(
            settings = settings,
            networkState = networkStateProvider(context)
        )
    }

    fun evaluateNonEssentialBackgroundData(
        settings: AppSettings,
        networkState: DeviceNetworkState
    ): Boolean {
        if (!settings.allowBackgroundData) return false
        if (networkState.networkKind == ActiveNetworkKind.OFFLINE) return false
        if (networkState.isAndroidBackgroundDataRestricted) return false
        return true
    }

    fun isSystemRestrictedOnCurrentNetwork(context: Context): Boolean {
        return networkStateProvider(context).isAndroidBackgroundDataRestricted
    }
}

/**
 * Evaluates independent Wi-Fi and Mobile Data auto-download preferences per media type
 * (`IMAGE`, `VIDEO`, `AUDIO`, `DOCUMENT`), respecting Android connectivity and Data Saver.
 *
 * Manual user-initiated downloads ALWAYS bypass this policy.
 */
object MediaAutoDownloadPolicy {

    fun shouldAutoDownload(
        context: Context,
        settings: AppSettings,
        messageType: ChatMessageType
    ): Boolean {
        return evaluateAutoDownload(
            settings = settings,
            messageType = messageType,
            networkState = BackgroundDataPolicy.networkStateProvider(context)
        )
    }

    fun evaluateAutoDownload(
        settings: AppSettings,
        messageType: ChatMessageType,
        networkState: DeviceNetworkState
    ): Boolean {
        if (messageType == ChatMessageType.TEXT) return false
        return when (networkState.networkKind) {
            ActiveNetworkKind.OFFLINE -> false
            ActiveNetworkKind.WIFI_OR_UNMETERED -> settings.wifiAutoDownload.allows(messageType)
            ActiveNetworkKind.MOBILE_OR_METERED -> {
                if (settings.dataSaverEnabled || networkState.isAndroidBackgroundDataRestricted) {
                    false
                } else {
                    settings.mobileAutoDownload.allows(messageType)
                }
            }
        }
    }
}

/**
 * Applies user-selected [MediaDisplayResolution] (`Low`, `Medium`, `High`) to image previews,
 * video thumbnails, and adaptive video playback track bounds without modifying original files.
 */
object MediaResolutionPolicy {

    fun imagePreviewMaxPx(resolution: MediaDisplayResolution): Int = resolution.maxPreviewPx

    fun videoThumbnailMaxPx(resolution: MediaDisplayResolution): Int = when (resolution) {
        MediaDisplayResolution.DATA_SAVER -> 360
        MediaDisplayResolution.STANDARD -> 720
        MediaDisplayResolution.HIGH -> 1280
    }

    fun maxVideoPlaybackDimensions(resolution: MediaDisplayResolution): Pair<Int, Int>? = when (resolution) {
        MediaDisplayResolution.DATA_SAVER -> 480 to 854
        MediaDisplayResolution.STANDARD -> 1080 to 1920
        MediaDisplayResolution.HIGH -> null // Unrestricted original quality
    }
}
