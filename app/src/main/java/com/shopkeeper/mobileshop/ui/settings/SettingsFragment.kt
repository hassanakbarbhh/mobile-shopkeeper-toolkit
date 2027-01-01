package com.shopkeeper.mobileshop.ui.settings

import android.content.Intent

import android.os.Bundle
import androidx.core.widget.doAfterTextChanged
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException
import android.util.Log
import com.shopkeeper.mobileshop.R
import com.shopkeeper.mobileshop.data.catalog.OnlineCatalogRepository
import com.shopkeeper.mobileshop.data.db.AppDatabase
import com.shopkeeper.mobileshop.data.db.entity.PaymentMethod
import com.shopkeeper.mobileshop.data.db.entity.Repair
import com.shopkeeper.mobileshop.data.db.entity.RepairStatus
import com.shopkeeper.mobileshop.data.db.entity.Sale
import com.shopkeeper.mobileshop.data.db.entity.SaleItem
import com.shopkeeper.mobileshop.data.repository.ShopRepository
import com.shopkeeper.mobileshop.databinding.DialogGoogleFirebaseAuthBinding
import com.shopkeeper.mobileshop.databinding.DialogManageRoleKeysBinding
import com.shopkeeper.mobileshop.databinding.FragmentSettingsBinding

import com.shopkeeper.mobileshop.sync.SyncState
import com.shopkeeper.mobileshop.ui.auth.LockScreenActivity
import com.shopkeeper.mobileshop.ui.role.RoleSelectActivity
import com.shopkeeper.mobileshop.utils.AppMode
import com.shopkeeper.mobileshop.utils.AppPreferences
import com.shopkeeper.mobileshop.utils.CurrencyManager
import com.shopkeeper.mobileshop.utils.ExportManager
import com.shopkeeper.mobileshop.utils.GoogleAuthManager
import com.shopkeeper.mobileshop.utils.ImportManager
import com.shopkeeper.mobileshop.utils.PasswordManager
import com.shopkeeper.mobileshop.utils.ShopProfile
import com.shopkeeper.mobileshop.utils.ThermalPrintHelper


import com.shopkeeper.mobileshop.utils.GlobalExceptionHandler
import android.widget.ImageView
import com.shopkeeper.mobileshop.utils.ThemeManager
import com.shopkeeper.mobileshop.utils.AppTheme
import com.shopkeeper.mobileshop.utils.NightModeOption

import com.shopkeeper.mobileshop.utils.FirebaseAuthDiagnosticHelper
import com.shopkeeper.mobileshop.databinding.DialogThemePickerBinding

import com.shopkeeper.mobileshop.databinding.DialogFirebaseAuthCheckBinding
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.widget.LinearLayout
import android.widget.TextView
import com.shopkeeper.mobileshop.utils.DiagnosticStatus

import com.shopkeeper.mobileshop.domain.CashClosingReconciler
import com.shopkeeper.mobileshop.utils.money
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch

import android.app.Activity
import androidx.activity.result.contract.ActivityResultContracts
import com.shopkeeper.mobileshop.utils.DatabaseBackupManager

class SettingsFragment : Fragment() {

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!
    private lateinit var repository: ShopRepository

    private var pendingBackupPassphrase: String? = null
    private var pendingGDrivePassphrase: String? = null

