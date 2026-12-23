package com.sukhdevdabha.billing

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.TextView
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
import java.util.concurrent.Executors

enum class MainTab {
    BILL,
    SUMMARY,
    BLUETOOTH,
    THEMES,
    PROFILE
}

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
    private var activeTab: MainTab = MainTab.BILL
    private var currentTheme: AppThemeSpec = ThemeManager.THEMES.first()
    private var selectedProfileLang: PrintLangMode = PrintLangMode.HINDI_AND_ENGLISH
    private val previewHandler = Handler(Looper.getMainLooper())
    private val previewTickRunnable = object : Runnable {
        override fun run() {
            val rem = ThemeManager.getPreviewRemainingSec()
            if (rem > 0) {
                updatePreviewBanner(rem)
                previewHandler.postDelayed(this, 1000L)
            } else {
                stopThemePreview(showEndedToast = true)
            }
        }
    }

    private val btPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val allGranted = grants.values.all { it }
        if (allGranted) {
            if (activeTab == MainTab.BLUETOOTH) {
                renderBluetoothTab()
            } else {
                showBluetoothPrinterPicker()
            }
        } else {
            Toast.makeText(
                this,
                "Bluetooth permission zaroori hai printer connect karne ke liye",
                Toast.LENGTH_LONG
            ).show()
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
        setupBottomNavigation()
        setupTabActions()
        setupLockOverlay()

        applyFilters()
        updateCartBar()
        applyActiveTheme(SubscriptionManager.checkOfflineState(this))
        switchTab(MainTab.BILL)
        AppUpdater.checkForUpdateOnLaunch(this)
    }

    override fun onResume() {
        super.onResume()
        if (ThemeManager.getPreviewRemainingSec() > 0) {
            previewHandler.removeCallbacks(previewTickRunnable)
            previewHandler.post(previewTickRunnable)
        } else if (binding.themePreviewBanner.visibility == View.VISIBLE) {
            stopThemePreview(showEndedToast = false)
        }
        checkSubscription()
    }

    override fun onDestroy() {
        previewHandler.removeCallbacks(previewTickRunnable)
        super.onDestroy()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun roundedBg(fillHex: String, strokeHex: String? = null, radiusDp: Int = 12): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(fillHex))
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeHex != null) setStroke(dp(1), Color.parseColor(strokeHex))
        }
    }

    // --- 5-TAB NAVIGATION ---

    private fun setupBottomNavigation() {
        binding.navBill.setOnClickListener { switchTab(MainTab.BILL) }
        binding.navSummary.setOnClickListener { switchTab(MainTab.SUMMARY) }
        binding.navBluetooth.setOnClickListener { switchTab(MainTab.BLUETOOTH) }
        binding.navThemes.setOnClickListener { switchTab(MainTab.THEMES) }
        binding.navProfile.setOnClickListener { switchTab(MainTab.PROFILE) }
    }

    private fun switchTab(tab: MainTab) {
        activeTab = tab
        binding.tabViewBilling.visibility = if (tab == MainTab.BILL) View.VISIBLE else View.GONE
        binding.tabViewSummary.visibility = if (tab == MainTab.SUMMARY) View.VISIBLE else View.GONE
        binding.tabViewBluetooth.visibility = if (tab == MainTab.BLUETOOTH) View.VISIBLE else View.GONE
        binding.tabViewThemes.visibility = if (tab == MainTab.THEMES) View.VISIBLE else View.GONE
        binding.tabViewProfile.visibility = if (tab == MainTab.PROFILE) View.VISIBLE else View.GONE

        binding.searchBoxContainer.visibility = if (tab == MainTab.BILL) View.VISIBLE else View.GONE
        updateCartBar()
        updateNavHighlights()

        when (tab) {
            MainTab.BILL -> Unit
            MainTab.SUMMARY -> renderSummaryTab()
            MainTab.BLUETOOTH -> renderBluetoothTab()
            MainTab.THEMES -> renderThemesTab()
            MainTab.PROFILE -> renderProfileTab(SubscriptionManager.checkOfflineState(this))
        }
    }

    private fun updateNavHighlights() {
        val activeColor = currentTheme.primaryColor
        val inactiveColor = Color.parseColor("#64748B")
        val pairs = listOf(
            Triple(MainTab.BILL, binding.navBill, binding.tvNavBillLabel),
            Triple(MainTab.SUMMARY, binding.navSummary, binding.tvNavSummaryLabel),
            Triple(MainTab.BLUETOOTH, binding.navBluetooth, binding.tvNavBtLabel),
            Triple(MainTab.THEMES, binding.navThemes, binding.tvNavThemesLabel),
            Triple(MainTab.PROFILE, binding.navProfile, binding.tvNavProfileLabel)
        )
        for ((tab, container, label) in pairs) {
            val isSel = tab == activeTab
            label.setTextColor(if (isSel) activeColor else inactiveColor)
            label.setTypeface(null, if (isSel) Typeface.BOLD else Typeface.NORMAL)
            container.setBackgroundColor(if (isSel) currentTheme.primaryLightColor else Color.WHITE)
        }
    }

    private fun applyActiveTheme(state: LicenseState) {
        currentTheme = ThemeManager.getActiveTheme(this, state.unlockedThemes)
        window.statusBarColor = currentTheme.primaryDarkColor
        binding.rootMainLayout.setBackgroundColor(currentTheme.surfaceBgColor)
        binding.topHeaderBar.setBackgroundColor(currentTheme.primaryColor)
        binding.tabCategories.setSelectedTabIndicatorColor(currentTheme.primaryColor)
        binding.tabCategories.setTabTextColors(Color.parseColor("#5F6368"), currentTheme.primaryColor)

        val primaryTint = ColorStateList.valueOf(currentTheme.primaryColor)
        binding.btnPrintBill.backgroundTintList = primaryTint
        binding.btnPrintDayReport.backgroundTintList = primaryTint
        binding.btnBtTestPrint.backgroundTintList = primaryTint
        binding.btnProfUpgrade.backgroundTintList = primaryTint
        binding.btnProfSaveSettings.backgroundTintList = primaryTint
        binding.btnLockPayUpi.backgroundTintList = primaryTint
        binding.btnLoginSubmit.backgroundTintList = primaryTint
        if (::settings.isInitialized) refreshProfileLangPills()
        updateNavHighlights()
    }

    private fun startThemePreview(spec: AppThemeSpec) {
        ThemeManager.startPreview(spec.id, 30)
        applyActiveTheme(SubscriptionManager.checkOfflineState(this))
        if (activeTab == MainTab.THEMES) renderThemesTab()
        previewHandler.removeCallbacks(previewTickRunnable)
        previewHandler.post(previewTickRunnable)
        Toast.makeText(
            this,
            "👁️ '${spec.name}' 30 sec ke liye preview ON hai — saare tabs check karein!",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun stopThemePreview(showEndedToast: Boolean) {
        previewHandler.removeCallbacks(previewTickRunnable)
        ThemeManager.stopPreview()
        binding.themePreviewBanner.visibility = View.GONE
        applyActiveTheme(SubscriptionManager.checkOfflineState(this))
        if (activeTab == MainTab.THEMES) renderThemesTab()
        if (showEndedToast) {
            Toast.makeText(
                this,
                "30s theme preview khatam ho gaya. Pasand aaye toh Themes me Unlock karein!",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun updatePreviewBanner(remainingSec: Int) {
        val spec = ThemeManager.getActivePreviewTheme()
        if (spec == null || remainingSec <= 0) {
            binding.themePreviewBanner.visibility = View.GONE
            return
        }
        binding.themePreviewBanner.visibility = View.VISIBLE
        binding.tvPreviewBannerText.text = "👁️ Preview: ${spec.name} (${remainingSec}s)"
        binding.btnPreviewUnlockNow.text = "Unlock ₹${spec.price}"
    }

    private fun refreshProfileLangPills() {
        val activeColor = currentTheme.primaryColor
        val mutedColor = Color.parseColor("#475569")
        val items = listOf(
            PrintLangMode.HINDI_AND_ENGLISH to binding.tvProfLangBoth,
            PrintLangMode.HINDI_ONLY to binding.tvProfLangHindi,
            PrintLangMode.ENGLISH_ONLY to binding.tvProfLangEnglish
        )
        for ((mode, tv) in items) {
            val isSel = mode == selectedProfileLang
            tv.setTextColor(if (isSel) Color.WHITE else mutedColor)
            tv.background = if (isSel) {
                GradientDrawable().apply {
                    setColor(activeColor)
                    cornerRadius = dp(9).toFloat()
                }
            } else {
                null
            }
        }
    }

    private fun setupTabActions() {
        binding.btnPreviewStop.setOnClickListener {
            stopThemePreview(showEndedToast = false)
        }
        binding.btnPreviewUnlockNow.setOnClickListener {
            val spec = ThemeManager.getActivePreviewTheme() ?: return@setOnClickListener
            showUnlockThemeDialog(spec, SubscriptionManager.checkOfflineState(this))
        }

        // Summary Tab
        binding.btnPrintDayReport.setOnClickListener {
            val summary = SalesTracker.getSummary(this)
            val bmp = EscPosPrinter.renderDayReportBitmap(settings, summary)
            executePrint(bmp) {}
        }
        binding.btnResetTodaySales.setOnClickListener {
            UiDialogs.showActionDialog(
                activity = this,
                icon = "🗑️",
                title = "Reset Today Sales?",
                message = "Kya aap aaj ka sale counter 0 par reset karna chahte hain?",
                primaryText = "Reset Counter",
                primaryColor = Color.parseColor("#DC2626"),
                cancelText = "Cancel"
            ) {
                SalesTracker.resetToday(this)
                renderSummaryTab()
                Toast.makeText(this, "Today sales reset", Toast.LENGTH_SHORT).show()
            }
        }

        // Bluetooth Tab
        binding.btnBtTestPrint.setOnClickListener {
            val sampleItem = allMenuItems.firstOrNull()
                ?: MenuItem(1, "तन्दूरी रोटी", "Tandoori Roti", MenuCategory.ROTI, singlePrice = 8)
            val sampleCart = listOf(CartEntry(sampleItem, PortionType.SINGLE, sampleItem.singlePrice ?: 100, 1))
            val bmp = EscPosPrinter.renderReceiptBitmap(settings, sampleCart, 0, "TEST PRINT")
            executePrint(bmp) {}
        }
        binding.btnBtRefreshList.setOnClickListener {
            if (!hasBtPermissions()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    btPermissionLauncher.launch(
                        arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
                    )
                }
            } else {
                renderBluetoothTab()
                Toast.makeText(this, "Bluetooth list refreshed", Toast.LENGTH_SHORT).show()
            }
        }
        binding.btnBtOpenSettings.setOnClickListener {
            startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
        }

        // Themes Tab
        binding.btnThemesRefresh.setOnClickListener {
            Toast.makeText(this, "Theme unlocks sync ho rahe hain...", Toast.LENGTH_SHORT).show()
            syncSubscriptionInBackground()
        }

        // Profile Tab Language Pills & Actions
        binding.tvProfLangBoth.setOnClickListener {
            selectedProfileLang = PrintLangMode.HINDI_AND_ENGLISH
            refreshProfileLangPills()
        }
        binding.tvProfLangHindi.setOnClickListener {
            selectedProfileLang = PrintLangMode.HINDI_ONLY
            refreshProfileLangPills()
        }
        binding.tvProfLangEnglish.setOnClickListener {
            selectedProfileLang = PrintLangMode.ENGLISH_ONLY
            refreshProfileLangPills()
        }
        binding.btnProfUpgrade.setOnClickListener {
            viewingPlansManually = true
            applyLicenseUi(SubscriptionManager.checkOfflineState(this))
        }
        binding.btnProfRefresh.setOnClickListener {
            Toast.makeText(this, "Account status refresh ho raha hai...", Toast.LENGTH_SHORT).show()
            syncSubscriptionInBackground()
        }
        binding.btnProfLogout.setOnClickListener {
            UiDialogs.showActionDialog(
                activity = this,
                icon = "🚪",
                title = "Switch User / Logout?",
                message = "Isse aap dusri User ID se login kar sakenge.",
                primaryText = "Logout Now",
                primaryColor = Color.parseColor("#DC2626"),
                cancelText = "Cancel"
            ) {
                stopThemePreview(showEndedToast = false)
                viewingPlansManually = false
                SubscriptionManager.logout(this)
                applyLicenseUi(SubscriptionManager.checkOfflineState(this))
            }
        }
        binding.btnProfSaveSettings.setOnClickListener {
            settings = settings.copy(
                shopName = binding.etProfShopName.text.toString().ifBlank { "Sukhdev Dabha" },
                address = binding.etProfShopAddress.text.toString(),
                phone = binding.etProfShopPhone.text.toString(),
                footerNote = binding.etProfFooterNote.text.toString(),
                printLangMode = selectedProfileLang
            )
            MenuRepository.saveSettings(this, settings)
            binding.tvShopTitle.text = settings.shopName
            renderProfileTab(SubscriptionManager.checkOfflineState(this))
            Toast.makeText(this, "Shop Settings Saved!", Toast.LENGTH_SHORT).show()
        }
        binding.btnProfCheckUpdate.setOnClickListener {
            AppUpdater.checkForUpdateManual(this)
        }
        binding.btnProfResetMenu.setOnClickListener {
            UiDialogs.showActionDialog(
                activity = this,
                icon = "⚠️",
                title = "Reset Full Menu?",
                message = "Kya aap saare 97 menu items default rates par reset karna chahte hain?",
                primaryText = "Reset Menu",
                primaryColor = Color.parseColor("#DC2626"),
                cancelText = "Cancel"
            ) {
                allMenuItems = MenuRepository.resetMenuToDefault(this)
                applyFilters()
                Toast.makeText(this, "Menu reset ho gaya", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // --- SUMMARY TAB RENDER ---

    private fun renderSummaryTab() {
        val summary = SalesTracker.getSummary(this)
        binding.tvSummaryDate.text = summary.date
        binding.tvSummaryTotalAmt.text = "₹${summary.totalAmount}"
        binding.tvSummaryBillsCount.text = summary.billsCount.toString()
        binding.tvSummaryItemsCount.text = summary.itemsQty.toString()

        if (summary.prevDate.isNotBlank()) {
            binding.tvSummaryPrevDay.visibility = View.VISIBLE
            binding.tvSummaryPrevDay.text =
                "Kal (${summary.prevDate}): ${summary.prevBills} Bills  •  ₹${summary.prevAmount}"
        } else {
            binding.tvSummaryPrevDay.visibility = View.GONE
        }

        binding.llSummaryBillsList.removeAllViews()
        if (summary.logs.isEmpty()) {
            binding.llSummaryBillsList.addView(TextView(this).apply {
                text = "Aaj abhi tak koi bill print nahi hua hai."
                setTextColor(Color.parseColor("#64748B"))
                textSize = 13f
                gravity = Gravity.CENTER
                background = roundedBg("#FFFFFF", "#E2E8F0", 12)
                setPadding(dp(16), dp(24), dp(16), dp(24))
            })
            return
        }

        for (entry in summary.logs.asReversed()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedBg("#FFFFFF", "#E2E8F0", 12)
                setPadding(dp(14), dp(12), dp(12), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }

            val leftCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
            }
            leftCol.addView(TextView(this).apply {
                text = "Bill #${entry.billNo}  •  ${entry.time}"
                setTextColor(Color.parseColor("#0F172A"))
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
            })
            val detailText = buildString {
                append("${entry.qty} items")
                if (entry.preview.isNotBlank()) append(" — ${entry.preview}")
                if (entry.tableNote.isNotBlank()) append(" [${entry.tableNote}]")
            }
            leftCol.addView(TextView(this).apply {
                text = detailText
                setTextColor(Color.parseColor("#64748B"))
                textSize = 12f
                setPadding(0, dp(2), 0, 0)
            })
            row.addView(leftCol)

            val rightCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END
            }
            rightCol.addView(TextView(this).apply {
                text = "₹${entry.total}"
                setTextColor(currentTheme.primaryColor)
                textSize = 16f
                setTypeface(null, Typeface.BOLD)
            })
            if (entry.items.isNotEmpty()) {
                rightCol.addView(TextView(this).apply {
                    text = "Reprint"
                    setTextColor(currentTheme.primaryColor)
                    textSize = 11f
                    setTypeface(null, Typeface.BOLD)
                    background = roundedBg(currentTheme.primaryLightHex, null, 8)
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(4) }
                    setOnClickListener {
                        showBillPreviewDialog(
                            items = entry.items,
                            billNumber = entry.billNo,
                            tableNote = entry.tableNote,
                            isReprint = true
                        )
                    }
                })
            }
            row.addView(rightCol)
            binding.llSummaryBillsList.addView(row)
        }
    }

    // --- BLUETOOTH TAB RENDER ---

    @SuppressLint("MissingPermission")
    private fun renderBluetoothTab() {
        val hasSaved = settings.savedPrinterAddress.isNotBlank()
        if (hasSaved) {
            binding.tvBtStatusTitle.text = "🟢 ${settings.savedPrinterName.ifBlank { "Thermal Printer" }}"
            binding.tvBtStatusSub.text = "Saved Address: ${settings.savedPrinterAddress}\nPrinting ke liye ready hai."
        } else {
            binding.tvBtStatusTitle.text = "🔴 Koi Printer Select Nahi Hai"
            binding.tvBtStatusSub.text = "Neeche list me se apna paired printer choose karein."
        }

        binding.llBtPairedList.removeAllViews()
        if (!hasBtPermissions()) {
            val permBtn = UiDialogs.makePillButton(
                activity = this,
                text = "Bluetooth Permission Allow Karein",
                bgColor = currentTheme.primaryColor
            ).apply {
                setOnClickListener {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        btPermissionLauncher.launch(
                            arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
                        )
                    }
                }
            }
            binding.llBtPairedList.addView(permBtn)
            return
        }

        val adapter = getBluetoothAdapter()
        if (adapter == null) {
            binding.llBtPairedList.addView(TextView(this).apply {
                text = "Is phone me Bluetooth hardware nahi mila."
                setTextColor(Color.parseColor("#B91C1C"))
                setPadding(dp(12), dp(12), dp(12), dp(12))
            })
            return
        }

        if (!adapter.isEnabled) {
            val enableBtn = UiDialogs.makePillButton(
                activity = this,
                text = "Bluetooth ON Karein",
                bgColor = currentTheme.accentColor
            ).apply {
                setOnClickListener {
                    startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                }
            }
            binding.llBtPairedList.addView(enableBtn)
            return
        }

        val paired = adapter.bondedDevices?.toList().orEmpty()
        if (paired.isEmpty()) {
            binding.llBtPairedList.addView(TextView(this).apply {
                text = "Koi paired Bluetooth printer nahi mila. Upar 'Phone Bluetooth Settings Kholein' dabakar printer ko pair karein (PIN: 0000 ya 1234), phir Refresh karein."
                setTextColor(Color.parseColor("#64748B"))
                textSize = 13f
                background = roundedBg("#FFFFFF", "#E2E8F0", 12)
                setPadding(dp(14), dp(16), dp(14), dp(16))
            })
            return
        }

        for (dev in paired) {
            val isSelected = dev.address == settings.savedPrinterAddress
            val itemCard = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedBg(
                    if (isSelected) currentTheme.primaryLightHex else "#FFFFFF",
                    if (isSelected) currentTheme.primaryHex else "#E2E8F0",
                    12
                )
                setPadding(dp(14), dp(14), dp(14), dp(14))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                setOnClickListener {
                    settings = settings.copy(
                        savedPrinterName = dev.name ?: "Thermal Printer",
                        savedPrinterAddress = dev.address
                    )
                    MenuRepository.saveSettings(this@MainActivity, settings)
                    updatePrinterStatusLabel()
                    renderBluetoothTab()
                    Toast.makeText(
                        this@MainActivity,
                        "Selected: ${settings.savedPrinterName}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }

            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(this).apply {
                text = "🖨️ ${dev.name ?: "Bluetooth Device"}"
                setTextColor(Color.parseColor("#0F172A"))
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
            })
            col.addView(TextView(this).apply {
                text = dev.address
                setTextColor(Color.parseColor("#64748B"))
                textSize = 12f
            })
            itemCard.addView(col)

            itemCard.addView(TextView(this).apply {
                text = if (isSelected) "SELECTED ✓" else "Select"
                setTextColor(if (isSelected) currentTheme.primaryColor else Color.parseColor("#475569"))
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
            })
            binding.llBtPairedList.addView(itemCard)
        }
    }

    // --- THEMES TAB RENDER ---

    private fun renderThemesTab() {
        val state = SubscriptionManager.checkOfflineState(this)
        val previewActive = ThemeManager.getActivePreviewTheme()
        val previewRem = ThemeManager.getPreviewRemainingSec()
        val savedActiveId = if (ThemeManager.isThemeUnlocked(ThemeManager.getSelectedThemeId(this), state.unlockedThemes)) {
            ThemeManager.getSelectedThemeId(this)
        } else {
            "classic"
        }
        binding.llThemesList.removeAllViews()

        for (spec in ThemeManager.THEMES) {
            val isUnlocked = ThemeManager.isThemeUnlocked(spec.id, state.unlockedThemes)
            val isPreviewingThis = previewActive?.id == spec.id && previewRem > 0
            val isActive = (previewActive == null && spec.id == savedActiveId)

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedBg(
                    "#FFFFFF",
                    when {
                        isPreviewingThis -> spec.accentHex
                        isActive -> spec.primaryHex
                        else -> "#E2E8F0"
                    },
                    16
                )
                setPadding(dp(16), dp(16), dp(16), dp(16))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
            }

            // Color swatch strip
            val swatchRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            fun swatchDot(hex: String) = View(this).apply {
                background = roundedBg(hex, "#CBD5E1", 6)
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(20)).apply { rightMargin = dp(6) }
            }
            swatchRow.addView(swatchDot(spec.primaryHex))
            swatchRow.addView(swatchDot(spec.accentHex))
            swatchRow.addView(swatchDot(spec.surfaceBgHex))

            val spacer = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
            }
            swatchRow.addView(spacer)

            val pillText = when {
                isPreviewingThis -> "👁️ PREVIEW (${previewRem}s)"
                isActive -> "ACTIVE ✓"
                spec.isFree -> "FREE"
                isUnlocked -> "UNLOCKED ✓"
                else -> "🔒 ₹${spec.price}"
            }
            val pillBg = when {
                isPreviewingThis -> "#DBEAFE"
                isActive || isUnlocked -> "#DCFCE7"
                spec.isFree -> "#DBEAFE"
                else -> "#FEF3C7"
            }
            val pillFg = when {
                isPreviewingThis -> "#1D4ED8"
                isActive || isUnlocked -> "#166534"
                spec.isFree -> "#1D4ED8"
                else -> "#92400E"
            }
            swatchRow.addView(TextView(this).apply {
                text = pillText
                setTextColor(Color.parseColor(pillFg))
                textSize = 11f
                setTypeface(null, Typeface.BOLD)
                background = roundedBg(pillBg, null, 50)
                setPadding(dp(10), dp(4), dp(10), dp(4))
            })
            card.addView(swatchRow)

            card.addView(TextView(this).apply {
                text = spec.name
                setTextColor(Color.parseColor("#0F172A"))
                textSize = 16f
                setTypeface(null, Typeface.BOLD)
                setPadding(0, dp(10), 0, dp(2))
            })
            card.addView(TextView(this).apply {
                text = spec.subtitle
                setTextColor(Color.parseColor("#64748B"))
                textSize = 12f
                setPadding(0, 0, 0, dp(12))
            })

            if (isUnlocked) {
                val btn = UiDialogs.makePillButton(
                    activity = this,
                    text = if (isActive) "Applied ✓" else "Apply Theme",
                    bgColor = if (isActive) Color.parseColor("#DCFCE7") else spec.primaryColor,
                    textColor = if (isActive) Color.parseColor("#166534") else Color.WHITE,
                    heightDp = 46
                ).apply {
                    isEnabled = !isActive
                    setOnClickListener {
                        stopThemePreview(showEndedToast = false)
                        ThemeManager.setSelectedThemeId(this@MainActivity, spec.id)
                        applyActiveTheme(SubscriptionManager.checkOfflineState(this@MainActivity))
                        renderThemesTab()
                        Toast.makeText(this@MainActivity, "${spec.name} applied!", Toast.LENGTH_SHORT).show()
                    }
                }
                card.addView(btn)
            } else {
                // Two sleek pill buttons: Try 30s + Unlock Pay
                val btnRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                }
                val btnTry = UiDialogs.makePillButton(
                    activity = this,
                    text = if (isPreviewingThis) "⏹ Stop Preview" else "👁️ Try 30s",
                    bgColor = if (isPreviewingThis) Color.parseColor("#FEE2E2") else spec.primaryLightColor,
                    textColor = if (isPreviewingThis) Color.parseColor("#B91C1C") else spec.primaryColor,
                    strokeColor = if (isPreviewingThis) Color.parseColor("#FCA5A5") else spec.primaryColor,
                    heightDp = 46
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(46), 0.95f).apply { marginEnd = dp(8) }
                    setOnClickListener {
                        if (isPreviewingThis) {
                            stopThemePreview(showEndedToast = false)
                        } else {
                            startThemePreview(spec)
                        }
                    }
                }
                val btnUnlock = UiDialogs.makePillButton(
                    activity = this,
                    text = "🔒 Unlock ₹${spec.price}",
                    bgColor = spec.accentColor,
                    textColor = Color.WHITE,
                    heightDp = 46
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(46), 1.2f)
                    setOnClickListener {
                        showUnlockThemeDialog(spec, state)
                    }
                }
                btnRow.addView(btnTry)
                btnRow.addView(btnUnlock)
                card.addView(btnRow)
            }
            binding.llThemesList.addView(card)
        }
    }

    private fun showUnlockThemeDialog(spec: AppThemeSpec, state: LicenseState) {
        UiDialogs.showActionDialog(
            activity = this,
            icon = "🎨",
            title = spec.name,
            message = "${spec.subtitle}\n\nIs premium theme ko lifetime unlock karne ka charge sirf ₹${spec.price} hai.\n\nPehle 'Try 30s' se check karein ya niche button se payment karke WhatsApp par batayein.",
            primaryText = "💳 Pay Now ₹${spec.price}",
            primaryColor = spec.primaryColor,
            secondaryText = "💬 WhatsApp Admin",
            secondaryColor = Color.parseColor("#128C7E"),
            cancelText = "Close",
            onSecondary = {
                openWhatsApp(
                    state.whatsapp,
                    "Hello Admin, mujhe SFD Bill Gen me '${spec.name}' theme unlock karwana hai (₹${spec.price}).\nUser ID: ${state.userId}"
                )
            },
            onPrimary = {
                launchSilentUpiPay(
                    upiId = state.upiId.ifBlank { SubscriptionManager.DEFAULT_UPI_ID },
                    amount = spec.price,
                    note = "SFD Theme ${spec.id} - ${state.userId}"
                )
            }
        )
    }

    // --- PROFILE TAB RENDER ---

    private fun renderProfileTab(state: LicenseState) {
        val initials = settings.shopName.trim().split(" ")
            .filter { it.isNotBlank() }
            .take(2)
            .joinToString("") { it.first().uppercaseChar().toString() }
            .ifBlank { "SD" }
        binding.tvProfAvatar.text = initials
        binding.tvProfAvatar.setTextColor(currentTheme.primaryColor)

        val isTrial = state.status.equals("trial", true) || state.plan.equals("trial", true)
        if (isTrial) {
            val dLeft = state.daysRemaining.coerceAtLeast(0)
            binding.tvProfBadge.text = "⏳ TRIAL PERIOD • $dLeft DAYS LEFT"
            binding.tvProfBadge.setTextColor(Color.parseColor("#B45309"))
            binding.tvProfBadge.background = roundedBg("#FEF3C7", null, 50)
            binding.tvProfPlanDetails.text =
                "Plan: Free Trial (No payment yet)\nTrial Ends: ${state.expiryDate.ifBlank { "-" }}\nSupport WhatsApp: ${state.whatsapp}"
        } else {
            val allowed = state.isAllowed
            binding.tvProfBadge.text = if (allowed) "● ACTIVE PAID PLAN" else "● EXPIRED / PAUSED"
            binding.tvProfBadge.setTextColor(Color.parseColor(if (allowed) "#166534" else "#B91C1C"))
            binding.tvProfBadge.background = roundedBg(if (allowed) "#DCFCE7" else "#FEE2E2", null, 50)
            val planLabel = state.plan.replaceFirstChar { it.uppercase() }
            binding.tvProfPlanDetails.text =
                "Plan: $planLabel (₹${state.activePrice})\nValid Till: ${state.expiryDate.ifBlank { "-" }} (${state.daysRemaining.coerceAtLeast(0)} days left)\nSupport WhatsApp: ${state.whatsapp}"
        }
        binding.tvProfUserId.text = state.userId.ifBlank { "-" }

        binding.etProfShopName.setText(settings.shopName)
        binding.etProfShopAddress.setText(settings.address)
        binding.etProfShopPhone.setText(settings.phone)
        binding.etProfFooterNote.setText(settings.footerNote)
        selectedProfileLang = settings.printLangMode
        refreshProfileLangPills()

        binding.tvProfAppVersion.text = "v${AppUpdater.getCurrentVersionName(this)}"
    }

    // --- LICENSE & LOCK / LOGIN OVERLAY ---

    private fun launchSilentUpiPay(upiId: String, amount: Int, note: String) {
        val cleanUpi = upiId.ifBlank { SubscriptionManager.DEFAULT_UPI_ID }
        val upiUri = "upi://pay?pa=${android.net.Uri.encode(cleanUpi)}" +
            "&pn=${android.net.Uri.encode("SFD Bill Gen")}" +
            "&tn=${android.net.Uri.encode(note)}" +
            "&am=$amount.00&cu=INR"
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
            UiDialogs.showActionDialog(
                activity = this,
                icon = "🚪",
                title = "Switch User / Logout?",
                message = "Kya aap dusri User ID se login karna chahte hain?",
                primaryText = "Logout Now",
                primaryColor = Color.parseColor("#DC2626"),
                cancelText = "Cancel"
            ) {
                stopThemePreview(showEndedToast = false)
                viewingPlansManually = false
                SubscriptionManager.logout(this)
                applyLicenseUi(SubscriptionManager.checkOfflineState(this))
            }
        }

        binding.btnLockPayUpi.setOnClickListener {
            val state = SubscriptionManager.checkOfflineState(this)
            val chosenPrice = when (selectedPlanName) {
                "quarterly" -> state.quarterlyPrice
                "yearly" -> state.yearlyPrice
                else -> state.monthlyPrice
            }
            launchSilentUpiPay(
                upiId = state.upiId.ifBlank { SubscriptionManager.DEFAULT_UPI_ID },
                amount = chosenPrice,
                note = "SFD ${selectedPlanName.uppercase()} - ${state.userId}"
            )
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
        applyActiveTheme(state)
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

        if (activeTab == MainTab.THEMES) renderThemesTab()
        if (activeTab == MainTab.PROFILE) renderProfileTab(state)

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

    // --- HEADER & BILLING ---

    private fun setupHeader() {
        binding.tvShopTitle.text = settings.shopName.ifBlank { "Sukhdev Dabha" }
        updatePrinterStatusLabel()

        binding.tvPrinterStatus.setOnClickListener {
            switchTab(MainTab.BLUETOOTH)
        }
        binding.tvBroadcastBanner.setOnClickListener {
            it.visibility = View.GONE
        }
        binding.tvExpiryWarningBanner.setOnClickListener {
            viewingPlansManually = true
            applyLicenseUi(SubscriptionManager.checkOfflineState(this))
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
            "🟢 Printer: ${settings.savedPrinterName.ifBlank { settings.savedPrinterAddress }}"
        } else {
            "🔴 Printer: Select Bluetooth"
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
            UiDialogs.showActionDialog(
                activity = this,
                icon = "🧹",
                title = "Clear Current Bill?",
                message = "Current bill ke saare items hata dein?",
                primaryText = "Clear Bill",
                primaryColor = Color.parseColor("#DC2626"),
                cancelText = "Cancel"
            ) {
                cart.clear()
                menuAdapter.notifyDataSetChanged()
                updateCartBar()
            }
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
        binding.tvNavBillLabel.text = if (totalQty > 0) "Bill ($totalQty)" else "Bill"
        binding.bottomBar.visibility = if (activeTab == MainTab.BILL && totalQty > 0) View.VISIBLE else View.GONE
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

        val previewDlg = UiDialogs.wrapModal(this, dBinding.root, true)
        dBinding.btnBillPreviewPrint.backgroundTintList = ColorStateList.valueOf(currentTheme.primaryColor)
        dBinding.btnBillPreviewClose.setOnClickListener { previewDlg.dismiss() }
        dBinding.btnBillPreviewPrint.setOnClickListener {
            val note = dBinding.etTableNote.text.toString()
            val bmp = EscPosPrinter.renderReceiptBitmap(settings, items, billNumber, note)
            previewDlg.dismiss()
            executePrint(bmp) {
                if (!isReprint) {
                    SalesTracker.recordSale(this, billNumber, items, note)
                    lastPrintedItems = items.map { it.copy() }
                    lastPrintedBillNo = MenuRepository.incrementBillNumber(this)
                    lastPrintedNote = note
                    settings = MenuRepository.loadSettings(this)
                    cart.clear()
                    menuAdapter.notifyDataSetChanged()
                    updateCartBar()
                    if (activeTab == MainTab.SUMMARY) renderSummaryTab()
                }
            }
        }
        previewDlg.show()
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
            UiDialogs.showActionDialog(
                activity = this,
                icon = "🖨️",
                title = "Koi Paired Printer Nahi Mila",
                message = "Pehle phone ki Bluetooth Settings me jakar apne thermal printer ko pair karein (PIN aksar 0000 ya 1234 hota hai), phir yahan select karein.",
                primaryText = "Open Bluetooth Settings",
                primaryColor = currentTheme.primaryColor,
                cancelText = "Cancel"
            ) {
                startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
            }
            return
        }

        val choices = paired.map { Triple("🖨️ ${it.name ?: "Printer"} (${it.address})", "#F8FAFC", "#0F172A") }
        UiDialogs.showChoiceDialog(
            activity = this,
            icon = "🖨️",
            title = "Bluetooth Printer Select Karein",
            choices = choices
        ) { which ->
            val dev = paired[which]
            settings = settings.copy(
                savedPrinterName = dev.name ?: "Thermal Printer",
                savedPrinterAddress = dev.address
            )
            MenuRepository.saveSettings(this, settings)
            updatePrinterStatusLabel()
            if (activeTab == MainTab.BLUETOOTH) renderBluetoothTab()
            Toast.makeText(this, "Saved: ${settings.savedPrinterName}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun executePrint(bitmap: Bitmap, onSuccess: () -> Unit) {
        if (settings.savedPrinterAddress.isBlank()) {
            Toast.makeText(this, "Pehle Bluetooth tab me Printer select karein", Toast.LENGTH_LONG).show()
            switchTab(MainTab.BLUETOOTH)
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
                    UiDialogs.showActionDialog(
                        activity = this,
                        icon = "⚠️",
                        title = "Print Error",
                        message = "Printer se connect nahi ho paya:\n${ex.localizedMessage}\n\nCheck karein ki printer ON hai aur paired hai.",
                        primaryText = "Bluetooth Tab Kholein",
                        primaryColor = currentTheme.primaryColor,
                        cancelText = "Close"
                    ) {
                        switchTab(MainTab.BLUETOOTH)
                    }
                }
            }
        }
    }

    private fun showItemOptionsDialog(item: MenuItem) {
        UiDialogs.showChoiceDialog(
            activity = this,
            icon = "🍽️",
            title = "${item.number}. ${item.nameHi}",
            choices = listOf(
                Triple("✏️ Edit Price / Name", "#EFF6FF", "#1D4ED8"),
                Triple("🗑️ Delete Item", "#FEF2F2", "#B91C1C")
            )
        ) { which ->
            if (which == 0) {
                showAddOrEditItemDialog(item)
            } else {
                allMenuItems.removeAll { it.number == item.number }
                MenuRepository.saveMenu(this, allMenuItems)
                applyFilters()
                Toast.makeText(this, "Item deleted", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showAddOrEditItemDialog(existing: MenuItem?) {
        val iBinding = DialogAddEditItemBinding.inflate(layoutInflater)
        val categories = MenuCategory.entries.filter { it != MenuCategory.ALL }
        val catNames = categories.map { "${it.titleHi} (${it.titleEn})" }
        iBinding.spCategory.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, catNames)

        if (existing != null) {
            iBinding.tvItemDialogTitle.text = "✏️ Edit #${existing.number} ${existing.nameHi}"
            iBinding.spCategory.setSelection(categories.indexOf(existing.category).coerceAtLeast(0))
            iBinding.etItemNameHi.setText(existing.nameHi)
            iBinding.etItemNameEn.setText(existing.nameEn)
            existing.halfPrice?.let { iBinding.etHalfPrice.setText(it.toString()) }
            existing.fullPrice?.let { iBinding.etFullPrice.setText(it.toString()) }
            existing.singlePrice?.let { iBinding.etSinglePrice.setText(it.toString()) }
        } else {
            iBinding.tvItemDialogTitle.text = "➕ Add New Menu Item"
        }

        val itemDlg = UiDialogs.wrapModal(this, iBinding.root, true)
        iBinding.btnItemSave.backgroundTintList = ColorStateList.valueOf(currentTheme.primaryColor)
        iBinding.btnItemCancel.setOnClickListener { itemDlg.dismiss() }
        iBinding.btnItemSave.setOnClickListener {
            val nameHi = iBinding.etItemNameHi.text.toString().trim()
            val nameEn = iBinding.etItemNameEn.text.toString().trim().ifBlank { nameHi }
            if (nameHi.isEmpty()) {
                Toast.makeText(this, "Item ka naam daalein", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val cat = categories[iBinding.spCategory.selectedItemPosition]
            val half = iBinding.etHalfPrice.text.toString().toIntOrNull()
            val full = iBinding.etFullPrice.text.toString().toIntOrNull()
            val single = iBinding.etSinglePrice.text.toString().toIntOrNull()

            if (half == null && full == null && single == null) {
                Toast.makeText(this, "Kam se kam ek price daalein", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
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
            itemDlg.dismiss()
            Toast.makeText(this, "Menu updated!", Toast.LENGTH_SHORT).show()
        }
        itemDlg.show()
    }
}
