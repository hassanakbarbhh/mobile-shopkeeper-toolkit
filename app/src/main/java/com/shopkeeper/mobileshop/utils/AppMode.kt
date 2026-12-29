package com.shopkeeper.mobileshop.utils

import android.content.Context

enum class AppMode(val displayName: String, val roleSubtitle: String, val defaultKey: String = "") {
    OWNER("App Owner", "👑 Super Admin"),
    SHOP_OWNER("Shop Owner", "👑 Shop Owner (Full Master Access)"),
    SELLER_STAFF("Seller / Staff", "💼 Counter Seller & Cashier Mode"),
    REPAIR_TECH("Repair Technician", "🔧 Workshop & Repair Mode"),
    BASIC_USER("Basic User", "Pending Approval")
}
