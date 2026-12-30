package com.shopkeeper.mobileshop.ui.auth

import android.view.View
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.shopkeeper.mobileshop.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LockScreenActivityTest {

    @Test
    fun testDefaultStateShowsSimpleSignInWithGoogleTopAndNoRolePicker() {
        val activity = Robolectric.buildActivity(LockScreenActivity::class.java).setup().get()

        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.layoutSignInForm).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.layoutSignUpForm).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.layoutOtpForm).visibility)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.btnGoogleSignIn).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.btnFingerprint).visibility)
    }

    @Test
    fun testSwitchingToCreateAccountShowsRoleAndOwnerFieldsByDefault() {
        val activity = Robolectric.buildActivity(LockScreenActivity::class.java).setup().get()

        activity.findViewById<MaterialButtonToggleGroup>(R.id.toggleAuthMode).check(R.id.btnTabSignUp)

        assertEquals(View.GONE, activity.findViewById<View>(R.id.layoutSignInForm).visibility)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.layoutSignUpForm).visibility)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.layoutShopOwnerFields).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.layoutSellerFields).visibility)
    }

    @Test
    fun testSelectingStaffOrTechShowsShopLinkCodeField() {
        val activity = Robolectric.buildActivity(LockScreenActivity::class.java).setup().get()
        activity.findViewById<MaterialButtonToggleGroup>(R.id.toggleAuthMode).check(R.id.btnTabSignUp)

        val roleGroup = activity.findViewById<MaterialButtonToggleGroup>(R.id.toggleRoleMode)
        roleGroup.check(R.id.btnRoleSeller)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.layoutShopOwnerFields).visibility)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.layoutSellerFields).visibility)

        roleGroup.check(R.id.btnRoleTech)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.layoutShopOwnerFields).visibility)
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.layoutSellerFields).visibility)
    }

    @Test
    fun testPhoneOtpNavigationAndBackToSignIn() {
        val activity = Robolectric.buildActivity(LockScreenActivity::class.java).setup().get()

        activity.findViewById<MaterialButton>(R.id.btnTabOtp).performClick()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.layoutOtpForm).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.layoutSignInForm).visibility)

        activity.findViewById<MaterialButton>(R.id.btnBackFromOtp).performClick()
        assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.layoutSignInForm).visibility)
        assertEquals(View.GONE, activity.findViewById<View>(R.id.layoutOtpForm).visibility)
    }

    @Test
    fun testInlineValidationErrorsOnSignInAndSignUp() {
        val activity = Robolectric.buildActivity(LockScreenActivity::class.java).setup().get()

        activity.findViewById<TextInputEditText>(R.id.etLoginEmail).setText("bad-email")
        activity.findViewById<TextInputEditText>(R.id.etLoginPassword).setText("")
        activity.findViewById<MaterialButton>(R.id.btnLoginSubmit).performClick()

        assertNotNull(activity.findViewById<TextInputLayout>(R.id.tilLoginEmail).error)
        assertNotNull(activity.findViewById<TextInputLayout>(R.id.tilLoginPassword).error)

        // Switching to Create Account and submitting empty shows inline field errors
        activity.findViewById<MaterialButtonToggleGroup>(R.id.toggleAuthMode).check(R.id.btnTabSignUp)
        activity.findViewById<MaterialButton>(R.id.btnRegisterSubmit).performClick()

        assertNotNull(activity.findViewById<TextInputLayout>(R.id.tilShopName).error)
        assertNotNull(activity.findViewById<TextInputLayout>(R.id.tilRegisterName).error)
        assertNotNull(activity.findViewById<TextInputLayout>(R.id.tilRegisterEmail).error)
        assertTrue(activity.findViewById<TextInputLayout>(R.id.tilRegisterPassword).error != null)
    }
}
