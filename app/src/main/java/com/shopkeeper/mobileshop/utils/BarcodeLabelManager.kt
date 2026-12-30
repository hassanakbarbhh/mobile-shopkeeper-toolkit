package com.shopkeeper.mobileshop.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.widget.ImageView
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

object BarcodeLabelManager {

    fun generateLabelBitmap(
        shopName: String,
        title: String,
        code: String,
        priceText: String = "",
        subtitle: String = "",
        widthPx: Int = 384
    ): Bitmap {
        val heightPx = 250
        val bmp = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textAlign = Paint.Align.CENTER
        }

        val cx = widthPx / 2f
        var y = 26f

        paint.textSize = 18f
        paint.typeface = Typeface.DEFAULT_BOLD
        canvas.drawText(shopName.take(26), cx, y, paint)
        y += 24f

        paint.textSize = 17f
        paint.typeface = Typeface.DEFAULT
        canvas.drawText(title.take(30), cx, y, paint)
        y += 18f

        if (subtitle.isNotBlank()) {
            paint.textSize = 13f
            paint.color = Color.DKGRAY
            canvas.drawText(subtitle.take(34), cx, y + 6f, paint)
            paint.color = Color.BLACK
            y += 16f
        }

        val barcodeW = widthPx - 36
        val barcodeH = 82
        val safeCode = code.trim().ifEmpty { "000000" }
        runCatching {
            val matrix: BitMatrix = MultiFormatWriter().encode(
                safeCode,
                BarcodeFormat.CODE_128,
                barcodeW,
                barcodeH
            )
            val barBmp = Bitmap.createBitmap(barcodeW, barcodeH, Bitmap.Config.ARGB_8888)
            for (x in 0 until barcodeW) {
                for (yy in 0 until barcodeH) {
                    barBmp.setPixel(x, yy, if (matrix[x, yy]) Color.BLACK else Color.WHITE)
                }
            }
            canvas.drawBitmap(barBmp, 18f, y + 4f, null)
            barBmp.recycle()
        }
        y += barcodeH + 22f

        paint.textSize = 16f
        paint.typeface = Typeface.MONOSPACE
        canvas.drawText(safeCode, cx, y, paint)

        if (priceText.isNotBlank()) {
            y += 24f
            paint.textSize = 20f
            paint.typeface = Typeface.DEFAULT_BOLD
            canvas.drawText(priceText, cx, y, paint)
        }

        return bmp
    }

    fun showLabelPreviewDialog(
        ctx: Context,
        title: String,
        code: String,
        priceText: String = "",
        subtitle: String = ""
    ) {
        val shopName = ShopProfile.name(ctx)
        val widthMm = AppPreferences.getThermalPaperWidth(ctx)
        val widthPx = if (widthMm == 80) 576 else 384
        val bitmap = generateLabelBitmap(shopName, title, code, priceText, subtitle, widthPx)
        val text = buildString {
            appendLine(shopName)
            appendLine(title)
            if (subtitle.isNotBlank()) appendLine(subtitle)
            appendLine("CODE/IMEI: $code")
            if (priceText.isNotBlank()) appendLine("PRICE: $priceText")
        }

        val imageView = ImageView(ctx).apply {
            setImageBitmap(bitmap)
            adjustViewBounds = true
            setPadding(24, 24, 24, 24)
            setBackgroundColor(Color.WHITE)
        }

        MaterialAlertDialogBuilder(ctx)
            .setTitle("Barcode / IMEI Label")
            .setView(imageView)
            .setPositiveButton("Print Bluetooth") { _, _ ->
                val savedAddress = AppPreferences.getBluetoothPrinterAddress(ctx)
                if (savedAddress.isEmpty()) {
                    BluetoothPrinterManager.showPrinterSelectionDialog(ctx) { addr ->
                        CoroutineScope(Dispatchers.Main).launch {
                            BluetoothPrinterManager.connectAndPrint(ctx, addr, text)
                        }
                    }
                } else {
                    CoroutineScope(Dispatchers.Main).launch {
                        BluetoothPrinterManager.connectAndPrint(ctx, savedAddress, text)
                    }
                }
            }
            .setNeutralButton("Send to Printer App") { _, _ ->
                runCatching { ThermalReceiptManager.sendToPrinterApp(ctx, bitmap, text) }
                    .onFailure { Toast.makeText(ctx, "No printer app available", Toast.LENGTH_SHORT).show() }
            }
            .setNegativeButton("Close", null)
            .show()
    }
}
