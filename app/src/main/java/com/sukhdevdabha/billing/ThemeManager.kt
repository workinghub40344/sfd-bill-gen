package com.sukhdevdabha.billing

import android.content.Context
import android.graphics.Color
import android.os.SystemClock

data class AppThemeSpec(
    val id: String,
    val name: String,
    val subtitle: String,
    val price: Int,
    val isFree: Boolean,
    val primaryHex: String,
    val primaryDarkHex: String,
    val primaryLightHex: String,
    val accentHex: String,
    val surfaceBgHex: String,
    val badgeTag: String
) {
    val primaryColor: Int get() = Color.parseColor(primaryHex)
    val primaryDarkColor: Int get() = Color.parseColor(primaryDarkHex)
    val primaryLightColor: Int get() = Color.parseColor(primaryLightHex)
    val accentColor: Int get() = Color.parseColor(accentHex)
    val surfaceBgColor: Int get() = Color.parseColor(surfaceBgHex)
}

object ThemeManager {
    private const val PREFS_NAME = "sfd_theme_prefs"
    private const val KEY_ACTIVE_THEME = "active_theme_id"

    // Ephemeral 30-second live preview state (never persisted across process restarts)
    private var previewThemeId: String? = null
    private var previewExpiresElapsedMs: Long = 0L

    val THEMES: List<AppThemeSpec> = listOf(
        AppThemeSpec(
            id = "classic",
            name = "Classic Dhaba Green",
            subtitle = "Saaf Green & Warm Saffron — Default Theme",
            price = 0,
            isFree = true,
            primaryHex = "#1B5E20",
            primaryDarkHex = "#0D3B12",
            primaryLightHex = "#E8F5E9",
            accentHex = "#E65100",
            surfaceBgHex = "#F6F7F9",
            badgeTag = "FREE"
        ),
        AppThemeSpec(
            id = "royal_navy",
            name = "Royal Midnight Navy",
            subtitle = "Sleek Dark Slate & Electric Blue POS Look",
            price = 99,
            isFree = false,
            primaryHex = "#0F172A",
            primaryDarkHex = "#020617",
            primaryLightHex = "#E2E8F0",
            accentHex = "#2563EB",
            surfaceBgHex = "#F1F5F9",
            badgeTag = "PRO"
        ),
        AppThemeSpec(
            id = "tandoori_gold",
            name = "Tandoori Crimson & Gold",
            subtitle = "Shahi Laal & Golden Dhaba Signature Style",
            price = 99,
            isFree = false,
            primaryHex = "#991B1B",
            primaryDarkHex = "#7F1D1D",
            primaryLightHex = "#FEE2E2",
            accentHex = "#D97706",
            surfaceBgHex = "#FFFBEB",
            badgeTag = "POPULAR"
        ),
        AppThemeSpec(
            id = "teal_bistro",
            name = "Modern Teal Bistro",
            subtitle = "Fresh Emerald Teal for Fast Counter Billing",
            price = 99,
            isFree = false,
            primaryHex = "#0F766E",
            primaryDarkHex = "#115E59",
            primaryLightHex = "#CCFBF1",
            accentHex = "#0284C7",
            surfaceBgHex = "#F0FDFA",
            badgeTag = "FRESH"
        ),
        AppThemeSpec(
            id = "espresso_gold",
            name = "Espresso Luxury Gold",
            subtitle = "Premium Cafe Charcoal with Amber Gold",
            price = 149,
            isFree = false,
            primaryHex = "#292524",
            primaryDarkHex = "#1C1917",
            primaryLightHex = "#FEF3C7",
            accentHex = "#B45309",
            surfaceBgHex = "#FAF7F2",
            badgeTag = "VIP"
        )
    )

    fun findById(id: String): AppThemeSpec {
        return THEMES.firstOrNull { it.id == id } ?: THEMES.first()
    }

    fun getSelectedThemeId(context: Context): String {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_ACTIVE_THEME, "classic") ?: "classic"
    }

    fun setSelectedThemeId(context: Context, themeId: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ACTIVE_THEME, findById(themeId).id)
            .apply()
    }

    fun startPreview(themeId: String, durationSeconds: Int = 30) {
        previewThemeId = findById(themeId).id
        previewExpiresElapsedMs = SystemClock.elapsedRealtime() + durationSeconds * 1000L
    }

    fun stopPreview() {
        previewThemeId = null
        previewExpiresElapsedMs = 0L
    }

    fun getPreviewRemainingSec(): Int {
        val id = previewThemeId ?: return 0
        val remainingMs = previewExpiresElapsedMs - SystemClock.elapsedRealtime()
        if (remainingMs <= 0L || id.isBlank()) {
            stopPreview()
            return 0
        }
        return ((remainingMs + 999L) / 1000L).toInt().coerceAtLeast(1)
    }

    fun getActivePreviewTheme(): AppThemeSpec? {
        val rem = getPreviewRemainingSec()
        val id = previewThemeId
        return if (rem > 0 && !id.isNullOrBlank()) findById(id) else null
    }

    fun parseUnlockedSet(rawUnlocked: String): Set<String> {
        val tokens = rawUnlocked.split(",", ";", " ")
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .toMutableSet()
        tokens.add("classic")
        return tokens
    }

    fun isThemeUnlocked(themeId: String, unlockedRaw: String): Boolean {
        val spec = findById(themeId)
        if (spec.isFree) return true
        val tokens = parseUnlockedSet(unlockedRaw)
        return tokens.contains("all") || tokens.contains(spec.id.lowercase())
    }

    fun getActiveTheme(context: Context, unlockedRaw: String): AppThemeSpec {
        getActivePreviewTheme()?.let { return it }
        val savedId = getSelectedThemeId(context)
        return if (isThemeUnlocked(savedId, unlockedRaw)) {
            findById(savedId)
        } else {
            THEMES.first()
        }
    }
}
