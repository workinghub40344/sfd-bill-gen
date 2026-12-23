package com.sukhdevdabha.billing

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

enum class LockReason {
    NONE,
    NOT_LOGGED_IN,
    ADMIN_BLOCKED,
    TRIAL_EXPIRED,
    SUBSCRIPTION_EXPIRED,
    DEVICE_MISMATCH,
    DATE_TAMPERED,
    OFFLINE_CAP_EXCEEDED,
    SYNC_REQUIRED
}

data class LicenseState(
    val isAllowed: Boolean,
    val lockReason: LockReason,
    val userId: String,
    val shopName: String,
    val isEnabled: Boolean,
    val status: String,
    val plan: String,
    val activePrice: Int,
    val monthlyPrice: Int,
    val quarterlyPrice: Int,
    val yearlyPrice: Int,
    val expiryDate: String,
    val trialDays: Int,
    val daysRemaining: Long,
    val whatsapp: String,
    val upiId: String,
    val broadcastMessage: String,
    val maxOfflineDays: Int,
    val reason: String,
    val unlockedThemes: String = "classic",
    val forcedNotice: String = ""
)

object SubscriptionManager {
    private const val SUPABASE_BASE = "https://inqsqstjqvjzaavlbroc.supabase.co/rest/v1/feature_toggles"
    private val SUPABASE_KEY = BuildConfig.SUPABASE_KEY
    private const val DEFAULT_WHATSAPP = "8504866930"
    const val DEFAULT_UPI_ID = "somecreative911674@axl"
    private const val DEFAULT_MAX_OFFLINE_DAYS = 7

    private const val PREFS_NAME = "sukhdev_lic_cache"
    private const val KEY_USER_ID = "saved_user_id"
    private const val KEY_SESSION_TOKEN = "saved_session_token"
    private const val KEY_PASS_SIG = "saved_pass_sig"
    private const val KEY_PAYLOAD = "payload"
    private const val KEY_SIG = "sig"
    private const val KEY_LAST_SEEN = "last_seen_date"
    private const val KEY_LAST_ONLINE_SYNC = "last_online_sync"
    private const val KEY_FALLBACK_DEV_ID = "fallback_device_id"
    private const val HMAC_SECRET = "SukhdevDabha_2026_Lic_Key_#91"

    private fun todayStr(): String {
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    }

    private fun calcDaysRemaining(today: String, expiry: String): Long {
        if (expiry.isBlank()) return 0L
        return runCatching {
            val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val d1 = sdf.parse(today) ?: return 0L
            val d2 = sdf.parse(expiry) ?: return 0L
            TimeUnit.MILLISECONDS.toDays(d2.time - d1.time)
        }.getOrDefault(0L)
    }

    private fun sign(data: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(HMAC_SECRET.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(data.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    @SuppressLint("HardwareIds")
    private fun getLocalDeviceId(context: Context): String {
        val androidId = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull()
        if (!androidId.isNullOrBlank() && androidId != "9774d56d682e549c") {
            return androidId
        }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_FALLBACK_DEV_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val generated = UUID.randomUUID().toString().take(16)
        prefs.edit().putString(KEY_FALLBACK_DEV_ID, generated).apply()
        return generated
    }

    private fun getLocalDeviceName(): String {
        val mfg = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        val combined = if (model.startsWith(mfg, ignoreCase = true)) model else "$mfg $model".trim()
        return combined.replaceFirstChar { it.uppercase() }.ifBlank { "Android Device" }
    }

    fun getSavedUserId(context: Context): String {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_USER_ID, "") ?: ""
    }

    fun logout(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .remove(KEY_USER_ID)
            .remove(KEY_SESSION_TOKEN)
            .remove(KEY_PASS_SIG)
            .remove(KEY_PAYLOAD)
            .remove(KEY_SIG)
            .apply()
    }

    private fun normalizeUserId(raw: String): String {
        return raw.trim().lowercase(Locale.US).removePrefix("usr_")
    }

    private fun fetchUserAndBroadcast(rowId: String): Pair<JSONObject?, String> {
        val encoded = URLEncoder.encode(rowId, "UTF-8")
        val url = URL("$SUPABASE_BASE?id=in.($encoded,cfg_broadcast)&select=*")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("apikey", SUPABASE_KEY)
            setRequestProperty("Accept", "application/json")
        }
        val code = conn.responseCode
        val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.use { it.readText() } ?: ""
        conn.disconnect()
        if (code !in 200..299) {
            throw IllegalStateException("Server error HTTP $code")
        }
        val arr = JSONArray(body)
        var userRow: JSONObject? = null
        var broadcastMsg = ""
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val id = o.optString("id")
            if (id == rowId) {
                userRow = o
            } else if (id == "cfg_broadcast" && o.optBoolean("is_enabled", false)) {
                val bDesc = runCatching { JSONObject(o.optString("description", "{}")) }
                    .getOrNull()
                broadcastMsg = bDesc?.optString("message", "")?.trim() ?: ""
            }
        }
        return userRow to broadcastMsg
    }

