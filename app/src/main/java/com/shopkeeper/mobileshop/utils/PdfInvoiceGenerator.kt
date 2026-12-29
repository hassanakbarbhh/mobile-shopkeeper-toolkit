package com.shopkeeper.mobileshop.utils

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.Environment
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object PdfInvoiceGenerator {
    fun generateInvoice(
        context: Context,
        shopName: String,
        customerName: String,
        items: List<Pair<String, Double>>,
        total: Double
    ): File? {
        val pdfDocument = PdfDocument()
        val pageWidth = 595
        val pageHeight = 842
        val bottomMargin = 60f

        var pageNumber = 1
        var page = pdfDocument.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
        var canvas = page.canvas

        val paint = Paint().apply {
            color = Color.BLACK
            textSize = 16f
        }

        var yPos = 50f

        // Shop Name
        paint.textSize = 24f
        paint.isFakeBoldText = true
        canvas.drawText(shopName, 50f, yPos, paint)
        yPos += 40f

        // Title
        paint.textSize = 18f
        paint.isFakeBoldText = false
        canvas.drawText("Sales Invoice", 50f, yPos, paint)
        yPos += 30f

        // Date & Customer
        val dateStr = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date())
        paint.textSize = 14f
        canvas.drawText("Date: $dateStr", 50f, yPos, paint)
        yPos += 20f
        canvas.drawText("Customer: $customerName", 50f, yPos, paint)
        yPos += 40f

        // Items Header
        paint.isFakeBoldText = true
        canvas.drawText("Item", 50f, yPos, paint)
        canvas.drawText("Price", 430f, yPos, paint)
        yPos += 14f
        canvas.drawLine(50f, yPos, 545f, yPos, paint)
        yPos += 22f

        // Items List with pagination
        paint.isFakeBoldText = false
        items.forEach { (name, price) ->
            if (yPos > pageHeight - bottomMargin) {
                pdfDocument.finishPage(page)
                pageNumber++
                page = pdfDocument.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
                canvas = page.canvas
                yPos = 50f
                paint.textSize = 14f
            }
            canvas.drawText(name.take(42), 50f, yPos, paint)
            canvas.drawText(price.money(), 430f, yPos, paint)
            yPos += 20f
        }

        if (yPos > pageHeight - bottomMargin - 40f) {
            pdfDocument.finishPage(page)
            pageNumber++
            page = pdfDocument.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
            canvas = page.canvas
            yPos = 50f
        }

        yPos += 10f
        canvas.drawLine(50f, yPos, 545f, yPos, paint)
        yPos += 30f

        // Total
        paint.textSize = 18f
        paint.isFakeBoldText = true
        canvas.drawText("Total:", 340f, yPos, paint)
        canvas.drawText(total.money(), 430f, yPos, paint)

        pdfDocument.finishPage(page)

        val directory = File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "Invoices")
        if (!directory.exists()) {
            directory.mkdirs()
        }

        val file = File(directory, "Invoice_${System.currentTimeMillis()}.pdf")
        return try {
            FileOutputStream(file).use { out ->
                pdfDocument.writeTo(out)
                out.flush()
            }
            file
        } catch (e: Exception) {
            e.printStackTrace()
            null
        } finally {
            pdfDocument.close()
        }
    }
}
