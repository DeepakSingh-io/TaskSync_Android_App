package com.example.friends

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * On-demand call audio recorder using Android's standard MediaRecorder ONLY when the user
 * explicitly taps Record during an audio call. Keeps WebRTC's JavaAudioDeviceModule 100% pure
 * and untouched so active call audio never experiences callback overhead or buffer issues.
 */
class CallAudioRecorder(
    private val appContext: Context,
    private val scope: CoroutineScope
) {
    private val recording = AtomicBoolean(false)

    @Volatile
    private var recorder: MediaRecorder? = null
    @Volatile
    private var activeFile: File? = null

    val isRecording: Boolean
        get() = recording.get()

    fun start(peerName: String): Boolean {
        if (!recording.compareAndSet(false, true)) return true
        val safePeer = peerName
            .replace(Regex("[^A-Za-z0-9_-]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')
            .take(24)
            .ifBlank { "Call" }

        val dir = File(appContext.cacheDir, "call_recordings").apply { mkdirs() }
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val outFile = File(dir, "MediaChat_${safePeer}_$ts.m4a")

        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.MIC
        )
        for (source in sources) {
            val mr = createMediaRecorder()
            val ok = runCatching {
                mr.setAudioSource(source)
                mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                mr.setAudioEncodingBitRate(96_000)
                mr.setAudioSamplingRate(44_100)
                mr.setOutputFile(outFile.absolutePath)
                mr.prepare()
                mr.start()
                true
            }.getOrElse { err ->
                Log.w(TAG, "MediaRecorder start failed for source=$source: ${err.message}")
                runCatching { mr.reset() }
                runCatching { mr.release() }
                false
            }
            if (ok) {
                recorder = mr
                activeFile = outFile
                return true
            }
        }

        runCatching { outFile.delete() }
        recording.set(false)
        return false
    }

    fun stopAndSave(onFinished: (savedPathLabel: String?) -> Unit = {}) {
        if (!recording.compareAndSet(true, false)) {
            onFinished(null)
            return
        }
        val mr = recorder
        val file = activeFile
        recorder = null
        activeFile = null

        scope.launch(Dispatchers.IO) {
            runCatching { mr?.stop() }
            runCatching { mr?.reset() }
            runCatching { mr?.release() }

            if (file == null || !file.exists() || file.length() <= 0L) {
                runCatching { file?.delete() }
                scope.launch(Dispatchers.Main) { onFinished(null) }
                return@launch
            }

            val saved = DeviceMediaStorageSaver.saveToLocalDeviceStorage(
                context = appContext,
                sourceFile = file,
                messageType = ChatMessageType.AUDIO,
                fileName = file.name,
                mimeType = "audio/mp4"
            )
            runCatching { file.delete() }
            val label = saved.getOrNull()?.let { "${it.displayFolder}/${it.displayName}" }
            scope.launch(Dispatchers.Main) { onFinished(label) }
        }
    }

    fun release() {
        if (recording.get()) {
            stopAndSave()
        }
    }

    private fun createMediaRecorder(): MediaRecorder {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(appContext)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
    }

    companion object {
        private const val TAG = "CallAudioRecorder"
    }
}
