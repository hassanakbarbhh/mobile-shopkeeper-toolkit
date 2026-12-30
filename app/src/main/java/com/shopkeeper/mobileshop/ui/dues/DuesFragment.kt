package com.shopkeeper.mobileshop.ui.dues

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.shopkeeper.mobileshop.data.db.AppDatabase
import com.shopkeeper.mobileshop.data.db.entity.Payment
import com.shopkeeper.mobileshop.data.db.entity.PaymentMethod
import com.shopkeeper.mobileshop.data.db.entity.PaymentType
import com.shopkeeper.mobileshop.data.db.entity.Sale
import com.shopkeeper.mobileshop.data.repository.ShopRepository
import com.shopkeeper.mobileshop.databinding.DialogReceivePaymentBinding
import com.shopkeeper.mobileshop.databinding.FragmentDuesBinding
import com.shopkeeper.mobileshop.domain.UdhaarAgingAnalyzer
import com.shopkeeper.mobileshop.utils.money
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class DuesFragment : Fragment() {

    private var _binding: FragmentDuesBinding? = null
    private val binding get() = _binding!!
    private lateinit var repository: ShopRepository
    private lateinit var adapter: DueAdapter

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentDuesBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val db = AppDatabase.getDatabase(requireContext())
        repository = ShopRepository(db)

        adapter = DueAdapter(
            onItemClick = { sale -> showReceiveDialog(sale) },
            onCallClick = { sale ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val custId = sale.customerId
                    val customer = if (custId != null) repository.getCustomer(custId) else null
                    val phone = customer?.phone
                    if (!phone.isNullOrBlank()) {
                        com.shopkeeper.mobileshop.utils.ExportManager.openDialer(requireContext(), phone)
                    } else {
                        Toast.makeText(requireContext(), "No phone number available for ${sale.customerName}", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onWhatsAppClick = { sale ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val custId = sale.customerId
                    val customer = if (custId != null) repository.getCustomer(custId) else null
                    val phone = customer?.phone
                    if (!phone.isNullOrBlank()) {
                        val received = repository.getReceivedForSale(sale.id)
                        val remaining = (sale.finalAmount - received).coerceAtLeast(0.0)
                        com.shopkeeper.mobileshop.utils.WhatsAppHelper.showDueReminderDialog(
                            requireContext(),
                            sale.customerName,
                            phone,
                            sale.invoiceNumber,
                            remaining
                        )
                    } else {
                        Toast.makeText(requireContext(), "No phone number available for ${sale.customerName}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        )
        binding.rvDues.layoutManager = LinearLayoutManager(requireContext())
        binding.rvDues.adapter = adapter

        viewLifecycleOwner.lifecycleScope.launch {
            repository.dueSales.collectLatest { list ->
                val balances = mutableMapOf<Long, Double>()
                for (sale in list) {
                    val received = repository.getReceivedForSale(sale.id)
                    balances[sale.id] = (sale.finalAmount - received).coerceAtLeast(0.0)
                }
                val activeDues = list.filter { (balances[it.id] ?: 0.0) > 0.01 }
                adapter.submitList(activeDues)
                binding.tvNoDues.visibility = if (activeDues.isEmpty()) View.VISIBLE else View.GONE

                val totalOutstanding = activeDues.sumOf { balances[it.id] ?: 0.0 }
                binding.tvTotalOutstanding.text = totalOutstanding.money()

                val analyzer = UdhaarAgingAnalyzer()
                val criticals = activeDues.filter { analyzer.getAgingCategory(it.saleDate).contains("Critical") }
                val overdue = criticals.sumOf { balances[it.id] ?: 0.0 }
                binding.tvOverdueAmount.text = overdue.money()
                binding.tvDueSoonAmount.text = (totalOutstanding - overdue).coerceAtLeast(0.0).money()

                if (criticals.isNotEmpty()) {
                    binding.cardCallToday.visibility = View.VISIBLE
                    val top3 = criticals.take(3)
                    binding.tvCallTodayList.text = top3.joinToString("\n") {
                        "• ${it.customerName}: ${(balances[it.id] ?: 0.0).money()}"
                    }
                } else {
                    binding.cardCallToday.visibility = View.GONE
                }
            }
        }
    }

    private fun showReceiveDialog(sale: Sale) {
        viewLifecycleOwner.lifecycleScope.launch {
            val received = repository.getReceivedForSale(sale.id)
            val remaining = (sale.finalAmount - received).coerceAtLeast(0.0)
            if (_binding == null) return@launch

            val dBinding = DialogReceivePaymentBinding.inflate(layoutInflater)
            val dialog = MaterialAlertDialogBuilder(requireContext())
                .setTitle("Collect Payment")
                .setView(dBinding.root)
                .create()

            dBinding.tvDueSummary.text = "Customer: ${sale.customerName}\nInvoice Total: ${sale.finalAmount.money()}\nPaid: ${received.money()}\nRemaining Balance: ${remaining.money()}"
            dBinding.etReceiveAmount.setText(String.format(java.util.Locale.US, "%.2f", remaining))

            val methods = PaymentMethod.values().map { it.name }
            dBinding.spReceiveMethod.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, methods)

            dBinding.btnReceive.setOnClickListener {
                val amount = dBinding.etReceiveAmount.text.toString().toDoubleOrNull() ?: 0.0
                if (amount <= 0.0) {
                    Toast.makeText(requireContext(), "Valid amount required", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (amount > remaining + 0.01) {
                    Toast.makeText(requireContext(), "Amount exceeds remaining balance (${remaining.money()})", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }

                val method = PaymentMethod.valueOf(dBinding.spReceiveMethod.selectedItem.toString())
                val payment = Payment(
                    saleId = sale.id,
                    customerId = sale.customerId,
                    amount = amount,
                    paymentMethod = method,
                    paymentType = PaymentType.RECEIVED,
                    notes = "Collected udhaar"
                )

                viewLifecycleOwner.lifecycleScope.launch {
                    repository.recordPayment(payment)
                    dialog.dismiss()
                    Toast.makeText(requireContext(), "Payment recorded! Status updated.", Toast.LENGTH_SHORT).show()
                }
            }

            dialog.show()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
