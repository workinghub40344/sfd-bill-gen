package com.sukhdevdabha.billing

import android.app.Activity
import android.app.ProgressDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

data class ReleaseInfo(
    val versionTag: String,
    val releaseNotes: String,
    val apkDownloadUrl: String
)

object AppUpdater {
    private const val LATEST_RELEASE_API = "https://api.github.com/repos/workinghub40344/sfd-bill-gen/releases/latest"
    private const val PREFS_NAME = "sfd_updater_prefs"
    private const val KEY_SEEN_VERSION = "seen_version"
    private const val KEY_DISMISS_COUNT = "dismiss_count"

    private val executor = Executors.newSingleThreadExecutor()
    private var promptedThisSession = false

    fun checkForUpdateOnLaunch(activity: Activity) {
        if (promptedThisSession) return
        promptedThisSession = true

        executor.execute {
            val release = fetchLatestRelease() ?: return@execute
            val currentVersion = getCurrentVersionName(activity)
            if (!isNewerVersion(release.versionTag, currentVersion)) return@execute

            val prefs = activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val prevTag = prefs.getString(KEY_SEEN_VERSION, "") ?: ""
            var dismissCount = prefs.getInt(KEY_DISMISS_COUNT, 0)
            if (prevTag != release.versionTag) {
                dismissCount = 0
                prefs.edit()
                    .putString(KEY_SEEN_VERSION, release.versionTag)
                    .putInt(KEY_DISMISS_COUNT, 0)
                    .apply()
            }

            val isForced = dismissCount >= 2

            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                showUpdateDialog(activity, release, isForced, dismissCount)
            }
        }
    }

    private fun showUpdateDialog(
        activity: Activity,
        release: ReleaseInfo,
        isForced: Boolean,
        currentDismissCount: Int
    ) {
        val title = if (isForced) {
            "Update Required (v${release.versionTag})"
        } else {
            "Update Available (v${release.versionTag})"
        }
        val notes = release.releaseNotes.trim().ifBlank {
            "Naya update available hai. Behtar speed aur naye features ke liye update karein."
        }
        val msg = if (isForced) {
            "$notes\n\nAapne pehle 2 baar update skip kiya hai. Ab aage badhne ke liye update karna zaroori hai."
        } else {
            notes
        }

        val builder = AlertDialog.Builder(activity)
            .setTitle(title)
            .setMessage(msg)
            .setCancelable(!isForced)
            .setPositiveButton("Update Now") { _, _ ->
                downloadAndInstall(activity, release.apkDownloadUrl, isForced)
            }

        if (!isForced) {
            builder.setNegativeButton("Later") { _, _ ->
                activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putInt(KEY_DISMISS_COUNT, currentDismissCount + 1)
                    .apply()
            }
            builder.setOnCancelListener {
                activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putInt(KEY_DISMISS_COUNT, currentDismissCount + 1)
                    .apply()
            }
        }

        builder.show()
    }

    @Suppress("DEPRECATION")
    private fun downloadAndInstall(activity: Activity, apkUrl: String, isForced: Boolean) {
        val progress = ProgressDialog(activity).apply {
            setTitle("Downloading Update...")
            setMessage("0%")
            setCancelable(false)
            show()
        }

        executor.execute {
            runCatching {
                val url = URL(apkUrl)
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 15000
                    readTimeout = 30000
                }
                val totalBytes = conn.contentLength
                val outFile = File(activity.cacheDir, "sfd_update.apk")
                if (outFile.exists()) outFile.delete()

                conn.inputStream.use { input ->
                    FileOutputStream(outFile).use { output ->
                        val buf = ByteArray(8192)
                        var downloaded = 0L
                        while (true) {
                            val read = input.read(buf)
                            if (read == -1) break
                            output.write(buf, 0, read)
                            downloaded += read
                            if (totalBytes > 0) {
                                val pct = ((downloaded * 100) / totalBytes).toInt()
                                activity.runOnUiThread { progress.setMessage("$pct%") }
                            }
                        }
                    }
                }
                conn.disconnect()
                outFile
            }.onSuccess { apkFile ->
                activity.runOnUiThread {
                    progress.dismiss()
                    installApk(activity, apkFile)
                }
            }.onFailure { err ->
                activity.runOnUiThread {
                    progress.dismiss()
                    Toast.makeText(activity, "Download failed: ${err.localizedMessage}", Toast.LENGTH_LONG).show()
                    if (isForced) {
                        promptedThisSession = false
                        checkForUpdateOnLaunch(activity)
                    }
                }
            }
        }
    }

    private fun installApk(activity: Activity, apkFile: File) {
        val uri: Uri = FileProvider.getUriForFile(
            activity,
            "${activity.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        activity.startActivity(intent)
    }

    private fun fetchLatestRelease(): ReleaseInfo? {
        return runCatching {
            val conn = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6000
                readTimeout = 6000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "SFDBillGen-Android")
            }
            if (conn.responseCode !in 200..299) {
                conn.disconnect()
                return null
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()

            val obj = JSONObject(body)
            val tag = obj.optString("tag_name", "").removePrefix("v").trim()
            val notes = obj.optString("body", "")
            val assets = obj.optJSONArray("assets") ?: return null
            var apkUrl = ""
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                val name = asset.optString("name", "")
                if (name.endsWith(".apk", ignoreCase = true)) {
                    apkUrl = asset.optString("browser_download_url", "")
                    break
                }
            }
            if (tag.isEmpty() || apkUrl.isEmpty()) return null
            ReleaseInfo(tag, notes, apkUrl)
        }.getOrNull()
    }

    private fun getCurrentVersionName(context: Context): String {
        return runCatching {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    android.content.pm.PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            info.versionName?.removePrefix("v")?.trim() ?: "1.0.0"
        }.getOrDefault("1.0.0")
    }

    internal fun isNewerVersion(remote: String, local: String): Boolean {
        val rParts = remote.split(".").map { it.toIntOrNull() ?: 0 }
        val lParts = local.split(".").map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(rParts.size, lParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val l = lParts.getOrElse(i) { 0 }
            if (r > l) return true
            if (r < l) return false
        }
        return false
    }
}
