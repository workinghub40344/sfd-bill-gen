package com.sukhdevdabha.billing

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class BillLogEntry(
    val billNo: Int,
    val time: String,
    val qty: Int,
    val total: Int
)

data class DailySalesSummary(
    val date: String,
    val billsCount: Int,
    val itemsQty: Int,
    val totalAmount: Int,
    val logs: List<BillLogEntry>,
    val prevDate: String,
    val prevBills: Int,
    val prevAmount: Int
)

object SalesTracker {
    private const val PREFS_NAME = "sfd_daily_sales"
    private const val KEY_DATE = "sales_date"
    private const val KEY_BILLS = "today_bills"
    private const val KEY_QTY = "today_qty"
    private const val KEY_AMOUNT = "today_amount"
    private const val KEY_LOGS = "today_logs"
    private const val KEY_PREV_DATE = "prev_date"
    private const val KEY_PREV_BILLS = "prev_bills"
    private const val KEY_PREV_AMOUNT = "prev_amount"

    private fun todayDate(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    private fun nowTime(): String = SimpleDateFormat("hh:mm a", Locale.US).format(Date())

    private fun ensureRollover(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val today = todayDate()
        val storedDate = prefs.getString(KEY_DATE, "") ?: ""
        if (storedDate.isNotBlank() && storedDate != today) {
            val prevBills = prefs.getInt(KEY_BILLS, 0)
            val prevAmt = prefs.getInt(KEY_AMOUNT, 0)
            prefs.edit()
                .putString(KEY_PREV_DATE, storedDate)
                .putInt(KEY_PREV_BILLS, prevBills)
                .putInt(KEY_PREV_AMOUNT, prevAmt)
                .putString(KEY_DATE, today)
                .putInt(KEY_BILLS, 0)
                .putInt(KEY_QTY, 0)
                .putInt(KEY_AMOUNT, 0)
                .putString(KEY_LOGS, "[]")
                .apply()
        } else if (storedDate.isBlank()) {
            prefs.edit().putString(KEY_DATE, today).apply()
        }
    }

    fun recordSale(context: Context, billNo: Int, items: List<CartEntry>) {
        ensureRollover(context)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val qty = items.sumOf { it.quantity }
        val total = items.sumOf { it.unitPrice * it.quantity }

        val logsArr = runCatching { JSONArray(prefs.getString(KEY_LOGS, "[]")) }.getOrDefault(JSONArray())
        logsArr.put(JSONObject().apply {
            put("bill", billNo)
            put("time", nowTime())
            put("qty", qty)
            put("total", total)
        })
        // Keep up to last 100 entries for fast UI
        val trimmed = JSONArray()
        val start = (logsArr.length() - 100).coerceAtLeast(0)
        for (i in start until logsArr.length()) {
            trimmed.put(logsArr.getJSONObject(i))
        }

        prefs.edit()
            .putString(KEY_DATE, todayDate())
            .putInt(KEY_BILLS, prefs.getInt(KEY_BILLS, 0) + 1)
            .putInt(KEY_QTY, prefs.getInt(KEY_QTY, 0) + qty)
            .putInt(KEY_AMOUNT, prefs.getInt(KEY_AMOUNT, 0) + total)
            .putString(KEY_LOGS, trimmed.toString())
            .apply()
    }

    fun getSummary(context: Context): DailySalesSummary {
        ensureRollover(context)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val logsArr = runCatching { JSONArray(prefs.getString(KEY_LOGS, "[]")) }.getOrDefault(JSONArray())
        val logs = mutableListOf<BillLogEntry>()
        for (i in 0 until logsArr.length()) {
            val o = logsArr.getJSONObject(i)
            logs.add(
                BillLogEntry(
                    billNo = o.optInt("bill", 0),
                    time = o.optString("time", ""),
                    qty = o.optInt("qty", 0),
                    total = o.optInt("total", 0)
                )
            )
        }
        return DailySalesSummary(
            date = prefs.getString(KEY_DATE, todayDate()) ?: todayDate(),
            billsCount = prefs.getInt(KEY_BILLS, 0),
            itemsQty = prefs.getInt(KEY_QTY, 0),
            totalAmount = prefs.getInt(KEY_AMOUNT, 0),
            logs = logs,
            prevDate = prefs.getString(KEY_PREV_DATE, "") ?: "",
            prevBills = prefs.getInt(KEY_PREV_BILLS, 0),
            prevAmount = prefs.getInt(KEY_PREV_AMOUNT, 0)
        )
    }

    fun resetToday(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_DATE, todayDate())
            .putInt(KEY_BILLS, 0)
            .putInt(KEY_QTY, 0)
            .putInt(KEY_AMOUNT, 0)
            .putString(KEY_LOGS, "[]")
            .apply()
    }
}
