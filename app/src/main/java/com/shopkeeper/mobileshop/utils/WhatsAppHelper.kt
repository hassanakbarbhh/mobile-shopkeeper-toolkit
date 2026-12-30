package com.shopkeeper.mobileshop.utils

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.shopkeeper.mobileshop.data.db.entity.Repair
import com.shopkeeper.mobileshop.data.db.entity.RepairStatus

object WhatsAppHelper {
    fun sendTextToWhatsApp(context: Context, phone: String, message: String) {
        try {
            val cleanPhone = normalizePhone(phone)
            val url = if (cleanPhone.isNotBlank()) {
                "https://api.whatsapp.com/send?phone=$cleanPhone&text=${Uri.encode(message)}"
            } else {
                "https://api.whatsapp.com/send?text=${Uri.encode(message)}"
            }
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(context, "WhatsApp is not installed or error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun normalizePhone(phone: String): String {
        val digits = phone.replace(Regex("[^0-9]"), "")
        return if (digits.startsWith("03") && digits.length == 11) {
            "92${digits.substring(1)}"
        } else {
            digits
        }
    }

    fun buildRepairMessage(repair: Repair, shopName: String, urdu: Boolean): String {
        val device = "${repair.deviceBrand} ${repair.deviceModel}".trim()
        val amount = if (repair.actualCost > 0.0) repair.actualCost.money() else repair.estimatedCost.money()
        return if (urdu) {
            when (repair.status) {
                RepairStatus.RECEIVED ->
                    "السلام علیکم ${repair.customerName}،\n$shopName: آپ کا $device مرمت کے لیے موصول ہو گیا ہے۔ ٹکٹ نمبر #${repair.id}۔ متوقع لاگت: $amount۔ شکریہ!"
                RepairStatus.COMPLETED ->
                    "السلام علیکم ${repair.customerName}،\n$shopName: خوشخبری! آپ کا $device (ٹکٹ #${repair.id}) مرمت ہو کر تیار ہے اور آپ وصول کر سکتے ہیں۔ بل: $amount۔"
                RepairStatus.WAITING_PARTS ->
                    "السلام علیکم ${repair.customerName}،\n$shopName: آپ کے $device (ٹکٹ #${repair.id}) کے پرزے کا انتظار ہے۔ دستیاب ہوتے ہی آگاہ کریں گے۔"
                RepairStatus.DELIVERED ->
                    "السلام علیکم ${repair.customerName}،\n$shopName: آپ کا $device (ٹکٹ #${repair.id}) حوالے کر دیا گیا ہے۔ ہمارے ساتھ کاروبار کا شکریہ!"
                else ->
                    "السلام علیکم ${repair.customerName}،\n$shopName: آپ کے $device (ٹکٹ #${repair.id}) کی موجودہ صورتحال: ${repair.status.name.replace('_', ' ')}۔ رقم: $amount۔"
            }
        } else {
            when (repair.status) {
                RepairStatus.RECEIVED ->
                    "Assalam-o-Alaikum ${repair.customerName},\n$shopName: We received your $device for repair (Ticket #${repair.id}). Issue: ${repair.issueDescription}. Est: $amount."
                RepairStatus.COMPLETED ->
                    "Assalam-o-Alaikum ${repair.customerName},\n$shopName: Good news! Your $device (Ticket #${repair.id}) is READY for pickup. Total: $amount."
                RepairStatus.WAITING_PARTS ->
                    "Assalam-o-Alaikum ${repair.customerName},\n$shopName: Your $device (Ticket #${repair.id}) is currently waiting for spare parts. We will update you shortly."
                RepairStatus.DELIVERED ->
                    "Assalam-o-Alaikum ${repair.customerName},\n$shopName: Thank you for collecting your $device (Ticket #${repair.id})! We appreciate your trust."
                else ->
                    "Assalam-o-Alaikum ${repair.customerName},\n$shopName: Update for your $device (Ticket #${repair.id}): Status is ${repair.status.name.replace('_', ' ')}. Amount: $amount."
            }
        }
    }

    fun buildDueReminderMessage(
        customerName: String,
        invoiceNo: String,
        remainingAmount: Double,
        shopName: String,
        urdu: Boolean
    ): String {
        val amountStr = remainingAmount.money()
        return if (urdu) {
            "السلام علیکم $customerName،\n$shopName: آپ کے کھاتے / بل #$invoiceNo کی بقایا رقم $amountStr ہے۔ براہ کرم سہولت کے مطابق ادائیگی کر دیں۔ شکریہ!"
        } else {
            "Assalam-o-Alaikum $customerName,\n$shopName: Friendly reminder that your pending balance on invoice #$invoiceNo is $amountStr. Please clear it at your convenience. Thank you!"
        }
    }

    fun showRepairTemplateDialog(context: Context, repair: Repair) {
        if (repair.customerPhone.isBlank()) {
            Toast.makeText(context, "No phone number recorded for this customer.", Toast.LENGTH_SHORT).show()
            return
        }
        val shopName = ShopProfile.name(context)
        val options = arrayOf(
            "Send in English",
            "اردو میں بھیجیں (Send in Urdu)"
        )
        MaterialAlertDialogBuilder(context)
            .setTitle("WhatsApp Repair Update")
            .setItems(options) { _, which ->
                val msg = buildRepairMessage(repair, shopName, urdu = (which == 1))
                sendTextToWhatsApp(context, repair.customerPhone, msg)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun showDueReminderDialog(
        context: Context,
        customerName: String,
        phone: String,
        invoiceNo: String,
        remainingAmount: Double
    ) {
        if (phone.isBlank()) {
            Toast.makeText(context, "No phone number available for $customerName", Toast.LENGTH_SHORT).show()
            return
        }
        val shopName = ShopProfile.name(context)
        val options = arrayOf(
            "Reminder in English",
            "اردو میں یاد دہانی (Send in Urdu)"
        )
        MaterialAlertDialogBuilder(context)
            .setTitle("Send Due Reminder")
            .setItems(options) { _, which ->
                val msg = buildDueReminderMessage(customerName, invoiceNo, remainingAmount, shopName, urdu = (which == 1))
                sendTextToWhatsApp(context, phone, msg)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
