package com.example.settings

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import com.example.friends.ChatMessageType

/**
 * Network transport classification used for Data Saver auto-download enforcement
 * and Android background-data restriction checks.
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
 * Respects Android's system connectivity and OS Data Saver restrictions for non-essential
 * background work while keeping foreground sessions, Firebase Auth, and incoming call signaling intact.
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
     * summary polling, background presence heartbeats) is permitted by Android connectivity
     * and OS Data Saver status.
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
        if (networkState.networkKind == ActiveNetworkKind.OFFLINE) return false
        if (networkState.isAndroidBackgroundDataRestricted) return false
        if (settings.dataSaverEnabled && networkState.networkKind == ActiveNetworkKind.MOBILE_OR_METERED) {
            return false
        }
        return true
    }

    fun isSystemRestrictedOnCurrentNetwork(context: Context): Boolean {
        return networkStateProvider(context).isAndroidBackgroundDataRestricted
    }
}

/**
 * Evaluates automatic media downloads using the active Data Saver setting and Android network state.
 *
 * - On unmetered Wi-Fi: allows automatic media download.
 * - On mobile / metered data: blocks automatic downloads when Data Saver or Android OS Data Saver
 *   is enabled; otherwise auto-downloads images only.
 * - Manual user-initiated downloads ALWAYS bypass this policy.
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
            ActiveNetworkKind.WIFI_OR_UNMETERED -> true
            ActiveNetworkKind.MOBILE_OR_METERED -> {
                if (settings.dataSaverEnabled || networkState.isAndroidBackgroundDataRestricted) {
                    false
                } else {
                    messageType == ChatMessageType.IMAGE
                }
            }
        }
    }
}

/**
 * Applies Data Saver bounds to media previews and adaptive video playback without modifying
 * original uploaded files.
 */
object MediaDisplayBounds {
    fun imagePreviewMaxPx(dataSaverEnabled: Boolean): Int = if (dataSaverEnabled) 640 else 1080

    fun videoThumbnailMaxPx(dataSaverEnabled: Boolean): Int = if (dataSaverEnabled) 360 else 720

    fun maxVideoPlaybackDimensions(dataSaverEnabled: Boolean): Pair<Int, Int>? =
        if (dataSaverEnabled) 480 to 854 else null
}
