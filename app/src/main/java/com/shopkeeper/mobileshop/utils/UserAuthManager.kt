package com.shopkeeper.mobileshop.utils

import android.content.Context
import android.content.SharedPreferences
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestore
import com.shopkeeper.mobileshop.security.AppLockManager
import com.shopkeeper.mobileshop.security.LoginRateLimiter
import com.shopkeeper.mobileshop.security.SecureStorage
import com.shopkeeper.mobileshop.security.SecuritySanitizer
import com.shopkeeper.mobileshop.sync.ShopIdentityManager
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class UserAccount(
    val email: String,
    val displayName: String,
    val role: AppMode,
    val passwordHash: String = "",
    val authProvider: String = "email", // "firebase_email", "phone_otp", "google"
    val photoUrl: String? = null,
    val isVerified: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val uid: String = "",
    val shopId: String = "",
    val phoneNumber: String = ""
)

object UserAuthManager {

    private const val PREFS = "shop_user_auth_secure_prefs"
    private const val KEY_ACCOUNTS = "registered_accounts_json"
    private const val KEY_SESSION_EMAIL = "active_session_email"
    private const val KEY_SESSION_NAME = "active_session_name"
    private const val KEY_SESSION_ROLE = "active_session_role"
    private const val KEY_SESSION_PROVIDER = "active_session_provider"
    private const val KEY_SESSION_PHOTO = "active_session_photo"
    private const val KEY_SESSION_VERIFIED = "active_session_verified"
    private const val KEY_SESSION_PASSWORD_HASH = "active_session_password_hash"
    private const val KEY_SESSION_CREATED_AT = "active_session_created_at"
    private const val KEY_SESSION_UID = "active_session_uid"
    private const val KEY_SESSION_SHOP_ID = "active_session_shop_id"
    private const val KEY_SESSION_PHONE = "active_session_phone"

    private fun getPrefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun normalizeSelfSignupRole(role: AppMode): AppMode = when (role) {
        AppMode.OWNER -> AppMode.SHOP_OWNER
        AppMode.SHOP_OWNER -> AppMode.SHOP_OWNER
        AppMode.SELLER_STAFF -> AppMode.SELLER_STAFF
        AppMode.REPAIR_TECH -> AppMode.REPAIR_TECH
        AppMode.BASIC_USER -> AppMode.BASIC_USER
    }

    private fun resolveShopId(docShopId: String?, docShopCode: String?): String? {
        if (!docShopId.isNullOrBlank()) return docShopId.trim()
        if (!docShopCode.isNullOrBlank()) return "SHOP_${docShopCode.trim().uppercase()}"
        return null
    }

