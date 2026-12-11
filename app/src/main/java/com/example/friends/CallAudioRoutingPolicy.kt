package com.example.friends

import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build

enum class CallAudioRoute {
    EXTERNAL_HEADSET,
    SPEAKER,
    EARPIECE
}

/**
 * Pure, deterministic call audio routing policy.
 *
 * Ensures audio calls default to speakerphone when `startAudioOnSpeaker` is enabled,
 * while NEVER forcing speakerphone over an actively connected Bluetooth or wired/USB headset
 * unless the user explicitly taps the in-call Speaker toggle.
 */
object CallAudioRoutingPolicy {

    fun isBluetoothDeviceType(deviceType: Int): Boolean {
        if (deviceType == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            deviceType == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
        ) {
            return true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            deviceType == AudioDeviceInfo.TYPE_HEARING_AID
        ) {
            return true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            (deviceType == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                deviceType == AudioDeviceInfo.TYPE_BLE_SPEAKER)
        ) {
            return true
        }
        return false
    }

    fun isWiredHeadsetDeviceType(deviceType: Int): Boolean {
        if (deviceType == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            deviceType == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
        ) {
            return true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            deviceType == AudioDeviceInfo.TYPE_USB_HEADSET
        ) {
            return true
        }
        return false
    }

    fun isExternalAudioDeviceType(deviceType: Int): Boolean =
        isBluetoothDeviceType(deviceType) || isWiredHeadsetDeviceType(deviceType)

    fun hasExternalAudioDevice(availableDeviceTypes: Collection<Int>): Boolean =
        availableDeviceTypes.any { isExternalAudioDeviceType(it) }

    /**
     * Picks the highest-priority external audio device type (Bluetooth call headset first,
     * then wired/USB headset, then A2DP/BLE speaker).
     */
    fun preferredExternalDeviceType(availableDeviceTypes: Collection<Int>): Int? {
        val types = availableDeviceTypes.toSet()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && AudioDeviceInfo.TYPE_BLE_HEADSET in types) {
            return AudioDeviceInfo.TYPE_BLE_HEADSET
        }
        if (AudioDeviceInfo.TYPE_BLUETOOTH_SCO in types) return AudioDeviceInfo.TYPE_BLUETOOTH_SCO
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && AudioDeviceInfo.TYPE_HEARING_AID in types) {
            return AudioDeviceInfo.TYPE_HEARING_AID
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && AudioDeviceInfo.TYPE_USB_HEADSET in types) {
            return AudioDeviceInfo.TYPE_USB_HEADSET
        }
        if (AudioDeviceInfo.TYPE_WIRED_HEADSET in types) return AudioDeviceInfo.TYPE_WIRED_HEADSET
        if (AudioDeviceInfo.TYPE_WIRED_HEADPHONES in types) return AudioDeviceInfo.TYPE_WIRED_HEADPHONES
        if (AudioDeviceInfo.TYPE_BLUETOOTH_A2DP in types) return AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && AudioDeviceInfo.TYPE_BLE_SPEAKER in types) {
            return AudioDeviceInfo.TYPE_BLE_SPEAKER
        }
        return null
    }

    /**
     * Resolves initial speakerphone state when a call starts.
     * Returns `false` if any Bluetooth or wired headset is connected so external audio devices
     * are respected automatically.
     */
    fun resolveInitialSpeakerOn(
        isVideoCall: Boolean,
        startAudioOnSpeaker: Boolean,
        availableDeviceTypes: Collection<Int>
    ): Boolean {
        if (hasExternalAudioDevice(availableDeviceTypes)) return false
        return isVideoCall || startAudioOnSpeaker
    }

    /**
     * Resolves the active hardware audio route for a call.
     */
    fun resolveTargetRoute(
        speakerOn: Boolean,
        userManuallyOverrodeSpeaker: Boolean,
        availableDeviceTypes: Collection<Int>
    ): CallAudioRoute {
        val hasExternal = hasExternalAudioDevice(availableDeviceTypes)
        if (hasExternal && !userManuallyOverrodeSpeaker) {
            return CallAudioRoute.EXTERNAL_HEADSET
        }
        if (speakerOn) {
            return CallAudioRoute.SPEAKER
        }
        if (hasExternal) {
            return CallAudioRoute.EXTERNAL_HEADSET
        }
        return CallAudioRoute.EARPIECE
    }

    fun queryConnectedOutputDeviceTypes(audioManager: AudioManager): List<Int> {
        val types = LinkedHashSet<Int>()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.availableCommunicationDevices.forEach { types.add(it.type) }
            }
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).forEach { types.add(it.type) }
            @Suppress("DEPRECATION")
            if (audioManager.isBluetoothScoOn || audioManager.isBluetoothA2dpOn) {
                types.add(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
            }
            @Suppress("DEPRECATION")
            if (audioManager.isWiredHeadsetOn) {
                types.add(AudioDeviceInfo.TYPE_WIRED_HEADSET)
            }
        }
        return types.toList()
    }
}
