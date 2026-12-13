package com.sukhdevdabha.billing

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

object EscPosPrinter {
    private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    private const val PAPER_WIDTH_PX = 576 // 80mm thermal printer = 576 dots @ 203 DPI
    private const val PADDING_X = 12

    fun renderReceiptBitmap(
        settings: ShopSettings,
        items: List<CartEntry>,
        billNumber: Int,
        tableNote: String,
        date: Date = Date()
    ): Bitmap {
        val dateStr = SimpleDateFormat("dd/MM/yyyy hh:mm a", Locale.getDefault()).format(date)
        val contentWidth = PAPER_WIDTH_PX - (PADDING_X * 2)

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 38f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subHeaderPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 22f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        }
        val boldPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 23f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val normalPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 22f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        }
        val smallPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 19f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        }
        val totalPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 30f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val linePaint = Paint().apply {
            color = Color.BLACK
            strokeWidth = 2f
        }

        // Build layouts to measure exact height
        val titleLayout = makeLayout(settings.shopName.ifBlank { "Sukhdev Dabha" }, titlePaint, contentWidth, Layout.Alignment.ALIGN_CENTER)
        val addressLayout = if (settings.address.isNotBlank()) {
            makeLayout(settings.address.trim(), subHeaderPaint, contentWidth, Layout.Alignment.ALIGN_CENTER)
        } else null
        val phoneLayout = if (settings.phone.isNotBlank()) {
            makeLayout("Ph: ${settings.phone.trim()}", subHeaderPaint, contentWidth, Layout.Alignment.ALIGN_CENTER)
        } else null

        val billMetaText = buildString {
            append("Bill No: #$billNumber    $dateStr")
            if (tableNote.isNotBlank()) {
                append("\nTable / Note: ${tableNote.trim()}")
            }
        }
        val metaLayout = makeLayout(billMetaText, normalPaint, contentWidth, Layout.Alignment.ALIGN_NORMAL)

        // Item column widths: Name (290), Qty (70), Rate (90), Amt (102) = 552
        val nameColWidth = 286
        val rowLayouts = items.map { entry ->
            val portionSuffix = when (entry.portion) {
                PortionType.HALF -> if (settings.printLangMode == PrintLangMode.ENGLISH_ONLY) " (Half)" else " (हाफ)"
                PortionType.FULL -> if (settings.printLangMode == PrintLangMode.ENGLISH_ONLY) " (Full)" else " (फुल)"
                PortionType.SINGLE -> ""
            }
            val displayName = when (settings.printLangMode) {
                PrintLangMode.HINDI_ONLY -> "${entry.item.nameHi}$portionSuffix"
                PrintLangMode.ENGLISH_ONLY -> "${entry.item.nameEn}$portionSuffix"
                PrintLangMode.HINDI_AND_ENGLISH -> "${entry.item.nameHi}$portionSuffix\n${entry.item.nameEn}"
            }
            val nameLayout = makeLayout(displayName, normalPaint, nameColWidth, Layout.Alignment.ALIGN_NORMAL)
            Pair(entry, nameLayout)
        }

        val footerLayout = if (settings.footerNote.isNotBlank()) {
            makeLayout(settings.footerNote.trim(), smallPaint, contentWidth, Layout.Alignment.ALIGN_CENTER)
        } else null

        // Calculate total height
        var totalHeight = 16
        totalHeight += titleLayout.height + 6
        if (addressLayout != null) totalHeight += addressLayout.height + 4
        if (phoneLayout != null) totalHeight += phoneLayout.height + 4
        totalHeight += 12 // divider
        totalHeight += metaLayout.height + 10
        totalHeight += 38 // table header + divider
        for ((_, layout) in rowLayouts) {
            totalHeight += maxOf(layout.height, 28) + 10
        }
        totalHeight += 14 // divider
        totalHeight += 46 // Grand Total
        totalHeight += 14 // divider
        if (footerLayout != null) totalHeight += footerLayout.height + 12
        totalHeight += 24

        val bitmap = Bitmap.createBitmap(PAPER_WIDTH_PX, totalHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)

        var y = 16f

        fun drawLayout(layout: StaticLayout, x: Float = PADDING_X.toFloat()) {
            canvas.save()
            canvas.translate(x, y)
            layout.draw(canvas)
            canvas.restore()
            y += layout.height
        }

        drawLayout(titleLayout)
        y += 6f
        if (addressLayout != null) {
            drawLayout(addressLayout)
            y += 4f
        }
        if (phoneLayout != null) {
            drawLayout(phoneLayout)
            y += 4f
        }

        y += 6f
        canvas.drawLine(PADDING_X.toFloat(), y, (PAPER_WIDTH_PX - PADDING_X).toFloat(), y, linePaint)
        y += 6f

        drawLayout(metaLayout)
        y += 6f
        canvas.drawLine(PADDING_X.toFloat(), y, (PAPER_WIDTH_PX - PADDING_X).toFloat(), y, linePaint)
        y += 6f

        // Table Header
        val qtyRightX = PADDING_X + 356f
        val rateRightX = PADDING_X + 446f
        val amtRightX = (PAPER_WIDTH_PX - PADDING_X).toFloat()

        val headerBaseline = y + 22f
        canvas.drawText("Item", PADDING_X.toFloat(), headerBaseline, boldPaint)
        drawRightAligned(canvas, "Qty", qtyRightX, headerBaseline, boldPaint)
        drawRightAligned(canvas, "Rate", rateRightX, headerBaseline, boldPaint)
        drawRightAligned(canvas, "Amt", amtRightX, headerBaseline, boldPaint)
        y += 30f
        canvas.drawLine(PADDING_X.toFloat(), y, (PAPER_WIDTH_PX - PADDING_X).toFloat(), y, linePaint)
        y += 8f

        // Rows
        for ((entry, nameLayout) in rowLayouts) {
            val rowTop = y
            canvas.save()
            canvas.translate(PADDING_X.toFloat(), rowTop)
            nameLayout.draw(canvas)
            canvas.restore()

            val numBaseline = rowTop + 22f
            drawRightAligned(canvas, "${entry.quantity}", qtyRightX, numBaseline, normalPaint)
            drawRightAligned(canvas, "${entry.unitPrice}", rateRightX, numBaseline, normalPaint)
            drawRightAligned(canvas, "${entry.lineTotal}", amtRightX, numBaseline, boldPaint)

            y += maxOf(nameLayout.height, 28) + 10f
        }

        canvas.drawLine(PADDING_X.toFloat(), y, (PAPER_WIDTH_PX - PADDING_X).toFloat(), y, linePaint)
        y += 10f

        // Grand Total
        val grandTotal = items.sumOf { it.lineTotal }
        val totalQty = items.sumOf { it.quantity }
        val totalBaseline = y + 28f
        canvas.drawText("TOTAL ($totalQty items)", PADDING_X.toFloat(), totalBaseline, boldPaint)
        drawRightAligned(canvas, "₹$grandTotal", amtRightX, totalBaseline, totalPaint)
        y += 40f

        canvas.drawLine(PADDING_X.toFloat(), y, (PAPER_WIDTH_PX - PADDING_X).toFloat(), y, linePaint)
        y += 10f

        if (footerLayout != null) {
            drawLayout(footerLayout)
        }

        return bitmap
    }

    fun renderDayReportBitmap(
        settings: ShopSettings,
        summary: DailySalesSummary
    ): Bitmap {
        val contentWidth = PAPER_WIDTH_PX - (PADDING_X * 2)
        val nowStr = SimpleDateFormat("dd/MM/yyyy hh:mm a", Locale.getDefault()).format(Date())

        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 34f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val boldPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 23f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val normalPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 22f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        }
        val totalPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 30f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val linePaint = Paint().apply {
            color = Color.BLACK
            strokeWidth = 2f
        }

        val shopLayout = makeLayout(settings.shopName.ifBlank { "Sukhdev Dabha" }, titlePaint, contentWidth, Layout.Alignment.ALIGN_CENTER)
        val subLayout = makeLayout("DAILY SALE REPORT\nDate: ${summary.date}  ($nowStr)", boldPaint, contentWidth, Layout.Alignment.ALIGN_CENTER)
        val recentLogs = summary.logs.takeLast(35)
        val logLinesText = if (recentLogs.isEmpty()) {
            "Aaj koi bill print nahi hua hai."
        } else {
            recentLogs.joinToString("\n") { "#${it.billNo}   ${it.time}   ${it.qty} items   ₹${it.total}" }
        }
        val logsLayout = makeLayout(logLinesText, normalPaint, contentWidth, Layout.Alignment.ALIGN_NORMAL)

        var totalHeight = 20
        totalHeight += shopLayout.height + 6
        totalHeight += subLayout.height + 16
        totalHeight += 120 // Totals block
        totalHeight += logsLayout.height + 40

        val bitmap = Bitmap.createBitmap(PAPER_WIDTH_PX, totalHeight.coerceAtLeast(220), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)

        var y = 14f
        fun drawCentered(layout: StaticLayout) {
            canvas.save()
            canvas.translate(PADDING_X.toFloat(), y)
            layout.draw(canvas)
            canvas.restore()
            y += layout.height + 6f
        }

        drawCentered(shopLayout)
        drawCentered(subLayout)
        canvas.drawLine(PADDING_X.toFloat(), y, (PAPER_WIDTH_PX - PADDING_X).toFloat(), y, linePaint)
        y += 28f

        canvas.drawText("Total Bills:", PADDING_X.toFloat(), y, boldPaint)
        drawRightAligned(canvas, "${summary.billsCount}", (PAPER_WIDTH_PX - PADDING_X).toFloat(), y, boldPaint)
        y += 30f

        canvas.drawText("Total Items:", PADDING_X.toFloat(), y, normalPaint)
        drawRightAligned(canvas, "${summary.itemsQty}", (PAPER_WIDTH_PX - PADDING_X).toFloat(), y, normalPaint)
        y += 34f

        canvas.drawText("TODAY SALE:", PADDING_X.toFloat(), y, boldPaint)
        drawRightAligned(canvas, "₹${summary.totalAmount}", (PAPER_WIDTH_PX - PADDING_X).toFloat(), y, totalPaint)
        y += 18f

        canvas.drawLine(PADDING_X.toFloat(), y, (PAPER_WIDTH_PX - PADDING_X).toFloat(), y, linePaint)
        y += 12f
        drawCentered(logsLayout)

        return bitmap
    }

    private fun drawRightAligned(canvas: Canvas, text: String, rightX: Float, baselineY: Float, paint: Paint) {
        val width = paint.measureText(text)
        canvas.drawText(text, rightX - width, baselineY, paint)
    }

    private fun makeLayout(
        text: String,
        paint: TextPaint,
        width: Int,
        alignment: Layout.Alignment
    ): StaticLayout {
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(alignment)
            .setLineSpacing(2f, 1.0f)
            .setIncludePad(false)
            .build()
    }

    /**
     * Converts an Android Bitmap to ESC/POS GS v 0 raster command bytes.
     */
    fun bitmapToEscPosBytes(bitmap: Bitmap): ByteArray {
        val width = bitmap.width
        val height = bitmap.height
        val bytesPerRow = (width + 7) / 8

        val out = ByteArrayOutputStream()
        // ESC @ - Initialize printer
        out.write(byteArrayOf(0x1B, 0x40))

        // Print in horizontal strips of max 256px height so printer RAM never overflows
        val stripHeight = 256
        var startY = 0
        val pixels = IntArray(width)

        while (startY < height) {
            val h = minOf(stripHeight, height - startY)
            // GS v 0 m xL xH yL yH
            out.write(
                byteArrayOf(
                    0x1D, 0x76, 0x30, 0x00,
                    (bytesPerRow and 0xFF).toByte(),
                    ((bytesPerRow shr 8) and 0xFF).toByte(),
                    (h and 0xFF).toByte(),
                    ((h shr 8) and 0xFF).toByte()
                )
            )

            for (y in startY until (startY + h)) {
                bitmap.getPixels(pixels, 0, width, 0, y, width, 1)
                for (bx in 0 until bytesPerRow) {
                    var b = 0
                    for (bit in 0 until 8) {
                        val px = bx * 8 + bit
                        if (px < width) {
                            val color = pixels[px]
                            val r = (color shr 16) and 0xFF
                            val g = (color shr 8) and 0xFF
                            val bl = color and 0xFF
                            val luminance = (r * 299 + g * 587 + bl * 114) / 1000
                            if (luminance < 160) {
                                b = b or (1 shl (7 - bit))
                            }
                        }
                    }
                    out.write(b)
                }
            }
            startY += h
        }

        // Feed 4 lines and cut paper (GS V 66 0)
        out.write(byteArrayOf(0x1B, 0x64, 0x04))
        out.write(byteArrayOf(0x1D, 0x56, 0x42, 0x00))
        return out.toByteArray()
    }

    @SuppressLint("MissingPermission")
    fun printBitmapOverBluetooth(
        adapter: BluetoothAdapter,
        deviceAddress: String,
        bitmap: Bitmap
    ) {
        val device: BluetoothDevice = adapter.getRemoteDevice(deviceAddress)
        if (adapter.isDiscovering) {
            adapter.cancelDiscovery()
        }

        var socket: BluetoothSocket? = null
        try {
            val activeSocket = connectBestRfcommSocket(device)
            socket = activeSocket

            val data = bitmapToEscPosBytes(bitmap)
            val stream = activeSocket.outputStream
            val chunkSize = 1024
            var offset = 0
            while (offset < data.size) {
                val len = minOf(chunkSize, data.size - offset)
                stream.write(data, offset, len)
                stream.flush()
                offset += len
                Thread.sleep(12)
            }
            Thread.sleep(250)
        } finally {
            runCatching { socket?.close() }
        }
    }

    @SuppressLint("MissingPermission")
    private fun connectBestRfcommSocket(device: BluetoothDevice): BluetoothSocket {
        val attempts: List<() -> BluetoothSocket> = listOf(
            { device.createInsecureRfcommSocketToServiceRecord(SPP_UUID) },
            { device.createRfcommSocketToServiceRecord(SPP_UUID) },
            {
                val m = device.javaClass.getMethod("createInsecureRfcommSocket", Int::class.javaPrimitiveType)
                m.invoke(device, 1) as BluetoothSocket
            },
            {
                val m = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                m.invoke(device, 1) as BluetoothSocket
            },
            {
                val m = device.javaClass.getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                m.invoke(device, 2) as BluetoothSocket
            }
        )

        var lastError: Exception? = null
        for (factory in attempts) {
            var candidate: BluetoothSocket? = null
            try {
                candidate = factory()
                candidate.connect()
                return candidate
            } catch (ex: Exception) {
                lastError = ex
                runCatching { candidate?.close() }
            }
        }
        throw lastError ?: IllegalStateException("Printer se Bluetooth connection nahi ho paya")
    }
}
