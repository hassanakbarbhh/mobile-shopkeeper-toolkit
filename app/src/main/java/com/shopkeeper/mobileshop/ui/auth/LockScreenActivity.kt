package com.shopkeeper.mobileshop.ui.auth

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.animation.AnimationUtils
import android.widget.EditText
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.common.api.ApiException
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.firebase.auth.FirebaseUser
import com.shopkeeper.mobileshop.MainActivity
import com.shopkeeper.mobileshop.R
import com.shopkeeper.mobileshop.databinding.ActivityLockScreenBinding
import com.shopkeeper.mobileshop.security.AppLockManager
import com.shopkeeper.mobileshop.security.AppUnlockRateLimiter
import com.shopkeeper.mobileshop.security.LoginRateLimiter
import com.shopkeeper.mobileshop.security.PhoneAuthHelper
import com.shopkeeper.mobileshop.security.SecureStorage
import com.shopkeeper.mobileshop.security.SecuritySanitizer
import com.shopkeeper.mobileshop.utils.AppMode
import com.shopkeeper.mobileshop.utils.AppPreferences
import com.shopkeeper.mobileshop.utils.GoogleAuthManager
import com.shopkeeper.mobileshop.utils.PasswordManager
import com.shopkeeper.mobileshop.utils.UserAccount
import com.shopkeeper.mobileshop.utils.UserAuthManager

class LockScreenActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLockScreenBinding
    private var currentRole: AppMode = AppMode.SHOP_OWNER
    private var isSignUpMode: Boolean = false
    private var isOtpMode: Boolean = false
    private var phoneVerificationId: String? = null
    private var hasPromptedBiometricForSession: Boolean = false

    private val loginPrefs by lazy {
        getSharedPreferences(PREFS_LOGIN_UI, Context.MODE_PRIVATE)
    }

    private val googleSignInLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val task = GoogleSignIn.getSignedInAccountFromIntent(result.data)
            try {
                val account = task.getResult(ApiException::class.java)
                val rawEmail = account?.email?.trim()?.lowercase()
                if (account != null && !rawEmail.isNullOrBlank()) {
                    val email = rawEmail
                    val name = account.displayName ?: email.substringBefore("@")
                    val photoUrl = account.photoUrl?.toString()

                    val shopName = binding.etShopName.text?.toString()?.trim().orEmpty()
                    val shopNumber = binding.etShopNumber.text?.toString()?.trim().orEmpty()
                    val shopAddress = binding.etShopAddress.text?.toString()?.trim().orEmpty()
                    val shopCode = binding.etShopCode.text?.toString()?.trim().orEmpty()

                    setLoading(true, "Signing in with Google...")
                    UserAuthManager.signInWithGoogle(
                        context = this,
                        idToken = account.idToken,
                        email = email,
                        displayName = name,
                        photoUrl = photoUrl,
                        role = currentRole,
                        shopName = shopName,
                        shopNumber = shopNumber,
                        shopAddress = shopAddress,
                        shopCode = shopCode
                    ) { success, message, user ->
                        if (isFinishing || isDestroyed) return@signInWithGoogle
                        setLoading(false)
                        if (success && user != null) {
                            if (shopName.isNotBlank()) {
                                com.shopkeeper.mobileshop.utils.ShopProfile.save(this, shopName, shopNumber, shopAddress)
                            }
                            persistRememberedEmail(user.email)
                            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
                            onUnlocked(user.role)
                        } else if (message.contains("Sign Up tab", ignoreCase = true)) {
                            binding.toggleAuthMode.check(R.id.btnTabSignUp)
                            showSignUpMode()
                            if (currentRole == AppMode.SHOP_OWNER) {
                                binding.tilShopName.error = "Enter your shop name to finish setup"
                                binding.etShopName.requestFocus()
                                showInfo("New Google account detected. Enter your shop name above, then tap 'Sign up with Google'.")
                            } else {
                                binding.tilShopCode.error = "Enter the 8-character shop link code"
                                binding.etShopCode.requestFocus()
                                showInfo("New Google account detected. Enter your shop link code above, then tap 'Sign up with Google'.")
                            }
                        } else {
                            showError(message)
                        }
                    }
                } else {
                    setLoading(false)
                    showError("Could not retrieve Google account details. Please try again.")
                }
            } catch (e: ApiException) {
                setLoading(false)
                val msg = when (e.statusCode) {
                    10 -> "Google Sign-In SHA-1 mismatch (Code 10). Register this APK's SHA-1 fingerprint in Firebase Console."
                    12500 -> "Google Sign-In configuration error (Code 12500). Check SHA-1 fingerprint and support email in Firebase Console."
                    7 -> "Network error during Google Sign-In (Code 7). Check your internet connection."
                    12501 -> "Google Sign-In was canceled."
                    else -> "Google Sign-In failed (Code ${e.statusCode}). Please try again."
                }
                showError(msg)
            } catch (e: Exception) {
                setLoading(false)
                showError("Google Sign-In failed: ${e.localizedMessage}")
            }
        } else {
            setLoading(false)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLockScreenBinding.inflate(layoutInflater)
        setContentView(binding.root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isOtpMode) {
                    showSignInMode()
                } else {
                    finishAffinity()
                }
            }
        })

        val lastMode = AppPreferences.getActiveMode(this)
        val initialMode = if (lastMode == AppMode.BASIC_USER || lastMode == AppMode.OWNER) {
            AppMode.SHOP_OWNER
        } else {
            lastMode
        }
        setRole(initialMode)

        restoreRememberedEmail()
        setupInlineErrorClearing()
        setupAuthModeToggle()
        setupRoleToggle()
        setupGoogleAuth()
        setupEmailAuth()
        setupOtpAuth()
        setupBiometric()
        showSignInMode()
    }

    override fun onResume() {
        super.onResume()
        checkExistingSession()
        checkRateLimitStatus()
    }

    private fun setupInlineErrorClearing() {
        binding.etLoginEmail.doAfterTextChanged { binding.tilLoginEmail.error = null }
        binding.etLoginPassword.doAfterTextChanged { binding.tilLoginPassword.error = null }
        binding.etRegisterName.doAfterTextChanged { binding.tilRegisterName.error = null }
        binding.etRegisterEmail.doAfterTextChanged { binding.tilRegisterEmail.error = null }
        binding.etRegisterPassword.doAfterTextChanged { binding.tilRegisterPassword.error = null }
        binding.etRegisterConfirm.doAfterTextChanged { binding.tilRegisterConfirm.error = null }
        binding.etShopName.doAfterTextChanged { binding.tilShopName.error = null }
        binding.etShopCode.doAfterTextChanged { binding.tilShopCode.error = null }
        binding.etPhoneNumber.doAfterTextChanged { binding.tilPhoneNumber.error = null }
        binding.etOtpCode.doAfterTextChanged { binding.tilOtpCode.error = null }
    }

    private fun restoreRememberedEmail() {
        val remember = loginPrefs.getBoolean(KEY_REMEMBER_EMAIL, false)
        val savedEmail = loginPrefs.getString(KEY_SAVED_EMAIL, "").orEmpty()
        binding.cbRemember.isChecked = remember
        if (remember && savedEmail.isNotBlank() && binding.etLoginEmail.text.isNullOrBlank()) {
            binding.etLoginEmail.setText(savedEmail)
        }
    }

    private fun persistRememberedEmail(email: String) {
        val editor = loginPrefs.edit()
        if (binding.cbRemember.isChecked && email.isNotBlank() && SecuritySanitizer.isValidEmail(email)) {
            editor.putBoolean(KEY_REMEMBER_EMAIL, true)
                .putString(KEY_SAVED_EMAIL, email.trim().lowercase())
        } else {
            editor.putBoolean(KEY_REMEMBER_EMAIL, false)
                .remove(KEY_SAVED_EMAIL)
        }
        editor.apply()
    }

    private fun checkRateLimitStatus() {
        val (isLocked, secondsRemaining) = LoginRateLimiter.checkLockout(this)
        if (isLocked) {
            binding.btnLoginSubmit.isEnabled = false
            showError("Too many failed attempts. Try again in $secondsRemaining seconds.")
        } else {
            binding.btnLoginSubmit.isEnabled = true
        }
    }

    companion object {
        const val EXTRA_LOCKED_MODE = "EXTRA_LOCKED_MODE"
        private const val PREFS_LOGIN_UI = "shop_login_ui_prefs"
        private const val KEY_REMEMBER_EMAIL = "remember_email"
        private const val KEY_SAVED_EMAIL = "saved_login_email"
    }

    private fun checkExistingSession() {
        val session = UserAuthManager.getCurrentUser(this)
        val isExplicitLocked = intent.getBooleanExtra(EXTRA_LOCKED_MODE, false)
        val isLockedMode = isExplicitLocked || AppPreferences.isLockEnabled(this)

        if (session != null) {
            if (session.role == AppMode.BASIC_USER) {
                val pendingIntent = Intent(this, PendingApprovalActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                }
                startActivity(pendingIntent)
                finish()
                return
            }

            binding.cardActiveSession.visibility = View.VISIBLE
            binding.layoutAuthForms.visibility = View.GONE
            binding.tvSessionName.text = session.displayName
            binding.tvSessionEmail.text = session.email
            binding.tvSessionAvatar.text = session.displayName.firstOrNull()?.uppercase() ?: "U"
            binding.tvSessionRoleBadge.text = when (session.role) {
                AppMode.OWNER -> "App Owner"
                AppMode.SHOP_OWNER -> "Shop Owner"
                AppMode.SELLER_STAFF -> "Staff / Cashier"
                AppMode.REPAIR_TECH -> "Repair Tech"
                AppMode.BASIC_USER -> "Pending Approval"
            }

            if (isLockedMode) {
                binding.tvSessionLockNotice.visibility = View.VISIBLE
                binding.btnSessionEnter.visibility = View.GONE
                binding.layoutSessionPassword.visibility = View.VISIBLE

                val biometricManager = BiometricManager.from(this)
                val canBiometric = biometricManager.canAuthenticate(
                    BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.BIOMETRIC_WEAK
                ) == BiometricManager.BIOMETRIC_SUCCESS

                if (canBiometric) {
                    binding.btnSessionUnlockBiometric.visibility = View.VISIBLE
                    binding.btnSessionUnlockBiometric.setOnClickListener {
                        launchBiometricPromptForSession(session)
                    }
                    if (!hasPromptedBiometricForSession) {
                        hasPromptedBiometricForSession = true
                        launchBiometricPromptForSession(session)
                    }
                } else {
                    binding.btnSessionUnlockBiometric.visibility = View.GONE
                }

                updateSessionUnlockLockoutUi()

                binding.btnSessionUnlockPassword.setOnClickListener {
                    val (lockedNow, secondsLeft) = AppUnlockRateLimiter.checkLockout(this)
                    if (lockedNow) {
                        binding.btnSessionUnlockPassword.isEnabled = false
                        binding.tvSessionError.text = "App unlock temporarily locked for $secondsLeft seconds."
                        binding.tvSessionError.visibility = View.VISIBLE
                        return@setOnClickListener
                    }

                    val enteredPass = binding.etSessionPassword.text?.toString().orEmpty()
                    if (enteredPass.isEmpty()) {
                        binding.tvSessionError.text = "Please enter your password or PIN"
                        binding.tvSessionError.visibility = View.VISIBLE
                        return@setOnClickListener
                    }
                    val hasRoleKey = PasswordManager.isConfiguredForMode(this, session.role)
                    val hasSessionHash = session.passwordHash.isNotEmpty()
                    if (!hasRoleKey && !hasSessionHash) {
                        binding.tvSessionError.text = "No local unlock key configured. Use biometrics or sign out and sign in again."
                        binding.tvSessionError.visibility = View.VISIBLE
                        return@setOnClickListener
                    }

                    val valid = (hasRoleKey && PasswordManager.verifyForMode(this, session.role, enteredPass)) ||
                        (hasSessionHash && SecureStorage.verifyPassword(this, enteredPass, session.passwordHash))
                    if (valid) {
                        AppUnlockRateLimiter.reset(this)
                        binding.tvSessionError.visibility = View.GONE
                        binding.etSessionPassword.text?.clear()
                        onUnlocked(session.role)
                    } else {
                        AppUnlockRateLimiter.recordFailure(this)
                        val remaining = AppUnlockRateLimiter.getRemainingAttempts(this)
                        if (remaining > 0) {
                            binding.tvSessionError.text = "Incorrect password or PIN. $remaining attempt(s) remaining."
                        } else {
                            binding.btnSessionUnlockPassword.isEnabled = false
                            binding.tvSessionError.text = "Too many failed attempts. Unlock temporarily locked for 5 minutes."
                        }
                        binding.tvSessionError.visibility = View.VISIBLE
                    }
                }
            } else {
                binding.tvSessionLockNotice.visibility = View.GONE
                binding.layoutSessionPassword.visibility = View.GONE
                binding.btnSessionUnlockBiometric.visibility = View.GONE
                binding.btnSessionEnter.visibility = View.VISIBLE

                binding.btnSessionEnter.setOnClickListener {
                    onUnlocked(session.role)
                }
            }

            binding.btnSessionSignOut.setOnClickListener {
                hasPromptedBiometricForSession = false
                phoneVerificationId = null
                binding.etSessionPassword.text?.clear()
                binding.tvSessionError.visibility = View.GONE
                UserAuthManager.signOut(this)
                AppPreferences.clearMode(this)
                binding.cardActiveSession.visibility = View.GONE
                binding.layoutAuthForms.visibility = View.VISIBLE
                showSignInMode()
                setupBiometric()
                checkRateLimitStatus()
            }
        } else {
            hasPromptedBiometricForSession = false
            binding.cardActiveSession.visibility = View.GONE
            binding.layoutAuthForms.visibility = View.VISIBLE
            setupBiometric()
        }
    }

    private fun updateSessionUnlockLockoutUi() {
        val (isLocked, lockSec) = AppUnlockRateLimiter.checkLockout(this)
        if (isLocked) {
            binding.btnSessionUnlockPassword.isEnabled = false
            binding.tvSessionError.text = "App unlock temporarily locked for $lockSec seconds."
            binding.tvSessionError.visibility = View.VISIBLE
        } else {
            binding.btnSessionUnlockPassword.isEnabled = true
        }
    }

    private fun launchBiometricPromptForSession(session: UserAccount) {
        val executor = ContextCompat.getMainExecutor(this)
        val prompt = BiometricPrompt(
            this,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    super.onAuthenticationSucceeded(result)
                    AppUnlockRateLimiter.reset(this@LockScreenActivity)
                    Toast.makeText(this@LockScreenActivity, "Biometric verified!", Toast.LENGTH_SHORT).show()
                    onUnlocked(session.role)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    super.onAuthenticationError(errorCode, errString)
                    if (errorCode != BiometricPrompt.ERROR_USER_CANCELED &&
                        errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON
                    ) {
                        binding.tvSessionError.text = errString.toString()
                        binding.tvSessionError.visibility = View.VISIBLE
                    }
                }
            }
        )

        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock Mobile Shopkeeper")
            .setSubtitle("Verify identity for ${session.displayName}")
            .setNegativeButtonText("Use Password")
            .build()

        prompt.authenticate(promptInfo)
    }

    private fun setupAuthModeToggle() {
        binding.toggleAuthMode.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            when (checkedId) {
                R.id.btnTabSignIn -> showSignInMode()
                R.id.btnTabSignUp -> showSignUpMode()
            }
        }
        binding.btnTabOtp.setOnClickListener { showOtpMode() }
        binding.btnBackFromOtp.setOnClickListener { showSignInMode() }
    }

    private fun showSignInMode() {
        isSignUpMode = false
        isOtpMode = false
        binding.toggleAuthMode.visibility = View.VISIBLE
        if (binding.toggleAuthMode.checkedButtonId != R.id.btnTabSignIn) {
            binding.toggleAuthMode.check(R.id.btnTabSignIn)
        }
        binding.tvAuthHeading.text = "Welcome back"
        binding.tvAuthSubheading.text = "Sign in to access your shop data and backups"
        binding.layoutSignInForm.visibility = View.VISIBLE
        binding.layoutSignUpForm.visibility = View.GONE
        binding.layoutOtpForm.visibility = View.GONE
        hideStatusBanner()
    }

    private fun showSignUpMode() {
        isSignUpMode = true
        isOtpMode = false
        binding.toggleAuthMode.visibility = View.VISIBLE
        if (binding.toggleAuthMode.checkedButtonId != R.id.btnTabSignUp) {
            binding.toggleAuthMode.check(R.id.btnTabSignUp)
        }
        binding.tvAuthHeading.text = "Create your account"
        binding.tvAuthSubheading.text = "Free cloud backup & multi-device sync"
        binding.layoutSignInForm.visibility = View.GONE
        binding.layoutSignUpForm.visibility = View.VISIBLE
        binding.layoutOtpForm.visibility = View.GONE
        hideStatusBanner()
    }

    private fun showOtpMode() {
        isSignUpMode = false
        isOtpMode = true
        binding.toggleAuthMode.visibility = View.GONE
        binding.tvAuthHeading.text = "Sign in with Phone"
        binding.tvAuthSubheading.text = "We will text you a 6-digit verification code"
        binding.layoutSignInForm.visibility = View.GONE
        binding.layoutSignUpForm.visibility = View.GONE
        binding.layoutOtpForm.visibility = View.VISIBLE
        hideStatusBanner()
    }

    private fun setupRoleToggle() {
        binding.toggleRoleMode.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            when (checkedId) {
                R.id.btnRoleOwner -> setRole(AppMode.SHOP_OWNER)
                R.id.btnRoleSeller -> setRole(AppMode.SELLER_STAFF)
                R.id.btnRoleTech -> setRole(AppMode.REPAIR_TECH)
            }
        }
    }

    private fun setRole(mode: AppMode) {
        currentRole = mode
        when (mode) {
            AppMode.OWNER, AppMode.SHOP_OWNER -> {
                binding.toggleRoleMode.check(R.id.btnRoleOwner)
                binding.tvRoleHint.text = "Start your own shop with full access, profits & team control."
                binding.btnRegisterSubmit.text = "Create Shop Owner Account"
                binding.layoutShopOwnerFields.visibility = View.VISIBLE
                binding.layoutSellerFields.visibility = View.GONE
            }
            AppMode.SELLER_STAFF -> {
                binding.toggleRoleMode.check(R.id.btnRoleSeller)
                binding.tvRoleHint.text = "Join an existing shop for fast counter billing & sales."
                binding.btnRegisterSubmit.text = "Request Staff Account"
                binding.layoutShopOwnerFields.visibility = View.GONE
                binding.layoutSellerFields.visibility = View.VISIBLE
            }
            AppMode.REPAIR_TECH -> {
                binding.toggleRoleMode.check(R.id.btnRoleTech)
                binding.tvRoleHint.text = "Join an existing shop for repair intake & parts tracking."
                binding.btnRegisterSubmit.text = "Request Repair Tech Account"
                binding.layoutShopOwnerFields.visibility = View.GONE
                binding.layoutSellerFields.visibility = View.VISIBLE
            }
            AppMode.BASIC_USER -> {
                binding.tvRoleHint.text = "Pending shop approval."
                binding.btnRegisterSubmit.text = "Create Account"
                binding.layoutShopOwnerFields.visibility = View.GONE
                binding.layoutSellerFields.visibility = View.GONE
            }
        }
        hideStatusBanner()
    }

    private fun setupGoogleAuth() {
        binding.btnGoogleSignIn.setOnClickListener {
            launchGoogleSignIn()
        }
        binding.btnGoogleSignUp.setOnClickListener {
            // Validate required shop details up front on Create Account tab so users aren't bounced back
            if (currentRole == AppMode.SHOP_OWNER) {
                val shopName = binding.etShopName.text?.toString()?.trim().orEmpty()
                if (shopName.isEmpty()) {
                    binding.tilShopName.error = "Enter your shop name first"
                    binding.etShopName.requestFocus()
                    return@setOnClickListener
                }
            } else if (currentRole == AppMode.SELLER_STAFF || currentRole == AppMode.REPAIR_TECH) {
                val shopCode = binding.etShopCode.text?.toString()?.trim().orEmpty()
                if (shopCode.isEmpty()) {
                    binding.tilShopCode.error = "Enter the shop link code first"
                    binding.etShopCode.requestFocus()
                    return@setOnClickListener
                }
            }
            launchGoogleSignIn()
        }
    }

    private fun launchGoogleSignIn() {
        try {
            setLoading(true, "Opening Google Sign-In...")
            val client = GoogleAuthManager.getGoogleSignInClient(this)
            googleSignInLauncher.launch(client.signInIntent)
        } catch (e: Exception) {
            setLoading(false)
            showError("Failed to launch Google Sign-In: ${e.localizedMessage}")
        }
    }

    private fun setupEmailAuth() {
        binding.btnLoginSubmit.setOnClickListener { handleSignIn() }
        binding.etLoginPassword.setOnEditorActionListener { _, _, _ ->
            handleSignIn()
            true
        }
        binding.btnRegisterSubmit.setOnClickListener { handleSignUp() }
        binding.etRegisterConfirm.setOnEditorActionListener { _, _, _ ->
            handleSignUp()
            true
        }
        binding.btnForgotPassword.setOnClickListener { showForgotPasswordDialog() }
    }

    private fun setupOtpAuth() {
        binding.btnSendOtp.setOnClickListener {
            val rawPhone = binding.etPhoneNumber.text?.toString()?.trim()?.replace(" ", "")?.replace("-", "").orEmpty()
            if (!SecuritySanitizer.isValidPhone(rawPhone)) {
                binding.tilPhoneNumber.error = "Use country code, e.g. +923001234567"
                return@setOnClickListener
            }

            setLoading(true, "Sending SMS verification code...")
            binding.btnSendOtp.isEnabled = false
            binding.btnSendOtp.text = "Sending code..."
            hideStatusBanner()

            PhoneAuthHelper.sendOtp(
                activity = this,
                phoneNumber = rawPhone,
                callback = object : PhoneAuthHelper.OtpCallback {
                    override fun onOtpSent(verificationId: String) {
                        if (isFinishing || isDestroyed) return
                        setLoading(false)
                        phoneVerificationId = verificationId
                        binding.btnSendOtp.isEnabled = true
                        binding.btnSendOtp.text = "Resend Code"
                        binding.layoutOtpCodeInput.visibility = View.VISIBLE
                        binding.tvOtpCodePrompt.text = "Code sent to $rawPhone. Enter it below:"
                        Toast.makeText(this@LockScreenActivity, "SMS code sent!", Toast.LENGTH_SHORT).show()
                    }

                    override fun onAutoVerified(user: FirebaseUser) {
                        if (isFinishing || isDestroyed) return
                        completePhoneSignIn(user)
                    }

                    override fun onError(message: String) {
                        if (isFinishing || isDestroyed) return
                        setLoading(false)
                        binding.btnSendOtp.isEnabled = true
                        binding.btnSendOtp.text = "Send 6-Digit SMS Code"
                        showError(message)
                    }
                }
            )
        }

        binding.btnVerifyOtp.setOnClickListener {
            val vId = phoneVerificationId
            if (vId.isNullOrEmpty()) {
                showError("Please send an SMS code first.")
                return@setOnClickListener
            }

            val code = binding.etOtpCode.text?.toString()?.trim().orEmpty()
            if (code.length != 6) {
                binding.tilOtpCode.error = "Enter all 6 digits"
                return@setOnClickListener
            }

            setLoading(true, "Verifying code...")
            binding.btnVerifyOtp.isEnabled = false
            binding.btnVerifyOtp.text = "Verifying..."

            PhoneAuthHelper.verifyOtp(
                activity = this,
                verificationId = vId,
                code = code,
                onSuccess = { fbUser ->
                    if (isFinishing || isDestroyed) return@verifyOtp
                    binding.btnVerifyOtp.isEnabled = true
                    binding.btnVerifyOtp.text = "Verify & Sign In"
                    completePhoneSignIn(fbUser)
                },
                onError = { err ->
                    if (isFinishing || isDestroyed) return@verifyOtp
                    setLoading(false)
                    binding.btnVerifyOtp.isEnabled = true
                    binding.btnVerifyOtp.text = "Verify & Sign In"
                    showError(err)
                }
            )
        }
    }

    private fun completePhoneSignIn(fbUser: FirebaseUser) {
        setLoading(true, "Verifying phone account...")
        UserAuthManager.verifyAndSignInPhoneUser(
            context = this,
            fbUser = fbUser,
            selectedRole = currentRole,
            shopName = binding.etShopName.text?.toString()?.trim().orEmpty(),
            shopNumber = binding.etShopNumber.text?.toString()?.trim().orEmpty(),
            shopAddress = binding.etShopAddress.text?.toString()?.trim().orEmpty(),
            shopCode = binding.etShopCode.text?.toString()?.trim().orEmpty()
        ) { success, message, user ->
            if (isFinishing || isDestroyed) return@verifyAndSignInPhoneUser
            setLoading(false)
            if (success && user != null) {
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                onUnlocked(user.role)
            } else {
                showError(message)
            }
        }
    }

    private fun handleSignIn() {
        val (isLocked, secondsRemaining) = LoginRateLimiter.checkLockout(this)
        if (isLocked) {
            binding.btnLoginSubmit.isEnabled = false
            showError("Too many failed attempts. Try again in $secondsRemaining seconds.")
            return
        }

        val emailOrId = binding.etLoginEmail.text?.toString()?.trim().orEmpty()
        val pass = binding.etLoginPassword.text?.toString().orEmpty()

        var valid = true
        if (emailOrId.isEmpty()) {
            binding.tilLoginEmail.error = "Enter your email address"
            valid = false
        } else if (!SecuritySanitizer.isValidEmail(emailOrId)) {
            binding.tilLoginEmail.error = "Enter a valid email (e.g. name@gmail.com)"
            valid = false
        }
        if (pass.isEmpty()) {
            binding.tilLoginPassword.error = "Enter your password"
            valid = false
        }
        if (!valid) return

        setLoading(true, "Signing in...")
        UserAuthManager.signIn(
            context = this,
            emailOrIdentifier = emailOrId,
            password = pass,
            selectedRole = currentRole
        ) { success, message, user ->
            if (isFinishing || isDestroyed) return@signIn
            setLoading(false)
            if (success && user != null) {
                persistRememberedEmail(user.email)
                hideStatusBanner()
                binding.etLoginPassword.text?.clear()
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
                onUnlocked(user.role)
            } else {
                showError(message)
                checkRateLimitStatus()
            }
        }
    }

    private fun handleSignUp() {
        val name = binding.etRegisterName.text?.toString()?.trim().orEmpty()
        val email = binding.etRegisterEmail.text?.toString()?.trim().orEmpty()
        val pass = binding.etRegisterPassword.text?.toString().orEmpty()
        val confirm = binding.etRegisterConfirm.text?.toString().orEmpty()

        val shopName = binding.etShopName.text?.toString()?.trim().orEmpty()
        val shopNumber = binding.etShopNumber.text?.toString()?.trim().orEmpty()
        val shopAddress = binding.etShopAddress.text?.toString()?.trim().orEmpty()
        val shopCode = binding.etShopCode.text?.toString()?.trim().orEmpty()

        var valid = true
        if (currentRole == AppMode.SHOP_OWNER && shopName.isEmpty()) {
            binding.tilShopName.error = "Enter your shop name"
            valid = false
        }
        if ((currentRole == AppMode.SELLER_STAFF || currentRole == AppMode.REPAIR_TECH) && shopCode.isEmpty()) {
            binding.tilShopCode.error = "Enter the shop owner link code"
            valid = false
        }
        if (name.isEmpty()) {
            binding.tilRegisterName.error = "Enter your full name"
            valid = false
        }
        if (!SecuritySanitizer.isValidEmail(email)) {
            binding.tilRegisterEmail.error = "Enter a valid email address"
            valid = false
        }
        val (passValid, passErr) = SecuritySanitizer.validatePasswordStrength(pass)
        if (!passValid) {
            binding.tilRegisterPassword.error = passErr
            valid = false
        }
        if (pass != confirm) {
            binding.tilRegisterConfirm.error = "Passwords do not match"
            valid = false
        }
        if (!valid) return

        setLoading(true, "Creating account...")
        UserAuthManager.signUp(
            context = this,
            name = name,
            email = email,
            password = pass,
            role = currentRole,
            shopName = shopName,
            shopNumber = shopNumber,
            shopAddress = shopAddress,
            shopCode = shopCode
        ) { success, message, user ->
            if (isFinishing || isDestroyed) return@signUp
            setLoading(false)
            if (success && user != null) {
                if (shopName.isNotBlank()) {
                    com.shopkeeper.mobileshop.utils.ShopProfile.save(this, shopName, shopNumber, shopAddress)
                }
                hideStatusBanner()
                binding.etRegisterPassword.text?.clear()
                binding.etRegisterConfirm.text?.clear()
                MaterialAlertDialogBuilder(this)
                    .setTitle("Verify Your Email")
                    .setMessage(message)
                    .setPositiveButton("Go to Sign In") { _, _ ->
                        showSignInMode()
                        binding.etLoginEmail.setText(email)
                        binding.etLoginPassword.text?.clear()
                        binding.etLoginPassword.requestFocus()
                    }
                    .show()
            } else {
                showError(message)
            }
        }
    }

    private fun showForgotPasswordDialog() {
        val input = EditText(this).apply {
            hint = "Enter your registered email"
            inputType = android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            setText(binding.etLoginEmail.text?.toString()?.trim().orEmpty())
            setPadding(48, 32, 48, 32)
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("Reset Password")
            .setMessage("We'll email you a link to reset your password:")
            .setView(input)
            .setPositiveButton("Send Link") { _, _ ->
                val email = input.text.toString().trim()
                if (SecuritySanitizer.isValidEmail(email)) {
                    setLoading(true, "Sending reset email...")
                    UserAuthManager.sendPasswordReset(this, email) { _, msg ->
                        if (isFinishing || isDestroyed) return@sendPasswordReset
                        setLoading(false)
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    }
                } else {
                    Toast.makeText(this, "Please enter a valid email address.", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun setLoading(loading: Boolean, text: String = "Please wait...") {
        if (loading) {
            binding.layoutAuthLoading.visibility = View.VISIBLE
            binding.tvAuthLoadingText.text = text
            hideStatusBanner()
            binding.btnLoginSubmit.isEnabled = false
            binding.btnRegisterSubmit.isEnabled = false
            binding.cardGoogleButton.isEnabled = false
            binding.btnGoogleSignIn.isEnabled = false
            binding.btnGoogleSignUp.isEnabled = false
        } else {
            binding.layoutAuthLoading.visibility = View.GONE
            val (isLocked, _) = LoginRateLimiter.checkLockout(this)
            binding.btnLoginSubmit.isEnabled = !isLocked
            binding.btnRegisterSubmit.isEnabled = true
            binding.cardGoogleButton.isEnabled = true
            binding.btnGoogleSignIn.isEnabled = true
            binding.btnGoogleSignUp.isEnabled = true
        }
    }

    private fun hideStatusBanner() {
        binding.cardAuthStatus.visibility = View.GONE
        binding.btnResendVerification.visibility = View.GONE
    }

    private fun showInfo(message: String) {
        setLoading(false)
        binding.cardAuthStatus.setCardBackgroundColor(ContextCompat.getColor(this, R.color.green_100))
        binding.tvAuthError.setTextColor(ContextCompat.getColor(this, R.color.green_900))
        binding.tvAuthError.text = message
        binding.cardAuthStatus.visibility = View.VISIBLE
        binding.btnResendVerification.visibility = View.GONE
    }

    private fun showError(message: String) {
        setLoading(false)
        binding.cardAuthStatus.setCardBackgroundColor(ContextCompat.getColor(this, R.color.red_100))
        binding.tvAuthError.setTextColor(ContextCompat.getColor(this, R.color.red_800))
        binding.tvAuthError.text = message
        binding.cardAuthStatus.visibility = View.VISIBLE
        val shake = AnimationUtils.loadAnimation(this, R.anim.shake)
        when {
            isSignUpMode -> binding.layoutSignUpForm.startAnimation(shake)
            isOtpMode -> binding.layoutOtpForm.startAnimation(shake)
            else -> binding.layoutSignInForm.startAnimation(shake)
        }

        if (message.contains("verify your email", ignoreCase = true) || message.contains("Resend Verification", ignoreCase = true)) {
            binding.btnResendVerification.visibility = View.VISIBLE
            binding.btnResendVerification.setOnClickListener {
                val email = binding.etLoginEmail.text?.toString()?.trim().orEmpty()
                val pass = binding.etLoginPassword.text?.toString().orEmpty()
                if (email.isEmpty() || pass.isEmpty()) {
                    Toast.makeText(this, "Enter your email and password above to resend the link.", Toast.LENGTH_LONG).show()
                } else {
                    setLoading(true, "Sending verification link...")
                    UserAuthManager.resendVerificationEmail(email, pass) { ok, resMsg ->
                        if (isFinishing || isDestroyed) return@resendVerificationEmail
                        setLoading(false)
                        MaterialAlertDialogBuilder(this)
                            .setTitle(if (ok) "Verification Link" else "Request Failed")
                            .setMessage(resMsg)
                            .setPositiveButton("OK", null)
                            .show()
                    }
                }
            }
        } else {
            binding.btnResendVerification.visibility = View.GONE
        }
    }

    private fun setupBiometric() {
        val activeSession = UserAuthManager.getCurrentUser(this)
        val biometricManager = BiometricManager.from(this)
        val canAuth = biometricManager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK
        )

        if (activeSession == null || activeSession.role == AppMode.BASIC_USER || canAuth != BiometricManager.BIOMETRIC_SUCCESS) {
            binding.btnFingerprint.visibility = View.GONE
            return
        }

        binding.btnFingerprint.visibility = View.VISIBLE
        binding.btnFingerprint.setOnClickListener {
            launchBiometricPromptForSession(activeSession)
        }
    }

    private fun onUnlocked(mode: AppMode) {
        if (mode == AppMode.BASIC_USER) {
            AppLockManager.lockNow()
            val intent = Intent(this, PendingApprovalActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            startActivity(intent)
            finish()
            return
        }
        AppLockManager.setUnlocked(true)
        AppPreferences.setActiveMode(this, mode)
        val intent = Intent(this, MainActivity::class.java).apply {
            putExtra("EXTRA_ROLE", mode.name)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        startActivity(intent)
        finish()
    }
}
