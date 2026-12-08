package com.example.friends

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight, zero-mic-contention WAV call recorder fed directly by WebRTC's
 * JavaAudioDeviceModule PCM sample callback so active call audio is never interrupted.
 *
 * Writes PCM frames on a dedicated background writer thread and exports finished recordings
 * into visible device storage (`Music/MediaChat`) via [DeviceMediaStorageSaver].
 */
class CallAudioRecorder(
    private val appContext: Context,
    private val scope: CoroutineScope
) {
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "CallAudioRecorder").apply { isDaemon = true }
    }
    private val recording = AtomicBoolean(false)

    @Volatile
    private var activeFile: File? = null
    @Volatile
    private var outputStream: BufferedOutputStream? = null
    @Volatile
    private var peerNameForFile: String = "Call"
    @Volatile
    private var sampleRateHz: Int = 48_000
    @Volatile
    private var channelCount: Int = 1
    @Volatile
    private var totalPcmBytes: Long = 0L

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
        peerNameForFile = safePeer
        totalPcmBytes = 0L
        sampleRateHz = 48_000
        channelCount = 1

        ioExecutor.execute {
            runCatching {
                val dir = File(appContext.cacheDir, "call_recordings").apply { mkdirs() }
                val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                val tempFile = File(dir, "MediaChat_${safePeer}_$ts.wav")
                val bos = BufferedOutputStream(FileOutputStream(tempFile), 16 * 1024)
                // Reserve 44-byte RIFF/WAV header — finalized cleanly when recording stops
                bos.write(ByteArray(44))
                activeFile = tempFile
                outputStream = bos
            }.onFailure { err ->
                Log.e(TAG, "Failed to initialize call recording file", err)
                recording.set(false)
            }
        }
        return true
    }

    /**
     * Called directly from WebRTC's real-time audio capture thread.
     * Copies the PCM frame quickly and queues disk I/O off-thread so audio never stalls.
     */
    fun onAudioSamples(sampleRate: Int, channels: Int, pcm16Data: ByteArray) {
        if (!recording.get() || pcm16Data.isEmpty()) return
        val copy = pcm16Data.copyOf()
        ioExecutor.execute {
            if (!recording.get()) return@execute
            val stream = outputStream ?: return@execute
            if (totalPcmBytes == 0L) {
                if (sampleRate > 0) sampleRateHz = sampleRate
                if (channels > 0) channelCount = channels
            }
            runCatching {
                stream.write(copy)
                totalPcmBytes += copy.size
            }.onFailure { err ->
                Log.w(TAG, "Write error during call recording", err)
            }
        }
    }

    fun stopAndSave(onFinished: (savedPathLabel: String?) -> Unit = {}) {
        if (!recording.compareAndSet(true, false)) {
            onFinished(null)
            return
        }
        ioExecutor.execute {
            val file = activeFile
            val stream = outputStream
            val pcmBytes = totalPcmBytes
            val rate = sampleRateHz
            val channels = channelCount
            activeFile = null
            outputStream = null
            totalPcmBytes = 0L

            runCatching {
                stream?.flush()
                stream?.close()
            }

            if (file == null || !file.exists() || pcmBytes <= 0L) {
                runCatching { file?.delete() }
                scope.launch(Dispatchers.Main) { onFinished(null) }
                return@execute
            }

            val headerOk = runCatching {
                writeWavHeader(file, pcmBytes, rate, channels, 16)
                true
            }.getOrDefault(false)

            if (!headerOk) {
                runCatching { file.delete() }
                scope.launch(Dispatchers.Main) { onFinished(null) }
                return@execute
            }

            scope.launch(Dispatchers.IO) {
                val saved = DeviceMediaStorageSaver.saveToLocalDeviceStorage(
                    context = appContext,
                    sourceFile = file,
                    messageType = ChatMessageType.AUDIO,
                    fileName = file.name,
                    mimeType = "audio/wav"
                )
                runCatching { file.delete() }
                val label = saved.getOrNull()?.let { "${it.displayFolder}/${it.displayName}" }
                scope.launch(Dispatchers.Main) { onFinished(label) }
            }
        }
    }

    fun release() {
        if (recording.get()) {
            stopAndSave()
        }
    }

    private fun writeWavHeader(
        file: File,
        totalAudioLen: Long,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int
    ) {
        val totalDataLen = totalAudioLen + 36L
        val byteRate = sampleRate.toLong() * channels * bitsPerSample / 8L
        val blockAlign = (channels * bitsPerSample / 8)
        val header = ByteArray(44)

        // RIFF chunk descriptor
        header[0] = 'R'.code.toByte(); header[1] = 'I'.code.toByte()
        header[2] = 'F'.code.toByte(); header[3] = 'F'.code.toByte()
        header[4] = (totalDataLen and 0xff).toByte()
        header[5] = ((totalDataLen shr 8) and 0xff).toByte()
        header[6] = ((totalDataLen shr 16) and 0xff).toByte()
        header[7] = ((totalDataLen shr 24) and 0xff).toByte()
        header[8] = 'W'.code.toByte(); header[9] = 'A'.code.toByte()
        header[10] = 'V'.code.toByte(); header[11] = 'E'.code.toByte()

        // fmt sub-chunk
        header[12] = 'f'.code.toByte(); header[13] = 'm'.code.toByte()
        header[14] = 't'.code.toByte(); header[15] = ' '.code.toByte()
        header[16] = 16; header[17] = 0; header[18] = 0; header[19] = 0 // PCM chunk size
        header[20] = 1; header[21] = 0 // AudioFormat = 1 (PCM)
        header[22] = channels.toByte(); header[23] = 0
        header[24] = (sampleRate and 0xff).toByte()
        header[25] = ((sampleRate shr 8) and 0xff).toByte()
        header[26] = ((sampleRate shr 16) and 0xff).toByte()
        header[27] = ((sampleRate shr 24) and 0xff).toByte()
        header[28] = (byteRate and 0xff).toByte()
        header[29] = ((byteRate shr 8) and 0xff).toByte()
        header[30] = ((byteRate shr 16) and 0xff).toByte()
        header[31] = ((byteRate shr 24) and 0xff).toByte()
        header[32] = blockAlign.toByte(); header[33] = 0
        header[34] = bitsPerSample.toByte(); header[35] = 0

        // data sub-chunk
        header[36] = 'd'.code.toByte(); header[37] = 'a'.code.toByte()
        header[38] = 't'.code.toByte(); header[39] = 'a'.code.toByte()
        header[40] = (totalAudioLen and 0xff).toByte()
        header[41] = ((totalAudioLen shr 8) and 0xff).toByte()
        header[42] = ((totalAudioLen shr 16) and 0xff).toByte()
        header[43] = ((totalAudioLen shr 24) and 0xff).toByte()

        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0L)
            raf.write(header)
        }
    }

    companion object {
        private const val TAG = "CallAudioRecorder"
    }
}
