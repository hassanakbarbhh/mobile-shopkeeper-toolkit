package com.shopkeeper.mobileshop.utils

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.Environment
import com.shopkeeper.mobileshop.data.db.entity.Repair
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
        total: Double,
        invoiceNumber: String = ""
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

        paint.textSize = 24f
        paint.isFakeBoldText = true
        canvas.drawText(shopName, 50f, yPos, paint)
        yPos += 34f

        val fbrEnabled = AppPreferences.isFbrInvoiceEnabled(context)
        paint.textSize = 16f
        paint.isFakeBoldText = false
        canvas.drawText(if (fbrEnabled) "Sales Tax / FBR-Ready Invoice" else "Sales Invoice", 50f, yPos, paint)
        yPos += 22f

        if (fbrEnabled) {
            paint.textSize = 11f
            paint.color = Color.DKGRAY
            val ntn = AppPreferences.getFbrNtn(context).ifBlank { "Pending" }
            val posId = AppPreferences.getFbrPosId(context).ifBlank { "Pending" }
            canvas.drawText("FBR Mode: Ready  |  NTN: $ntn  |  POS ID: $posId", 50f, yPos, paint)
            paint.color = Color.BLACK
            yPos += 18f
        }

        val dateStr = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date())
        paint.textSize = 13f
        if (invoiceNumber.isNotBlank()) {
            canvas.drawText("Invoice #: $invoiceNumber", 50f, yPos, paint)
            yPos += 18f
        }
        canvas.drawText("Date: $dateStr", 50f, yPos, paint)
        yPos += 18f
        canvas.drawText("Customer: $customerName", 50f, yPos, paint)
        yPos += 34f

        paint.isFakeBoldText = true
        canvas.drawText("Item", 50f, yPos, paint)
        canvas.drawText("Price", 430f, yPos, paint)
        yPos += 14f
        canvas.drawLine(50f, yPos, 545f, yPos, paint)
        yPos += 22f

        paint.isFakeBoldText = false
        items.forEach { (name, price) ->
            if (yPos > pageHeight - bottomMargin) {
                pdfDocument.finishPage(page)
                pageNumber++
                page = pdfDocument.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNumber).create())
                canvas = page.canvas
                yPos = 50f
                paint.textSize = 13f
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

        paint.textSize = 18f
        paint.isFakeBoldText = true
        canvas.drawText("Total:", 340f, yPos, paint)
        canvas.drawText(total.money(), 430f, yPos, paint)

        pdfDocument.finishPage(page)
        return writePdf(context, pdfDocument, "Invoices", "Invoice_${System.currentTimeMillis()}.pdf")
    }

    /**
     * Generates a printable Warranty & Repair Claim Card PDF including pre/post inspection checklist notes.
     */
    fun generateWarrantyCardPdf(
        context: Context,
        repair: Repair,
        checklistSummary: String,
        warrantyDays: Int = 30
    ): File? {
        val shopName = ShopProfile.name(context)
        val shopPhone = ShopProfile.phone(context)
        val pdfDocument = PdfDocument()
        val page = pdfDocument.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
        val canvas = page.canvas
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }

        var y = 60f
        paint.textSize = 24f
        paint.isFakeBoldText = true
        canvas.drawText(shopName, 50f, y, paint)
        y += 26f

        paint.textSize = 12f
        paint.isFakeBoldText = false
        paint.color = Color.DKGRAY
        if (shopPhone.isNotBlank()) {
            canvas.drawText("Contact: $shopPhone", 50f, y, paint)
            y += 18f
        }
        paint.color = Color.BLACK
        canvas.drawLine(50f, y, 545f, y, paint)
        y += 32f

        paint.textSize = 18f
        paint.isFakeBoldText = true
        canvas.drawText("REPAIR WARRANTY & INSPECTION CARD", 50f, y, paint)
        y += 28f

        val dateStr = SimpleDateFormat("dd MMM yyyy", Locale.getDefault()).format(Date())
        paint.textSize = 13f
        paint.isFakeBoldText = false
        val rows = listOf(
            "Ticket #:" to "#${repair.id}",
            "Date Issued:" to dateStr,
            "Customer:" to repair.customerName,
            "Phone:" to repair.customerPhone.ifBlank { "N/A" },
            "Device:" to "${repair.deviceBrand} ${repair.deviceModel}".trim(),
            "IMEI / Serial:" to repair.imei.ifBlank { "N/A" },
            "Issue:" to repair.issueDescription.take(55),
            "Status:" to repair.status.name.replace('_', ' '),
            "Total Charge:" to (if (repair.actualCost > 0) repair.actualCost else repair.estimatedCost).money(),
            "Warranty Coverage:" to "$warrantyDays days on replaced part / labor"
        )
        rows.forEach { (k, v) ->
            paint.isFakeBoldText = true
            canvas.drawText(k, 50f, y, paint)
            paint.isFakeBoldText = false
            canvas.drawText(v, 200f, y, paint)
            y += 22f
        }

        y += 14f
        canvas.drawLine(50f, y, 545f, y, paint)
        y += 26f
        paint.isFakeBoldText = true
        paint.textSize = 14f
        canvas.drawText("Pre / Post Repair Inspection Checklist", 50f, y, paint)
        y += 22f
        paint.isFakeBoldText = false
        paint.textSize = 12f
        checklistSummary.lines().take(16).forEach { line ->
            canvas.drawText(line.take(78), 50f, y, paint)
            y += 18f
        }

        y += 30f
        canvas.drawLine(50f, y, 545f, y, paint)
        y += 24f
        paint.textSize = 11f
        paint.color = Color.DKGRAY
        canvas.drawText("Terms: Warranty excludes liquid damage, physical drop damage, or third-party tampering.", 50f, y, paint)
        y += 46f
        paint.color = Color.BLACK
        canvas.drawText("Customer Signature: _____________________", 50f, y, paint)
        canvas.drawText("Authorized Sign: _____________________", 320f, y, paint)

        pdfDocument.finishPage(page)
        return writePdf(context, pdfDocument, "WarrantyCards", "Warranty_Ticket_${repair.id}.pdf")
    }

    private fun writePdf(context: Context, pdfDocument: PdfDocument, subDir: String, fileName: String): File? {
        val directory = File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), subDir)
        if (!directory.exists()) directory.mkdirs()
        val file = File(directory, fileName)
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