    fun getAllAccounts(context: Context): List<UserAccount> {
        val jsonStr = getPrefs(context).getString(KEY_ACCOUNTS, "[]") ?: "[]"
        val list = mutableListOf<UserAccount>()
        runCatching {
            val arr = JSONArray(jsonStr)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val roleStr = obj.optString("role", AppMode.BASIC_USER.name)
                val role = runCatching { AppMode.valueOf(roleStr) }.getOrDefault(AppMode.BASIC_USER)
                list.add(
                    UserAccount(
                        email = obj.getString("email"),
                        displayName = obj.optString("displayName", obj.getString("email").substringBefore("@")),
                        role = role,
                        passwordHash = obj.optString("passwordHash", ""),
                        authProvider = obj.optString("authProvider", "email"),
                        photoUrl = if (obj.has("photoUrl") && !obj.isNull("photoUrl")) obj.optString("photoUrl") else null,
                        isVerified = obj.optBoolean("isVerified", false),
                        createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                        uid = obj.optString("uid", ""),
                        shopId = obj.optString("shopId", ""),
                        phoneNumber = obj.optString("phoneNumber", "")
                    )
                )
            }
        }
        return list
    }

    private fun saveAccounts(context: Context, accounts: List<UserAccount>) {
        val arr = JSONArray()
        for (acc in accounts) {
            val obj = JSONObject().apply {
                put("email", acc.email)
                put("displayName", acc.displayName)
                put("role", acc.role.name)
                put("passwordHash", acc.passwordHash)
                put("authProvider", acc.authProvider)
                put("isVerified", acc.isVerified)
                if (acc.photoUrl != null) put("photoUrl", acc.photoUrl)
                put("createdAt", acc.createdAt)
                if (acc.uid.isNotEmpty()) put("uid", acc.uid)
                if (acc.shopId.isNotEmpty()) put("shopId", acc.shopId)
                if (acc.phoneNumber.isNotEmpty()) put("phoneNumber", acc.phoneNumber)
            }
            arr.put(obj)
        }
        getPrefs(context).edit().putString(KEY_ACCOUNTS, arr.toString()).apply()
    }

    private fun upsertLocalAccount(context: Context, user: UserAccount) {
        val existing = getAllAccounts(context).toMutableList()
        val idx = existing.indexOfFirst { it.email.equals(user.email, ignoreCase = true) }
        if (idx >= 0) {
            existing[idx] = user
        } else {
            existing.add(user)
        }
        saveAccounts(context, existing)
    }

    /**
     * Real Sign Up with Email, Name, Password and Role via Firebase Auth + Firestore.
     * Waits for Firestore profile/shop writes and verification email before signing out.
     */
    fun signUp(
        context: Context,
        name: String,
        email: String,
        password: String,
        role: AppMode,
        shopName: String = "",
        shopNumber: String = "",
        shopAddress: String = "",
        shopCode: String = "",
        onResult: (success: Boolean, message: String, user: UserAccount?) -> Unit
    ) {
        val cleanEmail = SecuritySanitizer.stripControlChars(email).lowercase()
        val cleanName = SecuritySanitizer.stripControlChars(name)
        val cleanShopName = SecuritySanitizer.stripControlChars(shopName)
        val cleanShopNumber = SecuritySanitizer.stripControlChars(shopNumber)
        val cleanShopAddress = SecuritySanitizer.stripControlChars(shopAddress)
        val cleanShopCode = SecuritySanitizer.stripControlChars(shopCode).uppercase()
        val safeRole = normalizeSelfSignupRole(role)

        if (cleanName.isBlank()) {
            onResult(false, "Please enter your full name.", null)
            return
        }
        if (!SecuritySanitizer.isValidEmail(cleanEmail)) {
            onResult(false, "Please enter a valid email address.", null)
            return
        }
        val (passValid, passMsg) = SecuritySanitizer.validatePasswordStrength(password)
        if (!passValid) {
            onResult(false, passMsg, null)
            return
        }
        if (safeRole == AppMode.SHOP_OWNER && cleanShopName.isBlank()) {
            onResult(false, "Please enter your Shop Name.", null)
            return
        }
        if ((safeRole == AppMode.SELLER_STAFF || safeRole == AppMode.REPAIR_TECH) && cleanShopCode.isBlank()) {
            onResult(false, "Please enter the Shop Owner Link Code.", null)
            return
        }

        val auth = try {
            FirebaseAuth.getInstance()
        } catch (e: Throwable) {
            onResult(false, "Authentication service is unavailable. Please verify Firebase configuration and try again.", null)
            return
        }

        val db = try {
            FirebaseFirestore.getInstance()
        } catch (e: Throwable) {
            onResult(false, "Cloud database is unavailable. Please verify Firebase configuration and try again.", null)
            return
        }

        try {
            auth.createUserWithEmailAndPassword(cleanEmail, password)
                .addOnCompleteListener { task ->
                    if (!task.isSuccessful) {
                        val exc = task.exception
                        val msg = when (exc) {
                            is FirebaseAuthUserCollisionException ->
                                "An account with this email already exists. Please sign in or reset your password."
                            is FirebaseAuthWeakPasswordException ->
                                "Password is too weak. Please choose at least 6 characters."
                            is FirebaseNetworkException ->
                                "Network error. Please check your internet connection and try again."
                            else -> exc?.localizedMessage ?: "Registration failed."
                        }
                        onResult(false, msg, null)
                        return@addOnCompleteListener
                    }

                    val fbUser = task.result?.user
                    if (fbUser == null) {
                        auth.signOut()
                        onResult(false, "Registration completed without user profile. Please try signing in.", null)
                        return@addOnCompleteListener
                    }

                    val generatedShopCode = if (safeRole == AppMode.SHOP_OWNER) {
                        UUID.randomUUID().toString().substring(0, 8).uppercase()
                    } else {
                        cleanShopCode
                    }
                    val shopId = if (generatedShopCode.isNotBlank()) "SHOP_$generatedShopCode" else ""
                    val now = System.currentTimeMillis()

                    // SECURITY: Always create unverified email signups as unapproved BASIC_USER.
                    // SHOP_OWNER shop creation and promotion happen atomically on first sign-in
                    // AFTER Firebase Auth verifies token.email_verified == true.
                    val userDoc = hashMapOf<String, Any>(
                        "email" to cleanEmail,
                        "displayName" to cleanName,
                        "role" to AppMode.BASIC_USER.name,
                        "requestedRole" to safeRole.name,
                        "approved" to false,
                        "shopName" to cleanShopName,
                        "shopNumber" to cleanShopNumber,
                        "shopAddress" to cleanShopAddress,
                        "shopCode" to generatedShopCode,
                        "shopId" to shopId,
                        "createdAt" to now,
                        "updatedAt" to now
                    )

                    val finalizeRegistration: (Boolean) -> Unit = { emailSent ->
                        val newUser = UserAccount(
                            email = cleanEmail,
                            displayName = cleanName,
                            role = AppMode.BASIC_USER,
                            passwordHash = SecureStorage.hashPassword(context, password),
                            authProvider = "firebase_email",
                            isVerified = fbUser.isEmailVerified,
                            createdAt = now,
                            uid = fbUser.uid,
                            shopId = shopId
                        )
                        upsertLocalAccount(context, newUser)
                        // Do NOT save an active session on signup; require email verification first.
                        auth.signOut()
                        LoginRateLimiter.reset(context)
                        val msg = if (emailSent) {
                            if (safeRole == AppMode.SHOP_OWNER) {
                                "Registration successful! A verification link has been sent to $cleanEmail. Verify your email, then sign in to activate your shop."
                            } else {
                                "Registration successful! Please verify your email ($cleanEmail) and wait for shop owner approval before signing in."
                            }
                        } else {
                            "Account created, but we couldn't send the verification email yet. Please use 'Resend Verification Link' on the Login tab."
                        }
                        onResult(true, msg, newUser)
                    }

                    db.collection("users").document(fbUser.uid).set(userDoc)
                        .addOnSuccessListener {
                            fbUser.sendEmailVerification()
                                .addOnCompleteListener { verifyTask ->
                                    finalizeRegistration(verifyTask.isSuccessful)
                                }
                        }
                        .addOnFailureListener { e ->
                            auth.signOut()
                            onResult(false, "Account created but profile setup failed: ${e.localizedMessage}. Please sign in again to retry.", null)
                        }
                }
        } catch (e: Throwable) {
            onResult(false, "Registration failed: ${e.localizedMessage ?: "Authentication error."}", null)
        }
    }

    fun signIn(
        context: Context,
        emailOrIdentifier: String,
        password: String,
        selectedRole: AppMode,
        onResult: (success: Boolean, message: String, user: UserAccount?) -> Unit
    ) {
        val (isLocked, secondsRemaining) = LoginRateLimiter.checkLockout(context)
        if (isLocked) {
            onResult(false, "Too many failed login attempts. Account temporarily locked for $secondsRemaining seconds.", null)
            return
        }
        val cleanInput = SecuritySanitizer.stripControlChars(emailOrIdentifier).lowercase()
        if (!SecuritySanitizer.isValidEmail(cleanInput)) {
            onResult(false, "Please enter a valid email address.", null)
            return
        }
        if (password.isEmpty()) {
            onResult(false, "Please enter your password.", null)
            return
        }

        val auth = try {
            FirebaseAuth.getInstance()
        } catch (e: Throwable) {
            onResult(false, "Authentication service is unavailable. Please verify Firebase configuration.", null)
            return
        }

        val db = try {
            FirebaseFirestore.getInstance()
        } catch (e: Throwable) {
            onResult(false, "Cloud database is unavailable. Please try again shortly.", null)
            return
        }

        try {
            auth.signInWithEmailAndPassword(cleanInput, password)
                .addOnCompleteListener { task ->
                    if (!task.isSuccessful) {
                        val exc = task.exception
                        val shouldCountFailure = exc !is FirebaseNetworkException &&
                            exc !is FirebaseTooManyRequestsException
                        if (shouldCountFailure) {
                            LoginRateLimiter.recordFailure(context)
                        }
                        val (lockedNow, lockSecs) = LoginRateLimiter.checkLockout(context)
                        val remaining = LoginRateLimiter.getRemainingAttempts(context)
                        val friendlyMsg = when {
                            lockedNow ->
                                "Too many failed attempts. Login temporarily locked for $lockSecs seconds."
                            exc is FirebaseAuthInvalidUserException ->
                                "No registered account found with this email. Please switch to Register or verify your email."
                            exc is FirebaseAuthInvalidCredentialsException ->
                                "Incorrect email or password. $remaining attempt(s) remaining."
                            exc is FirebaseTooManyRequestsException ->
                                "Too many failed attempts. Account temporarily locked by server for security. Please try again shortly."
                            exc is FirebaseNetworkException ->
                                "Network connection error. Please check your internet connection."
                            exc?.message?.contains("badly formatted", ignoreCase = true) == true ->
                                "Please enter a valid email address format (e.g. name@example.com)."
                            else -> exc?.localizedMessage ?: "Invalid credentials. Please try again."
                        }
                        onResult(false, friendlyMsg, null)
                        return@addOnCompleteListener
                    }

                    val fbUser = task.result?.user
                    if (fbUser == null) {
                        onResult(false, "Login failed. Please try again.", null)
                        return@addOnCompleteListener
                    }

                    if (!fbUser.isEmailVerified) {
                        auth.signOut()
                        onResult(false, "Please verify your email address first. A verification link was sent to $cleanInput.", null)
                        return@addOnCompleteListener
                    }

                    db.collection("users").document(fbUser.uid).get()
                        .addOnSuccessListener { doc ->
                            if (doc.exists()) {
                                val isApproved = doc.getBoolean("approved") ?: false
                                val roleStr = doc.getString("role") ?: AppMode.BASIC_USER.name
                                val actualRole = runCatching { AppMode.valueOf(roleStr) }.getOrDefault(AppMode.BASIC_USER)

                                if (!isApproved || actualRole == AppMode.BASIC_USER) {
                                    val requestedRoleStr = doc.getString("requestedRole").orEmpty()
                                    val docShopCode = doc.getString("shopCode")?.trim()?.uppercase().orEmpty()
                                    val userShopId = resolveShopId(doc.getString("shopId"), docShopCode).orEmpty()
                                    if (
                                        !isApproved &&
                                        actualRole == AppMode.BASIC_USER &&
                                        requestedRoleStr == AppMode.SHOP_OWNER.name &&
                                        docShopCode.isNotBlank() &&
                                        userShopId == "SHOP_$docShopCode" &&
                                        userShopId != "SHOP_MAIN"
                                    ) {
                                        val now = System.currentTimeMillis()
                                        val shopDoc = hashMapOf<String, Any>(
                                            "ownerUid" to fbUser.uid,
                                            "shopName" to (doc.getString("shopName")?.takeIf { it.isNotBlank() } ?: "Mobile Hub"),
                                            "shopNumber" to doc.getString("shopNumber").orEmpty(),
                                            "shopAddress" to doc.getString("shopAddress").orEmpty(),
                                            "shopCode" to docShopCode,
                                            "members" to listOf(fbUser.uid),
                                            "createdAt" to now,
                                            "updatedAt" to now
                                        )
                                        val batch = db.batch()
                                        batch.update(
                                            db.collection("users").document(fbUser.uid),
                                            mapOf(
                                                "role" to AppMode.SHOP_OWNER.name,
                                                "approved" to true,
                                                "updatedAt" to now
                                            )
                                        )
                                        batch.set(db.collection("shops").document(userShopId), shopDoc)
                                        batch.commit()
                                            .addOnSuccessListener {
                                                val passwordHash = SecureStorage.hashPassword(context, password)
                                                val user = UserAccount(
                                                    email = cleanInput,
                                                    displayName = doc.getString("displayName")?.takeIf { it.isNotBlank() }
                                                        ?: cleanInput.substringBefore("@"),
                                                    role = AppMode.SHOP_OWNER,
                                                    passwordHash = passwordHash,
                                                    authProvider = "firebase_email",
                                                    isVerified = true,
                                                    createdAt = doc.getLong("createdAt") ?: now,
                                                    uid = fbUser.uid,
                                                    shopId = userShopId
                                                )
                                                ShopIdentityManager.setShopId(context, userShopId)
                                                syncShopProfileFromDoc(context, doc, userShopId)
                                                upsertLocalAccount(context, user)
                                                saveSession(context, user)
                                                LoginRateLimiter.reset(context)
                                                onResult(true, "Shop activated! Signed in as ${user.role.displayName}", user)
                                            }
                                            .addOnFailureListener { e ->
                                                auth.signOut()
                                                onResult(false, "Failed to activate shop after verification: ${e.localizedMessage}", null)
                                            }
                                        return@addOnSuccessListener
                                    }
                                    auth.signOut()
                                    onResult(false, "Your account is pending approval from the shop owner.", null)
                                    return@addOnSuccessListener
                                }

                                val userShopId = resolveShopId(doc.getString("shopId"), doc.getString("shopCode")) ?: ""
                                val passwordHash = SecureStorage.hashPassword(context, password)
                                val user = UserAccount(
                                    email = cleanInput,
                                    displayName = doc.getString("displayName")?.takeIf { it.isNotBlank() }
                                        ?: cleanInput.substringBefore("@"),
                                    role = actualRole,
                                    passwordHash = passwordHash,
                                    authProvider = "firebase_email",
                                    isVerified = true,
                                    createdAt = doc.getLong("createdAt") ?: System.currentTimeMillis(),
                                    uid = fbUser.uid,
                                    shopId = userShopId
                                )
                                if (userShopId.isNotBlank()) ShopIdentityManager.setShopId(context, userShopId) else ShopIdentityManager.clearShopIdentity(context)
                                syncShopProfileFromDoc(context, doc, userShopId)
                                upsertLocalAccount(context, user)
                                saveSession(context, user)
                                LoginRateLimiter.reset(context)
                                onResult(true, "Signed in as ${user.role.displayName}", user)
                            } else {
                                // Never auto-approve or trust client-selected role for missing profile docs.
                                val now = System.currentTimeMillis()
                                val userDoc = hashMapOf<String, Any>(
                                    "email" to cleanInput,
                                    "displayName" to (fbUser.displayName?.takeIf { it.isNotBlank() }
                                        ?: cleanInput.substringBefore("@")),
                                    "role" to AppMode.BASIC_USER.name,
                                    "requestedRole" to AppMode.BASIC_USER.name,
                                    "approved" to false,
                                    "createdAt" to now,
                                    "updatedAt" to now
                                )
                                db.collection("users").document(fbUser.uid).set(userDoc)
                                    .addOnCompleteListener {
                                        auth.signOut()
                                        onResult(false, "Your profile is pending approval from an administrator.", null)
                                    }
                            }
                        }
                        .addOnFailureListener {
                            // Offline cache fallback only after Firebase Auth verified password + email.
                            val local = getAllAccounts(context).find { it.email.equals(cleanInput, ignoreCase = true) }
                            if (local != null && local.isVerified && local.role != AppMode.BASIC_USER) {
                                val updatedLocal = local.copy(
                                    passwordHash = SecureStorage.hashPassword(context, password),
                                    uid = fbUser.uid
                                )
                                if (updatedLocal.shopId.isNotBlank()) {
                                    ShopIdentityManager.setShopId(context, updatedLocal.shopId)
                                }
                                upsertLocalAccount(context, updatedLocal)
                                saveSession(context, updatedLocal)
                                LoginRateLimiter.reset(context)
                                onResult(true, "Signed in (Offline Cache)", updatedLocal)
                            } else {
                                auth.signOut()
                                onResult(false, "Failed to verify account status. Please check your network connection.", null)
                            }
                        }
                }
        } catch (e: Throwable) {
            onResult(false, "Login failed: ${e.localizedMessage ?: "Authentication error."}", null)
        }
    }

    private fun syncShopProfileFromDoc(
        context: Context,
        userDoc: com.google.firebase.firestore.DocumentSnapshot,
        shopId: String
    ) {
        val docShopName = userDoc.getString("shopName")?.trim().orEmpty()
        val docShopNumber = userDoc.getString("shopNumber")?.trim().orEmpty()
        val docShopAddress = userDoc.getString("shopAddress")?.trim().orEmpty()
        if (docShopName.isNotBlank()) {
            ShopProfile.save(context, docShopName, docShopNumber, docShopAddress)
            return
        }
        if (shopId.isBlank() || shopId == "SHOP_MAIN") return
        val appCtx = context.applicationContext
        runCatching {
            FirebaseFirestore.getInstance()
                .collection("shops")
                .document(shopId)
                .get()
                .addOnSuccessListener { shopDoc ->
                    if (!shopDoc.exists()) return@addOnSuccessListener
                    val name = shopDoc.getString("shopName")?.trim().orEmpty()
                    if (name.isNotBlank()) {
                        ShopProfile.save(
                            appCtx,
                            name,
                            shopDoc.getString("shopNumber")?.trim().orEmpty(),
                            shopDoc.getString("shopAddress")?.trim().orEmpty()
                        )
                    }
                }
        }
    }

    private fun saveSession(context: Context, user: UserAccount) {
        getPrefs(context).edit().apply {
            putString(KEY_SESSION_EMAIL, user.email)
            putString(KEY_SESSION_NAME, user.displayName)
            putString(KEY_SESSION_ROLE, user.role.name)
            putString(KEY_SESSION_PROVIDER, user.authProvider)
            putBoolean(KEY_SESSION_VERIFIED, user.isVerified)
            putLong(KEY_SESSION_CREATED_AT, user.createdAt)
            if (user.passwordHash.isNotEmpty()) {
                putString(KEY_SESSION_PASSWORD_HASH, user.passwordHash)
            } else {
                remove(KEY_SESSION_PASSWORD_HASH)
            }
            if (user.photoUrl != null) {
                putString(KEY_SESSION_PHOTO, user.photoUrl)
            } else {
                remove(KEY_SESSION_PHOTO)
            }
            if (user.uid.isNotEmpty()) {
                putString(KEY_SESSION_UID, user.uid)
            } else {
                remove(KEY_SESSION_UID)
            }
            if (user.shopId.isNotEmpty()) {
                putString(KEY_SESSION_SHOP_ID, user.shopId)
            } else {
                remove(KEY_SESSION_SHOP_ID)
            }
            if (user.phoneNumber.isNotEmpty()) {
                putString(KEY_SESSION_PHONE, user.phoneNumber)
            } else {
                remove(KEY_SESSION_PHONE)
            }
        }.apply()
    }

    fun getCurrentSession(context: Context): UserAccount? {
        val prefs = getPrefs(context)
        val email = prefs.getString(KEY_SESSION_EMAIL, null) ?: return null
        val name = prefs.getString(KEY_SESSION_NAME, email.substringBefore("@")) ?: ""
        val roleStr = prefs.getString(KEY_SESSION_ROLE, AppMode.BASIC_USER.name) ?: AppMode.BASIC_USER.name
        val role = runCatching { AppMode.valueOf(roleStr) }.getOrDefault(AppMode.BASIC_USER)
        val provider = prefs.getString(KEY_SESSION_PROVIDER, "email") ?: "email"
        val photo = prefs.getString(KEY_SESSION_PHOTO, null)
        val verified = prefs.getBoolean(KEY_SESSION_VERIFIED, false)
        val passwordHash = prefs.getString(KEY_SESSION_PASSWORD_HASH, "") ?: ""
        val createdAt = prefs.getLong(KEY_SESSION_CREATED_AT, 0L)
        val uid = prefs.getString(KEY_SESSION_UID, "") ?: ""
        val shopId = prefs.getString(KEY_SESSION_SHOP_ID, "") ?: ""
        val phoneNumber = prefs.getString(KEY_SESSION_PHONE, "") ?: ""

        return UserAccount(
            email = email,
            displayName = name,
            role = role,
            passwordHash = passwordHash,
            authProvider = provider,
            photoUrl = photo,
            isVerified = verified,
            createdAt = createdAt,
            uid = uid,
            shopId = shopId,
            phoneNumber = phoneNumber
        )
    }

    fun signOut(context: Context) {
        AppLockManager.lockNow()
        getPrefs(context).edit().apply {
            remove(KEY_SESSION_EMAIL)
            remove(KEY_SESSION_NAME)
            remove(KEY_SESSION_ROLE)
            remove(KEY_SESSION_PROVIDER)
            remove(KEY_SESSION_PHOTO)
            remove(KEY_SESSION_VERIFIED)
            remove(KEY_SESSION_PASSWORD_HASH)
            remove(KEY_SESSION_CREATED_AT)
            remove(KEY_SESSION_UID)
            remove(KEY_SESSION_SHOP_ID)
            remove(KEY_SESSION_PHONE)
        }.apply()
        ShopIdentityManager.clearShopIdentity(context)
        GoogleAuthManager.clearSavedUser(context)
        try {
            GoogleAuthManager.getGoogleSignInClient(context).signOut()
        } catch (_: Throwable) {}
        try {
            FirebaseAuth.getInstance().signOut()
        } catch (_: Throwable) {}
    }

    fun deleteAccount(context: Context, password: String, onResult: (Boolean, String) -> Unit) {
        val auth = try {
            FirebaseAuth.getInstance()
        } catch (e: Throwable) {
            onResult(false, "Authentication service is unavailable.")
            return
        }
        val fbUser = auth.currentUser
        if (fbUser == null) {
            onResult(false, "You must be signed in to delete your account.")
            return
        }
        val email = fbUser.email
        val proceedDelete = {
            val db = FirebaseFirestore.getInstance()
            val uid = fbUser.uid
            db.collection("shops").whereEqualTo("ownerUid", uid).get()
                .addOnSuccessListener { snaps ->
                    val batch = db.batch()
                    for (doc in snaps) {
                        batch.delete(doc.reference)
                    }
                    batch.delete(db.collection("users").document(uid))
                    batch.commit()
                        .addOnSuccessListener {
                            fbUser.delete()
                                .addOnCompleteListener { delTask ->
                                    if (delTask.isSuccessful) {
                                        signOut(context)
                                        onResult(true, "Account and cloud data deleted.")
                                    } else {
                                        onResult(false, delTask.exception?.localizedMessage ?: "Failed to delete authentication account.")
                                    }
                                }
                        }
                        .addOnFailureListener { e ->
                            onResult(false, "Failed to delete cloud data: ${e.localizedMessage}")
                        }
                }
                .addOnFailureListener { e ->
                    onResult(false, "Failed to query shop data: ${e.localizedMessage}")
                }
        }

        if (!email.isNullOrBlank() && password.isNotEmpty()) {
            val cred = EmailAuthProvider.getCredential(email, password)
            fbUser.reauthenticate(cred)
                .addOnSuccessListener { proceedDelete() }
                .addOnFailureListener { e ->
                    onResult(false, e.localizedMessage ?: "Re-authentication failed. Please check your password.")
                }
        } else {
            onResult(false, "Please re-authenticate with your password before deleting your account.")
        }
    }

    fun signInWithGoogle(
        context: Context,
        idToken: String?,
        email: String,
        displayName: String,
        photoUrl: String?,
        role: AppMode,
        shopName: String = "",
        shopNumber: String = "",
        shopAddress: String = "",
        shopCode: String = "",
        onResult: (Boolean, String, UserAccount?) -> Unit
    ) {
        val cleanEmail = SecuritySanitizer.stripControlChars(email).lowercase()
        val cleanName = SecuritySanitizer.stripControlChars(displayName).ifBlank { cleanEmail.substringBefore("@") }
        val cleanShopName = SecuritySanitizer.stripControlChars(shopName)
        val cleanShopNumber = SecuritySanitizer.stripControlChars(shopNumber)
        val cleanShopAddress = SecuritySanitizer.stripControlChars(shopAddress)
        val cleanShopCode = SecuritySanitizer.stripControlChars(shopCode).uppercase()
        val safeRole = normalizeSelfSignupRole(role)

        GoogleAuthManager.tryFirebaseAuthWithReason(idToken) { success, authError ->
            val auth = runCatching { FirebaseAuth.getInstance() }.getOrNull()
            val fbUser = auth?.currentUser
            if (!success || auth == null || fbUser == null) {
                GoogleAuthManager.signOut(context) {}
                onResult(
                    false,
                    authError ?: "Failed to authenticate Google token with Firebase. Check Google Sign-In provider, SHA-1, and Web Client ID in Firebase Console.",
                    null
                )
                return@tryFirebaseAuthWithReason
            }

            val db = try {
                FirebaseFirestore.getInstance()
            } catch (e: Throwable) {
                GoogleAuthManager.signOut(context) {}
                onResult(false, "Cloud database is unavailable.", null)
                return@tryFirebaseAuthWithReason
            }

            db.collection("users").document(fbUser.uid).get()
                .addOnSuccessListener { doc ->
                    if (doc.exists()) {
                        val isApproved = doc.getBoolean("approved") ?: false
                        val roleStr = doc.getString("role") ?: AppMode.BASIC_USER.name
                        val actualRole = runCatching { AppMode.valueOf(roleStr) }.getOrDefault(AppMode.BASIC_USER)

                        if (!isApproved || actualRole == AppMode.BASIC_USER) {
                            val requestedRoleStr = doc.getString("requestedRole").orEmpty()
                            val docShopCode = doc.getString("shopCode")?.trim()?.uppercase().orEmpty()
                            val userShopId = resolveShopId(doc.getString("shopId"), docShopCode).orEmpty()
                            if (
                                !isApproved &&
                                actualRole == AppMode.BASIC_USER &&
                                requestedRoleStr == AppMode.SHOP_OWNER.name &&
                                docShopCode.isNotBlank() &&
                                userShopId == "SHOP_$docShopCode" &&
                                userShopId != "SHOP_MAIN"
                            ) {
                                val now = System.currentTimeMillis()
                                val shopDoc = hashMapOf<String, Any>(
                                    "ownerUid" to fbUser.uid,
                                    "shopName" to (doc.getString("shopName")?.takeIf { it.isNotBlank() } ?: "Mobile Hub"),
                                    "shopNumber" to doc.getString("shopNumber").orEmpty(),
                                    "shopAddress" to doc.getString("shopAddress").orEmpty(),
                                    "shopCode" to docShopCode,
                                    "members" to listOf(fbUser.uid),
                                    "createdAt" to now,
                                    "updatedAt" to now
                                )
                                val batch = db.batch()
                                batch.update(
                                    db.collection("users").document(fbUser.uid),
                                    mapOf(
                                        "role" to AppMode.SHOP_OWNER.name,
                                        "approved" to true,
                                        "updatedAt" to now
                                    )
                                )
                                batch.set(db.collection("shops").document(userShopId), shopDoc)
                                batch.commit()
                                    .addOnSuccessListener {
                                        val user = UserAccount(
                                            email = cleanEmail,
                                            displayName = doc.getString("displayName")?.takeIf { it.isNotBlank() } ?: cleanName,
                                            role = AppMode.SHOP_OWNER,
                                            authProvider = "google",
                                            photoUrl = photoUrl,
                                            isVerified = true,
                                            createdAt = doc.getLong("createdAt") ?: now,
                                            uid = fbUser.uid,
                                            shopId = userShopId
                                        )
                                        ShopIdentityManager.setShopId(context, userShopId)
                                        syncShopProfileFromDoc(context, doc, userShopId)
                                        GoogleAuthManager.saveAuthenticatedUser(context, cleanEmail, user.displayName, photoUrl)
                                        upsertLocalAccount(context, user)
                                        saveSession(context, user)
                                        LoginRateLimiter.reset(context)
                                        onResult(true, "Shop activated! Signed in as ${user.role.displayName}", user)
                                    }
                                    .addOnFailureListener { e ->
                                        GoogleAuthManager.signOut(context) {}
                                        onResult(false, "Failed to activate shop: ${e.localizedMessage}", null)
                                    }
                                return@addOnSuccessListener
                            }
                            GoogleAuthManager.signOut(context) {}
                            onResult(false, "Your account is pending approval from the shop owner.", null)
                            return@addOnSuccessListener
                        }

                        val userShopId = resolveShopId(doc.getString("shopId"), doc.getString("shopCode")) ?: ""
                        val user = UserAccount(
                            email = cleanEmail,
                            displayName = doc.getString("displayName")?.takeIf { it.isNotBlank() } ?: cleanName,
                            role = actualRole,
                            authProvider = "google",
                            photoUrl = photoUrl,
                            isVerified = true,
                            createdAt = doc.getLong("createdAt") ?: System.currentTimeMillis(),
                            uid = fbUser.uid,
                            shopId = userShopId
                        )
                        if (userShopId.isNotBlank()) ShopIdentityManager.setShopId(context, userShopId) else ShopIdentityManager.clearShopIdentity(context)
                        syncShopProfileFromDoc(context, doc, userShopId)
                        GoogleAuthManager.saveAuthenticatedUser(context, cleanEmail, user.displayName, photoUrl)
                        upsertLocalAccount(context, user)
                        saveSession(context, user)
                        LoginRateLimiter.reset(context)
                        onResult(true, "Signed in as ${user.role.displayName}", user)
                    } else {
                        if (safeRole == AppMode.SHOP_OWNER && cleanShopName.isBlank()) {
                            GoogleAuthManager.signOut(context) {}
                            onResult(false, "New Account: Please switch to the Sign Up tab, fill in your Shop details, and try Google Sign-In again.", null)
                            return@addOnSuccessListener
                        }
                        if ((safeRole == AppMode.SELLER_STAFF || safeRole == AppMode.REPAIR_TECH) && cleanShopCode.isBlank()) {
                            GoogleAuthManager.signOut(context) {}
                            onResult(false, "New Account: Please switch to the Sign Up tab, provide the Shop Owner Link Code, and try Google Sign-In again.", null)
                            return@addOnSuccessListener
                        }

                        val isApproved = (safeRole == AppMode.SHOP_OWNER)
                        val actualShopCode = if (safeRole == AppMode.SHOP_OWNER) {
                            UUID.randomUUID().toString().substring(0, 8).uppercase()
                        } else {
                            cleanShopCode
                        }
                        val shopId = if (actualShopCode.isNotBlank()) "SHOP_$actualShopCode" else ""
                        val now = System.currentTimeMillis()

                        val userDoc = hashMapOf<String, Any>(
                            "email" to cleanEmail,
                            "displayName" to cleanName,
                            "role" to if (isApproved) safeRole.name else AppMode.BASIC_USER.name,
                            "requestedRole" to safeRole.name,
                            "approved" to isApproved,
                            "shopName" to cleanShopName,
                            "shopNumber" to cleanShopNumber,
                            "shopAddress" to cleanShopAddress,
                            "shopCode" to actualShopCode,
                            "shopId" to shopId,
                            "createdAt" to now,
                            "updatedAt" to now
                        )

                        val createProfile: () -> Unit = {
                            db.collection("users").document(fbUser.uid).set(userDoc)
                                .addOnSuccessListener {
                                    GoogleAuthManager.signOut(context) {}
                                    onResult(false, "Registration successful. Your account is pending approval from the shop owner.", null)
                                }
                                .addOnFailureListener { e ->
                                    GoogleAuthManager.signOut(context) {}
                                    onResult(false, "Failed to create account: ${e.localizedMessage}", null)
                                }
                        }

                        if (safeRole == AppMode.SHOP_OWNER) {
                            val shopDoc = hashMapOf<String, Any>(
                                "ownerUid" to fbUser.uid,
                                "shopName" to cleanShopName.ifBlank { "Mobile Hub" },
                                "shopNumber" to cleanShopNumber,
                                "shopAddress" to cleanShopAddress,
                                "shopCode" to actualShopCode,
                                "members" to listOf(fbUser.uid),
                                "createdAt" to now,
                                "updatedAt" to now
                            )
                            val batch = db.batch()
                            batch.set(db.collection("users").document(fbUser.uid), userDoc)
                            batch.set(db.collection("shops").document(shopId), shopDoc)
                            batch.commit()
                                .addOnSuccessListener {
                                    val newUser = UserAccount(
                                        email = cleanEmail,
                                        displayName = cleanName,
                                        role = safeRole,
                                        authProvider = "google",
                                        photoUrl = photoUrl,
                                        isVerified = true,
                                        createdAt = now,
                                        uid = fbUser.uid,
                                        shopId = shopId
                                    )
                                    ShopIdentityManager.setShopId(context, shopId)
                                    GoogleAuthManager.saveAuthenticatedUser(context, cleanEmail, cleanName, photoUrl)
                                    upsertLocalAccount(context, newUser)
                                    saveSession(context, newUser)
                                    LoginRateLimiter.reset(context)
                                    onResult(true, "Registration successful!", newUser)
                                }
                                .addOnFailureListener { e ->
                                    GoogleAuthManager.signOut(context) {}
                                    onResult(false, "Failed to initialize shop and profile: ${e.localizedMessage}", null)
                                }
                        } else {
                            createProfile()
                        }
                    }
                }
                .addOnFailureListener { e ->
                    GoogleAuthManager.signOut(context) {}
                    onResult(false, "Failed to check account status: ${e.localizedMessage}", null)
                }
        }
    }

    fun getCurrentUser(context: Context): UserAccount? {
        return getCurrentSession(context)
    }

    /**
     * Verifies a Firebase Phone Auth user against Firestore profile and approval status.
     * Prevents unapproved or unknown phone users from self-assigning elevated roles.
     */
    fun verifyAndSignInPhoneUser(
        context: Context,
        fbUser: FirebaseUser,
        selectedRole: AppMode,
        shopName: String = "",
        shopNumber: String = "",
        shopAddress: String = "",
        shopCode: String = "",
        onResult: (Boolean, String, UserAccount?) -> Unit
    ) {
        val phoneNumber = fbUser.phoneNumber ?: "Unknown Phone"
        val db = try {
            FirebaseFirestore.getInstance()
        } catch (e: Throwable) {
            onResult(false, "Cloud database is unavailable.", null)
            return
        }

        db.collection("users").document(fbUser.uid).get()
            .addOnSuccessListener { doc ->
                if (doc.exists()) {
                    val isApproved = doc.getBoolean("approved") ?: false
                    val roleStr = doc.getString("role") ?: AppMode.BASIC_USER.name
                    val actualRole = runCatching { AppMode.valueOf(roleStr) }.getOrDefault(AppMode.BASIC_USER)

                    if (!isApproved || actualRole == AppMode.BASIC_USER) {
                        runCatching { FirebaseAuth.getInstance().signOut() }
                        onResult(false, "Your phone account is pending approval from the shop owner.", null)
                        return@addOnSuccessListener
                    }

                    val userShopId = resolveShopId(doc.getString("shopId"), doc.getString("shopCode")) ?: ""
                    val user = UserAccount(
                        email = doc.getString("email")?.takeIf { it.isNotBlank() } ?: phoneNumber,
                        displayName = doc.getString("displayName")?.takeIf { it.isNotBlank() } ?: phoneNumber,
                        role = actualRole,
                        authProvider = "phone_otp",
                        isVerified = true,
                        createdAt = doc.getLong("createdAt") ?: System.currentTimeMillis(),
                        uid = fbUser.uid,
                        shopId = userShopId,
                        phoneNumber = phoneNumber
                    )
                    if (userShopId.isNotBlank()) ShopIdentityManager.setShopId(context, userShopId) else ShopIdentityManager.clearShopIdentity(context)
                    syncShopProfileFromDoc(context, doc, userShopId)
                    upsertLocalAccount(context, user)
                    saveSession(context, user)
                    LoginRateLimiter.reset(context)
                    onResult(true, "Phone verified! Signed in as ${user.role.displayName}.", user)
                } else {
                    val safeRole = normalizeSelfSignupRole(selectedRole)
                    val cleanShopName = SecuritySanitizer.stripControlChars(shopName)
                    val cleanShopCode = SecuritySanitizer.stripControlChars(shopCode).uppercase()
                    val now = System.currentTimeMillis()
                    val userDoc = hashMapOf<String, Any>(
                        "email" to (fbUser.email ?: phoneNumber),
                        "phoneNumber" to phoneNumber,
                        "displayName" to (fbUser.displayName?.takeIf { it.isNotBlank() } ?: phoneNumber),
                        "role" to AppMode.BASIC_USER.name,
                        "requestedRole" to safeRole.name,
                        "approved" to false,
                        "shopName" to cleanShopName,
                        "shopNumber" to SecuritySanitizer.stripControlChars(shopNumber),
                        "shopAddress" to SecuritySanitizer.stripControlChars(shopAddress),
                        "shopCode" to cleanShopCode,
                        "createdAt" to now,
                        "updatedAt" to now
                    )
                    // Only allow creating pending profile; admin/owner must approve elevated roles.
                    db.collection("users").document(fbUser.uid).set(userDoc)
                        .addOnSuccessListener {
                            val pendingUser = UserAccount(
                                email = fbUser.email ?: phoneNumber,
                                displayName = phoneNumber,
                                role = AppMode.BASIC_USER,
                                authProvider = "phone_otp",
                                isVerified = true,
                                createdAt = now,
                                uid = fbUser.uid,
                                phoneNumber = phoneNumber
                            )
                            saveSession(context, pendingUser)
                            onResult(true, "Phone verified ($safeRole requested). Account is pending owner approval.", pendingUser)
                        }
                        .addOnFailureListener { e ->
                            runCatching { FirebaseAuth.getInstance().signOut() }
                            onResult(false, "Failed to register phone profile: ${e.localizedMessage}", null)
                        }
                }
            }
            .addOnFailureListener { e ->
                runCatching { FirebaseAuth.getInstance().signOut() }
                onResult(false, "Failed to verify phone account status: ${e.localizedMessage}", null)
            }
    }

    @Deprecated("Use verifyAndSignInPhoneUser to enforce Firestore role and approval checks.")
    fun signInWithPhoneUser(context: Context, fbUser: FirebaseUser, role: AppMode): UserAccount {
        val phoneNumber = fbUser.phoneNumber ?: "Unknown Phone"
        val user = UserAccount(
            email = fbUser.email?.takeIf { it.isNotBlank() } ?: phoneNumber,
            displayName = fbUser.displayName?.takeIf { it.isNotBlank() } ?: phoneNumber,
            role = AppMode.BASIC_USER,
            authProvider = "phone_otp",
            isVerified = true,
            uid = fbUser.uid,
            phoneNumber = phoneNumber
        )
        saveSession(context, user)
        return user
    }

    fun sendPasswordReset(context: Context, email: String, onResult: (Boolean, String) -> Unit) {
        val cleanEmail = SecuritySanitizer.stripControlChars(email).lowercase()
        if (!SecuritySanitizer.isValidEmail(cleanEmail)) {
            onResult(false, "Please enter a valid email address.")
            return
        }
        try {
            FirebaseAuth.getInstance().sendPasswordResetEmail(cleanEmail)
                .addOnCompleteListener { task ->
                    if (task.isSuccessful) {
                        onResult(true, "Password reset link sent to $cleanEmail.")
                    } else {
                        onResult(false, task.exception?.localizedMessage ?: "Failed to send reset email.")
                    }
                }
        } catch (e: Throwable) {
            onResult(false, "Unable to send reset email: ${e.localizedMessage}")
        }
    }

    fun resendVerificationEmail(email: String, password: String, onResult: (Boolean, String) -> Unit) {
        val cleanEmail = SecuritySanitizer.stripControlChars(email).lowercase()
        if (!SecuritySanitizer.isValidEmail(cleanEmail) || password.isEmpty()) {
            onResult(false, "Please enter a valid email and password to request a verification email.")
            return
        }
        try {
            val auth = FirebaseAuth.getInstance()
            auth.signInWithEmailAndPassword(cleanEmail, password)
                .addOnCompleteListener { task ->
                    if (task.isSuccessful) {
                        val user = task.result?.user
                        if (user != null) {
                            if (user.isEmailVerified) {
                                auth.signOut()
                                onResult(true, "Your email address ($cleanEmail) is already verified! You can sign in now.")
                                return@addOnCompleteListener
                            }
                            user.sendEmailVerification()
                                .addOnCompleteListener { sendTask ->
                                    auth.signOut()
                                    if (sendTask.isSuccessful) {
                                        onResult(true, "A fresh verification link has been sent to $cleanEmail. Please check your inbox and spam folder.")
                                    } else {
                                        onResult(false, sendTask.exception?.localizedMessage ?: "Failed to send verification link.")
                                    }
                                }
                        } else {
                            auth.signOut()
                            onResult(false, "Unable to find user account.")
                        }
                    } else {
                        onResult(false, task.exception?.localizedMessage ?: "Authentication failed. Could not resend verification email.")
                    }
                }
        } catch (e: Throwable) {
            onResult(false, "Authentication service unavailable: ${e.localizedMessage}")
        }
    }

    fun updateLocalRole(context: Context, user: UserAccount, newRole: AppMode) {
        val updated = user.copy(role = newRole)
        saveSession(context, updated)
        upsertLocalAccount(context, updated)
    }
}
