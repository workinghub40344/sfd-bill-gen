package com.sukhdevdabha.billing

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class LicenseState(
    val isAllowed: Boolean,
    val isEnabled: Boolean,
    val plan: String,
    val price: Int,
    val expiryDate: String,
    val whatsapp: String,
    val reason: String
)

object SubscriptionManager {
    private const val SUPABASE_URL = "https://inqsqstjqvjzaavlbroc.supabase.co/rest/v1/feature_toggles?id=eq.lic_sukhdev_dabha&select=*"
    private val SUPABASE_KEY = BuildConfig.SUPABASE_KEY
    private const val DEFAULT_WHATSAPP = "8504866930"

    private const val PREFS_NAME = "sukhdev_lic_cache"
    private const val KEY_PAYLOAD = "payload"
    private const val KEY_SIG = "sig"
    private const val KEY_LAST_SEEN = "last_seen_date"
    private const val HMAC_SECRET = "SukhdevDabha_2026_Lic_Key_#91"

    private fun todayStr(): String {
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    }

    private fun sign(data: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(HMAC_SECRET.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(data.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    fun syncFromServer(context: Context): Result<LicenseState> {
        return runCatching {
            val url = URL(SUPABASE_URL)
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 7000
                readTimeout = 7000
                setRequestProperty("apikey", SUPABASE_KEY)
                setRequestProperty("Accept", "application/json")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()

            val arr = JSONArray(body)
            if (arr.length() == 0) {
                throw IllegalStateException("License record not found")
            }
            val row = arr.getJSONObject(0)
            val isEnabled = row.optBoolean("is_enabled", false)
            val descStr = row.optString("description", "{}")
            val desc = runCatching { JSONObject(descStr) }.getOrDefault(JSONObject())

            val plan = desc.optString("plan", "monthly")
            val price = desc.optInt("price", 99)
            val expiry = desc.optString("expiry_date", "2026-12-31")
            val whatsapp = desc.optString("whatsapp", DEFAULT_WHATSAPP).ifBlank { DEFAULT_WHATSAPP }

            val cacheObj = JSONObject().apply {
                put("is_enabled", isEnabled)
                put("plan", plan)
                put("price", price)
                put("expiry_date", expiry)
                put("whatsapp", whatsapp)
            }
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

            evaluate(isEnabled, plan, price, expiry, whatsapp, today, prevLastSeen)
        }
    }

    fun checkOfflineState(context: Context): LicenseState {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val payload = prefs.getString(KEY_PAYLOAD, null)
        val sig = prefs.getString(KEY_SIG, null)
        val lastSeen = prefs.getString(KEY_LAST_SEEN, "") ?: ""
        val today = todayStr()

        if (payload.isNullOrBlank() || sig != sign(payload)) {
            return LicenseState(
                isAllowed = false,
                isEnabled = false,
                plan = "monthly",
                price = 99,
                expiryDate = "",
                whatsapp = DEFAULT_WHATSAPP,
                reason = "Pehli baar ya verification ke liye Internet ON karke Retry karein."
            )
        }

        val obj = runCatching { JSONObject(payload) }.getOrNull()
            ?: return LicenseState(false, false, "monthly", 99, "", DEFAULT_WHATSAPP, "License data error. Internet ON karke Retry karein.")

        val isEnabled = obj.optBoolean("is_enabled", false)
        val plan = obj.optString("plan", "monthly")
        val price = obj.optInt("price", 99)
        val expiry = obj.optString("expiry_date", "")
        val whatsapp = obj.optString("whatsapp", DEFAULT_WHATSAPP).ifBlank { DEFAULT_WHATSAPP }

        val state = evaluate(isEnabled, plan, price, expiry, whatsapp, today, lastSeen)
        if (state.isAllowed && today > lastSeen) {
            prefs.edit().putString(KEY_LAST_SEEN, today).apply()
        }
        return state
    }

    private fun evaluate(
        isEnabled: Boolean,
        plan: String,
        price: Int,
        expiry: String,
        whatsapp: String,
        today: String,
        lastSeen: String
    ): LicenseState {
        if (!isEnabled) {
            return LicenseState(
                isAllowed = false,
                isEnabled = false,
                plan = plan,
                price = price,
                expiryDate = expiry,
                whatsapp = whatsapp,
                reason = "App Admin dwara band (Paused) kiya gaya hai.\nChalu karwane ke liye payment karein."
            )
        }
        if (lastSeen.isNotBlank() && today < lastSeen) {
            return LicenseState(
                isAllowed = false,
                isEnabled = true,
                plan = plan,
                price = price,
                expiryDate = expiry,
                whatsapp = whatsapp,
                reason = "Phone ki date piche ki gayi hai ($today < $lastSeen).\nSahi date set karke Internet se Retry karein."
            )
        }
        if (expiry.isBlank() || today > expiry) {
            return LicenseState(
                isAllowed = false,
                isEnabled = true,
                plan = plan,
                price = price,
                expiryDate = expiry,
                whatsapp = whatsapp,
                reason = "Aapka $plan plan (₹$price) $expiry ko expire ho gaya hai.\nRenew karne ke liye niche WhatsApp par contact karein."
            )
        }
        return LicenseState(
            isAllowed = true,
            isEnabled = true,
            plan = plan,
            price = price,
            expiryDate = expiry,
            whatsapp = whatsapp,
            reason = "Active till $expiry"
        )
    }
}
