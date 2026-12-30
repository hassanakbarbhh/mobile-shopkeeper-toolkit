package com.shopkeeper.mobileshop.utils

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.shopkeeper.mobileshop.data.db.Converters
import com.shopkeeper.mobileshop.data.db.entity.PaymentMethod
import com.shopkeeper.mobileshop.data.db.entity.Repair
import com.shopkeeper.mobileshop.data.db.entity.RepairStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class V63FeaturesTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        CurrencyManager.init(context)
    }

    @Test
    fun testWalletPaymentMethodsConvertCleanly() {
        val conv = Converters()
        assertEquals("JAZZCASH", conv.fromPaymentMethod(PaymentMethod.JAZZCASH))
        assertEquals(PaymentMethod.JAZZCASH, conv.toPaymentMethod("JAZZCASH"))
        assertEquals("EASYPAISA", conv.fromPaymentMethod(PaymentMethod.EASYPAISA))
        assertEquals(PaymentMethod.EASYPAISA, conv.toPaymentMethod("EASYPAISA"))
    }

    @Test
    fun testBilingualWhatsAppRepairAndDueTemplates() {
        val repair = Repair(
            id = 42,
            customerName = "Ali",
            customerPhone = "03001234567",
            deviceBrand = "Samsung",
            deviceModel = "S24",
            issueDescription = "Screen",
            estimatedCost = 5000.0,
            status = RepairStatus.COMPLETED
        )
        val en = WhatsAppHelper.buildRepairMessage(repair, "Test Shop", urdu = false)
        val ur = WhatsAppHelper.buildRepairMessage(repair, "Test Shop", urdu = true)
        assertTrue(en.contains("READY for pickup"))
        assertTrue(en.contains("#42"))
        assertTrue(ur.contains("تیار ہے"))

        val dueEn = WhatsAppHelper.buildDueReminderMessage("Bilal", "INV-00010", 1500.0, "Test Shop", urdu = false)
        val dueUr = WhatsAppHelper.buildDueReminderMessage("Bilal", "INV-00010", 1500.0, "Test Shop", urdu = true)
        assertTrue(dueEn.contains("INV-00010"))
        assertTrue(dueUr.contains("بقایا رقم"))
    }

    @Test
    fun testBackupOverdueAndFbrPreferences() {
        AppPreferences.setBackupReminderEnabled(context, true)
        AppPreferences.setLastBackupTimestamp(context, 0L)
        assertTrue(BackupManager.isBackupOverdue(context))

        AppPreferences.setLastBackupTimestamp(context, System.currentTimeMillis())
        assertFalse(BackupManager.isBackupOverdue(context))

        AppPreferences.setFbrInvoiceEnabled(context, true)
        AppPreferences.setFbrNtn(context, "1234567-8")
        AppPreferences.setFbrPosId(context, "POS-99")
        assertTrue(AppPreferences.isFbrInvoiceEnabled(context))
        assertEquals("1234567-8", AppPreferences.getFbrNtn(context))
        assertEquals("POS-99", AppPreferences.getFbrPosId(context))
    }

    @Test
    fun testShopProfileAndLanguageDisplayDefaults() {
        assertEquals("Mobile Shopkeeper", ShopProfile.name(context))
        assertEquals("English", LanguageManager.getDisplayName(LanguageManager.LANG_ENGLISH))
        assertEquals("اردو (Urdu)", LanguageManager.getDisplayName(LanguageManager.LANG_URDU))
    }
}
