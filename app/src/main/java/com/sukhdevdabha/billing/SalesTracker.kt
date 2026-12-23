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
    val total: Int,
    val preview: String = "",
    val tableNote: String = "",
    val items: List<CartEntry> = emptyList()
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

    fun recordSale(context: Context, billNo: Int, items: List<CartEntry>, tableNote: String = "") {
        ensureRollover(context)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val qty = items.sumOf { it.quantity }
        val total = items.sumOf { it.unitPrice * it.quantity }

        val previewStr = items.take(3).joinToString(", ") { e ->
            val pTag = when (e.portion) {
                PortionType.HALF -> " (H)"
                PortionType.FULL -> " (F)"
                PortionType.SINGLE -> ""
            }
            "${e.quantity}x ${e.item.nameEn.ifBlank { e.item.nameHi }}$pTag"
        } + if (items.size > 3) " +${items.size - 3} more" else ""

        val itemsArr = JSONArray()
        for (e in items) {
            itemsArr.put(JSONObject().apply {
                put("num", e.item.number)
                put("hi", e.item.nameHi)
                put("en", e.item.nameEn)
                put("cat", e.item.category.name)
                put("portion", e.portion.name)
                put("price", e.unitPrice)
                put("qty", e.quantity)
            })
        }

        val logsArr = runCatching { JSONArray(prefs.getString(KEY_LOGS, "[]")) }.getOrDefault(JSONArray())
        logsArr.put(JSONObject().apply {
            put("bill", billNo)
            put("time", nowTime())
            put("qty", qty)
            put("total", total)
            put("preview", previewStr)
            put("note", tableNote)
            put("items", itemsArr)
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
            val parsedItems = mutableListOf<CartEntry>()
            val iArr = o.optJSONArray("items")
            if (iArr != null) {
                for (j in 0 until iArr.length()) {
                    val io = iArr.getJSONObject(j)
                    val cat = runCatching { MenuCategory.valueOf(io.optString("cat", "SABJIYAN")) }
                        .getOrDefault(MenuCategory.SABJIYAN)
                    val portion = runCatching { PortionType.valueOf(io.optString("portion", "SINGLE")) }
                        .getOrDefault(PortionType.SINGLE)
                    val menuItem = MenuItem(
                        number = io.optInt("num", 0),
                        nameHi = io.optString("hi", ""),
                        nameEn = io.optString("en", ""),
                        category = cat,
                        singlePrice = io.optInt("price", 0)
                    )
                    parsedItems.add(
                        CartEntry(
                            item = menuItem,
                            portion = portion,
                            unitPrice = io.optInt("price", 0),
                            quantity = io.optInt("qty", 1)
                        )
                    )
                }
            }
            logs.add(
                BillLogEntry(
                    billNo = o.optInt("bill", 0),
                    time = o.optString("time", ""),
                    qty = o.optInt("qty", 0),
                    total = o.optInt("total", 0),
                    preview = o.optString("preview", ""),
                    tableNote = o.optString("note", ""),
                    items = parsedItems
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
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_DATE, todayDate())
            .putInt(KEY_BILLS, 0)
            .putInt(KEY_QTY, 0)
            .putInt(KEY_AMOUNT, 0)
            .putString(KEY_LOGS, "[]")
            .apply()
    }
}
