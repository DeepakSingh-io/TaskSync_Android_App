package com.example.security

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.view.WindowManager
import androidx.core.content.FileProvider
import java.io.File

object SecurityHardeningHelper {

    private val SAFE_NAME_REGEX = Regex("[^a-zA-Z0-9._\\- ]")

    fun setSecureScreen(activity: Activity?, enabled: Boolean) {
        val window = activity?.window ?: return
        if (enabled) {
            window.setFlags(
                WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE
            )
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    fun sanitizeFileName(raw: String?, fallback: String = "vault_item"): String {
        val base = raw?.substringAfterLast('/')?.substringAfterLast('\\')
            ?.replace("\u0000", "")
            ?.replace("..", "_")
            ?.replace(SAFE_NAME_REGEX, "_")
            ?.trim()
            ?.take(96)
        return if (base.isNullOrBlank()) fallback else base
    }

    fun ensureInsideDirectory(baseDir: File, targetFile: File): File {
        val baseCanonical = baseDir.canonicalFile
        val targetCanonical = targetFile.canonicalFile
        val basePrefix = baseCanonical.path + File.separator
        if (targetCanonical.path != baseCanonical.path && !targetCanonical.path.startsWith(basePrefix)) {
            throw SecurityException("Path traversal blocked outside private cache boundary")
        }
        return targetCanonical
    }

    fun isValidContentUri(uri: Uri?): Boolean {
        return uri != null && uri.scheme.equals("content", ignoreCase = true)
    }

    fun purgeDirectorySafely(dir: File) {
        if (!dir.exists()) return
        dir.listFiles()?.forEach { child ->
            if (child.isDirectory) {
                purgeDirectorySafely(child)
            }
            runCatching { child.delete() }
        }
    }

    fun buildStrictPreviewIntent(
        context: Context,
        previewFile: File,
        mimeType: String
    ): Intent {
        val previewDir = File(context.cacheDir, "vault_preview")
        val verifiedFile = ensureInsideDirectory(previewDir, previewFile)
        val authority = "${context.packageName}.vaultprovider"
        val contentUri = FileProvider.getUriForFile(context, authority, verifiedFile)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(contentUri, mimeType.ifBlank { "*/*" })
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun checkDeviceIntegrityWarning(): String? {
        val buildTags = Build.TAGS
        if (buildTags != null && buildTags.contains("test-keys")) {
            return "Device build uses test-keys; hardware keystore protections may be weakened."
        }
        val suPaths = listOf(
            "/system/app/Superuser.apk",
            "/sbin/su",
            "/system/bin/su",
            "/system/xbin/su",
            "/data/local/xbin/su",
            "/data/local/bin/su",
            "/system/sd/xbin/su",
            "/su/bin/su"
        )
        if (suPaths.any { runCatching { File(it).exists() }.getOrDefault(false) }) {
            return "Root indicators detected on this device. Avoid unlocking sensitive vault files in untrusted environments."
        }
        return null
    }
}