    private fun patchDescription(rowId: String, desc: JSONObject) {
        val encoded = URLEncoder.encode(rowId, "UTF-8")
        val url = URL("$SUPABASE_BASE?id=eq.$encoded")
        val bodyObj = JSONObject().apply {
            put("description", desc.toString())
        }
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "PATCH"
            connectTimeout = 8000
            readTimeout = 8000
            doOutput = true
            setRequestProperty("apikey", SUPABASE_KEY)
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Prefer", "return=minimal")
            outputStream.use { it.write(bodyObj.toString().toByteArray(Charsets.UTF_8)) }
        }
        val code = conn.responseCode
        conn.disconnect()
        if (code !in 200..299) {
            throw IllegalStateException("Update failed HTTP $code")
        }
    }

    fun login(context: Context, userIdInput: String, passwordInput: String): Result<LicenseState> {
        return runCatching {
            val cleanId = normalizeUserId(userIdInput)
            if (cleanId.isBlank() || passwordInput.isBlank()) {
                throw IllegalArgumentException("User ID aur Password dono bharein.")
            }
            val rowId = "usr_$cleanId"
            val (row, broadcastMsg) = fetchUserAndBroadcast(rowId)
            if (row == null) {
                throw IllegalStateException("User ID '$cleanId' nahi mila. Admin se check karwayein.")
            }

            val descStr = row.optString("description", "{}")
            val desc = runCatching { JSONObject(descStr) }.getOrDefault(JSONObject())
            val expectedPass = desc.optString("password", "")
            if (expectedPass.isBlank() || expectedPass != passwordInput) {
                throw IllegalStateException("Galat Password. Sahi Password dalein.")
            }

            val localDevId = getLocalDeviceId(context)
            val localDevName = getLocalDeviceName()
            var boundDevId = desc.optString("device_id", "").trim()
            var history = desc.optString("device_history", "").trim()

            if (boundDevId.isBlank() || boundDevId == localDevId) {
                val newToken = UUID.randomUUID().toString().take(8)
                desc.put("device_id", localDevId)
                desc.put("device_name", localDevName)
                desc.put("session_token", newToken)
                desc.put("app_version", BuildConfig.VERSION_NAME)
                desc.put("last_sync", todayStr())
                val tag = "$localDevName ($localDevId)"
                if (!history.contains(localDevId)) {
                    history = if (history.isBlank()) tag else "$history, $tag"
                    desc.put("device_history", history)
                }
                patchDescription(rowId, desc)
                boundDevId = localDevId

                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                    .putString(KEY_USER_ID, cleanId)
                    .putString(KEY_SESSION_TOKEN, newToken)
                    .putString(KEY_PASS_SIG, sign(expectedPass))
                    .apply()
            } else {
                val blockedTag = "$localDevName ($localDevId) [Blocked]"
                if (!history.contains(localDevId)) {
                    history = if (history.isBlank()) blockedTag else "$history, $blockedTag"
                    desc.put("device_history", history)
                    runCatching { patchDescription(rowId, desc) }
                }
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                    .putString(KEY_USER_ID, cleanId)
                    .putString(KEY_SESSION_TOKEN, "")
                    .putString(KEY_PASS_SIG, sign(expectedPass))
                    .apply()
            }

            buildAndCacheState(context, cleanId, row, desc, boundDevId, broadcastMsg)
        }
    }

    fun syncFromServer(context: Context): Result<LicenseState> {
        return runCatching {
            val userId = getSavedUserId(context)
            if (userId.isBlank()) {
                return@runCatching notLoggedInState()
            }
            val rowId = "usr_$userId"
            val (row, broadcastMsg) = fetchUserAndBroadcast(rowId)
            if (row == null) {
                logout(context)
                return@runCatching notLoggedInState("Account update ya remove hua hai. Dobara login karein.")
            }

            val desc = runCatching { JSONObject(row.optString("description", "{}")) }
                .getOrDefault(JSONObject())

            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val localDevId = getLocalDeviceId(context)
            val localDevName = getLocalDeviceName()
            val localToken = prefs.getString(KEY_SESSION_TOKEN, "") ?: ""
            val localPassSig = prefs.getString(KEY_PASS_SIG, "") ?: ""

            val boundDevId = desc.optString("device_id", "").trim()
            val serverToken = desc.optString("session_token", "").trim()
            val serverPass = desc.optString("password", "")

            if (boundDevId.isBlank()) {
                logout(context)
                return@runCatching notLoggedInState("Admin ne aapka device reset kiya hai. Dobara login karein.")
            }

            if (localPassSig.isNotBlank() && serverPass.isNotBlank() && sign(serverPass) != localPassSig) {
                logout(context)
                return@runCatching notLoggedInState("Password badal diya gaya hai. Naye password se login karein.")
            }

            if (boundDevId == localDevId && serverToken.isNotBlank() && localToken.isNotBlank() && serverToken != localToken) {
                logout(context)
                return@runCatching notLoggedInState("Session expire ho gaya hai. Dobara login karein.")
            }

            var needsPatch = false
            var history = desc.optString("device_history", "").trim()
            val today = todayStr()
            if (boundDevId != localDevId) {
                val blockedTag = "$localDevName ($localDevId) [Blocked]"
                if (!history.contains(localDevId)) {
                    history = if (history.isBlank()) blockedTag else "$history, $blockedTag"
                    desc.put("device_history", history)
                    needsPatch = true
                }
            } else {
                if (desc.optString("device_name", "") != localDevName) {
                    desc.put("device_name", localDevName)
                    needsPatch = true
                }
                if (desc.optString("app_version", "") != BuildConfig.VERSION_NAME) {
                    desc.put("app_version", BuildConfig.VERSION_NAME)
                    needsPatch = true
                }
                if (desc.optString("last_sync", "") != today) {
                    desc.put("last_sync", today)
                    needsPatch = true
                }
            }
            if (needsPatch) {
                runCatching { patchDescription(rowId, desc) }
            }

            buildAndCacheState(context, userId, row, desc, boundDevId, broadcastMsg)
        }
    }

    private fun buildAndCacheState(
        context: Context,
        userId: String,
        row: JSONObject,
        desc: JSONObject,
        boundDevId: String,
        broadcastMsg: String
    ): LicenseState {
        val isEnabled = row.optBoolean("is_enabled", true)
        val shopName = row.optString("name", "").ifBlank { desc.optString("shop_name", "SFD Bill Gen") }
        val rawStatus = desc.optString("status", "trial").lowercase(Locale.US)
        val plan = desc.optString("plan", if (rawStatus == "trial") "trial" else "monthly").lowercase(Locale.US)
        val monthlyPrice = desc.optInt("monthly_price", 99)
        val quarterlyPrice = desc.optInt("quarterly_price", 269)
        val yearlyPrice = desc.optInt("yearly_price", 999)
        val activePrice = desc.optInt(
            "active_price",
            when (plan) {
                "monthly" -> monthlyPrice
                "quarterly" -> quarterlyPrice
                "yearly" -> yearlyPrice
                else -> 0
            }
        )
        val trialDays = desc.optInt("trial_days", 7)
        val expiry = if (rawStatus == "trial") {
            desc.optString("trial_expiry", desc.optString("expiry_date", ""))
        } else {
            desc.optString("expiry_date", "")
        }
        val whatsapp = desc.optString("whatsapp", DEFAULT_WHATSAPP).ifBlank { DEFAULT_WHATSAPP }
        val upiId = desc.optString("upi_id", DEFAULT_UPI_ID).ifBlank { DEFAULT_UPI_ID }
        val maxOfflineDays = desc.optInt("max_offline_days", DEFAULT_MAX_OFFLINE_DAYS).coerceAtLeast(1)
        val unlockedThemes = desc.optString("unlocked_themes", "classic").ifBlank { "classic" }

        val cacheObj = JSONObject().apply {
            put("user_id", userId)
            put("shop_name", shopName)
            put("is_enabled", isEnabled)
            put("status", rawStatus)
            put("plan", plan)
            put("active_price", activePrice)
            put("monthly_price", monthlyPrice)
            put("quarterly_price", quarterlyPrice)
            put("yearly_price", yearlyPrice)
            put("expiry_date", expiry)
            put("trial_days", trialDays)
            put("whatsapp", whatsapp)
            put("upi_id", upiId)
            put("device_id", boundDevId)
            put("broadcast_message", broadcastMsg)
            put("max_offline_days", maxOfflineDays)
            put("unlocked_themes", unlockedThemes)
        }

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val today = todayStr()
        val prevLastSeen = prefs.getString(KEY_LAST_SEEN, "") ?: ""
        saveCache(context, cacheObj, today)
        return evaluateCache(context, cacheObj, today, prevLastSeen, today)
    }

    private fun saveCache(context: Context, cacheObj: JSONObject, onlineSyncDate: String) {
        val payload = cacheObj.toString()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val prevLastSeen = prefs.getString(KEY_LAST_SEEN, "") ?: ""
        val newLastSeen = if (onlineSyncDate > prevLastSeen) onlineSyncDate else prevLastSeen

        prefs.edit()
            .putString(KEY_PAYLOAD, payload)
            .putString(KEY_SIG, sign(payload))
            .putString(KEY_LAST_SEEN, newLastSeen)
            .putString(KEY_LAST_ONLINE_SYNC, onlineSyncDate)
            .apply()
    }

    fun checkOfflineState(context: Context): LicenseState {
        val userId = getSavedUserId(context)
        if (userId.isBlank()) {
            return notLoggedInState()
        }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val payload = prefs.getString(KEY_PAYLOAD, null)
        val sig = prefs.getString(KEY_SIG, null)
        val lastSeen = prefs.getString(KEY_LAST_SEEN, "") ?: ""
        val lastOnlineSync = prefs.getString(KEY_LAST_ONLINE_SYNC, "") ?: ""
        val today = todayStr()

        if (payload.isNullOrBlank() || sig != sign(payload)) {
            return buildBlockedState(
                lockReason = LockReason.SYNC_REQUIRED,
                userId = userId,
                reason = "Verification ke liye Internet ON karke Refresh karein."
            )
        }

        val obj = runCatching { JSONObject(payload) }.getOrNull()
            ?: return buildBlockedState(
                lockReason = LockReason.SYNC_REQUIRED,
                userId = userId,
                reason = "License data error. Internet ON karke Refresh karein."
            )

        val state = evaluateCache(context, obj, today, lastSeen, lastOnlineSync)
        if (state.isAllowed && today > lastSeen) {
            prefs.edit().putString(KEY_LAST_SEEN, today).apply()
        }
        return state
    }

    private fun evaluateCache(
        context: Context,
        obj: JSONObject,
        today: String,
        lastSeen: String,
        lastOnlineSync: String
    ): LicenseState {
        val userId = obj.optString("user_id", getSavedUserId(context))
        val shopName = obj.optString("shop_name", "SFD Bill Gen")
        val isEnabled = obj.optBoolean("is_enabled", false)
        val status = obj.optString("status", "trial").lowercase(Locale.US)
        val plan = obj.optString("plan", "trial").lowercase(Locale.US)
        val activePrice = obj.optInt("active_price", 0)
        val monthlyPrice = obj.optInt("monthly_price", 99)
        val quarterlyPrice = obj.optInt("quarterly_price", 269)
        val yearlyPrice = obj.optInt("yearly_price", 999)
        val expiry = obj.optString("expiry_date", "")
        val trialDays = obj.optInt("trial_days", 7)
        val whatsapp = obj.optString("whatsapp", DEFAULT_WHATSAPP).ifBlank { DEFAULT_WHATSAPP }
        val upiId = obj.optString("upi_id", DEFAULT_UPI_ID).ifBlank { DEFAULT_UPI_ID }
        val boundDevId = obj.optString("device_id", "")
        val broadcastMsg = obj.optString("broadcast_message", "")
        val maxOfflineDays = obj.optInt("max_offline_days", DEFAULT_MAX_OFFLINE_DAYS).coerceAtLeast(1)
        val unlockedThemes = obj.optString("unlocked_themes", "classic").ifBlank { "classic" }
        val localDevId = getLocalDeviceId(context)
        val daysLeft = calcDaysRemaining(today, expiry)

        fun makeState(allowed: Boolean, lockReason: LockReason, reasonText: String) = LicenseState(
            isAllowed = allowed,
            lockReason = lockReason,
            userId = userId,
            shopName = shopName,
            isEnabled = isEnabled,
            status = status,
            plan = plan,
            activePrice = activePrice,
            monthlyPrice = monthlyPrice,
            quarterlyPrice = quarterlyPrice,
            yearlyPrice = yearlyPrice,
            expiryDate = expiry,
            trialDays = trialDays,
            daysRemaining = daysLeft,
            whatsapp = whatsapp,
            upiId = upiId,
            broadcastMessage = broadcastMsg,
            maxOfflineDays = maxOfflineDays,
            reason = reasonText,
            unlockedThemes = unlockedThemes
        )

        if (boundDevId.isBlank()) {
            return notLoggedInState("Session reset ho gaya hai. Dobara login karein.")
        }

        if (boundDevId != localDevId) {
            return makeState(
                false,
                LockReason.DEVICE_MISMATCH,
                "Yeh User ID pehle se kisi dusre phone par active hai.\nEk samay me sirf 1 phone par hi app chal sakta hai."
            )
        }

        if (!isEnabled || status == "blocked") {
            return makeState(
                false,
                LockReason.ADMIN_BLOCKED,
                "Aapka app Admin dwara band (Pause) kiya gaya hai.\nChalu karwane ke liye Pay Now ya WhatsApp par sampark karein."
            )
        }

        if (lastSeen.isNotBlank() && today < lastSeen) {
            return makeState(
                false,
                LockReason.DATE_TAMPERED,
                "Phone ki date piche ki gayi hai ($today < $lastSeen).\nSahi date set karke Internet ON karein aur Refresh dabayein."
            )
        }

        // Offline grace cap: require quick 1-sec online sync at least once every maxOfflineDays
        val daysSinceOnline = if (lastOnlineSync.isBlank()) 999L else calcDaysRemaining(lastOnlineSync, today)
        if (daysSinceOnline > maxOfflineDays.toLong()) {
            return makeState(
                false,
                LockReason.OFFLINE_CAP_EXCEEDED,
                "App $daysSinceOnline dino se offline chal raha hai (Limit: $maxOfflineDays din).\nKripya Internet ON karke Refresh Status dabayein."
            )
        }

        if (status == "trial" || plan == "trial") {
            if (expiry.isBlank() || today > expiry || trialDays <= 0) {
                return makeState(
                    false,
                    LockReason.TRIAL_EXPIRED,
                    "Aapka Free Trial period ($expiry) samapt ho gaya hai.\nBilling jaari rakhne ke liye niche plan chunein aur Pay karein."
                )
            }
            return makeState(
                true,
                LockReason.NONE,
                "Trial Period active • $daysLeft din baaki (Till $expiry)"
            )
        }

        if (expiry.isBlank() || today > expiry) {
            return makeState(
                false,
                LockReason.SUBSCRIPTION_EXPIRED,
                "Aapka ${plan.replaceFirstChar { it.uppercase() }} plan (₹$activePrice) $expiry ko expire ho gaya hai.\nRenew karne ke liye plan chunein aur Pay karein."
            )
        }

        return makeState(
            true,
            LockReason.NONE,
            "Active ${plan.replaceFirstChar { it.uppercase() }} Plan (₹$activePrice) till $expiry"
        )
    }

    private fun notLoggedInState(forcedNotice: String = ""): LicenseState {
        return buildBlockedState(
            lockReason = LockReason.NOT_LOGGED_IN,
            userId = "",
            reason = "Login required",
            forcedNotice = forcedNotice
        )
    }

    private fun buildBlockedState(
        lockReason: LockReason,
        userId: String,
        reason: String,
        forcedNotice: String = ""
    ) = LicenseState(
        isAllowed = false,
        lockReason = lockReason,
        userId = userId,
        shopName = "SFD Bill Gen",
        isEnabled = false,
        status = "trial",
        plan = "trial",
        activePrice = 0,
        monthlyPrice = 99,
        quarterlyPrice = 269,
        yearlyPrice = 999,
        expiryDate = "",
        trialDays = 0,
        daysRemaining = 0,
        whatsapp = DEFAULT_WHATSAPP,
        upiId = DEFAULT_UPI_ID,
        broadcastMessage = "",
        maxOfflineDays = DEFAULT_MAX_OFFLINE_DAYS,
        reason = reason,
        forcedNotice = forcedNotice
    )
}
