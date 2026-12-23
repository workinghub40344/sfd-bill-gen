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
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

data class ReleaseInfo(
    val versionTag: String,
    val releaseNotes: String,
    val apkDownloadUrl: String,
    val adminForced: Boolean = false
)

data class AdminReleaseGate(
    val isEnabled: Boolean,
    val versionTag: String,
    val notes: String,
    val forceUpdate: Boolean,
    val customApkUrl: String
)

object AppUpdater {
    private const val LATEST_RELEASE_API = "https://api.github.com/repos/workinghub40344/sfd-bill-gen/releases/latest"
    private const val SUPABASE_GATE_URL =
        "https://inqsqstjqvjzaavlbroc.supabase.co/rest/v1/feature_toggles?id=eq.cfg_app_release&select=*"
    private const val PREFS_NAME = "sfd_updater_prefs"
    private const val KEY_SEEN_VERSION = "seen_version"
    private const val KEY_DISMISS_COUNT = "dismiss_count"

    private val executor = Executors.newSingleThreadExecutor()
    private var promptedThisSession = false

    fun checkForUpdateOnLaunch(activity: Activity) {
        if (promptedThisSession) return
        promptedThisSession = true
        runUpdateCheck(activity, manualTrigger = false)
    }

    fun checkForUpdateManual(activity: Activity) {
        Toast.makeText(activity, "Update check ho raha hai...", Toast.LENGTH_SHORT).show()
        runUpdateCheck(activity, manualTrigger = true)
    }

    private fun runUpdateCheck(activity: Activity, manualTrigger: Boolean) {
        executor.execute {
            val currentVersion = getCurrentVersionName(activity)
            val gate = fetchAdminReleaseGate()

            // Respect Admin "Update Release" toggle!
            if (gate == null || !gate.isEnabled) {
                if (manualTrigger) {
                    activity.runOnUiThread {
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            Toast.makeText(
                                activity,
                                "Aap latest version (v$currentVersion) chala rahe hain.",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
                return@execute
            }

            // Try custom APK URL if admin specified one, else fetch latest APK asset from GitHub Releases
            val ghRelease = fetchLatestGithubRelease()
            val targetTag = when {
                ghRelease != null && isNewerVersion(ghRelease.versionTag, gate.versionTag) -> ghRelease.versionTag
                gate.versionTag.isNotBlank() -> gate.versionTag
                ghRelease != null -> ghRelease.versionTag
                else -> ""
            }
            val apkUrl = gate.customApkUrl.ifBlank { ghRelease?.apkDownloadUrl.orEmpty() }

            if (targetTag.isBlank() || apkUrl.isBlank() || !isNewerVersion(targetTag, currentVersion)) {
                if (manualTrigger) {
                    activity.runOnUiThread {
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            Toast.makeText(
                                activity,
                                "Aap already latest version (v$currentVersion) par hain!",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                }
                return@execute
            }

            val combinedNotes = gate.notes.ifBlank { ghRelease?.releaseNotes.orEmpty() }
            val release = ReleaseInfo(
                versionTag = targetTag,
                releaseNotes = combinedNotes,
                apkDownloadUrl = apkUrl,
                adminForced = gate.forceUpdate
            )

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

            val isForced = release.adminForced || dismissCount >= 2

            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                showUpdateDialog(activity, release, isForced, dismissCount)
            }
        }
    }

    private fun fetchAdminReleaseGate(): AdminReleaseGate? {
        return runCatching {
            val conn = (URL(SUPABASE_GATE_URL).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6000
                readTimeout = 6000
                setRequestProperty("apikey", BuildConfig.SUPABASE_KEY)
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode !in 200..299) {
                conn.disconnect()
                return null
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val arr = JSONArray(body)
            if (arr.length() == 0) return null
            val row = arr.getJSONObject(0)
            val enabled = row.optBoolean("is_enabled", false)
            val desc = runCatching { JSONObject(row.optString("description", "{}")) }
                .getOrDefault(JSONObject())
            AdminReleaseGate(
                isEnabled = enabled,
                versionTag = desc.optString("version", "").removePrefix("v").trim(),
                notes = desc.optString("notes", "").trim(),
                forceUpdate = desc.optBoolean("force_update", false),
                customApkUrl = desc.optString("apk_url", "").trim()
            )
        }.getOrNull()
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
            "Naya Update Aaya Hai! (v${release.versionTag})"
        }
        val notes = release.releaseNotes.trim().ifBlank {
            "Naya update available hai. Behtar speed aur naye features ke liye update karein."
        }
        val msg = if (isForced) {
            "$notes\n\nAb aage badhne ke liye yeh update install karna zaroori hai."
        } else {
            notes
        }

        val recordDismiss = {
            activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putInt(KEY_DISMISS_COUNT, currentDismissCount + 1)
                .apply()
        }

        UiDialogs.showActionDialog(
            activity = activity,
            icon = if (isForced) "🚨" else "🚀",
            title = title,
            message = msg,
            primaryText = "⬇️ Update Now",
            primaryColor = android.graphics.Color.parseColor("#1B5E20"),
            cancelText = if (isForced) null else "Later",
            cancelable = !isForced,
            onCancel = if (isForced) null else recordDismiss,
            onPrimary = {
                downloadAndInstall(activity, release.apkDownloadUrl, isForced)
            }
        )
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

    private fun fetchLatestGithubRelease(): ReleaseInfo? {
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

    fun getCurrentVersionName(context: Context): String {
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
