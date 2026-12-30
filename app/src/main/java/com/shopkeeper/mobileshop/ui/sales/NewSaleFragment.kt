package com.shopkeeper.mobileshop.ui.sales

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.shopkeeper.mobileshop.R
import com.shopkeeper.mobileshop.data.db.AppDatabase
import com.shopkeeper.mobileshop.data.db.entity.*
import com.shopkeeper.mobileshop.data.repository.ShopRepository
import com.shopkeeper.mobileshop.databinding.DialogProductSearchBinding
import com.shopkeeper.mobileshop.databinding.FragmentNewSaleBinding
import com.shopkeeper.mobileshop.ui.inventory.ProductAdapter
import com.shopkeeper.mobileshop.utils.InvoiceGenerator

import com.shopkeeper.mobileshop.domain.MarginGuard
import com.shopkeeper.mobileshop.domain.DiscountApprovalGuard
import com.shopkeeper.mobileshop.utils.money
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class NewSaleFragment : Fragment() {

    private var _binding: FragmentNewSaleBinding? = null
    private val binding get() = _binding!!
    private lateinit var repository: ShopRepository
    private lateinit var cartAdapter: CartAdapter
    private val cartItems = mutableListOf<SaleItem>()
    private var availableSellers: List<Seller> = emptyList()
    private var selectedSellerId: Long? = null
    private var selectedSellerName: String = "Owner"
    private var selectedCustomerId: Long? = null
    private var availableCustomers: List<Customer> = emptyList()

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentNewSaleBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val db = AppDatabase.getDatabase(requireContext())
        repository = ShopRepository(db)

        setupCart()
        setupListeners()
        setupSellerSelector()
        setupCustomerSelector()

        // Handle item passed from Inventory "Sell at POS"
        val initialProdId = arguments?.getLong("ARG_PRODUCT_ID", 0L) ?: 0L
        if (initialProdId > 0L) {
            viewLifecycleOwner.lifecycleScope.launch {
                val prod = repository.getProduct(initialProdId)
                if (prod != null) {
                    addToCart(prod)
                }
            }
        }
    }

    private fun setupCustomerSelector() {
        binding.actvCustomer.doAfterTextChanged { editable ->
            val text = editable?.toString()?.trim().orEmpty()
            val matched = availableCustomers.find { it.id == selectedCustomerId }
            if (matched == null || (!text.equals(matched.name, ignoreCase = true) && !text.equals("${matched.name} (${matched.phone})", ignoreCase = true))) {
                // User manually typed or edited name: clear stale customerId unless it directly matches an existing customer name
                val directMatch = availableCustomers.find { it.name.equals(text, ignoreCase = true) }
                selectedCustomerId = directMatch?.id
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                repository.allCustomers.collect { list ->
                    availableCustomers = list
                    val names = list.map { "${it.name} (${it.phone})" }
                    val adapter = ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, names)
                    binding.actvCustomer.setAdapter(adapter)

                    binding.actvCustomer.setOnItemClickListener { _, _, position, _ ->
                        if (position in list.indices) {
                            val c = list[position]
                            selectedCustomerId = c.id
                            binding.actvCustomer.setText(c.name, false)
                        }
                    }
                }
            }
        }
    }

    private fun setupSellerSelector() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                repository.activeSellers.collect { sellers ->
                    availableSellers = sellers
                    val sellerNames = if (sellers.isEmpty()) {
                        listOf("Owner")
                    } else {
                        sellers.map { it.name }
                    }
                    val sellerAdapter = ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, sellerNames)
                    binding.actvSeller.setAdapter(sellerAdapter)

                    if (binding.actvSeller.text.isNullOrBlank() && sellerNames.isNotEmpty()) {
                        binding.actvSeller.setText(sellerNames[0], false)
                        selectedSellerName = sellerNames[0]
                        selectedSellerId = sellers.firstOrNull()?.id
                    }

                    binding.actvSeller.setOnItemClickListener { _, _, position, _ ->
                        if (position in sellers.indices) {
                            val sel = sellers[position]
                            selectedSellerId = sel.id
                            selectedSellerName = sel.name
                        } else {
                            selectedSellerId = null
                            selectedSellerName = "Owner"
                        }
                    }
                }
            }
        }
    }

    private fun setupCart() {
        cartAdapter = CartAdapter(
            onQtyChange = { item, newQty ->
                val index = cartItems.indexOfFirst { it.productId == item.productId }
                if (index != -1) {
                    val unit = cartItems[index].unitPrice
                    cartItems[index] = cartItems[index].copy(
                        quantity = newQty,
                        totalPrice = unit * newQty
                    )
                    updateCartUi()
                }
            },
            onRemove = { item ->
                cartItems.removeAll { it.productId == item.productId }
                updateCartUi()
            }
        )
        binding.rvCart.layoutManager = LinearLayoutManager(requireContext())
        binding.rvCart.adapter = cartAdapter
        updateCartUi()
    }

    private fun updateCartUi() {
        cartAdapter.submitList(cartItems.toList())
        val isEmpty = cartItems.isEmpty()
        binding.layoutEmptyCart.visibility = if (isEmpty) View.VISIBLE else View.GONE
        binding.rvCart.visibility = if (isEmpty) View.GONE else View.VISIBLE
        binding.btnCompleteSale.isEnabled = !isEmpty
        recalculateTotals()
    }

    // Register scanner launcher
    private val barcodeLauncher = registerForActivityResult(com.journeyapps.barcodescanner.ScanContract()) { result ->
        if (result.contents != null) {
            handleScannedBarcode(result.contents)
        }
    }

    private fun handleScannedBarcode(barcode: String) {
        // Find product by barcode and add to cart
        viewLifecycleOwner.lifecycleScope.launch {
            val product = repository.getProductByBarcode(barcode)
            if (product != null) {
                addProductToCart(product)
            } else {
                android.widget.Toast.makeText(requireContext(), "Product not found: $barcode", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    private var recalcJob: kotlinx.coroutines.Job? = null

    private fun addProductToCart(product: Product) {
        addToCart(product)
    }

    private fun setupListeners() {
        binding.tilProductSearch.setEndIconOnClickListener {
            barcodeLauncher.launch(com.journeyapps.barcodescanner.ScanOptions().apply {
                setDesiredBarcodeFormats(com.journeyapps.barcodescanner.ScanOptions.ALL_CODE_TYPES)
                setPrompt("Scan a product barcode or QR code")
                setCameraId(0) // Use specific camera of the device
                setBeepEnabled(true)
                setBarcodeImageEnabled(true)
            })
        }
        binding.etProductSearch.setOnClickListener { showProductSearchDialog() }

        binding.etDiscount.doAfterTextChanged { recalculateTotals() }
        binding.etTax.doAfterTextChanged { recalculateTotals() }

        binding.chipGroupPayment.setOnCheckedStateChangeListener { _, checkedIds ->
            if (checkedIds.contains(R.id.chipCredit)) {
                binding.layoutCreditDetails.visibility = View.VISIBLE
                if (binding.etPaidNow.text.isNullOrBlank()) {
                    binding.etPaidNow.setText("0")
                }
            } else {
                binding.layoutCreditDetails.visibility = View.GONE
            }
            recalculateTotals()
        }

        binding.etPaidNow.doAfterTextChanged {
            recalculateTotals()
        }

        binding.btnCompleteSale.setOnClickListener { completeSale() }
    }

    private fun recalculateTotals() {
        recalcJob?.cancel()
        recalcJob = viewLifecycleOwner.lifecycleScope.launch {
            val currentBinding = _binding ?: return@launch
            val subtotal = cartItems.sumOf { it.totalPrice }
            val discount = (currentBinding.etDiscount.text.toString().toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0)
            val tax = (currentBinding.etTax.text.toString().toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0)
            val grandTotal = (subtotal - discount + tax).coerceAtLeast(0.0)

            currentBinding.tvSubtotal.text = subtotal.money()
            currentBinding.tvTotal.text = grandTotal.money()

            val isCredit = currentBinding.chipGroupPayment.checkedChipId == R.id.chipCredit
            if (isCredit) {
                val paidNow = (currentBinding.etPaidNow.text.toString().toDoubleOrNull() ?: 0.0).coerceIn(0.0, grandTotal)
                val due = (grandTotal - paidNow).coerceAtLeast(0.0)
                currentBinding.tvRemainingDue.text = "Remaining Balance (Udhaar): ${due.money()}"
            }

            var totalPurchasePrice = 0.0
            for (item in cartItems.toList()) {
                val product = repository.getProduct(item.productId)
                totalPurchasePrice += (product?.purchasePrice ?: 0.0) * item.quantity
            }
            val b = _binding ?: return@launch
            val marginGuard = MarginGuard()
            val isAcceptable = marginGuard.isMarginAcceptable(grandTotal, totalPurchasePrice, 3.0)
            b.tvMarginWarning.visibility = if (!isAcceptable && totalPurchasePrice > 0) View.VISIBLE else View.GONE
        }
    }

    private fun showProductSearchDialog() {
        val dialogBinding = DialogProductSearchBinding.inflate(layoutInflater)
        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setView(dialogBinding.root)
            .create()

        val searchAdapter = ProductAdapter(
            onItemClick = { product ->
                addToCart(product)
                dialog.dismiss()
            },
            onMoreClick = {}
        )
        dialogBinding.rvDialogProducts.layoutManager = LinearLayoutManager(requireContext())
        dialogBinding.rvDialogProducts.adapter = searchAdapter

        viewLifecycleOwner.lifecycleScope.launch {
            val list = repository.allProducts.first()
            searchAdapter.submitList(list)

            dialogBinding.etDialogSearch.doAfterTextChanged { text ->
                val q = text?.toString().orEmpty()
                searchAdapter.submitList(
                    if (q.isBlank()) list else list.filter {
                        it.name.contains(q, true) || it.brand.contains(q, true) || it.imei.contains(q, true)
                    }
                )
            }
        }

        dialog.show()
    }

    private fun addToCart(product: Product) {
        val existingIndex = cartItems.indexOfFirst { it.productId == product.id }
        if (existingIndex != -1) {
            val cur = cartItems[existingIndex]
            cartItems[existingIndex] = cur.copy(
                quantity = cur.quantity + 1,
                totalPrice = cur.unitPrice * (cur.quantity + 1)
            )
        } else {
            cartItems.add(
                SaleItem(
                    saleId = 0,
                    productId = product.id,
                    productName = product.name,
                    quantity = 1,
                    unitPrice = product.sellingPrice,
                    totalPrice = product.sellingPrice,
                    imei = product.imei
                )
            )
        }
        updateCartUi()
    }

    private fun completeSale(ownerDiscountApproved: Boolean = false) {
        if (cartItems.isEmpty()) {
            Toast.makeText(requireContext(), "Please add at least one product", Toast.LENGTH_SHORT).show()
            return
        }

        val custName = binding.actvCustomer.text?.toString()?.trim().orEmpty().ifEmpty { "Walk-in Customer" }
        val subtotal = cartItems.sumOf { it.totalPrice }
        val rawDiscount = binding.etDiscount.text.toString().toDoubleOrNull() ?: 0.0
        val rawTax = binding.etTax.text.toString().toDoubleOrNull() ?: 0.0
        if (rawDiscount < 0.0 || rawTax < 0.0) {
            Toast.makeText(requireContext(), "Discount and tax cannot be negative.", Toast.LENGTH_SHORT).show()
            return
        }
        if (rawDiscount > subtotal) {
            Toast.makeText(requireContext(), "Discount cannot exceed subtotal.", Toast.LENGTH_SHORT).show()
            return
        }
        val discount = rawDiscount
        val tax = rawTax
        val grandTotal = (subtotal - discount + tax).coerceAtLeast(0.0)

        val discountApprovalGuard = DiscountApprovalGuard()
        if (!ownerDiscountApproved && discountApprovalGuard.requiresOwnerApproval(discount, subtotal, 15.0)) {
            val mode = com.shopkeeper.mobileshop.utils.AppPreferences.getActiveMode(requireContext())
            val isOwner = mode == com.shopkeeper.mobileshop.utils.AppMode.SHOP_OWNER ||
                mode == com.shopkeeper.mobileshop.utils.AppMode.OWNER
            if (isOwner) {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle("Confirm High Discount")
                    .setMessage("This discount exceeds 15% of the subtotal. Proceed as Shop Owner?")
                    .setPositiveButton("Approve & Complete") { _, _ -> completeSale(ownerDiscountApproved = true) }
                    .setNegativeButton("Cancel", null)
                    .show()
            } else {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle("Owner Approval Required")
                    .setMessage("This discount exceeds the 15% maximum threshold. Please have the owner approve this transaction.")
                    .setPositiveButton("OK", null)
                    .show()
            }
            return
        }
        val method = when (binding.chipGroupPayment.checkedChipId) {
            R.id.chipJazzCash -> PaymentMethod.JAZZCASH
            R.id.chipEasypaisa -> PaymentMethod.EASYPAISA
            R.id.chipCard -> PaymentMethod.CARD
            R.id.chipUpi -> PaymentMethod.BANK_TRANSFER
            R.id.chipCredit -> PaymentMethod.CREDIT
            else -> PaymentMethod.CASH
        }

        val isCredit = method == PaymentMethod.CREDIT
        val paidNow = if (isCredit) {
            (binding.etPaidNow.text.toString().toDoubleOrNull() ?: 0.0).coerceIn(0.0, grandTotal)
        } else {
            grandTotal
        }
        val remainingDue = (grandTotal - paidNow).coerceAtLeast(0.0)

        if (isCredit && remainingDue > 0.0 && (custName.isEmpty() || custName.equals("Walk-in Customer", ignoreCase = true))) {
            Toast.makeText(requireContext(), "Customer name is required for Credit / Udhaar sales!", Toast.LENGTH_LONG).show()
            binding.actvCustomer.requestFocus()
            return
        }

        val status = when {
            remainingDue <= 0.0 -> PaymentStatus.PAID
            paidNow > 0.0 -> PaymentStatus.PARTIAL
            else -> PaymentStatus.PENDING
        }

        val sellerNameInput = binding.actvSeller.text?.toString()?.trim().orEmpty().ifEmpty { selectedSellerName }

        viewLifecycleOwner.lifecycleScope.launch {
            var custId = selectedCustomerId
            if (custId == null && custName != "Walk-in Customer") {
                val existing = repository.searchCustomers(custName).first().find { it.name.equals(custName, true) }
                custId = existing?.id ?: repository.insertCustomer(Customer(name = custName, phone = ""))
            }

            val sale = Sale(
                customerId = custId,
                customerName = custName,
                totalAmount = subtotal,
                discount = discount,
                taxAmount = tax,
                finalAmount = grandTotal,
                paymentMethod = method,
                paymentStatus = status,
                sellerId = selectedSellerId,
                sellerName = sellerNameInput
            )

            val saleId: Long
            try {
                saleId = repository.insertSale(sale, cartItems)
            } catch (e: Exception) {
                Toast.makeText(requireContext(), "Sale failed: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
                return@launch
            }
            val createdSale = sale.copy(id = saleId)
            val finalItems = cartItems.toList()

            // If there was an upfront payment in a credit transaction, record the payment
            if (isCredit && paidNow > 0.0) {
                repository.recordPayment(
                    Payment(
                        saleId = saleId,
                        customerId = custId,
                        amount = paidNow,
                        paymentMethod = PaymentMethod.CASH,
                        paymentType = PaymentType.RECEIVED,
                        notes = "Initial payment at POS"
                    )
                )
            }

            MaterialAlertDialogBuilder(requireContext())
                .setTitle("Sale Recorded • ${createdSale.invoiceNumber}")
                .setMessage("Total: ${grandTotal.money()} • Paid: ${paidNow.money()} • Due: ${remainingDue.money()}\nCustomer: $custName\n\nWould you like to print a thermal receipt or share invoice?")
                .setPositiveButton("🖨️ Thermal Receipt") { _, _ ->
                    com.shopkeeper.mobileshop.utils.ThermalPrintHelper.showSaleReceiptDialog(requireContext(), createdSale, finalItems)
                    findNavController().popBackStack()
                }
                .setNeutralButton("PDF Invoice") { _, _ ->
                    val file = InvoiceGenerator.generate(requireContext(), createdSale, finalItems)
                    val uri = FileProvider.getUriForFile(requireContext(), "${requireContext().packageName}.fileprovider", file)
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "application/pdf"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(intent, "Share Invoice PDF"))
                    findNavController().popBackStack()
                }
                .setNegativeButton("Done") { _, _ ->
                    findNavController().popBackStack()
                }
                .setCancelable(false)
                .show()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
// Block B: UI Wiring complete