    private val gdriveCreateLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val passphrase = pendingGDrivePassphrase
        pendingGDrivePassphrase = null
        if (result.resultCode == Activity.RESULT_OK && !passphrase.isNullOrEmpty()) {
            val data = result.data
            val uri = data?.data ?: return@registerForActivityResult
            val ctx = context ?: return@registerForActivityResult
            val appCtx = ctx.applicationContext
            val resultFlags = data.flags
            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                val fileName = com.shopkeeper.mobileshop.utils.GoogleDriveBackupHelper.persistDriveUri(appCtx, uri, resultFlags)
                val success = com.shopkeeper.mobileshop.utils.BackupManager.backupDatabaseEncrypted(appCtx, uri, passphrase)
                if (success) {
                    AppPreferences.setGoogleDriveLastSyncTimestamp(appCtx, System.currentTimeMillis())
                }
                withContext(Dispatchers.Main) {
                    if (!isAdded) return@withContext
                    updateBackupStatusUi()
                    if (success) {
                        Toast.makeText(requireContext(), "Synced encrypted backup to Drive: $fileName", Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(requireContext(), "Google Drive backup failed. Please try selecting your Drive folder again.", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private val gdriveRestoreLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.data?.let { uri ->
                handleRestoreUri(uri)
            }
        }
    }

    private val backupLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.data?.let { uri ->
                val appCtx = context?.applicationContext ?: return@let
                viewLifecycleOwner.lifecycleScope.launch {
                    val success = DatabaseBackupManager.performBackup(appCtx, uri)
                    if (!isAdded) return@launch
                    if (success) {
                        updateBackupStatusUi()
                        Toast.makeText(requireContext(), "Database backup saved successfully!", Toast.LENGTH_LONG).show()
                    } else {
                        Toast.makeText(requireContext(), "Failed to save backup", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private val encryptedBackupLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val passphrase = pendingBackupPassphrase
        pendingBackupPassphrase = null
        if (result.resultCode == Activity.RESULT_OK && !passphrase.isNullOrEmpty()) {
            result.data?.data?.let { uri ->
                val appCtx = context?.applicationContext ?: return@let
                viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                    val success = com.shopkeeper.mobileshop.utils.BackupManager.backupDatabaseEncrypted(appCtx, uri, passphrase)
                    withContext(Dispatchers.Main) {
                        if (!isAdded) return@withContext
                        if (success) {
                            updateBackupStatusUi()
                            Toast.makeText(requireContext(), "Encrypted AES-256 backup saved!", Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(requireContext(), "Encrypted backup failed.", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
    }

    private val restoreLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.data?.let { uri ->
                handleRestoreUri(uri)
            }
        }
    }

    private fun handleRestoreUri(uri: android.net.Uri) {
        val ctx = context ?: return
        val appCtx = ctx.applicationContext
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val isEncrypted = com.shopkeeper.mobileshop.utils.BackupManager.isEncryptedBackup(appCtx, uri)
            withContext(Dispatchers.Main) {
                if (!isAdded) return@withContext
                if (isEncrypted) {
                    val input = EditText(requireContext()).apply {
                        hint = "Enter backup passphrase"
                        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                        setPadding(48, 32, 48, 16)
                    }
                    MaterialAlertDialogBuilder(requireContext())
                        .setTitle("Decrypt Backup")
                        .setMessage("This backup is encrypted with AES-256-GCM. Enter your passphrase:")
                        .setView(input)
                        .setPositiveButton("Restore") { _, _ ->
                            val pass = input.text?.toString().orEmpty()
                            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                                val ok = com.shopkeeper.mobileshop.utils.BackupManager.restoreDatabaseEncrypted(appCtx, uri, pass)
                                withContext(Dispatchers.Main) {
                                    if (!isAdded) return@withContext
                                    if (ok) {
                                        Toast.makeText(requireContext(), "Encrypted database restored! Please restart the app.", Toast.LENGTH_LONG).show()
                                    } else {
                                        Toast.makeText(requireContext(), "Wrong passphrase or corrupted backup file.", Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                } else {
                    viewLifecycleOwner.lifecycleScope.launch {
                        val success = DatabaseBackupManager.performRestore(appCtx, uri)
                        if (!isAdded) return@launch
                        if (success) {
                            Toast.makeText(requireContext(), "Database restored successfully! Please restart the app.", Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(requireContext(), "Failed to restore database", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val db = AppDatabase.getDatabase(requireContext())
        repository = ShopRepository(db)

        binding.etShopName.setText(ShopProfile.name(requireContext()))
        binding.etShopPhone.setText(ShopProfile.phone(requireContext()))
        binding.etShopAddress.setText(ShopProfile.address(requireContext()))

        updateCurrencyDisplay()
        updateThemeDisplay()
        updateLanguageDisplay()
        updateBackupStatusUi()

        binding.btnSelectCurrency.setOnClickListener { showCurrencySelectionDialog() }
        binding.btnSelectTheme.setOnClickListener { showThemePickerDialog() }
        binding.btnSelectLanguage.setOnClickListener { showLanguagePickerDialog() }

        binding.switchBackupReminder.isChecked = AppPreferences.isBackupReminderEnabled(requireContext())
        binding.switchBackupReminder.setOnCheckedChangeListener { _, isChecked ->
            AppPreferences.setBackupReminderEnabled(requireContext(), isChecked)
            updateBackupStatusUi()
        }

        binding.switchFbrMode.isChecked = AppPreferences.isFbrInvoiceEnabled(requireContext())
        binding.switchFbrMode.setOnCheckedChangeListener { _, isChecked ->
            AppPreferences.setFbrInvoiceEnabled(requireContext(), isChecked)
            Toast.makeText(
                requireContext(),
                if (isChecked) "FBR-ready invoice header enabled." else "FBR invoice header disabled.",
                Toast.LENGTH_SHORT
            ).show()
        }
        binding.btnFbrConfig.setOnClickListener { showFbrConfigDialog() }

        binding.btnSaveProfile.setOnClickListener {
            val name = binding.etShopName.text.toString().trim()
            val phone = binding.etShopPhone.text.toString().trim()
            val addr = binding.etShopAddress.text.toString().trim()
            if (name.isEmpty()) {
                Toast.makeText(requireContext(), "Please enter your shop name.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            ShopProfile.save(requireContext(), name, phone, addr)
            (activity as? com.shopkeeper.mobileshop.MainActivity)?.refreshHeader()
            Toast.makeText(requireContext(), "Shop profile saved!", Toast.LENGTH_SHORT).show()
        }

        binding.btnAdvancedDataMenu.setOnClickListener {
            val options = arrayOf(
                "Sync with Your Google Drive (.mskp)",
                "Create Encrypted Backup (.mskp)",
                "Create Standard Backup (.db)",
                "Restore Backup File",
                "Open Cloud Sync Center",
                "Check Backup Status"
            )
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Advanced Data & Backup Options")
                .setItems(options) { _, which ->
                    when (which) {
                        0 -> showGoogleDriveSyncDialog()
                        1 -> binding.btnBackupEncrypted.performClick()
                        2 -> binding.btnBackupDatabase.performClick()
                        3 -> binding.btnRestoreDatabase.performClick()
                        4 -> runCatching {
                            androidx.navigation.fragment.NavHostFragment.findNavController(this)
                                .navigate(R.id.navigation_sync_center)
                        }.onFailure {
                            Toast.makeText(requireContext(), "Cloud Sync Center unavailable in this mode.", Toast.LENGTH_SHORT).show()
                        }
                        5 -> {
                            val overdue = com.shopkeeper.mobileshop.utils.BackupManager.isBackupOverdue(requireContext())
                            val msg = if (overdue) {
                                "Your backup is overdue (7+ days since last backup). Create an encrypted backup to protect your shop data."
                            } else {
                                "Your backup is up to date."
                            }
                            MaterialAlertDialogBuilder(requireContext())
                                .setTitle("Backup Health")
                                .setMessage(msg)
                                .setPositiveButton("Back Up Now") { _, _ -> binding.btnBackupEncrypted.performClick() }
                                .setNegativeButton("Close", null)
                                .show()
                        }
                    }
                }
                .setNegativeButton("Close", null)
                .show()
        }

        binding.btnBackupDatabase.setOnClickListener {
            val dateStr = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault()).format(java.util.Date())
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/octet-stream"
                putExtra(Intent.EXTRA_TITLE, "MobileShop_Backup_$dateStr.db")
            }
            runCatching { backupLauncher.launch(intent) }.onFailure {
                Toast.makeText(requireContext(), "No file picker app available on this device.", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnBackupEncrypted.setOnClickListener {
            val input = EditText(requireContext()).apply {
                hint = "Passphrase (min 6 chars)"
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                setPadding(48, 32, 48, 16)
            }
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Create Encrypted Backup")
                .setMessage("Choose a passphrase to lock your backup with AES-256-GCM. Keep it safe — it is required to restore!")
                .setView(input)
                .setPositiveButton("Choose Location") { _, _ ->
                    val pass = input.text?.toString().orEmpty()
                    if (pass.length < 6) {
                        Toast.makeText(requireContext(), "Passphrase must be at least 6 characters.", Toast.LENGTH_SHORT).show()
                        return@setPositiveButton
                    }
                    pendingBackupPassphrase = pass
                    val dateStr = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault()).format(java.util.Date())
                    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "application/octet-stream"
                        putExtra(Intent.EXTRA_TITLE, "MobileShop_Encrypted_$dateStr.mskp")
                    }
                    runCatching { encryptedBackupLauncher.launch(intent) }.onFailure {
                        pendingBackupPassphrase = null
                        Toast.makeText(requireContext(), "No file picker app available on this device.", Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        binding.btnRestoreDatabase.setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            runCatching { restoreLauncher.launch(intent) }.onFailure {
                Toast.makeText(requireContext(), "No file picker app available on this device.", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnSyncGoogleDrive.setOnClickListener {
            showGoogleDriveSyncDialog()
        }

        binding.btnRestoreGoogleDrive.setOnClickListener {
            val ctx = requireContext()
            val linkedUriStr = AppPreferences.getGoogleDriveBackupUri(ctx)
            val linkedName = AppPreferences.getGoogleDriveBackupName(ctx)
            if (linkedUriStr.isNotBlank()) {
                val options = arrayOf(
                    "Restore linked file ($linkedName)",
                    "Browse Google Drive / Files..."
                )
                MaterialAlertDialogBuilder(ctx)
                    .setTitle("Restore from Google Drive")
                    .setItems(options) { _, which ->
                        if (which == 0) {
                            handleRestoreUri(android.net.Uri.parse(linkedUriStr))
                        } else {
                            val intent = com.shopkeeper.mobileshop.utils.GoogleDriveBackupHelper.buildOpenDriveBackupIntent(ctx)
                            runCatching { gdriveRestoreLauncher.launch(intent) }.onFailure {
                                Toast.makeText(ctx, "Could not open Google Drive picker.", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            } else {
                val intent = com.shopkeeper.mobileshop.utils.GoogleDriveBackupHelper.buildOpenDriveBackupIntent(ctx)
                runCatching { gdriveRestoreLauncher.launch(intent) }.onFailure {
                    Toast.makeText(ctx, "Could not open Google Drive picker.", Toast.LENGTH_SHORT).show()
                }
            }
        }

        binding.btnUnlinkGoogleDrive.setOnClickListener {
            val ctx = requireContext()
            MaterialAlertDialogBuilder(ctx)
                .setTitle("Change Google Drive Backup File")
                .setMessage("Unlink the current Google Drive file so you can choose a new folder or account in Google Drive? Your existing file in Drive will NOT be deleted.")
                .setPositiveButton("Unlink & Choose New") { _, _ ->
                    AppPreferences.clearGoogleDriveBackupLink(ctx)
                    updateBackupStatusUi()
                    showGoogleDriveSyncDialog()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        // Export Center Click Listeners with CSV & PDF Options

        // Thermal Receipt Testing
        binding.btnTestThermalPrint.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                val db = AppDatabase.getDatabase(requireContext())
                val lastSale = db.saleDao().getAllSalesList().firstOrNull()
                withContext(Dispatchers.Main) {
                    if (lastSale != null) {
                        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                            val items = db.saleDao().getSaleItems(lastSale.id)
                            withContext(Dispatchers.Main) {
                                ThermalPrintHelper.showSaleReceiptDialog(requireContext(), lastSale, items)
                            }
                        }
                    } else {
                        Toast.makeText(requireContext(), "No real sales found in database.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        binding.btnTestRepairTag.setOnClickListener {
            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                val db = AppDatabase.getDatabase(requireContext())
                val lastRepair = db.repairDao().getAllRepairsList().firstOrNull()
                withContext(Dispatchers.Main) {
                    if (lastRepair != null) {
                        ThermalPrintHelper.showRepairTagDialog(requireContext(), lastRepair)
                    } else {
                        Toast.makeText(requireContext(), "No real repairs found in database.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        binding.btnCustomThermalPrint.setOnClickListener {
            ThermalPrintHelper.showCustomThermalPrintDialog(requireContext())
        }

        binding.btnThermalCustomOptions.setOnClickListener {
            ThermalPrintHelper.showThermalCustomOptionsDialog(requireContext())
        }

        binding.btnResetDefaultStock.setOnClickListener {
            showResetStockConfirmation()
        }

        binding.btnManageSellersSettings.setOnClickListener {
            findNavController().navigate(R.id.navigation_sellers)
        }

        updateGoogleAuthCard()
        // btnManageGoogleAuth removed
        
        // btnSetupMfa removed


        // btnCheckFirebaseAuth removed

        binding.switchAppLock.isChecked = AppPreferences.isLockEnabled(requireContext())
        binding.switchAppLock.setOnCheckedChangeListener { _, isChecked ->
            AppPreferences.setLockEnabled(requireContext(), isChecked)
            val msg = if (isChecked) "App Lock enabled! PIN/Biometric required on launch." else "App Lock disabled."
            Toast.makeText(requireContext(), msg, Toast.LENGTH_SHORT).show()
        }

        binding.btnLockAppNow.setOnClickListener {
            com.shopkeeper.mobileshop.security.AppLockManager.lockNow()
            val intent = Intent(requireContext(), LockScreenActivity::class.java).apply {
                putExtra(LockScreenActivity.EXTRA_LOCKED_MODE, true)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            startActivity(intent)
            requireActivity().finish()
        }

        binding.btnChangePassword.setOnClickListener { showChangePasswordDialog() }

        binding.btnSwitchRole.setOnClickListener {
            startActivity(Intent(requireContext(), RoleSelectActivity::class.java))
        }

        
        binding.btnCashClosing.setOnClickListener {
            val ctx = context ?: return@setOnClickListener
            val signedBy = com.shopkeeper.mobileshop.utils.UserAuthManager.getCurrentUser(ctx)?.displayName
                ?.takeIf { it.isNotBlank() } ?: "Shopkeeper"
            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                val db = AppDatabase.getDatabase(ctx)
                val todayStart = java.util.Calendar.getInstance().apply {
                    set(java.util.Calendar.HOUR_OF_DAY, 0)
                    set(java.util.Calendar.MINUTE, 0)
                    set(java.util.Calendar.SECOND, 0)
                    set(java.util.Calendar.MILLISECOND, 0)
                }.timeInMillis
                val todaySales = db.saleDao().getAllSalesList().filter {
                    it.saleDate >= todayStart &&
                        it.paymentMethod == PaymentMethod.CASH &&
                        it.paymentStatus == com.shopkeeper.mobileshop.data.db.entity.PaymentStatus.PAID &&
                        !it.isDeleted
                }.sumOf { it.finalAmount }

                withContext(Dispatchers.Main) {
                    if (!isAdded) return@withContext
                    val dialogView = layoutInflater.inflate(R.layout.dialog_cash_closing, null)
                    val etOpening = dialogView.findViewById<android.widget.EditText>(R.id.etOpening)
                    val etCashIn = dialogView.findViewById<android.widget.EditText>(R.id.etCashIn)
                    val etCashOut = dialogView.findViewById<android.widget.EditText>(R.id.etCashOut)
                    val etCounted = dialogView.findViewById<android.widget.EditText>(R.id.etCounted)
                    val tvVariance = dialogView.findViewById<android.widget.TextView>(R.id.tvVariance)

                    etCashIn.setText(todaySales.toString())

                    val updateVariance = {
                        val opening = etOpening.text.toString().toDoubleOrNull() ?: 0.0
                        val inCash = etCashIn.text.toString().toDoubleOrNull() ?: 0.0
                        val outCash = etCashOut.text.toString().toDoubleOrNull() ?: 0.0
                        val counted = etCounted.text.toString().toDoubleOrNull() ?: 0.0
                        val variance = counted - (opening + inCash - outCash)
                        tvVariance.text = "Variance: " + variance.money()
                        tvVariance.setTextColor(
                            if (variance < 0) Color.parseColor("#DC2626") else Color.parseColor("#059669")
                        )
                    }
                    etOpening.doAfterTextChanged { updateVariance() }
                    etCashIn.doAfterTextChanged { updateVariance() }
                    etCashOut.doAfterTextChanged { updateVariance() }
                    etCounted.doAfterTextChanged { updateVariance() }
                    updateVariance()

                    MaterialAlertDialogBuilder(requireContext())
                        .setTitle("Daily Cash Closing")
                        .setView(dialogView)
                        .setPositiveButton("Sign-off") { _, _ ->
                            val opening = etOpening.text.toString().toDoubleOrNull() ?: 0.0
                            val inCash = etCashIn.text.toString().toDoubleOrNull() ?: 0.0
                            val outCash = etCashOut.text.toString().toDoubleOrNull() ?: 0.0
                            val counted = etCounted.text.toString().toDoubleOrNull() ?: 0.0
                            val variance = counted - (opening + inCash - outCash)

                            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                                db.cashClosingDao().insert(
                                    com.shopkeeper.mobileshop.data.db.entity.CashClosing(
                                        closingDate = System.currentTimeMillis(),
                                        openingCash = opening,
                                        cashIn = inCash,
                                        cashOut = outCash,
                                        countedCash = counted,
                                        variance = variance,
                                        signedBy = signedBy
                                    )
                                )
                                withContext(Dispatchers.Main) {
                                    if (isAdded) {
                                        Toast.makeText(requireContext(), "Signed off cash closing.", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            }
        }

        binding.btnAbout.setOnClickListener {
            findNavController().navigate(R.id.navigation_about)
        }

        binding.btnViewCrashLogs.setOnClickListener {
            val logs = GlobalExceptionHandler.readLogs(requireContext())
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Crash Logs")
                .setMessage(logs.ifBlank { "No crash logs found." })
                .setPositiveButton("OK", null)
                .setNeutralButton("Clear") { _, _ ->
                    GlobalExceptionHandler.clearLogs(requireContext())
                    Toast.makeText(requireContext(), "Logs cleared", Toast.LENGTH_SHORT).show()
                }
                .show()
        }

        binding.btnDeleteAccount.setOnClickListener {
            showDeleteAccountDialog()
        }
    }

    private fun showResetStockConfirmation() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Reset Catalog & Clean Customers?")
            .setMessage("This will wipe customer list and reset all phone models in stock with quantity 0 and empty prices so you can enter your actual shop pricing.")
            .setPositiveButton("Reset Now") { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val db = AppDatabase.getDatabase(requireContext())
                    db.customerDao().deleteAllCustomers()
                    db.productDao().deleteAllProducts()
                    val defaultPhoneProducts = OnlineCatalogRepository.allOnlineModels.map {
                        it.toProductNoPrice()
                    }
                    db.productDao().insertAll(defaultPhoneProducts)
                    Toast.makeText(requireContext(), "Stock catalog reset! Ready for custom pricing.", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun updateCurrencyDisplay() {
        val currentCode = CurrencyManager.getCode(requireContext())
        val currentSymbol = CurrencyManager.getSymbol(requireContext())
        val matched = CurrencyManager.CURRENCIES.find { it.code == currentCode }
        val label = matched?.label ?: "Custom ($currentSymbol)"
        binding.tvCurrentCurrency.text = label
        binding.tvCurrencySymbolPreview.text = "Active symbol: $currentSymbol (Preview: ${45000.0.money()})"
    }

    private fun showCurrencySelectionDialog() {
        val options = CurrencyManager.CURRENCIES.map { it.label }.toTypedArray()
        val currentCode = CurrencyManager.getCode(requireContext())
        var selectedIndex = CurrencyManager.CURRENCIES.indexOfFirst { it.code == currentCode }
        if (selectedIndex == -1) selectedIndex = 0

        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Select Currency (Default: PKR)")
            .setSingleChoiceItems(options, selectedIndex) { dialog, which ->
                val selected = CurrencyManager.CURRENCIES[which]
                dialog.dismiss()
                if (selected.code == "CUSTOM") {
                    showCustomCurrencyDialog()
                } else {
                    CurrencyManager.setCurrency(requireContext(), selected.code, selected.symbol)
                    updateCurrencyDisplay()
                    Toast.makeText(requireContext(), "Currency updated to ${selected.code} (${selected.symbol})", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showCustomCurrencyDialog() {
        val input = EditText(requireContext()).apply {
            hint = "e.g. Rs, $, €, £, AED, SAR, ₨"
            setPadding(50, 40, 50, 40)
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Enter Custom Currency Symbol")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val symbol = input.text.toString().trim()
                if (symbol.isNotEmpty()) {
                    CurrencyManager.setCurrency(requireContext(), "CUSTOM", symbol)
                    updateCurrencyDisplay()
                    Toast.makeText(requireContext(), "Custom currency symbol set to $symbol", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showChangePasswordDialog() {
        val dBinding = DialogManageRoleKeysBinding.inflate(layoutInflater)
        var targetRole = AppMode.SHOP_OWNER

        fun updateRoleInfo() {
            when (targetRole) {
                AppMode.OWNER, AppMode.SHOP_OWNER -> {
                    dBinding.toggleKeyRole.check(R.id.btnKeyOwner)
                    dBinding.tvKeyRoleSubtitle.text = "Modifying security key for Shop Owner"
                }
                AppMode.SELLER_STAFF -> {
                    dBinding.toggleKeyRole.check(R.id.btnKeySeller)
                    dBinding.tvKeyRoleSubtitle.text = "Modifying security key for Seller / Staff"
                }
                AppMode.REPAIR_TECH -> {
                    dBinding.toggleKeyRole.check(R.id.btnKeyTech)
                    dBinding.tvKeyRoleSubtitle.text = "Modifying security key for Repair Tech"
                }
                AppMode.BASIC_USER -> {}
                else -> {}
            }
        }

        updateRoleInfo()

        dBinding.toggleKeyRole.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                targetRole = when (checkedId) {
                    R.id.btnKeyOwner -> AppMode.SHOP_OWNER
                    R.id.btnKeySeller -> AppMode.SELLER_STAFF
                    else -> AppMode.REPAIR_TECH
                }
                updateRoleInfo()
            }
        }

        var dialog: AlertDialog? = null

        dBinding.btnResetKeys.setOnClickListener {
            PasswordManager.resetToDefaults(requireContext())
            Toast.makeText(requireContext(), "All local role access keys have been cleared.", Toast.LENGTH_LONG).show()
            dialog?.dismiss()
        }

        dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle("Manage Role Access Keys")
            .setView(dBinding.root)
            .setPositiveButton("Save Key") { _, _ ->
                val newKey = dBinding.etNewRoleKey.text?.toString().orEmpty().trim()
                if (newKey.length < 4) {
                    Toast.makeText(requireContext(), "Key must be at least 4 characters", Toast.LENGTH_SHORT).show()
                } else {
                    val saved = PasswordManager.changeKeyForMode(requireContext(), targetRole, newKey)
                    if (saved) {
                        Toast.makeText(requireContext(), "Access key for ${targetRole.displayName} updated!", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(requireContext(), "Could not update key for ${targetRole.displayName}.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .create()
        dialog.show()
    }

    private fun updateGoogleAuthCard() {
        val ownerEmail = GoogleAuthManager.getOwnerEmail(requireContext())
        val user = GoogleAuthManager.getAuthenticatedUser(requireContext())

        if (user != null) {
            //  "Logged In: ${user.email}"
            if (user.isOwner) {
                //
            } else {
                //
            }
        } else {
            //  "Owner: $ownerEmail"
            //
        }
    }

    private fun showGoogleAuthManagementDialog() {
        val dBinding = DialogGoogleFirebaseAuthBinding.inflate(layoutInflater)
        val ownerEmail = GoogleAuthManager.getOwnerEmail(requireContext())
        val currentUser = GoogleAuthManager.getAuthenticatedUser(requireContext())

        dBinding.etAuthorizedOwnerEmail.setText(ownerEmail)

        if (currentUser != null) {
            dBinding.tvDialogCurrentGoogleEmail.text = currentUser.email
            if (currentUser.isOwner) {
                dBinding.tvDialogCurrentGoogleStatus.text = "👑 Verified Shop Owner"
                dBinding.tvDialogCurrentGoogleStatus.setBackgroundResource(R.drawable.bg_badge_green)
            } else {
                dBinding.tvDialogCurrentGoogleStatus.text = "💼 Verified Staff Account"
                dBinding.tvDialogCurrentGoogleStatus.setBackgroundResource(R.drawable.bg_badge_blue)
            }
            dBinding.btnDialogSignOutGoogle.text = "Sign Out Google Account"
            dBinding.btnDialogSignOutGoogle.isEnabled = true
        } else {
            dBinding.tvDialogCurrentGoogleEmail.text = "Not signed in yet (Default: $ownerEmail)"
            dBinding.tvDialogCurrentGoogleStatus.text = "🔒 Protection Active"
            dBinding.btnDialogSignOutGoogle.text = "Not Signed In"
            dBinding.btnDialogSignOutGoogle.isEnabled = false
        }

        val isFbInit = GoogleAuthManager.isFirebaseInitialized(requireContext())
        if (isFbInit) {
            dBinding.tvFirebaseStatusDetails.text = "• Firebase Cloud: Connected & Active (Spark Free Tier)\n• Google Sign-In: 100% Free forever\n• Firebase Authentication: Unlimited free logins\n• No credit card or paid plan required."
        } else {
            dBinding.tvFirebaseStatusDetails.text = "• Google Identity Services: Active & 100% Free\n• Firebase Spark Plan: 100% Free Forever\n• Anti-Leak Guarantee: Owner mode requires verified Gmail\n• To connect cloud Firestore, place free google-services.json in /app"
        }

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle("Google & Firebase Login")
            .setView(dBinding.root)
            .setNegativeButton("Close", null)
            .create()

        dBinding.btnDialogSignOutGoogle.setOnClickListener {
            GoogleAuthManager.signOut(requireContext()) {
                Toast.makeText(requireContext(), "Signed out from Google account", Toast.LENGTH_SHORT).show()
                updateGoogleAuthCard()
                dialog.dismiss()
            }
        }

        dBinding.btnDialogSaveOwnerEmail.setOnClickListener {
            val newEmail = dBinding.etAuthorizedOwnerEmail.text?.toString().orEmpty().trim()
            if (newEmail.contains("@") && newEmail.contains(".")) {
                GoogleAuthManager.setOwnerEmail(requireContext(), newEmail)
                Toast.makeText(requireContext(), "Authorized Owner set to $newEmail", Toast.LENGTH_SHORT).show()
                updateGoogleAuthCard()
                dialog.dismiss()
            } else {
                Toast.makeText(requireContext(), "Please enter a valid Gmail / email address", Toast.LENGTH_SHORT).show()
            }
        }

        dialog.show()
    }

    private fun updateThemeDisplay() {
        val currentTheme = ThemeManager.getCurrentTheme(requireContext())
        binding.tvCurrentThemeName.text = "${currentTheme.badgeIcon} ${currentTheme.title} (Active)"
        binding.tvCurrentThemeDetails.text = "${currentTheme.subtitle} • 6 Trending Themes Available"
    }

    private fun showDeleteAccountDialog() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Delete Account & Data")
            .setMessage("Are you sure you want to delete your account and all cloud data? This cannot be undone.")
            .setPositiveButton("Delete") { _, _ ->
                performAccountDeletion()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun performAccountDeletion() {
        val ctx = context ?: return
        val user = runCatching { FirebaseAuth.getInstance().currentUser }.getOrNull()
        if (user == null) {
            Toast.makeText(ctx, "You are not logged in to cloud.", Toast.LENGTH_SHORT).show()
            return
        }

        val hasPasswordProvider = user.providerData.any { it.providerId == "password" }
        if (hasPasswordProvider && !user.email.isNullOrBlank()) {
            val input = EditText(ctx).apply {
                hint = "Confirm your password"
                inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                setPadding(40, 30, 40, 30)
            }
            MaterialAlertDialogBuilder(ctx)
                .setTitle("Re-authenticate to Delete")
                .setMessage("Enter your password to confirm deleting ${user.email} and its cloud data:")
                .setView(input)
                .setPositiveButton("Confirm Delete") { _, _ ->
                    val password = input.text?.toString().orEmpty()
                    if (password.isEmpty()) {
                        Toast.makeText(ctx, "Password is required to delete your account.", Toast.LENGTH_SHORT).show()
                        return@setPositiveButton
                    }
                    com.shopkeeper.mobileshop.utils.UserAuthManager.deleteAccount(ctx, password) { success, msg ->
                        if (!isAdded) return@deleteAccount
                        Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
                        if (success) {
                            val intent = Intent(requireContext(), LockScreenActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                            }
                            startActivity(intent)
                        }
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }

        // For federated/OTP accounts, verify fresh token/recent sign-in before destructive Firestore deletes.
        val uid = user.uid
        val db = runCatching { FirebaseFirestore.getInstance() }.getOrNull() ?: run {
            Toast.makeText(ctx, "Cloud database is unavailable.", Toast.LENGTH_SHORT).show()
            return
        }

        Toast.makeText(ctx, "Deleting account...", Toast.LENGTH_SHORT).show()
        user.getIdToken(true).addOnSuccessListener { tokenResult ->
            if (!isAdded) return@addOnSuccessListener
            val safeCtx = requireContext()
            val authTimeSec = tokenResult.authTimestamp
            val ageSec = (System.currentTimeMillis() / 1000L) - authTimeSec
            if (ageSec > 300L) {
                Toast.makeText(safeCtx, "For security, please sign out and sign in again before deleting your account.", Toast.LENGTH_LONG).show()
                com.shopkeeper.mobileshop.utils.UserAuthManager.signOut(safeCtx)
                val intent = Intent(safeCtx, LockScreenActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                }
                startActivity(intent)
                return@addOnSuccessListener
            }

            db.collection("shops").whereEqualTo("ownerUid", uid).get()
                .addOnSuccessListener { snaps ->
                    if (!isAdded) return@addOnSuccessListener
                    val batch = db.batch()
                    for (doc in snaps) {
                        batch.delete(doc.reference)
                    }
                    batch.delete(db.collection("users").document(uid))
                    batch.commit().addOnSuccessListener {
                        user.delete().addOnCompleteListener { task ->
                            if (!isAdded) return@addOnCompleteListener
                            if (task.isSuccessful) {
                                com.shopkeeper.mobileshop.utils.UserAuthManager.signOut(requireContext())
                                Toast.makeText(requireContext(), "Account & Data Deleted.", Toast.LENGTH_LONG).show()
                                val intent = Intent(requireContext(), LockScreenActivity::class.java).apply {
                                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                                }
                                startActivity(intent)
                            } else if (task.exception is FirebaseAuthRecentLoginRequiredException) {
                                Toast.makeText(requireContext(), "Please re-login first to delete account.", Toast.LENGTH_LONG).show()
                                com.shopkeeper.mobileshop.utils.UserAuthManager.signOut(requireContext())
                                val intent = Intent(requireContext(), LockScreenActivity::class.java).apply {
                                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                                }
                                startActivity(intent)
                            } else {
                                Toast.makeText(requireContext(), "Failed to delete account.", Toast.LENGTH_SHORT).show()
                                Log.e("DeleteAccount", "Error", task.exception)
                            }
                        }
                    }.addOnFailureListener { e ->
                        if (isAdded) Toast.makeText(requireContext(), "Failed to delete cloud data: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
                    }
                }
                .addOnFailureListener { e ->
                    if (isAdded) Toast.makeText(requireContext(), "Failed to access cloud data: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
                }
        }.addOnFailureListener { e ->
            if (isAdded) Toast.makeText(requireContext(), "Session check failed: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showThemePickerDialog() {
        val dBinding = DialogThemePickerBinding.inflate(layoutInflater)
        val currentTheme = ThemeManager.getCurrentTheme(requireContext())
        val currentNight = ThemeManager.getCurrentNightMode(requireContext())

        // Set night mode toggle
        when (currentNight) {
            NightModeOption.SYSTEM -> dBinding.toggleNightMode.check(R.id.btnModeSystem)
            NightModeOption.LIGHT -> dBinding.toggleNightMode.check(R.id.btnModeLight)
            NightModeOption.DARK -> dBinding.toggleNightMode.check(R.id.btnModeDark)
        }

        dBinding.toggleNightMode.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                val mode = when (checkedId) {
                    R.id.btnModeLight -> NightModeOption.LIGHT
                    R.id.btnModeDark -> NightModeOption.DARK
                    else -> NightModeOption.SYSTEM
                }
                ThemeManager.setNightMode(requireContext(), mode)
            }
        }

        // Set radio button selection
        when (currentTheme) {
            AppTheme.EMERALD -> dBinding.rbThemeEmerald.isChecked = true
            AppTheme.MIDNIGHT -> dBinding.rbThemeMidnight.isChecked = true
            AppTheme.SAPPHIRE -> dBinding.rbThemeSapphire.isChecked = true
            AppTheme.SUNSET -> dBinding.rbThemeSunset.isChecked = true
            AppTheme.PURPLE -> dBinding.rbThemePurple.isChecked = true
            AppTheme.SLATE -> dBinding.rbThemeSlate.isChecked = true
        }

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setView(dBinding.root)
            .create()

        val selectTheme = { theme: AppTheme ->
            ThemeManager.setTheme(requireActivity(), theme)
            updateThemeDisplay()
            dialog.dismiss()
        }

        dBinding.cardThemeEmerald.setOnClickListener { selectTheme(AppTheme.EMERALD) }
        dBinding.rbThemeEmerald.setOnClickListener { selectTheme(AppTheme.EMERALD) }

        dBinding.cardThemeMidnight.setOnClickListener { selectTheme(AppTheme.MIDNIGHT) }
        dBinding.rbThemeMidnight.setOnClickListener { selectTheme(AppTheme.MIDNIGHT) }

        dBinding.cardThemeSapphire.setOnClickListener { selectTheme(AppTheme.SAPPHIRE) }
        dBinding.rbThemeSapphire.setOnClickListener { selectTheme(AppTheme.SAPPHIRE) }

        dBinding.cardThemeSunset.setOnClickListener { selectTheme(AppTheme.SUNSET) }
        dBinding.rbThemeSunset.setOnClickListener { selectTheme(AppTheme.SUNSET) }

        dBinding.cardThemePurple.setOnClickListener { selectTheme(AppTheme.PURPLE) }
        dBinding.rbThemePurple.setOnClickListener { selectTheme(AppTheme.PURPLE) }

        dBinding.cardThemeSlate.setOnClickListener { selectTheme(AppTheme.SLATE) }
        dBinding.rbThemeSlate.setOnClickListener { selectTheme(AppTheme.SLATE) }

        dBinding.btnCloseThemePicker.setOnClickListener { dialog.dismiss() }

        dialog.show()
    }

    private fun showFirebaseAuthDiagnosticDialog() {
        val dBinding = DialogFirebaseAuthCheckBinding.inflate(layoutInflater)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setView(dBinding.root)
            .create()

        fun runDiagnostic() {
            dBinding.progressDiagnostic.visibility = View.VISIBLE
            dBinding.containerDiagnosticSteps.removeAllViews()

            viewLifecycleOwner.lifecycleScope.launch {
                val report = FirebaseAuthDiagnosticHelper.runFullDiagnostic(requireContext())
                dBinding.progressDiagnostic.visibility = View.GONE

                dBinding.containerDiagnosticSteps.removeAllViews()
                for (step in report.steps) {
                    val row = LinearLayout(requireContext()).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(0, 10, 0, 10)
                    }
                    val iconView = TextView(requireContext()).apply {
                        text = when (step.status) {
                            DiagnosticStatus.PASS -> "✅"
                            DiagnosticStatus.WARN -> "⚠️"
                            DiagnosticStatus.FAIL -> "❌"
                            DiagnosticStatus.INFO -> "ℹ️"
                        }
                        textSize = 16f
                    }
                    val textLayout = LinearLayout(requireContext()).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginStart = 16
                        }
                    }
                    val titleView = TextView(requireContext()).apply {
                        text = step.name
                        textSize = 13f
                        setTextColor(Color.parseColor("#111827"))
                        setTypeface(null, android.graphics.Typeface.BOLD)
                    }
                    val descView = TextView(requireContext()).apply {
                        text = step.details
                        textSize = 11.5f
                        setTextColor(Color.parseColor("#4B5563"))
                    }
                    textLayout.addView(titleView)
                    textLayout.addView(descView)
                    row.addView(iconView)
                    row.addView(textLayout)
                    dBinding.containerDiagnosticSteps.addView(row)
                }

                if (report.overallSuccess) {
                    dBinding.cardOverallStatus.setCardBackgroundColor(Color.parseColor("#F0FDF4"))
                    dBinding.cardOverallStatus.strokeColor = Color.parseColor("#86EFAC")
                    dBinding.tvStatusIcon.text = "✅"
                    dBinding.tvOverallStatusTitle.text = "ONLINE & VERIFIED (100% FREE)"
                    dBinding.tvOverallStatusTitle.setTextColor(Color.parseColor("#14532D"))
                    dBinding.tvOverallStatusSubtitle.text = "Account: ${report.currentUserEmail.ifEmpty { "Verified Shop Admin" }} • Anti-Leak Bound"
                } else {
                    dBinding.cardOverallStatus.setCardBackgroundColor(Color.parseColor("#FFFBEB"))
                    dBinding.cardOverallStatus.strokeColor = Color.parseColor("#FDE68A")
                    dBinding.tvStatusIcon.text = "⚠️"
                    dBinding.tvOverallStatusTitle.text = "LOCAL ANTI-LEAK SECURITY ACTIVE"
                    dBinding.tvOverallStatusTitle.setTextColor(Color.parseColor("#78350F"))
                    dBinding.tvOverallStatusSubtitle.text = "Owner protection is active locally with verified credentials."
                }

                dBinding.btnCopyDiagnosticReport.setOnClickListener {
                    val cm = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Firebase Auth Diagnostics", report.toShareableSummary()))
                    Toast.makeText(requireContext(), "Diagnostic report copied to clipboard!", Toast.LENGTH_SHORT).show()
                }
            }
        }

        dBinding.btnRunDiagnostic.setOnClickListener { runDiagnostic() }
        dBinding.btnCloseDiagnostic.setOnClickListener { dialog.dismiss() }

        runDiagnostic()
        dialog.show()
    }

    private fun updateLanguageDisplay() {
        val code = AppPreferences.getAppLanguage(requireContext())
        binding.tvCurrentLanguage.text = com.shopkeeper.mobileshop.utils.LanguageManager.getDisplayName(code)
    }

    private fun showLanguagePickerDialog() {
        val codes = arrayOf(
            com.shopkeeper.mobileshop.utils.LanguageManager.LANG_ENGLISH,
            com.shopkeeper.mobileshop.utils.LanguageManager.LANG_URDU
        )
        val labels = arrayOf("English", "اردو (Urdu)")
        val current = AppPreferences.getAppLanguage(requireContext())
        val checked = codes.indexOf(current).takeIf { it >= 0 } ?: 0
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Select App Language / زبان")
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                com.shopkeeper.mobileshop.utils.LanguageManager.setLanguage(requireContext(), codes[which])
                updateLanguageDisplay()
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showGoogleDriveSyncDialog() {
        val ctx = context ?: return
        val linkedUriStr = AppPreferences.getGoogleDriveBackupUri(ctx)
        val linkedName = AppPreferences.getGoogleDriveBackupName(ctx)
        val hasValidLink = linkedUriStr.isNotBlank() &&
            com.shopkeeper.mobileshop.utils.GoogleDriveBackupHelper.isLinkedUriAccessible(ctx, linkedUriStr)

        val input = EditText(ctx).apply {
            hint = "Encryption passphrase (min 6 chars)"
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setPadding(48, 28, 48, 16)
        }
        val driveNote = if (hasValidLink) {
            "Updates your linked Google Drive file:\n$linkedName\n\nEncrypted with AES-256-GCM before upload so only you can restore it."
        } else {
            val installed = com.shopkeeper.mobileshop.utils.GoogleDriveBackupHelper.isGoogleDriveInstalled(ctx)
            if (installed) {
                "Choose a folder inside your Google Drive to save your AES-256 encrypted backup (.mskp). Next time, syncing updates the same file in 1 tap."
            } else {
                "Google Drive app was not detected, so you can choose any cloud/storage folder. Tip: Install Google Drive to sync directly to your own Drive."
            }
        }
        MaterialAlertDialogBuilder(ctx)
            .setTitle(if (hasValidLink) "Sync Now to Google Drive" else "Link Your Google Drive")
            .setMessage(driveNote)
            .setView(input)
            .setPositiveButton(if (hasValidLink) "Sync Now" else "Choose Drive Folder") { _, _ ->
                val pass = input.text?.toString().orEmpty()
                if (pass.length < 6) {
                    Toast.makeText(ctx, "Passphrase must be at least 6 characters.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                if (hasValidLink) {
                    val appCtx = ctx.applicationContext
                    val uri = android.net.Uri.parse(linkedUriStr)
                    viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                        val ok = com.shopkeeper.mobileshop.utils.BackupManager.backupDatabaseEncrypted(appCtx, uri, pass)
                        if (ok) {
                            AppPreferences.setGoogleDriveLastSyncTimestamp(appCtx, System.currentTimeMillis())
                        }
                        withContext(Dispatchers.Main) {
                            if (!isAdded) return@withContext
                            updateBackupStatusUi()
                            if (ok) {
                                Toast.makeText(requireContext(), "Google Drive backup updated!", Toast.LENGTH_LONG).show()
                            } else {
                                Toast.makeText(requireContext(), "Could not overwrite linked Drive file. Tap 'Change' to pick it again.", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                } else {
                    pendingGDrivePassphrase = pass
                    val fileName = com.shopkeeper.mobileshop.utils.GoogleDriveBackupHelper.defaultBackupFileName(
                        ShopProfile.name(ctx),
                        encrypted = true
                    )
                    val intent = com.shopkeeper.mobileshop.utils.GoogleDriveBackupHelper.buildCreateDriveBackupIntent(ctx, fileName)
                    runCatching { gdriveCreateLauncher.launch(intent) }.onFailure {
                        pendingGDrivePassphrase = null
                        Toast.makeText(ctx, "No file picker app available on this device.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun updateBackupStatusUi() {
        val ctx = context ?: return
        val b = _binding ?: return
        val days = com.shopkeeper.mobileshop.utils.BackupManager.daysSinceLastBackup(ctx)
        val overdue = com.shopkeeper.mobileshop.utils.BackupManager.isBackupOverdue(ctx)
        b.tvBackupStatus.text = when {
            days < 0L -> if (overdue) "No local backup yet — recommended weekly (AES-256 encrypted available)." else "Backup your shop database safely (AES-256 encrypted available)."
            overdue -> "Last backup was $days day(s) ago — weekly backup overdue!"
            else -> "Last backup: $days day(s) ago (up to date)."
        }

        val linkedUri = AppPreferences.getGoogleDriveBackupUri(ctx)
        val linkedName = AppPreferences.getGoogleDriveBackupName(ctx)
        val lastDriveTs = AppPreferences.getGoogleDriveLastSyncTimestamp(ctx)
        if (linkedUri.isNotBlank()) {
            val label = com.shopkeeper.mobileshop.utils.GoogleDriveBackupHelper.formatLastSyncLabel(lastDriveTs)
            b.tvGoogleDriveStatus.text = "Linked: ${linkedName.ifBlank { "Google Drive Backup" }}\nLast synced: $label"
            b.btnSyncGoogleDrive.text = "Sync Now"
            b.btnUnlinkGoogleDrive.visibility = View.VISIBLE
        } else {
            b.tvGoogleDriveStatus.text = "Save an AES-256 encrypted backup directly inside your own Google Drive (free 15 GB, private to you)."
            b.btnSyncGoogleDrive.text = "Sync to Drive"
            b.btnUnlinkGoogleDrive.visibility = View.GONE
        }
    }

    private fun showFbrConfigDialog() {
        val ctx = requireContext()
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val etNtn = EditText(ctx).apply {
            hint = "NTN Number (e.g. 1234567-8)"
            setText(AppPreferences.getFbrNtn(ctx))
            maxLines = 1
        }
        val etPosId = EditText(ctx).apply {
            hint = "FBR POS ID"
            setText(AppPreferences.getFbrPosId(ctx))
            maxLines = 1
        }
        container.addView(etNtn)
        container.addView(etPosId)
        MaterialAlertDialogBuilder(ctx)
            .setTitle("FBR Digital Invoice Details")
            .setMessage("Displayed on PDF invoices when FBR-Ready mode is enabled.")
            .setView(container)
            .setPositiveButton("Save") { _, _ ->
                AppPreferences.setFbrNtn(ctx, etNtn.text?.toString().orEmpty())
                AppPreferences.setFbrPosId(ctx, etPosId.text?.toString().orEmpty())
                Toast.makeText(ctx, "FBR invoice settings saved.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
// Block B: UI Wiring complete
