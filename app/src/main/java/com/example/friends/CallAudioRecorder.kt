package com.example.friends

import android.content.Context
import android.media.AudioFormat
import android.net.Uri
import android.util.Log
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class CallRecordingItem(
    val file: File,
    val displayTitle: String,
    val createdAtMillis: Long,
    val durationSec: Int,
    val sizeBytes: Long
)

/**
 * Thread-safe WAV PCM audio recorder fed directly by WebRTC's JavaAudioDeviceModule
 * SamplesReadyCallback, avoiding any Android microphone contention during active calls.
 */
class CallAudioRecorder(private val context: Context) {
    private val lock = Any()
    private var outputStream: BufferedOutputStream? = null
    private var activeFile: File? = null
    private var isRecordingInternal: Boolean = false
    private var sampleRateHz: Int = 48_000
    private var channelCount: Int = 1
    private var bitsPerSample: Int = 16
    private var pcmBytesWritten: Long = 0L
    private var startedAtMillis: Long = 0L

    val isRecording: Boolean
        get() = synchronized(lock) { isRecordingInternal }

    fun start(peerName: String, callType: CallType): Result<File> = synchronized(lock) {
        runCatching {
            if (isRecordingInternal) {
                stopLocked()
            }
            val dir = recordingsDir(context)
            val safePeer = peerName
                .replace(Regex("[^a-zA-Z0-9 _-]"), "")
                .trim()
                .replace(Regex("\\s+"), "_")
                .take(24)
                .ifBlank { "Chat" }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val prefix = if (callType == CallType.VIDEO) "video" else "voice"
            val outFile = File(dir, "call_${prefix}_${safePeer}_${stamp}.wav")
            val bos = BufferedOutputStream(FileOutputStream(outFile), 16 * 1024)
            // Reserve 44-byte RIFF/WAVE header, patched on stop()
            bos.write(ByteArray(44))

            activeFile = outFile
            outputStream = bos
            sampleRateHz = 48_000
            channelCount = 1
            bitsPerSample = 16
            pcmBytesWritten = 0L
            startedAtMillis = System.currentTimeMillis()
            isRecordingInternal = true
            outFile
        }
    }

    /**
     * Called on WebRTC's native audio thread whenever processed microphone PCM samples arrive.
     */
    fun onAudioSamples(audioFormat: Int, channels: Int, sampleRate: Int, data: ByteArray) {
        if (data.isEmpty()) return
        synchronized(lock) {
            if (!isRecordingInternal) return
            val stream = outputStream ?: return
            if (pcmBytesWritten == 0L) {
                sampleRateHz = sampleRate.coerceAtLeast(8_000)
                channelCount = channels.coerceIn(1, 2)
                bitsPerSample = when (audioFormat) {
                    AudioFormat.ENCODING_PCM_8BIT -> 8
                    else -> 16
                }
            }
            runCatching {
                stream.write(data)
                pcmBytesWritten += data.size
            }.onFailure { err ->
                Log.w(TAG, "Failed writing call recording PCM chunk", err)
            }
        }
    }

    fun stop(): CallRecordingItem? = synchronized(lock) {
        stopLocked()
    }

    private fun stopLocked(): CallRecordingItem? {
        if (!isRecordingInternal) return null
        isRecordingInternal = false
        val file = activeFile
        val stream = outputStream
        val written = pcmBytesWritten
        val sr = sampleRateHz
        val ch = channelCount
        val bps = bitsPerSample
        val startedAt = startedAtMillis

        activeFile = null
        outputStream = null
        pcmBytesWritten = 0L

        runCatching { stream?.flush() }
        runCatching { stream?.close() }

        if (file == null || !file.exists()) return null
        if (written <= 0L) {
            runCatching { file.delete() }
            return null
        }

        val patched = runCatching {
            patchWavHeader(file, written, sr, ch, bps)
            true
        }.getOrElse { err ->
            Log.w(TAG, "Failed patching WAV header", err)
            false
        }

        if (!patched) {
            runCatching { file.delete() }
            return null
        }

        val byteRate = sr.toLong() * ch.toLong() * (bps / 8L).coerceAtLeast(1L)
        val computedDuration = if (byteRate > 0L) {
            ((written + byteRate / 2L) / byteRate).toInt().coerceAtLeast(1)
        } else {
            (((System.currentTimeMillis() - startedAt) + 500L) / 1000L).toInt().coerceAtLeast(1)
        }
        return parseRecordingItem(file, durationOverride = computedDuration)
    }

