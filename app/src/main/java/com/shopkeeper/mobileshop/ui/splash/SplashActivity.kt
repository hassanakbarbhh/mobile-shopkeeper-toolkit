package com.shopkeeper.mobileshop.ui.splash

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AppCompatActivity
import com.shopkeeper.mobileshop.MainActivity
import com.shopkeeper.mobileshop.databinding.ActivitySplashBinding
import com.shopkeeper.mobileshop.ui.auth.LockScreenActivity
import com.shopkeeper.mobileshop.ui.role.RoleSelectActivity
import com.shopkeeper.mobileshop.utils.AppPreferences

@SuppressLint("CustomSplashScreen")
class SplashActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySplashBinding
    private val splashHandler = Handler(Looper.getMainLooper())
    private val navigateRunnable = Runnable { navigateToNext() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            binding = ActivitySplashBinding.inflate(layoutInflater)
            setContentView(binding.root)
            splashHandler.postDelayed(navigateRunnable, 600)
        } catch (e: Exception) {
            navigateToNext()
        }
    }

    override fun onDestroy() {
        splashHandler.removeCallbacks(navigateRunnable)
        super.onDestroy()
    }

    private fun navigateToNext() {
        if (isFinishing || isDestroyed) return
        try {
            val intent = Intent(this, LockScreenActivity::class.java).apply {
                if (AppPreferences.isLockEnabled(this@SplashActivity)) {
                    putExtra(LockScreenActivity.EXTRA_LOCKED_MODE, true)
                }
            }
            startActivity(intent)
        } catch (_: Exception) {
            // Never bypass LockScreenActivity into MainActivity on launch error
        }
        finish()
    }
}
