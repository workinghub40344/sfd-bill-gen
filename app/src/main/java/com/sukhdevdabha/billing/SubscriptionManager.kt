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
    val boundDeviceId: String,
    val boundDeviceName: String,
    val localDeviceId: String,
    val localDeviceName: String,
    val reason: String
)

object SubscriptionManager {
    private const val SUPABASE_BASE = "https://inqsqstjqvjzaavlbroc.supabase.co/rest/v1/feature_toggles"
    private val SUPABASE_KEY = BuildConfig.SUPABASE_KEY
    private const val DEFAULT_WHATSAPP = "8504866930"

    private const val PREFS_NAME = "sukhdev_lic_cache"
    private const val KEY_USER_ID = "saved_user_id"
    private const val KEY_PAYLOAD = "payload"
    private const val KEY_SIG = "sig"
    private const val KEY_LAST_SEEN = "last_seen_date"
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
    fun getLocalDeviceId(context: Context): String {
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

    fun getLocalDeviceName(): String {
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
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .remove(KEY_USER_ID)
            .remove(KEY_PAYLOAD)
            .remove(KEY_SIG)
            .apply()
    }

    private fun normalizeUserId(raw: String): String {
        return raw.trim().lowercase(Locale.US).removePrefix("usr_")
    }

    private fun fetchRow(rowId: String): JSONObject? {
        val encoded = URLEncoder.encode(rowId, "UTF-8")
        val url = URL("$SUPABASE_BASE?id=eq.$encoded&select=*")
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
        return if (arr.length() > 0) arr.getJSONObject(0) else null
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
            val row = fetchRow(rowId)
                ?: throw IllegalStateException("User ID '$cleanId' nahi mila. Admin se check karwayein.")

            val descStr = row.optString("description", "{}")
            val desc = runCatching { JSONObject(descStr) }.getOrDefault(JSONObject())
            val expectedPass = desc.optString("password", "")
            if (expectedPass.isBlank() || expectedPass != passwordInput) {
                throw IllegalStateException("Galat Password. Sahi Password dalein.")
            }

            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_USER_ID, cleanId)
                .apply()

            processServerRow(context, cleanId, rowId, row, desc)
        }
    }

    fun syncFromServer(context: Context): Result<LicenseState> {
        return runCatching {
            val userId = getSavedUserId(context)
            if (userId.isBlank()) {
                return@runCatching notLoggedInState(context)
            }
            val rowId = "usr_$userId"
            val row = fetchRow(rowId) ?: run {
                val blocked = JSONObject().apply {
                    put("user_id", userId)
                    put("shop_name", "SFD Bill Gen")
                    put("is_enabled", false)
                    put("status", "blocked")
                    put("plan", "trial")
                    put("active_price", 0)
                    put("monthly_price", 99)
                    put("quarterly_price", 269)
                    put("yearly_price", 999)
                    put("expiry_date", "")
                    put("trial_days", 0)
                    put("whatsapp", DEFAULT_WHATSAPP)
                    put("upi_id", "")
                    put("device_id", "")
                    put("device_name", "")
                }
                saveCache(context, blocked)
                return@runCatching evaluateCache(context, blocked, todayStr(), "")
            }

            val desc = runCatching { JSONObject(row.optString("description", "{}")) }
                .getOrDefault(JSONObject())
            processServerRow(context, userId, rowId, row, desc)
        }
    }

    fun submitUtr(context: Context, planName: String, amount: Int, utrNumber: String): Result<Unit> {
        return runCatching {
            val userId = getSavedUserId(context)
            if (userId.isBlank()) throw IllegalStateException("Login required")
            val rowId = "usr_$userId"
            val row = fetchRow(rowId) ?: throw IllegalStateException("Account not found")
            val desc = runCatching { JSONObject(row.optString("description", "{}")) }
                .getOrDefault(JSONObject())
            val note = "${planName.uppercase(Locale.US)} ₹$amount | UTR: ${utrNumber.trim()} | ${todayStr()}"
            desc.put("utr_note", note)
            patchDescription(rowId, desc)
        }
    }

    private fun processServerRow(
        context: Context,
        userId: String,
        rowId: String,
        row: JSONObject,
        desc: JSONObject
    ): LicenseState {
        val localDevId = getLocalDeviceId(context)
        val localDevName = getLocalDeviceName()

        var boundDevId = desc.optString("device_id", "").trim()
        var boundDevName = desc.optString("device_name", "").trim()
        var history = desc.optString("device_history", "").trim()

        var needsPatch = false
        if (boundDevId.isBlank()) {
            boundDevId = localDevId
            boundDevName = localDevName
            desc.put("device_id", boundDevId)
            desc.put("device_name", boundDevName)
            val tag = "$localDevName ($localDevId)"
            history = if (history.isBlank()) tag else if (!history.contains(localDevId)) "$history, $tag" else history
            desc.put("device_history", history)
            needsPatch = true
        } else if (boundDevId != localDevId) {
            val blockedTag = "$localDevName ($localDevId) [Blocked]"
            if (!history.contains(localDevId)) {
                history = if (history.isBlank()) blockedTag else "$history, $blockedTag"
                desc.put("device_history", history)
                needsPatch = true
            }
        } else if (boundDevName != localDevName) {
            boundDevName = localDevName
            desc.put("device_name", localDevName)
            needsPatch = true
        }

        if (needsPatch) {
            runCatching { patchDescription(rowId, desc) }
        }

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
        val upiId = desc.optString("upi_id", "").trim()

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
            put("device_name", boundDevName)
        }

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val prevLastSeen = prefs.getString(KEY_LAST_SEEN, "") ?: ""
        saveCache(context, cacheObj)
        return evaluateCache(context, cacheObj, todayStr(), prevLastSeen)
    }

    private fun saveCache(context: Context, cacheObj: JSONObject) {
        val payload = cacheObj.toString()
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val today = todayStr()
        val prevLastSeen = prefs.getString(KEY_LAST_SEEN, "") ?: ""
        val newLastSeen = if (today > prevLastSeen) today else prevLastSeen

        prefs.edit()
            .putString(KEY_PAYLOAD, payload)
            .putString(KEY_SIG, sign(payload))
            .putString(KEY_LAST_SEEN, newLastSeen)
            .apply()
    }

    fun checkOfflineState(context: Context): LicenseState {
        val userId = getSavedUserId(context)
        if (userId.isBlank()) {
            return notLoggedInState(context)
        }
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val payload = prefs.getString(KEY_PAYLOAD, null)
        val sig = prefs.getString(KEY_SIG, null)
        val lastSeen = prefs.getString(KEY_LAST_SEEN, "") ?: ""
        val today = todayStr()

        if (payload.isNullOrBlank() || sig != sign(payload)) {
            return buildBlockedState(
                context = context,
                lockReason = LockReason.SYNC_REQUIRED,
                userId = userId,
                reason = "Verification ke liye Internet ON karke Retry karein."
            )
        }

        val obj = runCatching { JSONObject(payload) }.getOrNull()
            ?: return buildBlockedState(
                context = context,
                lockReason = LockReason.SYNC_REQUIRED,
                userId = userId,
                reason = "License data corrupt hai. Internet ON karke Retry karein."
            )

        val state = evaluateCache(context, obj, today, lastSeen)
        if (state.isAllowed && today > lastSeen) {
            prefs.edit().putString(KEY_LAST_SEEN, today).apply()
        }
        return state
    }

    private fun evaluateCache(
        context: Context,
        obj: JSONObject,
        today: String,
        lastSeen: String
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
        val upiId = obj.optString("upi_id", "")
        val boundDevId = obj.optString("device_id", "")
        val boundDevName = obj.optString("device_name", "")
        val localDevId = getLocalDeviceId(context)
        val localDevName = getLocalDeviceName()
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
            boundDeviceId = boundDevId,
            boundDeviceName = boundDevName,
            localDeviceId = localDevId,
            localDeviceName = localDevName,
            reason = reasonText
        )

        if (boundDevId.isNotBlank() && boundDevId != localDevId) {
            val activePhone = boundDevName.ifBlank { boundDevId.take(8) }
            return makeState(
                false,
                LockReason.DEVICE_MISMATCH,
                "User ID '$userId' abhi dusre device ($activePhone) par active hai.\nEk subscription sirf 1 device par chalega. Admin se Device Reset karwayein."
            )
        }

        if (!isEnabled || status == "blocked") {
            return makeState(
                false,
                LockReason.ADMIN_BLOCKED,
                "Aapka app Admin dwara temporarily band (Pause) kiya gaya hai.\nChalu karwane ke liye Admin se WhatsApp par contact karein."
            )
        }

        if (lastSeen.isNotBlank() && today < lastSeen) {
            return makeState(
                false,
                LockReason.DATE_TAMPERED,
                "Phone ki date piche ki gayi hai ($today < $lastSeen).\nSahi date set karke Internet ON karein aur Retry dabayein."
            )
        }

        if (status == "trial" || plan == "trial") {
            if (expiry.isBlank() || today > expiry || trialDays <= 0) {
                return makeState(
                    false,
                    LockReason.TRIAL_EXPIRED,
                    "Aapka Free Trial period ($expiry) samapt ho gaya hai.\nAage billing chalu rakhne ke liye niche diya gaya plan chunein."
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
                "Aapka ${plan.replaceFirstChar { it.uppercase() }} plan (₹$activePrice) $expiry ko expire ho gaya hai.\nRenew karne ke liye plan chunein ya WhatsApp karein."
            )
        }

        return makeState(
            true,
            LockReason.NONE,
            "Active ${plan.replaceFirstChar { it.uppercase() }} Plan (₹$activePrice) till $expiry"
        )
    }

    private fun notLoggedInState(context: Context): LicenseState {
        return buildBlockedState(
            context = context,
            lockReason = LockReason.NOT_LOGGED_IN,
            userId = "",
            reason = "Login required"
        )
    }

    private fun buildBlockedState(
        context: Context,
        lockReason: LockReason,
        userId: String,
        reason: String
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
        upiId = "",
        boundDeviceId = "",
        boundDeviceName = "",
        localDeviceId = getLocalDeviceId(context),
        localDeviceName = getLocalDeviceName(),
        reason = reason
    )
}
