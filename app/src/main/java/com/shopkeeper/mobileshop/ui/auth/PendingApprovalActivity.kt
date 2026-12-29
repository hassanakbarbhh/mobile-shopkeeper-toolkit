package com.shopkeeper.mobileshop.ui.auth

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.shopkeeper.mobileshop.MainActivity
import com.shopkeeper.mobileshop.R
import com.shopkeeper.mobileshop.security.AppLockManager
import com.shopkeeper.mobileshop.sync.ShopIdentityManager
import com.shopkeeper.mobileshop.utils.AppMode
import com.shopkeeper.mobileshop.utils.AppPreferences
import com.shopkeeper.mobileshop.utils.UserAuthManager

class PendingApprovalActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_pending_approval)

        val btnCheckStatus = findViewById<Button>(R.id.btnCheckStatus)
        val btnSignOut = findViewById<Button>(R.id.btnSignOut)
        val tvStatus = findViewById<TextView>(R.id.tvStatus)

        val user = runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull()

        if (user == null) {
            redirectToLockScreen()
            return
        }

        val identityLabel = user.email?.takeIf { it.isNotBlank() } ?: user.phoneNumber ?: user.uid
        tvStatus.text = "Account pending approval.\nAccount: $identityLabel"

        btnCheckStatus.setOnClickListener {
            btnCheckStatus.isEnabled = false
            tvStatus.text = "Checking approval status..."
            val db = runCatching { FirebaseFirestore.getInstance() }.getOrNull()
            if (db == null) {
                btnCheckStatus.isEnabled = true
                tvStatus.text = "Cloud database is currently unavailable. Please try again later."
                return@setOnClickListener
            }

            db.collection("users").document(user.uid).get()
                .addOnSuccessListener { doc ->
                    if (isFinishing || isDestroyed) return@addOnSuccessListener
                    btnCheckStatus.isEnabled = true
                    if (doc.exists() && doc.getBoolean("approved") == true) {
                        val roleStr = doc.getString("role") ?: AppMode.BASIC_USER.name
                        val approvedRole = runCatching { AppMode.valueOf(roleStr) }.getOrDefault(AppMode.BASIC_USER)
                        if (approvedRole == AppMode.BASIC_USER) {
                            tvStatus.text = "Account approved, but no shop role is assigned yet.\nPlease contact your shop owner."
                            return@addOnSuccessListener
                        }

                        val shopId = doc.getString("shopId")?.takeIf { it.isNotBlank() }
                            ?: doc.getString("shopCode")?.takeIf { it.isNotBlank() }?.let { "SHOP_${it.trim().uppercase()}" }
                        if (shopId != null) {
                            ShopIdentityManager.setShopId(this, shopId)
                        }

                        val curUser = UserAuthManager.getCurrentUser(this)
                        if (curUser != null) {
                            UserAuthManager.updateLocalRole(
                                this,
                                curUser.copy(shopId = shopId ?: curUser.shopId),
                                approvedRole
                            )
                        }
                        AppPreferences.setActiveMode(this, approvedRole)
                        AppLockManager.setUnlocked(true)
                        Toast.makeText(this, "Approved! Welcome as ${approvedRole.displayName}.", Toast.LENGTH_SHORT).show()

                        val intent = Intent(this, MainActivity::class.java).apply {
                            putExtra("EXTRA_ROLE", approvedRole.name)
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                        }
                        startActivity(intent)
                        finish()
                    } else {
                        tvStatus.text = "Still pending approval...\nAccount: $identityLabel"
                    }
                }
                .addOnFailureListener { e ->
                    if (isFinishing || isDestroyed) return@addOnFailureListener
                    btnCheckStatus.isEnabled = true
                    tvStatus.text = "Unable to check status: ${e.localizedMessage ?: "Network error"}"
                }
        }

        btnSignOut.setOnClickListener {
            UserAuthManager.signOut(this)
            AppPreferences.clearMode(this)
            redirectToLockScreen()
        }
    }

    private fun redirectToLockScreen() {
        val intent = Intent(this, LockScreenActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        startActivity(intent)
        finish()
    }
}
