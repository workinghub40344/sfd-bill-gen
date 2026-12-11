package com.sukhdevdabha.billing

enum class MenuCategory(val titleHi: String, val titleEn: String) {
    ALL("सभी", "All"),
    SABJIYAN("सब्जियाँ", "Sabjiyan"),
    RAITA("दही रायता", "Dahi Raita"),
    ROTI("रोटी नान पराठा", "Roti / Naan"),
    SALAD("सलाद", "Salad"),
    RICE("राइस व पुलाव", "Rice & Pulav")
}

enum class PortionType(val labelHi: String, val labelEn: String) {
    HALF("हाफ", "Half"),
    FULL("फुल", "Full"),
    SINGLE("", "")
}

enum class PrintLangMode {
    HINDI_AND_ENGLISH,
    HINDI_ONLY,
    ENGLISH_ONLY
}

data class MenuItem(
    val number: Int,
    val nameHi: String,
    val nameEn: String,
    val category: MenuCategory,
    val halfPrice: Int? = null,
    val fullPrice: Int? = null,
    val singlePrice: Int? = null,
    val singleLabelHi: String? = null
)

data class CartKey(
    val itemNumber: Int,
    val portion: PortionType
)

data class CartEntry(
    val item: MenuItem,
    val portion: PortionType,
    val unitPrice: Int,
    var quantity: Int
) {
    val lineTotal: Int get() = unitPrice * quantity
}

data class ShopSettings(
    val shopName: String = "Sukhdev Dabha",
    val address: String = "",
    val phone: String = "",
    val footerNote: String = "धन्यवाद! फिर पधारें / Thank You!",
    val printLangMode: PrintLangMode = PrintLangMode.HINDI_AND_ENGLISH,
    val savedPrinterName: String = "",
    val savedPrinterAddress: String = "",
    val nextBillNumber: Int = 1
)
