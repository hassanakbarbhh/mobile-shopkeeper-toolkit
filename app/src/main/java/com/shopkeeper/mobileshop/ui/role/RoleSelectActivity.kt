package com.shopkeeper.mobileshop.ui.role

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.shopkeeper.mobileshop.MainActivity
import com.shopkeeper.mobileshop.R
import com.shopkeeper.mobileshop.databinding.ActivityRoleSelectBinding
import com.shopkeeper.mobileshop.security.AppLockManager
import com.shopkeeper.mobileshop.ui.auth.LockScreenActivity
import com.shopkeeper.mobileshop.utils.AppMode
import com.shopkeeper.mobileshop.utils.AppPreferences
import com.shopkeeper.mobileshop.utils.UserAuthManager

class RoleSelectActivity : AppCompatActivity() {

    private lateinit var binding: ActivityRoleSelectBinding
    private var selectedMode: AppMode = AppMode.SHOP_OWNER

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val session = UserAuthManager.getCurrentUser(this)
        if (session == null || session.role == AppMode.BASIC_USER) {
            redirectToLockScreen()
            return
        }

        // Only Shop Owners / App Owners may preview or switch down into staff/tech views.
        if (session.role != AppMode.OWNER && session.role != AppMode.SHOP_OWNER) {
            Toast.makeText(this, "Only shop owners can switch roles. Please sign in with another account.", Toast.LENGTH_LONG).show()
            redirectToLockScreen()
            return
        }

        binding = ActivityRoleSelectBinding.inflate(layoutInflater)
        setContentView(binding.root)

        selectedMode = AppPreferences.getActiveMode(this).takeIf {
            it == AppMode.SHOP_OWNER || it == AppMode.SELLER_STAFF || it == AppMode.REPAIR_TECH
        } ?: AppMode.SHOP_OWNER
        updateSelection()

        binding.cardShopOwner.setOnClickListener {
            selectedMode = AppMode.SHOP_OWNER
            updateSelection()
        }

        binding.cardSellerStaff.setOnClickListener {
            selectedMode = AppMode.SELLER_STAFF
            updateSelection()
        }

        binding.cardRepairTech.setOnClickListener {
            selectedMode = AppMode.REPAIR_TECH
            updateSelection()
        }

        binding.btnContinue.setOnClickListener {
            AppPreferences.saveMode(this, selectedMode, binding.cbRemember.isChecked)
            AppPreferences.setActiveMode(this, selectedMode)
            AppLockManager.setUnlocked(true)
            val intent = Intent(this, MainActivity::class.java).apply {
                putExtra("EXTRA_ROLE", selectedMode.name)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            startActivity(intent)
            finish()
        }
    }

    private fun redirectToLockScreen() {
        val intent = Intent(this, LockScreenActivity::class.java).apply {
            putExtra(LockScreenActivity.EXTRA_LOCKED_MODE, true)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        startActivity(intent)
        finish()
    }

    private fun updateSelection() {
        val green500 = ContextCompat.getColor(this, R.color.green_500)
        val transparent = ContextCompat.getColor(this, android.R.color.transparent)

        binding.cardShopOwner.strokeWidth = if (selectedMode == AppMode.SHOP_OWNER) 6 else 0
        binding.cardShopOwner.strokeColor = if (selectedMode == AppMode.SHOP_OWNER) green500 else transparent

        binding.cardSellerStaff.strokeWidth = if (selectedMode == AppMode.SELLER_STAFF) 6 else 0
        binding.cardSellerStaff.strokeColor = if (selectedMode == AppMode.SELLER_STAFF) green500 else transparent

        binding.cardRepairTech.strokeWidth = if (selectedMode == AppMode.REPAIR_TECH) 6 else 0
        binding.cardRepairTech.strokeColor = if (selectedMode == AppMode.REPAIR_TECH) green500 else transparent
    }
}