    private fun patchWavHeader(
        file: File,
        pcmDataLength: Long,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int
    ) {
        val totalDataLen = pcmDataLength + 36L
        val byteRate = sampleRate.toLong() * channels.toLong() * (bitsPerSample / 8L)
        val blockAlign = (channels * (bitsPerSample / 8)).toShort()

        val header = ByteArray(44)
        // "RIFF"
        header[0] = 'R'.code.toByte()
        header[1] = 'I'.code.toByte()
        header[2] = 'F'.code.toByte()
        header[3] = 'F'.code.toByte()
        writeIntLE(header, 4, totalDataLen.toInt())
        // "WAVE"
        header[8] = 'W'.code.toByte()
        header[9] = 'A'.code.toByte()
        header[10] = 'V'.code.toByte()
        header[11] = 'E'.code.toByte()
        // "fmt "
        header[12] = 'f'.code.toByte()
        header[13] = 'm'.code.toByte()
        header[14] = 't'.code.toByte()
        header[15] = ' '.code.toByte()
        writeIntLE(header, 16, 16) // PCM subchunk size
        writeShortLE(header, 20, 1) // AudioFormat = 1 (PCM)
        writeShortLE(header, 22, channels.toShort())
        writeIntLE(header, 24, sampleRate)
        writeIntLE(header, 28, byteRate.toInt())
        writeShortLE(header, 32, blockAlign)
        writeShortLE(header, 34, bitsPerSample.toShort())
        // "data"
        header[36] = 'd'.code.toByte()
        header[37] = 'a'.code.toByte()
        header[38] = 't'.code.toByte()
        header[39] = 'a'.code.toByte()
        writeIntLE(header, 40, pcmDataLength.toInt())

        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0L)
            raf.write(header)
        }
    }

    private fun writeIntLE(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value shr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value shr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value shr 24) and 0xFF).toByte()
    }

    private fun writeShortLE(buf: ByteArray, offset: Int, value: Short) {
        val v = value.toInt()
        buf[offset] = (v and 0xFF).toByte()
        buf[offset + 1] = ((v shr 8) and 0xFF).toByte()
    }

    companion object {
        private const val TAG = "CallAudioRecorder"

        fun recordingsDir(context: Context): File =
            File(context.filesDir, "call_recordings").apply { mkdirs() }

        fun listRecordings(context: Context): List<CallRecordingItem> {
            val dir = recordingsDir(context)
            val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".wav", ignoreCase = true) && f.length() > 44L }
                ?: return emptyList()
            return files
                .sortedByDescending { it.lastModified() }
                .map { parseRecordingItem(it) }
        }

        fun deleteRecording(file: File): Boolean = runCatching { file.delete() }.getOrDefault(false)

        fun exportRecordingToUri(context: Context, source: File, destUri: Uri): Result<Unit> = runCatching {
            require(source.exists()) { "Recording file no longer exists." }
            context.contentResolver.openOutputStream(destUri)?.use { out ->
                source.inputStream().use { inp -> inp.copyTo(out) }
            } ?: error("Unable to open destination file.")
        }

        private fun parseRecordingItem(file: File, durationOverride: Int? = null): CallRecordingItem {
            val rawName = file.nameWithoutExtension
            // Expected pattern: call_voice_Peer_Name_20260101_120000
            val parts = rawName.split('_')
            val label = if (parts.size >= 5 && parts[0] == "call") {
                val typeText = if (parts[1].equals("video", true)) "Video Call" else "Voice Call"
                val peerPart = parts.subList(2, parts.size - 2).joinToString(" ").ifBlank { "Chat" }
                "$peerPart • $typeText"
            } else {
                rawName.replace('_', ' ')
            }

            val durSec = durationOverride ?: readWavDurationSec(file)
            return CallRecordingItem(
                file = file,
                displayTitle = label,
                createdAtMillis = file.lastModified(),
                durationSec = durSec,
                sizeBytes = file.length()
            )
        }

        private fun readWavDurationSec(file: File): Int {
            return runCatching {
                RandomAccessFile(file, "r").use { raf ->
                    if (raf.length() <= 44L) return 0
                    val header = ByteArray(44)
                    raf.readFully(header)
                    val byteRate = ((header[28].toInt() and 0xFF)) or
                        ((header[29].toInt() and 0xFF) shl 8) or
                        ((header[30].toInt() and 0xFF) shl 16) or
                        ((header[31].toInt() and 0xFF) shl 24)
                    val dataSize = (raf.length() - 44L).coerceAtLeast(0L)
                    if (byteRate > 0) ((dataSize + byteRate / 2L) / byteRate).toInt().coerceAtLeast(1) else 0
                }
            }.getOrDefault(0)
        }
    }
}
