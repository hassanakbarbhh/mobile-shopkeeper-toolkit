package com.shopkeeper.mobileshop

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.navigation.NavController
import androidx.navigation.NavOptions
import androidx.navigation.fragment.NavHostFragment
import androidx.navigation.ui.AppBarConfiguration
import androidx.navigation.ui.NavigationUI
import androidx.navigation.ui.setupWithNavController
import com.shopkeeper.mobileshop.databinding.ActivityMainBinding
import com.shopkeeper.mobileshop.security.AppLockManager
import com.shopkeeper.mobileshop.ui.auth.LockScreenActivity
import com.shopkeeper.mobileshop.ui.auth.PendingApprovalActivity
import com.shopkeeper.mobileshop.utils.AppMode
import com.shopkeeper.mobileshop.utils.AppPreferences
import com.shopkeeper.mobileshop.utils.CurrencyManager
import com.shopkeeper.mobileshop.utils.ShopProfile
import com.shopkeeper.mobileshop.utils.UserAuthManager

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var navController: NavController
    private lateinit var appBarConfiguration: AppBarConfiguration
    private var activeMode: AppMode = AppMode.BASIC_USER

    override fun onCreate(savedInstanceState: Bundle?) {
        com.shopkeeper.mobileshop.utils.ThemeManager.applyNightMode(this)
        com.shopkeeper.mobileshop.utils.ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)

        val resolvedMode = resolveAuthorizedModeOrRedirect() ?: return
        activeMode = resolvedMode

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        CurrencyManager.init(this)

        setSupportActionBar(binding.toolbar)

        val navHostFragment = supportFragmentManager
            .findFragmentById(R.id.nav_host_fragment) as NavHostFragment
        navController = navHostFragment.navController

        val allDestinations = setOf(
            R.id.navigation_dashboard,
            R.id.navigation_new_sale,
            R.id.navigation_sales,
            R.id.navigation_inventory,
            R.id.navigation_repairs,
            R.id.navigation_purchases,
            R.id.navigation_imei,
            R.id.navigation_dues,
            R.id.navigation_expenses,
            R.id.navigation_reports,
            R.id.navigation_settings,
            R.id.navigation_sellers,
            R.id.navigation_customers,
            R.id.navigation_online_catalog,
            R.id.navigation_about,
            R.id.navigation_sync_center,
            R.id.navigation_cash_closing
        )

        appBarConfiguration = AppBarConfiguration(allDestinations, binding.drawerLayout)
        NavigationUI.setupActionBarWithNavController(this, navController, appBarConfiguration)
        binding.navView.setupWithNavController(navController)

        // Setup Modern Material 3 Bottom Navigation with role checks
        binding.bottomNavigation.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.navigation_more -> {
                    binding.drawerLayout.openDrawer(GravityCompat.START)
                    true
                }
                else -> {
                    if (!isDestinationAllowed(activeMode, item.itemId)) {
                        false
                    } else {
                        if (navController.currentDestination?.id != item.itemId) {
                            navController.navigate(item.itemId)
                        }
                        true
                    }
                }
            }
        }

        navController.addOnDestinationChangedListener { _, destination, _ ->
            when (destination.id) {
                R.id.navigation_dashboard -> binding.bottomNavigation.menu.findItem(R.id.navigation_dashboard)?.isChecked = true
                R.id.navigation_inventory -> binding.bottomNavigation.menu.findItem(R.id.navigation_inventory)?.isChecked = true
                R.id.navigation_new_sale -> binding.bottomNavigation.menu.findItem(R.id.navigation_new_sale)?.isChecked = true
                R.id.navigation_customers -> binding.bottomNavigation.menu.findItem(R.id.navigation_customers)?.isChecked = true
            }
        }

        configureDrawerForRole(activeMode, isFreshLaunch = (savedInstanceState == null))

        binding.navView.setNavigationItemSelectedListener { menuItem ->
            if (menuItem.itemId == R.id.navigation_lock_app) {
                lockAndReturnToLockScreen()
                true
            } else if (!isDestinationAllowed(activeMode, menuItem.itemId)) {
                binding.drawerLayout.closeDrawer(GravityCompat.START)
                false
            } else {
                val handled = NavigationUI.onNavDestinationSelected(menuItem, navController)
                if (handled) {
                    binding.drawerLayout.closeDrawer(GravityCompat.START)
                }
                handled
            }
        }

        // Modern back press callback (fully compatible with Android 13+ Predictive Back and Android 8-12)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (binding.drawerLayout.isDrawerOpen(GravityCompat.START)) {
                    binding.drawerLayout.closeDrawer(GravityCompat.START)
                } else {
                    val currentDest = navController.currentDestination?.id
                    val isStartDest = when (activeMode) {
                        AppMode.OWNER, AppMode.SHOP_OWNER -> currentDest == R.id.navigation_dashboard
                        AppMode.SELLER_STAFF -> currentDest == R.id.navigation_sales || currentDest == R.id.navigation_new_sale
                        AppMode.REPAIR_TECH -> currentDest == R.id.navigation_repairs
                        AppMode.BASIC_USER -> true
                    }
                    if (!isStartDest && navController.navigateUp()) {
                        // Navigated up
                    } else {
                        com.google.android.material.dialog.MaterialAlertDialogBuilder(this@MainActivity)
                            .setTitle("Exit Application")
                            .setMessage("Are you sure you want to exit?")
                            .setPositiveButton("Yes") { _, _ ->
                                finishAffinity()
                            }
                            .setNegativeButton("No", null)
                            .show()
                    }
                }
            }
        })
    }

    private fun resolveAuthorizedModeOrRedirect(): AppMode? {
        val session = UserAuthManager.getCurrentUser(this)
        if (session == null) {
            redirectToLockScreen(locked = false)
            return null
        }
        if (session.role == AppMode.BASIC_USER) {
            val intent = Intent(this, PendingApprovalActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            startActivity(intent)
            finish()
            return null
        }
        if (AppPreferences.isLockEnabled(this) && !AppLockManager.isAppUnlocked()) {
            redirectToLockScreen(locked = true)
            return null
        }

        val preferred = AppPreferences.getActiveMode(this)
        return when (session.role) {
            AppMode.OWNER, AppMode.SHOP_OWNER -> {
                if (preferred == AppMode.BASIC_USER) session.role else preferred
            }
            // Non-owners cannot elevate beyond their authenticated role
            AppMode.SELLER_STAFF -> AppMode.SELLER_STAFF
            AppMode.REPAIR_TECH -> AppMode.REPAIR_TECH
            AppMode.BASIC_USER -> AppMode.BASIC_USER
        }
    }

    private fun isDestinationAllowed(mode: AppMode, destinationId: Int): Boolean {
        return when (mode) {
            AppMode.OWNER, AppMode.SHOP_OWNER -> true
            AppMode.SELLER_STAFF -> destinationId in setOf(
                R.id.navigation_new_sale,
                R.id.navigation_sales,
                R.id.navigation_inventory,
                R.id.navigation_online_catalog,
                R.id.navigation_customers,
                R.id.navigation_dues,
                R.id.navigation_imei,
                R.id.navigation_about,
                R.id.navigation_lock_app
            )
            AppMode.REPAIR_TECH -> destinationId in setOf(
                R.id.navigation_repairs,
                R.id.navigation_inventory,
                R.id.navigation_customers,
                R.id.navigation_imei,
                R.id.navigation_about,
                R.id.navigation_lock_app
            )
            AppMode.BASIC_USER -> destinationId == R.id.navigation_lock_app
        }
    }

    private fun lockAndReturnToLockScreen() {
        AppLockManager.lockNow()
        binding.drawerLayout.closeDrawer(GravityCompat.START)
        redirectToLockScreen(locked = true)
    }

    private fun redirectToLockScreen(locked: Boolean) {
        val intent = Intent(this, LockScreenActivity::class.java).apply {
            if (locked) putExtra(LockScreenActivity.EXTRA_LOCKED_MODE, true)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        startActivity(intent)
        finish()
    }

    fun refreshHeader() {
        val headerView = binding.navView.getHeaderView(0) ?: return
        val tvHeaderRoleBadge = headerView.findViewById<TextView>(R.id.tvHeaderRoleBadge)
        val tvHeaderShopName = headerView.findViewById<TextView>(R.id.tvHeaderShopName)
        val tvHeaderSubtitle = headerView.findViewById<TextView>(R.id.tvHeaderSubtitle)
        val shopName = ShopProfile.name(this).trim().takeIf { it.isNotBlank() } ?: getString(R.string.app_name)
        tvHeaderShopName?.text = shopName
        val currentUser = UserAuthManager.getCurrentUser(this)
        if (currentUser != null) {
            val cleanName = currentUser.displayName.trim().substringBefore("@")
            val cleanEmail = currentUser.email.trim()
            tvHeaderSubtitle?.text = when {
                cleanName.isNotBlank() && cleanEmail.isNotBlank() && !cleanName.equals(cleanEmail, true) -> "$cleanName • $cleanEmail"
                cleanName.isNotBlank() -> cleanName
                cleanEmail.isNotBlank() -> cleanEmail
                else -> "Mobile Shop & Repair Suite"
            }
        }
        tvHeaderRoleBadge?.text = when (activeMode) {
            AppMode.OWNER -> "👑 App Owner"
            AppMode.SHOP_OWNER -> "👑 Shop Owner"
            AppMode.SELLER_STAFF -> "💼 Seller / Staff"
            AppMode.REPAIR_TECH -> "🔧 Repair Tech"
            AppMode.BASIC_USER -> "Pending Approval"
        }
    }

    private fun configureDrawerForRole(mode: AppMode, isFreshLaunch: Boolean) {
        refreshHeader()
        val menu = binding.navView.menu
        val bottomMenu = binding.bottomNavigation.menu

        for (i in 0 until menu.size()) {
            val item = menu.getItem(i)
            item.isVisible = isDestinationAllowed(mode, item.itemId)
        }
        for (i in 0 until bottomMenu.size()) {
            val item = bottomMenu.getItem(i)
            item.isVisible = (item.itemId == R.id.navigation_more) || isDestinationAllowed(mode, item.itemId)
        }

        when (mode) {
            AppMode.OWNER, AppMode.SHOP_OWNER -> { /* handled in refreshHeader */ }
            AppMode.SELLER_STAFF -> {
                if (isFreshLaunch && navController.currentDestination?.id != R.id.navigation_sales) {
                    val navOpts = NavOptions.Builder()
                        .setPopUpTo(R.id.navigation_dashboard, true)
                        .build()
                    navController.navigate(R.id.navigation_sales, null, navOpts)
                }
            }
            AppMode.REPAIR_TECH -> {
                tvHeaderRoleBadge?.text = "🔧 Repair Technician Mode"
                if (isFreshLaunch && navController.currentDestination?.id != R.id.navigation_repairs) {
                    val navOpts = NavOptions.Builder()
                        .setPopUpTo(R.id.navigation_dashboard, true)
                        .build()
                    navController.navigate(R.id.navigation_repairs, null, navOpts)
                }
            }
            AppMode.BASIC_USER -> {
                tvHeaderRoleBadge?.text = "Pending Approval"
            }
        }
        invalidateOptionsMenu()
    }

    override fun onCreateOptionsMenu(menu: android.view.Menu): Boolean {
        menuInflater.inflate(R.menu.main_toolbar_menu, menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: android.view.Menu): Boolean {
        menu.findItem(R.id.action_new_sale)?.isVisible = isDestinationAllowed(activeMode, R.id.navigation_new_sale)
        menu.findItem(R.id.action_cash_closing)?.isVisible = isDestinationAllowed(activeMode, R.id.navigation_cash_closing)
        menu.findItem(R.id.action_sync_center)?.isVisible = isDestinationAllowed(activeMode, R.id.navigation_sync_center)
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: android.view.MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_new_sale -> {
                if (isDestinationAllowed(activeMode, R.id.navigation_new_sale)) {
                    navController.navigate(R.id.navigation_new_sale)
                    true
                } else false
            }
            R.id.action_cash_closing -> {
                if (isDestinationAllowed(activeMode, R.id.navigation_cash_closing)) {
                    navController.navigate(R.id.navigation_cash_closing)
                    true
                } else false
            }
            R.id.action_sync_center -> {
                if (isDestinationAllowed(activeMode, R.id.navigation_sync_center)) {
                    navController.navigate(R.id.navigation_sync_center)
                    true
                } else false
            }
            R.id.action_lock_app -> {
                lockAndReturnToLockScreen()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    override fun onResume() {
        super.onResume()
        val resolvedMode = resolveAuthorizedModeOrRedirect() ?: return
        if (resolvedMode != activeMode) {
            activeMode = resolvedMode
            configureDrawerForRole(activeMode, isFreshLaunch = true)
        } else {
            refreshHeader()
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        return NavigationUI.navigateUp(navController, appBarConfiguration) || super.onSupportNavigateUp()
    }
}
