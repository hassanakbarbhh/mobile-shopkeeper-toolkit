package com.shopkeeper.mobileshop.utils

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

object WhatsAppUtils {
    fun sendInvoice(context: Context, phoneNumber: String, invoiceText: String) {
        try {
            val cleanPhone = phoneNumber.replace(Regex("[^0-9]"), "")
            val encodedMessage = Uri.encode(invoiceText)
            val url = if (cleanPhone.isNotBlank()) {
                "https://api.whatsapp.com/send?phone=$cleanPhone&text=$encodedMessage"
            } else {
                "https://api.whatsapp.com/send?text=$encodedMessage"
            }
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(context, "WhatsApp not installed. Opening share sheet.", Toast.LENGTH_SHORT).show()
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, invoiceText)
            }
            context.startActivity(Intent.createChooser(shareIntent, "Share Invoice"))
        }
    }
}
