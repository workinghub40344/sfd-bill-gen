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
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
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
    private var selectedPlanName: String = "monthly"
    private var viewingPlansManually: Boolean = false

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
        fun updatePayButtonLabel(state: LicenseState = SubscriptionManager.checkOfflineState(this)) {
            val price = when (selectedPlanName) {
                "quarterly" -> state.quarterlyPrice
                "yearly" -> state.yearlyPrice
                else -> state.monthlyPrice
            }
            val label = selectedPlanName.replaceFirstChar { it.uppercase() }
            binding.btnLockPayUpi.text = "Pay Now ₹$price ($label)"
        }

        fun refreshPlanCardsSelection() {
            binding.cardPlanMonthly.setBackgroundResource(
                if (selectedPlanName == "monthly") R.drawable.bg_plan_featured else R.drawable.bg_card_elevated
            )
            binding.cardPlanQuarterly.setBackgroundResource(
                if (selectedPlanName == "quarterly") R.drawable.bg_plan_featured else R.drawable.bg_card_elevated
            )
            binding.cardPlanYearly.setBackgroundResource(
                if (selectedPlanName == "yearly") R.drawable.bg_plan_featured else R.drawable.bg_card_elevated
            )
            updatePayButtonLabel()
        }

        binding.cardPlanMonthly.setOnClickListener {
            selectedPlanName = "monthly"
            refreshPlanCardsSelection()
        }
        binding.cardPlanQuarterly.setOnClickListener {
            selectedPlanName = "quarterly"
            refreshPlanCardsSelection()
        }
        binding.cardPlanYearly.setOnClickListener {
            selectedPlanName = "yearly"
            refreshPlanCardsSelection()
        }
        refreshPlanCardsSelection()

        binding.btnLockRetry.setOnClickListener {
            if (viewingPlansManually) {
                viewingPlansManually = false
                applyLicenseUi(SubscriptionManager.checkOfflineState(this))
                return@setOnClickListener
            }
            Toast.makeText(this, "Status check ho raha hai...", Toast.LENGTH_SHORT).show()
            syncSubscriptionInBackground()
        }

        binding.btnLockLogout.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Switch User / Logout?")
                .setMessage("Kya aap dusri User ID se login karna chahte hain?")
                .setPositiveButton("Logout") { _, _ ->
                    viewingPlansManually = false
                    SubscriptionManager.logout(this)
                    applyLicenseUi(SubscriptionManager.checkOfflineState(this))
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        binding.btnLockPayUpi.setOnClickListener {
            val state = SubscriptionManager.checkOfflineState(this)
            val chosenPrice = when (selectedPlanName) {
                "quarterly" -> state.quarterlyPrice
                "yearly" -> state.yearlyPrice
                else -> state.monthlyPrice
            }
            val upiId = state.upiId.ifBlank { SubscriptionManager.DEFAULT_UPI_ID }
            val note = "SFD ${selectedPlanName.uppercase()} - ${state.userId}"
            val upiUri = "upi://pay?pa=${android.net.Uri.encode(upiId)}" +
                "&pn=${android.net.Uri.encode("SFD Bill Gen")}" +
                "&tn=${android.net.Uri.encode(note)}" +
                "&am=$chosenPrice.00&cu=INR"
            val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(upiUri))
            runCatching {
                startActivity(intent)
                Toast.makeText(
                    this,
                    "Payment ke baad WhatsApp par inform karein ya Refresh karein.",
                    Toast.LENGTH_LONG
                ).show()
            }.onFailure {
                Toast.makeText(
                    this,
                    "Koi UPI app nahi mila. WhatsApp par sampark karein.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        binding.btnLockWhatsapp.setOnClickListener {
            val state = SubscriptionManager.checkOfflineState(this)
            val chosenPrice = when (selectedPlanName) {
                "quarterly" -> state.quarterlyPrice
                "yearly" -> state.yearlyPrice
                else -> state.monthlyPrice
            }
            val msg = if (state.lockReason == LockReason.DEVICE_MISMATCH) {
                "Hello Admin, meri User ID '${state.userId}' dusre phone par locked dikha rahi hai. Please reset kar dein."
            } else {
                "Hello Admin, SFD Bill Gen activate karna hai.\nUser ID: ${state.userId}\nPlan: ${selectedPlanName.uppercase()} (₹$chosenPrice)"
            }
            openWhatsApp(state.whatsapp, msg)
        }

        // Login overlay wiring
        binding.btnLoginSubmit.setOnClickListener {
            val uid = binding.etLoginUserId.text.toString().trim()
            val pwd = binding.etLoginPassword.text.toString().trim()
            binding.tvLoginError.visibility = View.GONE
            if (uid.isBlank() || pwd.isBlank()) {
                binding.tvLoginError.text = "User ID aur Password dono bharein."
                binding.tvLoginError.visibility = View.VISIBLE
                return@setOnClickListener
            }
            binding.btnLoginSubmit.isEnabled = false
            binding.btnLoginSubmit.text = "Verifying..."
            printExecutor.execute {
                val res = SubscriptionManager.login(this, uid, pwd)
                runOnUiThread {
                    binding.btnLoginSubmit.isEnabled = true
                    binding.btnLoginSubmit.text = "Login"
                    res.onSuccess { state ->
                        binding.etLoginPassword.setText("")
                        viewingPlansManually = false
                        applyLicenseUi(state)
                    }.onFailure { err ->
                        binding.tvLoginError.text = err.message ?: "Login fail ho gaya."
                        binding.tvLoginError.visibility = View.VISIBLE
                    }
                }
            }
        }

        binding.btnLoginWhatsappHelp.setOnClickListener {
            openWhatsApp(
                "8504866930",
                "Hello Admin, mujhe SFD Bill Gen ke liye User ID aur Password chahiye."
            )
        }
    }

    private fun openWhatsApp(whatsappNumber: String, message: String) {
        val wa = whatsappNumber.ifBlank { "8504866930" }
        val url = "https://wa.me/91$wa?text=${android.net.Uri.encode(message)}"
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
        }.onFailure {
            Toast.makeText(this, "WhatsApp: $wa", Toast.LENGTH_LONG).show()
        }
    }

    private fun checkSubscription() {
        val offlineState = SubscriptionManager.checkOfflineState(this)
        applyLicenseUi(offlineState)
        if (offlineState.lockReason != LockReason.NOT_LOGGED_IN) {
            syncSubscriptionInBackground()
        }
    }

    private fun syncSubscriptionInBackground() {
        printExecutor.execute {
            val res = SubscriptionManager.syncFromServer(this)
            runOnUiThread {
                res.onSuccess { state ->
                    applyLicenseUi(state)
                }.onFailure {
                    applyLicenseUi(SubscriptionManager.checkOfflineState(this))
                }
            }
        }
    }

    private fun applyLicenseUi(state: LicenseState) {
        if (state.lockReason == LockReason.NOT_LOGGED_IN) {
            viewingPlansManually = false
            binding.loginOverlay.visibility = View.VISIBLE
            binding.lockOverlay.visibility = View.GONE
            if (state.forcedNotice.isNotBlank()) {
                binding.tvLoginError.text = state.forcedNotice
                binding.tvLoginError.visibility = View.VISIBLE
            }
            return
        }
        binding.loginOverlay.visibility = View.GONE

        if (state.isAllowed && !viewingPlansManually) {
            binding.lockOverlay.visibility = View.GONE
            updateBanners(state)
            return
        }
        binding.tvBroadcastBanner.visibility = View.GONE
        binding.tvExpiryWarningBanner.visibility = View.GONE

        binding.lockOverlay.visibility = View.VISIBLE
        binding.tvLockReason.text = state.reason
        binding.tvLockUserDevice.text = "User ID: ${state.userId}"

        binding.tvPlanMonthlyPrice.text = "₹${state.monthlyPrice}"
        binding.tvPlanQuarterlyPrice.text = "₹${state.quarterlyPrice}"
        binding.tvPlanYearlyPrice.text = "₹${state.yearlyPrice}"

        val qSave = (state.monthlyPrice * 3) - state.quarterlyPrice
        binding.tvPlanQuarterlySub.text = if (qSave > 0) "90 Days • Save ₹$qSave" else "90 Days Validity"
        val ySave = (state.monthlyPrice * 12) - state.yearlyPrice
        binding.tvPlanYearlySub.text = if (ySave > 0) "365 Days • Save ₹$ySave" else "365 Days Unlimited"

        val chosenPrice = when (selectedPlanName) {
            "quarterly" -> state.quarterlyPrice
            "yearly" -> state.yearlyPrice
            else -> state.monthlyPrice
        }
        val label = selectedPlanName.replaceFirstChar { it.uppercase() }
        binding.btnLockPayUpi.text = "Pay Now ₹$chosenPrice ($label)"

        fun styleBadge(text: String, bgHex: String, fgHex: String) {
            binding.tvLockBadge.text = text
            binding.tvLockBadge.setTextColor(Color.parseColor(fgHex))
            binding.tvLockBadge.background = GradientDrawable().apply {
                setColor(Color.parseColor(bgHex))
                cornerRadius = 100f
            }
        }

        if (state.isAllowed && viewingPlansManually) {
            styleBadge("UPGRADE / RENEW PLAN", "#DCFCE7", "#166534")
            binding.tvLockIcon.text = "💎"
            binding.tvLockTitle.text = "Plan Chunein & Pay Karein"
            binding.tvLockReason.text = "Current Status: ${state.reason}"
            binding.plansContainer.visibility = View.VISIBLE
            binding.btnLockPayUpi.visibility = View.VISIBLE
            binding.btnLockWhatsapp.text = "Payment Ke Baad WhatsApp Karein"
            binding.btnLockRetry.text = "Back to Billing"
            return
        }

        binding.btnLockRetry.text = "Refresh Status"
        when (state.lockReason) {
            LockReason.TRIAL_EXPIRED -> {
                styleBadge("TRIAL PERIOD EXPIRED", "#FEF3C7", "#B45309")
                binding.tvLockIcon.text = "⏳"
                binding.tvLockTitle.text = "Free Trial Samapt Ho Gaya"
                binding.plansContainer.visibility = View.VISIBLE
                binding.btnLockPayUpi.visibility = View.VISIBLE
                binding.btnLockWhatsapp.text = "Plan Activate Karne Ke Liye WhatsApp Karein"
            }
            LockReason.SUBSCRIPTION_EXPIRED -> {
                styleBadge("SUBSCRIPTION EXPIRED", "#FEE2E2", "#C62828")
                binding.tvLockIcon.text = "💳"
                binding.tvLockTitle.text = "Subscription Renew Karein"
                binding.plansContainer.visibility = View.VISIBLE
                binding.btnLockPayUpi.visibility = View.VISIBLE
                binding.btnLockWhatsapp.text = "Renew Karne Ke Liye WhatsApp Karein"
            }
            LockReason.ADMIN_BLOCKED -> {
                styleBadge("PAUSED / BLOCKED BY ADMIN", "#FEE2E2", "#C62828")
                binding.tvLockIcon.text = "⛔"
                binding.tvLockTitle.text = "Admin Dwara App Band Hai"
                binding.plansContainer.visibility = View.VISIBLE
                binding.btnLockPayUpi.visibility = View.VISIBLE
                binding.btnLockWhatsapp.text = "Admin Se WhatsApp Par Baat Karein"
            }
            LockReason.DEVICE_MISMATCH -> {
                styleBadge("SINGLE DEVICE LOCK", "#F3E8FF", "#6B21A8")
                binding.tvLockIcon.text = "📱"
                binding.tvLockTitle.text = "Dusre Device Par Login Hai"
                binding.plansContainer.visibility = View.GONE
                binding.btnLockPayUpi.visibility = View.GONE
                binding.btnLockWhatsapp.text = "Device Reset Ke Liye WhatsApp Karein"
            }
            LockReason.DATE_TAMPERED -> {
                styleBadge("DATE / TIME ERROR", "#FEE2E2", "#C62828")
                binding.tvLockIcon.text = "🕒"
                binding.tvLockTitle.text = "Phone Ki Date Galat Hai"
                binding.plansContainer.visibility = View.GONE
                binding.btnLockPayUpi.visibility = View.GONE
                binding.btnLockWhatsapp.text = "Support WhatsApp: ${state.whatsapp}"
            }
            LockReason.OFFLINE_CAP_EXCEEDED -> {
                styleBadge("ONLINE SYNC REQUIRED", "#DBEAFE", "#1D4ED8")
                binding.tvLockIcon.text = "📡"
                binding.tvLockTitle.text = "Internet Sync Zaroori Hai"
                binding.plansContainer.visibility = View.GONE
                binding.btnLockPayUpi.visibility = View.GONE
                binding.btnLockWhatsapp.text = "Support WhatsApp: ${state.whatsapp}"
            }
            else -> {
                styleBadge("VERIFICATION REQUIRED", "#DBEAFE", "#1D4ED8")
                binding.tvLockIcon.text = "🌐"
                binding.tvLockTitle.text = "Internet Verification Zaroori Hai"
                binding.plansContainer.visibility = View.GONE
                binding.btnLockPayUpi.visibility = View.GONE
                binding.btnLockWhatsapp.text = "Support WhatsApp: ${state.whatsapp}"
            }
        }
    }

    private fun updateBanners(state: LicenseState) {
        if (state.broadcastMessage.isNotBlank()) {
            binding.tvBroadcastBanner.text = "📢 ${state.broadcastMessage}"
            binding.tvBroadcastBanner.visibility = View.VISIBLE
        } else {
            binding.tvBroadcastBanner.visibility = View.GONE
        }

        if (state.daysRemaining in 0L..2L) {
            val isTrial = state.status.equals("trial", true) || state.plan.equals("trial", true)
            val whenText = if (state.daysRemaining == 0L) "aaj" else "${state.daysRemaining} din me"
            binding.tvExpiryWarningBanner.text = if (isTrial) {
                "⏳ Free Trial $whenText samapt hoga — Upgrade Karein ›"
            } else {
                "⚠️ Aapka plan $whenText expire hoga — Renew Karein ›"
            }
            binding.tvExpiryWarningBanner.visibility = View.VISIBLE
        } else {
            binding.tvExpiryWarningBanner.visibility = View.GONE
        }
    }

    private fun setupHeader() {
        binding.tvShopTitle.text = settings.shopName.ifBlank { "Sukhdev Dabha" }
        updatePrinterStatusLabel()
        updateDailySalesChip()

        binding.tvPrinterStatus.setOnClickListener {
            ensureBtPermissionsAndPickPrinter()
        }
        binding.tvTodaySaleChip.setOnClickListener {
            showDailyReportDialog()
        }
        binding.tvBroadcastBanner.setOnClickListener {
            it.visibility = View.GONE
        }
        binding.tvExpiryWarningBanner.setOnClickListener {
            viewingPlansManually = true
            applyLicenseUi(SubscriptionManager.checkOfflineState(this))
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
            "Printer: ${settings.savedPrinterName.ifBlank { settings.savedPrinterAddress }}"
        } else {
            "Printer: Select Bluetooth"
        }
    }

    private fun updateDailySalesChip() {
        val summary = SalesTracker.getSummary(this)
        binding.tvTodaySaleChip.text = "📊 Aaj: ${summary.billsCount} • ₹${summary.totalAmount}"
    }

    private fun showDailyReportDialog() {
        val summary = SalesTracker.getSummary(this)
        val recentText = if (summary.logs.isEmpty()) {
            "Aaj abhi tak koi bill print nahi hua hai."
        } else {
            summary.logs.asReversed().take(25).joinToString("\n") {
                "Bill #${it.billNo}  •  ${it.time}  •  ${it.qty} items  •  ₹${it.total}"
            }
        }
        val prevText = if (summary.prevDate.isNotBlank()) {
            "\n\nKal (${summary.prevDate}): ${summary.prevBills} Bills • ₹${summary.prevAmount}"
        } else ""

        val msg = "Date: ${summary.date}\n" +
            "Total Bills: ${summary.billsCount}\n" +
            "Total Items: ${summary.itemsQty}\n" +
            "Today Total Sale: ₹${summary.totalAmount}$prevText\n\n" +
            "Recent Bills:\n$recentText"

        AlertDialog.Builder(this)
            .setTitle("📊 Aaj Ka Sale Report")
            .setMessage(msg)
            .setPositiveButton("Print Day Report") { _, _ ->
                val bmp = EscPosPrinter.renderDayReportBitmap(settings, summary)
                executePrint(bmp) {}
            }
            .setNeutralButton("Reset Today") { _, _ ->
                AlertDialog.Builder(this)
                    .setTitle("Reset Today Sales?")
                    .setMessage("Kya aaj ka sale counter 0 par reset karein?")
                    .setPositiveButton("Reset") { _, _ ->
                        SalesTracker.resetToday(this)
                        updateDailySalesChip()
                        Toast.makeText(this, "Today sales reset", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
            .setNegativeButton("Close", null)
            .show()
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
                        SalesTracker.recordSale(this, billNumber, items)
                        updateDailySalesChip()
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
        val isTrial = licState.status.equals("trial", true) || licState.plan.equals("trial", true)
        if (isTrial) {
            val dLeft = licState.daysRemaining.coerceAtLeast(0)
            sBinding.tvSubBadgeSettings.text = "⏳ TRIAL PERIOD • $dLeft DAYS LEFT"
            sBinding.tvSubBadgeSettings.setTextColor(Color.parseColor("#B45309"))
            sBinding.tvSubStatusSettings.text =
                "User ID: ${licState.userId.ifBlank { "-" }}\nPlan: Free Trial (No payment yet)\nTrial Ends: ${licState.expiryDate.ifBlank { "-" }}\nSupport WhatsApp: ${licState.whatsapp}"
        } else {
            val statusLabel = if (licState.isAllowed) "● ACTIVE PAID PLAN" else "● LOCKED / EXPIRED"
            sBinding.tvSubBadgeSettings.text = statusLabel
            sBinding.tvSubBadgeSettings.setTextColor(
                Color.parseColor(if (licState.isAllowed) "#1B5E20" else "#C62828")
            )
            val planLabel = licState.plan.replaceFirstChar { it.uppercase() }
            val expiryText = licState.expiryDate.ifBlank { "Not Synced" }
            sBinding.tvSubStatusSettings.text =
                "User ID: ${licState.userId.ifBlank { "-" }}\nPlan: $planLabel (₹${licState.activePrice})\nValid Till: $expiryText\nSupport WhatsApp: ${licState.whatsapp}"
        }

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

        val settingsDialog = AlertDialog.Builder(this)
            .setView(sBinding.root)
            .setPositiveButton("Save") { _, _ ->
                settings = collectSettingsFromDialog()
                MenuRepository.saveSettings(this, settings)
                binding.tvShopTitle.text = settings.shopName
                Toast.makeText(this, "Settings Saved", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .create()

        sBinding.btnUpgradeSettings.setOnClickListener {
            settingsDialog.dismiss()
            viewingPlansManually = true
            applyLicenseUi(SubscriptionManager.checkOfflineState(this))
        }

        sBinding.btnDailyReportSettings.setOnClickListener {
            settingsDialog.dismiss()
            showDailyReportDialog()
        }

        sBinding.btnLogoutUser.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Switch User / Logout?")
                .setMessage("Isse aap dusri User ID se login kar sakenge.")
                .setPositiveButton("Logout") { _, _ ->
                    settingsDialog.dismiss()
                    viewingPlansManually = false
                    SubscriptionManager.logout(this)
                    applyLicenseUi(SubscriptionManager.checkOfflineState(this))
                }
                .setNegativeButton("Cancel", null)
                .show()
        }

        settingsDialog.show()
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
