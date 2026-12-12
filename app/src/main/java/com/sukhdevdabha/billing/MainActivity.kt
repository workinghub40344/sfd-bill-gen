package com.sukhdevdabha.billing

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.tabs.TabLayout
import com.sukhdevdabha.billing.databinding.ActivityMainBinding
import com.sukhdevdabha.billing.databinding.DialogAddEditItemBinding
import com.sukhdevdabha.billing.databinding.DialogBillPreviewBinding
import com.sukhdevdabha.billing.databinding.DialogSettingsBinding
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var settings: ShopSettings
    private var allMenuItems: MutableList<MenuItem> = mutableListOf()
    private val cart = linkedMapOf<CartKey, CartEntry>()
    private var selectedCategory: MenuCategory = MenuCategory.ALL
    private var searchQuery: String = ""

    private var lastPrintedItems: List<CartEntry> = emptyList()
    private var lastPrintedBillNo: Int = 0
    private var lastPrintedNote: String = ""

    private val printExecutor = Executors.newSingleThreadExecutor()
    private lateinit var menuAdapter: MenuAdapter

    private val btPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val allGranted = grants.values.all { it }
        if (allGranted) {
            showBluetoothPrinterPicker()
        } else {
            Toast.makeText(this, "Bluetooth permission zaroori hai printer connect karne ke liye", Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        settings = MenuRepository.loadSettings(this)
        allMenuItems = MenuRepository.loadMenu(this)

        setupHeader()
        setupTabs()
        setupRecycler()
        setupSearch()
        setupBottomBar()
        setupLockOverlay()

        applyFilters()
        updateCartBar()
        AppUpdater.checkForUpdateOnLaunch(this)
    }

    override fun onResume() {
        super.onResume()
        checkSubscription()
    }

    private fun setupLockOverlay() {
        binding.btnLockRetry.setOnClickListener {
            Toast.makeText(this, "Checking subscription...", Toast.LENGTH_SHORT).show()
            syncSubscriptionInBackground()
        }
        binding.btnLockWhatsapp.setOnClickListener {
            val state = SubscriptionManager.checkOfflineState(this)
            val wa = state.whatsapp.ifBlank { "8504866930" }
            val msg = "Hello, Sukhdev Dabha Billing app ka subscription renew/activate karna hai."
            val url = "https://wa.me/91$wa?text=${android.net.Uri.encode(msg)}"
            runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
            }.onFailure {
                Toast.makeText(this, "WhatsApp: $wa", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun checkSubscription() {
        val offlineState = SubscriptionManager.checkOfflineState(this)
        applyLicenseUi(offlineState)
        syncSubscriptionInBackground()
    }

    private fun syncSubscriptionInBackground() {
        printExecutor.execute {
            val res = SubscriptionManager.syncFromServer(this)
            runOnUiThread {
                res.onSuccess { state ->
                    applyLicenseUi(state)
                }.onFailure {
                    // Offline: keep offline evaluation
                    applyLicenseUi(SubscriptionManager.checkOfflineState(this))
                }
            }
        }
    }

    private fun applyLicenseUi(state: LicenseState) {
        if (state.isAllowed) {
            binding.lockOverlay.visibility = View.GONE
        } else {
            binding.lockOverlay.visibility = View.VISIBLE
            binding.tvLockReason.text = state.reason
            binding.tvLockWhatsapp.text = "WhatsApp: ${state.whatsapp}"
            if (state.plan.equals("monthly", ignoreCase = true) && state.price > 0) {
                binding.tvPlanMonthly.text = "• Monthly Plan — ₹${state.price} / 30 Days"
            }
        }
    }

    private fun setupHeader() {
        binding.tvShopTitle.text = settings.shopName.ifBlank { "Sukhdev Dabha" }
        updatePrinterStatusLabel()

        binding.tvPrinterStatus.setOnClickListener {
            ensureBtPermissionsAndPickPrinter()
        }
        binding.btnSettings.setOnClickListener {
            showSettingsDialog()
        }
        binding.btnAddItem.setOnClickListener {
            showAddOrEditItemDialog(null)
        }
        binding.btnLastBill.setOnClickListener {
            if (lastPrintedItems.isEmpty()) {
                Toast.makeText(this, "Abhi koi bill print nahi hua hai", Toast.LENGTH_SHORT).show()
            } else {
                showBillPreviewDialog(lastPrintedItems, lastPrintedBillNo, lastPrintedNote, isReprint = true)
            }
        }
    }

    private fun updatePrinterStatusLabel() {
        binding.tvPrinterStatus.text = if (settings.savedPrinterAddress.isNotBlank()) {
            "Printer: ${settings.savedPrinterName.ifBlank { settings.savedPrinterAddress }} (Tap to change)"
        } else {
            "Printer: Tap to Select Bluetooth"
        }
    }

    private fun setupTabs() {
        MenuCategory.entries.forEach { cat ->
            val tab = binding.tabCategories.newTab()
            tab.text = cat.titleHi
            tab.tag = cat
            binding.tabCategories.addTab(tab)
        }
        binding.tabCategories.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) {
                selectedCategory = (tab?.tag as? MenuCategory) ?: MenuCategory.ALL
                applyFilters()
            }
            override fun onTabUnselected(tab: TabLayout.Tab?) {}
            override fun onTabReselected(tab: TabLayout.Tab?) {}
        })
    }

    private fun setupRecycler() {
        menuAdapter = MenuAdapter(
            getQuantity = { num, portion -> cart[CartKey(num, portion)]?.quantity ?: 0 },
            onDelta = { item, portion, unitPrice, delta ->
                updateCartItem(item, portion, unitPrice, delta)
            },
            onLongPress = { item ->
                showItemOptionsDialog(item)
            }
        )
        binding.rvMenu.layoutManager = LinearLayoutManager(this)
        binding.rvMenu.adapter = menuAdapter
    }

    private fun setupSearch() {
        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString()?.trim() ?: ""
                binding.btnClearSearch.visibility = if (searchQuery.isEmpty()) View.GONE else View.VISIBLE
                applyFilters()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        binding.btnClearSearch.setOnClickListener {
            binding.etSearch.setText("")
        }
    }

    private fun setupBottomBar() {
        binding.btnClearCart.setOnClickListener {
            if (cart.isEmpty()) return@setOnClickListener
            AlertDialog.Builder(this)
                .setTitle("Clear Bill?")
                .setMessage("Current bill ke saare items hata dein?")
                .setPositiveButton("Clear") { _, _ ->
                    cart.clear()
                    menuAdapter.notifyDataSetChanged()
                    updateCartBar()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        binding.btnPrintBill.setOnClickListener {
            if (cart.isEmpty()) {
                Toast.makeText(this, "Pehle kam se kam ek item select karein", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            showBillPreviewDialog(
                items = cart.values.toList(),
                billNumber = settings.nextBillNumber,
                tableNote = "",
                isReprint = false
            )
        }
    }

    private fun updateCartItem(item: MenuItem, portion: PortionType, unitPrice: Int, delta: Int) {
        val key = CartKey(item.number, portion)
        val existing = cart[key]
        val newQty = (existing?.quantity ?: 0) + delta
        if (newQty <= 0) {
            cart.remove(key)
        } else {
            if (existing != null) {
                existing.quantity = newQty
            } else {
                cart[key] = CartEntry(item, portion, unitPrice, newQty)
            }
        }
        menuAdapter.notifyDataSetChanged()
        updateCartBar()
    }

    private fun updateCartBar() {
        val totalQty = cart.values.sumOf { it.quantity }
        val totalAmt = cart.values.sumOf { it.lineTotal }
        binding.tvCartSummary.text = "$totalQty Items"
        binding.tvCartTotal.text = "₹$totalAmt"
    }

    private fun applyFilters() {
        val q = searchQuery.lowercase()
        val filtered = allMenuItems.filter { item ->
            val catMatch = selectedCategory == MenuCategory.ALL || item.category == selectedCategory
            val qMatch = q.isEmpty() ||
                item.number.toString() == q ||
                item.nameHi.lowercase().contains(q) ||
                item.nameEn.lowercase().contains(q)
            catMatch && qMatch
        }
        menuAdapter.submitList(filtered)
    }

    private fun showBillPreviewDialog(
        items: List<CartEntry>,
        billNumber: Int,
        tableNote: String,
        isReprint: Boolean
    ) {
        val dBinding = DialogBillPreviewBinding.inflate(layoutInflater)
        dBinding.etTableNote.setText(tableNote)

        fun refreshPreview() {
            val bmp = EscPosPrinter.renderReceiptBitmap(
                settings = settings,
                items = items,
                billNumber = billNumber,
                tableNote = dBinding.etTableNote.text.toString()
            )
            dBinding.ivReceiptPreview.setImageBitmap(bmp)
        }

        refreshPreview()
        dBinding.etTableNote.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                refreshPreview()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        AlertDialog.Builder(this)
            .setView(dBinding.root)
            .setPositiveButton("Print Bill") { _, _ ->
                val note = dBinding.etTableNote.text.toString()
                val bmp = EscPosPrinter.renderReceiptBitmap(settings, items, billNumber, note)
                executePrint(bmp) {
                    if (!isReprint) {
                        lastPrintedItems = items.map { it.copy() }
                        lastPrintedBillNo = MenuRepository.incrementBillNumber(this)
                        lastPrintedNote = note
                        settings = MenuRepository.loadSettings(this)
                        cart.clear()
                        menuAdapter.notifyDataSetChanged()
                        updateCartBar()
                    }
                }
            }
            .setNeutralButton("Close", null)
            .show()
    }

    private fun getBluetoothAdapter(): BluetoothAdapter? {
        val manager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return manager?.adapter
    }

    private fun hasBtPermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun ensureBtPermissionsAndPickPrinter() {
        if (!hasBtPermissions()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                btPermissionLauncher.launch(
                    arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
                )
            }
            return
        }
        showBluetoothPrinterPicker()
    }

    @SuppressLint("MissingPermission")
    private fun showBluetoothPrinterPicker() {
        val adapter = getBluetoothAdapter()
        if (adapter == null) {
            Toast.makeText(this, "Is phone me Bluetooth support nahi hai", Toast.LENGTH_LONG).show()
            return
        }
        if (!adapter.isEnabled) {
            startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            Toast.makeText(this, "Bluetooth ON karke dubara tap karein", Toast.LENGTH_SHORT).show()
            return
        }

        val paired: List<BluetoothDevice> = adapter.bondedDevices?.toList().orEmpty()
        if (paired.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("Koi Paired Printer Nahi Mila")
                .setMessage("Pehle phone ki Bluetooth Settings me jakar apne thermal printer ko pair karein (PIN aksar 0000 ya 1234 hota hai), phir yahan select karein.")
                .setPositiveButton("Open Bluetooth Settings") { _, _ ->
                    startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }

        val labels = paired.map { "${it.name ?: "Printer"}\n${it.address}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Bluetooth Printer Select Karein")
            .setItems(labels) { _, which ->
                val dev = paired[which]
                settings = settings.copy(
                    savedPrinterName = dev.name ?: "Thermal Printer",
                    savedPrinterAddress = dev.address
                )
                MenuRepository.saveSettings(this, settings)
                updatePrinterStatusLabel()
                Toast.makeText(this, "Saved: ${settings.savedPrinterName}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun executePrint(bitmap: Bitmap, onSuccess: () -> Unit) {
        if (settings.savedPrinterAddress.isBlank()) {
            Toast.makeText(this, "Pehle upar tap karke Bluetooth Printer select karein", Toast.LENGTH_LONG).show()
            ensureBtPermissionsAndPickPrinter()
            return
        }
        if (!hasBtPermissions()) {
            ensureBtPermissionsAndPickPrinter()
            return
        }
        val adapter = getBluetoothAdapter()
        if (adapter == null || !adapter.isEnabled) {
            Toast.makeText(this, "Bluetooth ON karein", Toast.LENGTH_SHORT).show()
            return
        }

        Toast.makeText(this, "Printing...", Toast.LENGTH_SHORT).show()
        printExecutor.execute {
            try {
                EscPosPrinter.printBitmapOverBluetooth(adapter, settings.savedPrinterAddress, bitmap)
                runOnUiThread {
                    Toast.makeText(this, "Bill Print Ho Gaya!", Toast.LENGTH_SHORT).show()
                    onSuccess()
                }
            } catch (ex: Exception) {
                runOnUiThread {
                    AlertDialog.Builder(this)
                        .setTitle("Print Error")
                        .setMessage("Printer se connect nahi ho paya:\n${ex.localizedMessage}\n\nCheck karein ki printer ON hai aur paired hai.")
                        .setPositiveButton("Select Printer") { _, _ -> showBluetoothPrinterPicker() }
                        .setNegativeButton("OK", null)
                        .show()
                }
            }
        }
    }

    private fun showSettingsDialog() {
        val sBinding = DialogSettingsBinding.inflate(layoutInflater)
        val licState = SubscriptionManager.checkOfflineState(this)
        val statusLabel = if (licState.isAllowed) "● ACTIVE" else "● LOCKED / EXPIRED"
        val planLabel = licState.plan.replaceFirstChar { it.uppercase() }
        val expiryText = licState.expiryDate.ifBlank { "Not Synced" }
        sBinding.tvSubStatusSettings.text = "$statusLabel • $planLabel (₹${licState.price})\nValid Till: $expiryText\nSupport WhatsApp: ${licState.whatsapp}"

        sBinding.etShopName.setText(settings.shopName)
        sBinding.etShopAddress.setText(settings.address)
        sBinding.etShopPhone.setText(settings.phone)
        sBinding.etFooterNote.setText(settings.footerNote)

        when (settings.printLangMode) {
            PrintLangMode.HINDI_AND_ENGLISH -> sBinding.rbLangBoth.isChecked = true
            PrintLangMode.HINDI_ONLY -> sBinding.rbLangHindi.isChecked = true
            PrintLangMode.ENGLISH_ONLY -> sBinding.rbLangEnglish.isChecked = true
        }

        fun collectSettingsFromDialog(): ShopSettings {
            val lang = when {
                sBinding.rbLangHindi.isChecked -> PrintLangMode.HINDI_ONLY
                sBinding.rbLangEnglish.isChecked -> PrintLangMode.ENGLISH_ONLY
                else -> PrintLangMode.HINDI_AND_ENGLISH
            }
            return settings.copy(
                shopName = sBinding.etShopName.text.toString().ifBlank { "Sukhdev Dabha" },
                address = sBinding.etShopAddress.text.toString(),
                phone = sBinding.etShopPhone.text.toString(),
                footerNote = sBinding.etFooterNote.text.toString(),
                printLangMode = lang
            )
        }

        sBinding.btnTestPrint.setOnClickListener {
            settings = collectSettingsFromDialog()
            MenuRepository.saveSettings(this, settings)
            binding.tvShopTitle.text = settings.shopName

            val sampleItem = allMenuItems.firstOrNull()
                ?: MenuItem(1, "तन्दूरी रोटी", "Tandoori Roti", MenuCategory.ROTI, singlePrice = 8)
            val sampleCart = listOf(CartEntry(sampleItem, PortionType.SINGLE, sampleItem.singlePrice ?: 100, 1))
            val bmp = EscPosPrinter.renderReceiptBitmap(settings, sampleCart, 0, "TEST PRINT")
            executePrint(bmp) {}
        }

        sBinding.btnResetMenu.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Reset Menu?")
                .setMessage("Kya aap saare 97 menu items default par reset karna chahte hain?")
                .setPositiveButton("Reset") { _, _ ->
                    allMenuItems = MenuRepository.resetMenuToDefault(this)
                    applyFilters()
                    Toast.makeText(this, "Menu reset ho gaya", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        AlertDialog.Builder(this)
            .setView(sBinding.root)
            .setPositiveButton("Save") { _, _ ->
                settings = collectSettingsFromDialog()
                MenuRepository.saveSettings(this, settings)
                binding.tvShopTitle.text = settings.shopName
                Toast.makeText(this, "Settings Saved", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showItemOptionsDialog(item: MenuItem) {
        val options = arrayOf("Edit Price / Name", "Delete Item")
        AlertDialog.Builder(this)
            .setTitle("${item.number}. ${item.nameHi}")
            .setItems(options) { _, which ->
                if (which == 0) {
                    showAddOrEditItemDialog(item)
                } else {
                    allMenuItems.removeAll { it.number == item.number }
                    MenuRepository.saveMenu(this, allMenuItems)
                    applyFilters()
                    Toast.makeText(this, "Item deleted", Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun showAddOrEditItemDialog(existing: MenuItem?) {
        val iBinding = DialogAddEditItemBinding.inflate(layoutInflater)
        val categories = MenuCategory.entries.filter { it != MenuCategory.ALL }
        val catNames = categories.map { "${it.titleHi} (${it.titleEn})" }
        iBinding.spCategory.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, catNames)

        if (existing != null) {
            iBinding.tvItemDialogTitle.text = "Edit #${existing.number} ${existing.nameHi}"
            iBinding.spCategory.setSelection(categories.indexOf(existing.category).coerceAtLeast(0))
            iBinding.etItemNameHi.setText(existing.nameHi)
            iBinding.etItemNameEn.setText(existing.nameEn)
            existing.halfPrice?.let { iBinding.etHalfPrice.setText(it.toString()) }
            existing.fullPrice?.let { iBinding.etFullPrice.setText(it.toString()) }
            existing.singlePrice?.let { iBinding.etSinglePrice.setText(it.toString()) }
        } else {
            iBinding.tvItemDialogTitle.text = "Add New Menu Item"
        }

        AlertDialog.Builder(this)
            .setView(iBinding.root)
            .setPositiveButton("Save") { _, _ ->
                val nameHi = iBinding.etItemNameHi.text.toString().trim()
                val nameEn = iBinding.etItemNameEn.text.toString().trim().ifBlank { nameHi }
                if (nameHi.isEmpty()) {
                    Toast.makeText(this, "Item ka naam daalein", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val cat = categories[iBinding.spCategory.selectedItemPosition]
                val half = iBinding.etHalfPrice.text.toString().toIntOrNull()
                val full = iBinding.etFullPrice.text.toString().toIntOrNull()
                val single = iBinding.etSinglePrice.text.toString().toIntOrNull()

                if (half == null && full == null && single == null) {
                    Toast.makeText(this, "Kam se kam ek price daalein", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }

                if (existing != null) {
                    val idx = allMenuItems.indexOfFirst { it.number == existing.number }
                    if (idx >= 0) {
                        allMenuItems[idx] = existing.copy(
                            nameHi = nameHi,
                            nameEn = nameEn,
                            category = cat,
                            halfPrice = if (single == null) half else null,
                            fullPrice = if (single == null) full else null,
                            singlePrice = single
                        )
                    }
                } else {
                    val nextNum = (allMenuItems.maxOfOrNull { it.number } ?: 97) + 1
                    allMenuItems.add(
                        MenuItem(
                            number = nextNum,
                            nameHi = nameHi,
                            nameEn = nameEn,
                            category = cat,
                            halfPrice = if (single == null) half else null,
                            fullPrice = if (single == null) full else null,
                            singlePrice = single
                        )
                    )
                }
                MenuRepository.saveMenu(this, allMenuItems)
                applyFilters()
                Toast.makeText(this, "Menu updated!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
