package com.shopkeeper.mobileshop.ui

import com.shopkeeper.mobileshop.data.catalog.OnlineCatalogRepository
import com.shopkeeper.mobileshop.ui.dashboard.DashboardFragment
import com.shopkeeper.mobileshop.utils.AppMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class V64BugFixesTest {

    @Test
    fun formatGreetingPrefix_coversAllDayBoundaries() {
        assertEquals("Good morning", DashboardFragment.formatGreetingPrefix(0))
        assertEquals("Good morning", DashboardFragment.formatGreetingPrefix(9))
        assertEquals("Good morning", DashboardFragment.formatGreetingPrefix(11))
        assertEquals("Good afternoon", DashboardFragment.formatGreetingPrefix(12))
        assertEquals("Good afternoon", DashboardFragment.formatGreetingPrefix(16))
        assertEquals("Good evening", DashboardFragment.formatGreetingPrefix(17))
        assertEquals("Good evening", DashboardFragment.formatGreetingPrefix(23))
    }

    @Test
    fun resolveDisplayName_handlesBlankEmailAndRoleFallbacks() {
        assertEquals("Hassan", DashboardFragment.resolveDisplayName("Hassan", "h@example.com", AppMode.SHOP_OWNER))
        assertEquals("hassan", DashboardFragment.resolveDisplayName("hassan@shop.com", "hassan@shop.com", AppMode.SHOP_OWNER))
        assertEquals("ali", DashboardFragment.resolveDisplayName("   ", "ali@shop.com", AppMode.SELLER_STAFF))
        assertEquals("Owner", DashboardFragment.resolveDisplayName("", "", AppMode.SHOP_OWNER))
        assertEquals("Staff", DashboardFragment.resolveDisplayName(null, null, AppMode.SELLER_STAFF))
        assertEquals("Technician", DashboardFragment.resolveDisplayName("  ", null, AppMode.REPAIR_TECH))
    }

    @Test
    fun onlineCatalogRepository_filtersByBrandAndQuery() {
        val brands = OnlineCatalogRepository.getBrands()
        assertTrue(brands.first() == "All")
        assertTrue(brands.size >= 10)

        val all = OnlineCatalogRepository.filter("All", "")
        assertTrue(all.size >= 40)

        val appleOnly = OnlineCatalogRepository.filter("Apple", "")
        assertTrue(appleOnly.isNotEmpty())
        assertTrue(appleOnly.all { it.brand.equals("Apple", ignoreCase = true) })

        val s24 = OnlineCatalogRepository.filter("Samsung", "S24 Ultra")
        assertEquals(1, s24.size)
        assertTrue(s24.first().toShareableSpecs().contains("S24 Ultra"))

        val none = OnlineCatalogRepository.filter("Apple", "NonExistentModelXYZ999")
        assertTrue(none.isEmpty())
    }
}
