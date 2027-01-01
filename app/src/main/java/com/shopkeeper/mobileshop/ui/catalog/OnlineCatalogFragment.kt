package com.shopkeeper.mobileshop.ui.catalog

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.shopkeeper.mobileshop.data.catalog.OnlineCatalogRepository
import com.shopkeeper.mobileshop.data.catalog.OnlinePhoneModel
import com.shopkeeper.mobileshop.data.db.AppDatabase
import com.shopkeeper.mobileshop.data.db.entity.Product
import com.shopkeeper.mobileshop.data.db.entity.ProductCategory
import com.shopkeeper.mobileshop.data.repository.ShopRepository
import com.shopkeeper.mobileshop.databinding.DialogProductBinding
import com.shopkeeper.mobileshop.databinding.FragmentOnlineCatalogBinding
import com.shopkeeper.mobileshop.utils.ExportManager
import kotlinx.coroutines.launch

class OnlineCatalogFragment : Fragment() {

    private var _binding: FragmentOnlineCatalogBinding? = null
    private val binding get() = _binding!!
    private lateinit var repository: ShopRepository
    private lateinit var adapter: OnlineCatalogAdapter
    private var selectedBrand: String = "All"
    private var searchQuery: String = ""

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentOnlineCatalogBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val db = AppDatabase.getDatabase(requireContext())
        repository = ShopRepository(db)

        adapter = OnlineCatalogAdapter(
            onModelClick = { model -> showModelDetailsDialog(model) },
            onAddToStockClick = { model -> showAddToStockDialog(model) },
            onShareSpecsClick = { model ->
                ExportManager.shareWhatsApp(
                    requireContext(),
                    "",
                    model.toShareableSpecs()
                )
            }
        )

        binding.rvOnlineModels.layoutManager = LinearLayoutManager(requireContext())
        binding.rvOnlineModels.adapter = adapter

        setupBrandChips()

        binding.etCatalogSearch.doAfterTextChanged { text ->
            searchQuery = text?.toString().orEmpty()
            updateList()
        }

