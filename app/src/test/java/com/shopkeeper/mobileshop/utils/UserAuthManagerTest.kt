package com.shopkeeper.mobileshop.utils

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.shopkeeper.mobileshop.security.AppLockManager
import com.shopkeeper.mobileshop.security.SecureStorage
import com.shopkeeper.mobileshop.sync.ShopIdentityManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class UserAuthManagerTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        UserAuthManager.signOut(context)
        PasswordManager.clearAllKeys(context)
    }

    @Test
    fun testAppModeHasNoHardcodedDefaultPasswords() {
        AppMode.values().forEach { mode ->
            assertEquals("Mode ${mode.name} must not define a hardcoded default password", "", mode.defaultKey)
        }
    }

    @Test
    fun testPasswordManagerRejectsBasicUserRole() {
        assertFalse(PasswordManager.changeKeyForMode(context, AppMode.BASIC_USER, "ValidPass123"))
        assertFalse(PasswordManager.isConfiguredForMode(context, AppMode.BASIC_USER))
        assertFalse(PasswordManager.verifyForMode(context, AppMode.BASIC_USER, "ValidPass123"))
    }

    @Test
    fun testSignOutClearsSessionLockAndShopIdentity() {
        val prefs = context.getSharedPreferences("shop_user_auth_secure_prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("active_session_email", "owner@example.com")
            .putString("active_session_name", "Test Owner")
            .putString("active_session_role", AppMode.SHOP_OWNER.name)
            .putString("active_session_password_hash", SecureStorage.hashPassword(context, "Secret123!"))
            .putString("active_session_uid", "uid-123")
            .putString("active_session_shop_id", "SHOP_TEST1234")
            .apply()
        ShopIdentityManager.setShopId(context, "SHOP_TEST1234")
        AppLockManager.setUnlocked(true)

        val session = UserAuthManager.getCurrentSession(context)
        assertTrue(session != null)
        assertTrue(session!!.passwordHash.startsWith("pbkdf2:"))
        assertEquals("uid-123", session.uid)
        assertEquals("SHOP_TEST1234", session.shopId)

        UserAuthManager.signOut(context)

        assertNull(UserAuthManager.getCurrentSession(context))
        assertFalse(AppLockManager.isAppUnlocked())
        assertEquals("SHOP_MAIN", ShopIdentityManager.getShopId(context))
    }

    @Test
    fun testGoogleAuthManagerDeniesBasicUserRole() {
        val basicUser = AuthenticatedUser(
            email = "pending@example.com",
            displayName = "Pending User",
            photoUrl = null,
            isOwner = false
        )
        assertFalse(GoogleAuthManager.canAccessRole(context, AppMode.BASIC_USER, basicUser))
        assertFalse(GoogleAuthManager.canAccessRole(context, AppMode.SHOP_OWNER, basicUser))
        assertTrue(GoogleAuthManager.canAccessRole(context, AppMode.SELLER_STAFF, basicUser))
    }

    @Test
    fun testDefaultGitHubRepoMatchesToolkitRepository() {
        assertEquals("hassanakbarbhh/mobile-shopkeeper-toolkit", AppPreferences.getGitHubRepo(context))
    }
}
