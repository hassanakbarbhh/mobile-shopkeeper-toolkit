package com.shopkeeper.mobileshop.ui

import android.app.Application
import android.os.Bundle
import android.widget.FrameLayout
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.textfield.TextInputEditText
import com.shopkeeper.mobileshop.R
import com.shopkeeper.mobileshop.ui.about.AboutFragment
import com.shopkeeper.mobileshop.ui.cash.CashClosingFragment
import com.shopkeeper.mobileshop.ui.catalog.OnlineCatalogFragment
import com.shopkeeper.mobileshop.ui.customers.CustomersFragment
import com.shopkeeper.mobileshop.ui.dashboard.DashboardFragment
import com.shopkeeper.mobileshop.ui.dues.DuesFragment
import com.shopkeeper.mobileshop.ui.expenses.ExpensesFragment
import com.shopkeeper.mobileshop.ui.imei.ImeiTrackerFragment
import com.shopkeeper.mobileshop.ui.inventory.InventoryFragment
import com.shopkeeper.mobileshop.ui.purchases.PurchasesFragment
import com.shopkeeper.mobileshop.ui.repairs.RepairsFragment
import com.shopkeeper.mobileshop.ui.reports.ReportsFragment
import com.shopkeeper.mobileshop.ui.sales.NewSaleFragment
import com.shopkeeper.mobileshop.ui.sales.SalesListFragment
import com.shopkeeper.mobileshop.ui.sellers.SellersFragment
import com.shopkeeper.mobileshop.ui.settings.SettingsFragment
import com.shopkeeper.mobileshop.ui.sync.SyncCenterFragment
import com.shopkeeper.mobileshop.utils.GoogleDriveBackupHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import android.os.Looper

/**
 * Automated crash guard: launches EVERY fragment in the app under Robolectric
 * with the real Material 3 theme so any lateinit crash, missing resource,
 * broken binding, or inflation bug fails CI immediately before release.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AllFragmentsSmokeTest {

    private fun hostFragment(fragment: Fragment): Pair<FragmentActivity, FrameLayout> {
        val activity = Robolectric.buildActivity(FragmentActivity::class.java)
            .setup()
            .get()
        activity.setTheme(R.style.Theme_MobileShopkeeper)
        val container = FrameLayout(activity).apply { id = android.R.id.content }
        activity.setContentView(container)
        activity.supportFragmentManager.beginTransaction()
            .replace(android.R.id.content, fragment)
            .commitNow()
        shadowOf(Looper.getMainLooper()).idle()
        return activity to container
    }

    @Test
    fun onlineCatalogFragment_loadsFiltersSearchesAndOpensDialogsWithoutCrash() {
        val fragment = OnlineCatalogFragment()
        hostFragment(fragment)
        val root = fragment.requireView()

        val rv = root.findViewById<RecyclerView>(R.id.rvOnlineModels)
        assertNotNull("RecyclerView must exist", rv)
        assertNotNull("Adapter must be initialized before updateList()", rv.adapter)
        assertTrue("Catalog should load 40+ phone models", (rv.adapter?.itemCount ?: 0) >= 40)

        // Tap Apple chip and await AsyncListDiffer background diff
        val chips = root.findViewById<ChipGroup>(R.id.chipGroupBrands)
        var appleChipId = -1
        for (i in 0 until chips.childCount) {
            val chip = chips.getChildAt(i) as? Chip ?: continue
            if (chip.text.toString() == "Apple") {
                appleChipId = chip.id
                break
            }
        }
        assertTrue("Apple chip must exist", appleChipId != -1)
        chips.check(appleChipId)
        repeat(10) {
            Thread.sleep(20)
            shadowOf(Looper.getMainLooper()).idle()
        }
        val appleCount = rv.adapter?.itemCount ?: 0
        val countText = root.findViewById<android.widget.TextView>(R.id.tvCatalogCount).text.toString()
        assertTrue("Expected Apple label in '$countText'", countText.contains("Apple"))
        assertTrue("Apple filter should return Apple models (got $appleCount)", appleCount in 1..20)

        // Search inside Apple models
        val search = root.findViewById<TextInputEditText>(R.id.etCatalogSearch)
        search.setText("iPhone 15")
        repeat(10) {
            Thread.sleep(20)
            shadowOf(Looper.getMainLooper()).idle()
        }
        val searchedCount = rv.adapter?.itemCount ?: 0
        assertTrue("Search should narrow Apple models (got $searchedCount of $appleCount)", searchedCount in 1..appleCount)
    }

    @Test
    fun allOtherFragments_inflateAndStartWithoutCrashing() {
        val fragments: List<() -> Fragment> = listOf(
            { DashboardFragment() },
            { InventoryFragment() },
            { NewSaleFragment() },
            { SalesListFragment() },
            { RepairsFragment() },
            { PurchasesFragment() },
            { CustomersFragment() },
            { DuesFragment() },
            { ExpensesFragment() },
            { CashClosingFragment() },
            { SellersFragment() },
            { ImeiTrackerFragment() },
            { ReportsFragment() },
            { SettingsFragment() },
            { SyncCenterFragment() },
            { AboutFragment() }
        )

        val failures = mutableListOf<String>()
        for (factory in fragments) {
            val frag = factory()
            val name = frag.javaClass.simpleName
            try {
                hostFragment(frag)
                assertNotNull("$name view should be created", frag.view)
            } catch (t: Throwable) {
                val msg = "$name crashed: ${t.javaClass.simpleName}: ${t.message}"
                println("FRAGMENT_FAIL: $msg")
                t.printStackTrace()
                failures.add(msg)
            }
        }
        assertTrue(
            "Fragment launch failures:\n${failures.joinToString("\n")}",
            failures.isEmpty()
        )
    }

    @Test
    fun googleDriveBackupHelper_sanitizesFileNamesAndFormatsTimestamp() {
        assertEquals(
            "Ali_Mobile_Hub_GDrive_Backup.mskp",
            GoogleDriveBackupHelper.defaultBackupFileName("Ali Mobile Hub!!", encrypted = true)
        )
        assertEquals(
            "MobileShop_GDrive_Backup.db",
            GoogleDriveBackupHelper.defaultBackupFileName("   ", encrypted = false)
        )
        assertEquals("Not synced yet", GoogleDriveBackupHelper.formatLastSyncLabel(0L))
        assertTrue(GoogleDriveBackupHelper.formatLastSyncLabel(1_700_000_000_000L).isNotBlank())
    }
}
