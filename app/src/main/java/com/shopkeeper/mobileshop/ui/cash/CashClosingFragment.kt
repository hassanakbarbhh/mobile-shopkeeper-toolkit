package com.shopkeeper.mobileshop.ui.cash

import android.graphics.Color
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.shopkeeper.mobileshop.data.db.AppDatabase
import com.shopkeeper.mobileshop.data.db.entity.CashClosing
import com.shopkeeper.mobileshop.data.db.entity.OutboxOperation
import com.shopkeeper.mobileshop.data.db.entity.PaymentMethod
import com.shopkeeper.mobileshop.databinding.FragmentCashClosingBinding
import com.shopkeeper.mobileshop.sync.SyncEngine
import com.shopkeeper.mobileshop.utils.UserAuthManager
import com.shopkeeper.mobileshop.utils.money
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs

class CashClosingFragment : Fragment() {

    private var _binding: FragmentCashClosingBinding? = null
    private val binding get() = _binding!!

    private var selectedDate = Calendar.getInstance()
    private var openingCash = 0.0
    private var cashSales = 0.0
    private var cashExpenses = 0.0
    private var customerPayments = 0.0
    private var cashRefunds = 0.0
    private var supplierPayments = 0.0
    private var expectedCash = 0.0
    private var actualCash = 0.0

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentCashClosingBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        updateDateDisplay()
        loadCashData()
        setupListeners()
    }

    private fun updateDateDisplay() {
        val fmt = SimpleDateFormat("EEEE, d MMMM yyyy", Locale.getDefault())
        binding.tvClosingDate.text = fmt.format(selectedDate.time)
    }

    private fun loadCashData() {
        val startCal = (selectedDate.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val endCal = (selectedDate.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }
        val startOfDay = startCal.timeInMillis
        val endOfDay = endCal.timeInMillis

        val db = AppDatabase.getDatabase(requireContext())

        viewLifecycleOwner.lifecycleScope.launch {
            // Only PAID CASH sales (credit sales are tracked via Payments when collected)
            val salesList = db.saleDao().getSalesByDateRange(startOfDay, endOfDay).first()
            cashSales = salesList.filter {
                it.paymentMethod == PaymentMethod.CASH &&
                    it.paymentStatus == com.shopkeeper.mobileshop.data.db.entity.PaymentStatus.PAID &&
                    !it.isDeleted
            }.sumOf { it.finalAmount }
            binding.tvCashSales.text = "+ " + cashSales.money()

            // Expenses
            val expensesSum = db.expenseDao().sumInRange(startOfDay, endOfDay).first() ?: 0.0
            cashExpenses = expensesSum
            binding.tvCashExpenses.text = "- " + cashExpenses.money()

            // Cash Customer Payments (positive received only; refunds counted as cashOut)
            val allPayments = db.paymentDao().getAllPayments().first()
            val todayCashPayments = allPayments.filter {
                !it.isDeleted &&
                    it.paymentDate in startOfDay..endOfDay &&
                    it.paymentMethod == PaymentMethod.CASH
            }
            customerPayments = todayCashPayments
                .filter { it.paymentType != com.shopkeeper.mobileshop.data.db.entity.PaymentType.REFUND }
                .sumOf { it.amount }
            cashRefunds = todayCashPayments
                .filter { it.paymentType == com.shopkeeper.mobileshop.data.db.entity.PaymentType.REFUND }
                .sumOf { it.amount }
            binding.tvCustomerPayments.text = "+ " + customerPayments.money()

            // Supplier Purchases + Cash Refunds (Cash Outward)
            val purchasesSum = db.purchaseDao().sumPaidInRange(startOfDay, endOfDay).first() ?: 0.0
            supplierPayments = purchasesSum
            binding.tvSupplierPayments.text = "- " + (supplierPayments + cashRefunds).money()

            recalculateExpectedCash()
        }
    }

    private fun recalculateExpectedCash() {
        openingCash = binding.etOpeningCash.text?.toString()?.toDoubleOrNull() ?: 0.0
        expectedCash = openingCash + cashSales + customerPayments - cashExpenses - supplierPayments - cashRefunds
        binding.tvExpectedCash.text = expectedCash.money()
        updateVariance()
    }

    private fun updateVariance() {
        actualCash = binding.etActualCash.text?.toString()?.toDoubleOrNull() ?: 0.0
        val difference = actualCash - expectedCash

        when {
            abs(difference) < 0.01 -> {
                binding.tvDifference.text = "Rs 0 (Balanced)"
                binding.tvDifference.setTextColor(Color.parseColor("#059669"))
            }
            difference < 0 -> {
                binding.tvDifference.text = "- ${abs(difference).money()} (Shortage)"
                binding.tvDifference.setTextColor(Color.parseColor("#DC2626"))
            }
            else -> {
                binding.tvDifference.text = "+ ${difference.money()} (Surplus)"
                binding.tvDifference.setTextColor(Color.parseColor("#D97706"))
            }
        }
    }

    private fun setupListeners() {
        binding.etOpeningCash.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { recalculateExpectedCash() }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })

        binding.etActualCash.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { updateVariance() }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })

        binding.btnChangeDate.setOnClickListener {
            val c = selectedDate
            val picker = android.app.DatePickerDialog(
                requireContext(),
                { _, year, month, dayOfMonth ->
                    selectedDate.set(year, month, dayOfMonth)
                    updateDateDisplay()
                    loadCashData()
                },
                c.get(Calendar.YEAR),
                c.get(Calendar.MONTH),
                c.get(Calendar.DAY_OF_MONTH)
            )
            picker.show()
        }

        binding.btnCloseRegister.setOnClickListener {
            confirmAndCloseRegister()
        }
    }

    private fun confirmAndCloseRegister() {
        val user = UserAuthManager.getCurrentUser(requireContext())
        val signedBy = user?.displayName ?: "Shopkeeper"

        viewLifecycleOwner.lifecycleScope.launch {
            val db = AppDatabase.getDatabase(requireContext())
            val startCal = (selectedDate.clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }
            val endCal = (selectedDate.clone() as Calendar).apply {
                set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59); set(Calendar.SECOND, 59); set(Calendar.MILLISECOND, 999)
            }
            val daySales = db.saleDao().getSalesByDateRange(startCal.timeInMillis, endCal.timeInMillis).first()
                .filter { !it.isDeleted && it.paymentStatus == com.shopkeeper.mobileshop.data.db.entity.PaymentStatus.PAID }
            val jazzTotal = daySales.filter { it.paymentMethod == PaymentMethod.JAZZCASH }.sumOf { it.finalAmount }
            val easyTotal = daySales.filter { it.paymentMethod == PaymentMethod.EASYPAISA }.sumOf { it.finalAmount }
            val cardTotal = daySales.filter { it.paymentMethod == PaymentMethod.CARD }.sumOf { it.finalAmount }
            val bankTotal = daySales.filter { it.paymentMethod == PaymentMethod.BANK_TRANSFER || it.paymentMethod == PaymentMethod.UPI }.sumOf { it.finalAmount }
            val digitalSummary = "JazzCash: ${jazzTotal.money()} | Easypaisa: ${easyTotal.money()} | Card: ${cardTotal.money()} | Bank: ${bankTotal.money()}"

            if (_binding == null) return@launch
            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Confirm Daily Cash Closing")
                .setMessage(
                    "Expected Cash: ${expectedCash.money()}\n" +
                        "Actual Counted: ${actualCash.money()}\n" +
                        "Variance: ${(actualCash - expectedCash).money()}\n\n" +
                        "Digital Wallets / Bank (non-cash):\n" +
                        "• JazzCash: ${jazzTotal.money()}\n" +
                        "• Easypaisa: ${easyTotal.money()}\n" +
                        "• Card: ${cardTotal.money()}\n" +
                        "• Bank/Transfer: ${bankTotal.money()}\n\n" +
                        "Do you want to seal and record the register?"
                )
                .setPositiveButton("Seal Register") { _, _ ->
                    viewLifecycleOwner.lifecycleScope.launch {
                        val closing = CashClosing(
                            closingDate = selectedDate.timeInMillis,
                            openingCash = openingCash,
                            cashIn = cashSales + customerPayments,
                            cashOut = cashExpenses + supplierPayments + cashRefunds,
                            countedCash = actualCash,
                            variance = actualCash - expectedCash,
                            signedBy = signedBy
                        )
                        db.cashClosingDao().insert(closing)

                        val userNote = binding.etClosingNote.text?.toString().orEmpty().trim()
                        val fullNote = if (userNote.isNotEmpty()) "$userNote | $digitalSummary" else digitalSummary

                        val payload = JSONObject().apply {
                            put("closingDate", closing.closingDate)
                            put("openingCash", closing.openingCash)
                            put("cashIn", closing.cashIn)
                            put("cashOut", closing.cashOut)
                            put("countedCash", closing.countedCash)
                            put("variance", closing.variance)
                            put("signedBy", closing.signedBy)
                            put("note", fullNote)
                        }.toString()

                        val outboxOp = OutboxOperation(
                            operationType = OutboxOperation.OP_CASH_CLOSING,
                            entityType = "CashClosing",
                            entityId = closing.closingDate.toString(),
                            payloadJson = payload,
                            userId = user?.email ?: "UNKNOWN"
                        )
                        SyncEngine.enqueueOperation(requireContext(), outboxOp)

                        Toast.makeText(requireContext(), "Daily Cash Register successfully closed and saved!", Toast.LENGTH_LONG).show()
                        findNavController().navigateUp()
                    }
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