        updateList()
    }

    private fun setupBrandChips() {
        val group = _binding?.chipGroupBrands ?: return
        group.setOnCheckedStateChangeListener(null)
        group.removeAllViews()
        val brands = OnlineCatalogRepository.getBrands()

        brands.forEachIndexed { index, brand ->
            val chip = Chip(requireContext()).apply {
                id = View.generateViewId()
                text = brand
                isCheckable = true
                isChecked = brand.equals(selectedBrand, ignoreCase = true) || (selectedBrand == "All" && index == 0)
            }
            group.addView(chip)
        }

        group.setOnCheckedStateChangeListener { chipGroup, checkedIds ->
            val checkedId = checkedIds.firstOrNull() ?: return@setOnCheckedStateChangeListener
            val checkedChip = chipGroup.findViewById<Chip>(checkedId) ?: return@setOnCheckedStateChangeListener
            selectedBrand = checkedChip.text?.toString().orEmpty().ifBlank { "All" }
            updateList()
        }
    }

    private fun updateList() {
        val b = _binding ?: return
        val filtered = OnlineCatalogRepository.filter(selectedBrand, searchQuery)
        adapter.submitList(filtered) {
            _binding?.rvOnlineModels?.scrollToPosition(0)
        }
        b.layoutEmpty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        b.rvOnlineModels.visibility = if (filtered.isEmpty()) View.GONE else View.VISIBLE
        b.tvCatalogCount.text = if (selectedBrand == "All") {
            "${filtered.size} phone models ready to import • Tap any phone to view specs or add to stock"
        } else {
            "${filtered.size} $selectedBrand models • Tap any phone to view specs or add to stock"
        }
    }

    private fun showModelDetailsDialog(model: OnlinePhoneModel) {
        val ctx = context ?: return
        val details = buildString {
            appendLine("Brand: ${model.brand}")
            appendLine("Model: ${model.modelName}")
            appendLine()
            appendLine("Highlights:\n${model.specs}")
            appendLine()
            appendLine("Display:\n${model.display}")
            appendLine()
            appendLine("RAM: ${model.ramOptions}")
            appendLine("Storage: ${model.storageOptions}")
            appendLine()
            appendLine("Camera:\n${model.camera}")
            appendLine()
            appendLine("Battery:\n${model.battery}")
            appendLine()
            appendLine("Colors: ${model.colors}")
            appendLine()
            append("Status: Reference catalog (0 local stock, no price set yet)")
        }

        MaterialAlertDialogBuilder(ctx)
            .setTitle(model.fullName)
            .setMessage(details)
            .setPositiveButton("Add to Stock") { _, _ ->
                showAddToStockDialog(model)
            }
            .setNeutralButton("Copy Specs") { _, _ ->
                val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText(model.fullName, model.toShareableSpecs()))
                Toast.makeText(ctx, "Copied ${model.fullName} specs!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Share") { _, _ ->
                ExportManager.shareWhatsApp(ctx, "", model.toShareableSpecs())
            }
            .show()
    }

    private fun showAddToStockDialog(model: OnlinePhoneModel) {
        val dialogBinding = DialogProductBinding.inflate(layoutInflater)
        val categories = ProductCategory.values().map { it.name.replace('_', ' ') }
        val catAdapter = ArrayAdapter(requireContext(), android.R.layout.simple_dropdown_item_1line, categories)
        dialogBinding.actvCategory.setAdapter(catAdapter)

        // Pre-fill model details from the online catalog
        dialogBinding.etName.setText(model.fullName)
        dialogBinding.etBrand.setText(model.brand)
        dialogBinding.etModel.setText(model.modelName)
        dialogBinding.actvCategory.setText(ProductCategory.SMARTPHONE.name.replace('_', ' '), false)
        dialogBinding.etRam.setText(model.ramOptions.substringBefore('/'))
        dialogBinding.etStorage.setText(model.storageOptions.substringBefore('/'))
        dialogBinding.etQuantity.setText("1")
        dialogBinding.etCustomNotes.setText("Imported from Online Catalog: ${model.specs}")

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle("Add '${model.fullName}' to Stock")
            .setView(dialogBinding.root)
            .create()

        dialogBinding.btnCancel.setOnClickListener { dialog.dismiss() }
        dialogBinding.btnSave.setOnClickListener {
            val name = dialogBinding.etName.text.toString().trim()
            val brand = dialogBinding.etBrand.text.toString().trim()
            val modelName = dialogBinding.etModel.text.toString().trim()
            val imei = dialogBinding.etImei.text.toString().trim()
            val buyPrice = dialogBinding.etPurchasePrice.text.toString().toDoubleOrNull() ?: 0.0
            val sellPrice = dialogBinding.etSellingPrice.text.toString().toDoubleOrNull() ?: 0.0
            val qty = dialogBinding.etQuantity.text.toString().toIntOrNull() ?: 1
            val ram = dialogBinding.etRam.text.toString().trim()
            val storage = dialogBinding.etStorage.text.toString().trim()
            val color = dialogBinding.etColor.text.toString().trim()
            val warranty = dialogBinding.etWarranty.text.toString().toIntOrNull() ?: 12
            val notes = dialogBinding.etCustomNotes.text.toString().trim()

            if (name.isEmpty() || brand.isEmpty()) {
                Toast.makeText(requireContext(), "Name & Brand are required", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            if (buyPrice < 0.0 || sellPrice < 0.0 || qty < 0 || warranty < 0) {
                Toast.makeText(requireContext(), "Prices, quantity, and warranty cannot be negative", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val catName = dialogBinding.actvCategory.text?.toString()?.trim()?.replace(' ', '_').orEmpty()
            val selectedCategory = runCatching { ProductCategory.valueOf(catName) }.getOrDefault(ProductCategory.SMARTPHONE)

            val product = Product(
                name = name,
                brand = brand,
                model = modelName,
                category = selectedCategory,
                purchasePrice = buyPrice,
                sellingPrice = sellPrice,
                quantity = qty,
                imei = imei,
                ram = ram,
                storage = storage,
                color = color,
                warrantyMonths = warranty,
                notes = notes
            )

            viewLifecycleOwner.lifecycleScope.launch {
                repository.insertProduct(product)
                dialog.dismiss()
                Toast.makeText(requireContext(), "Added '${product.name}' to shop inventory!", Toast.LENGTH_LONG).show()
            }
        }

        dialog.show()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
