package com.sukhdevdabha.billing

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object MenuRepository {
    private const val PREFS_NAME = "sukhdev_dabha_prefs"
    private const val KEY_MENU_JSON = "menu_items_json"
    private const val KEY_SHOP_NAME = "shop_name"
    private const val KEY_ADDRESS = "shop_address"
    private const val KEY_PHONE = "shop_phone"
    private const val KEY_FOOTER = "footer_note"
    private const val KEY_PRINT_LANG = "print_lang_mode"
    private const val KEY_PRINTER_NAME = "printer_name"
    private const val KEY_PRINTER_ADDR = "printer_address"
    private const val KEY_NEXT_BILL = "next_bill_number"

    fun loadSettings(context: Context): ShopSettings {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val langStr = prefs.getString(KEY_PRINT_LANG, PrintLangMode.HINDI_AND_ENGLISH.name)
        val langMode = runCatching { PrintLangMode.valueOf(langStr ?: "") }
            .getOrDefault(PrintLangMode.HINDI_AND_ENGLISH)

        return ShopSettings(
            shopName = prefs.getString(KEY_SHOP_NAME, "Sukhdev Dabha") ?: "Sukhdev Dabha",
            address = prefs.getString(KEY_ADDRESS, "") ?: "",
            phone = prefs.getString(KEY_PHONE, "") ?: "",
            footerNote = prefs.getString(KEY_FOOTER, "धन्यवाद! फिर पधारें / Thank You!")
                ?: "धन्यवाद! फिर पधारें / Thank You!",
            printLangMode = langMode,
            savedPrinterName = prefs.getString(KEY_PRINTER_NAME, "") ?: "",
            savedPrinterAddress = prefs.getString(KEY_PRINTER_ADDR, "") ?: "",
            nextBillNumber = prefs.getInt(KEY_NEXT_BILL, 1)
        )
    }

    fun saveSettings(context: Context, settings: ShopSettings) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_SHOP_NAME, settings.shopName)
            .putString(KEY_ADDRESS, settings.address)
            .putString(KEY_PHONE, settings.phone)
            .putString(KEY_FOOTER, settings.footerNote)
            .putString(KEY_PRINT_LANG, settings.printLangMode.name)
            .putString(KEY_PRINTER_NAME, settings.savedPrinterName)
            .putString(KEY_PRINTER_ADDR, settings.savedPrinterAddress)
            .putInt(KEY_NEXT_BILL, settings.nextBillNumber)
            .apply()
    }

    fun incrementBillNumber(context: Context): Int {
        val current = loadSettings(context)
        val next = current.nextBillNumber + 1
        saveSettings(context, current.copy(nextBillNumber = next))
        return current.nextBillNumber
    }

    fun loadMenu(context: Context): MutableList<MenuItem> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_MENU_JSON, null)
        if (!raw.isNullOrBlank()) {
            val parsed = runCatching { decodeMenu(raw) }.getOrNull()
            if (!parsed.isNullOrEmpty()) return parsed.toMutableList()
        }
        return defaultMenuItems().toMutableList()
    }

    fun saveMenu(context: Context, items: List<MenuItem>) {
        val json = encodeMenu(items)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MENU_JSON, json)
            .apply()
    }

    fun resetMenuToDefault(context: Context): MutableList<MenuItem> {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_MENU_JSON)
            .apply()
        return defaultMenuItems().toMutableList()
    }

    private fun encodeMenu(items: List<MenuItem>): String {
        val arr = JSONArray()
        for (item in items) {
            val obj = JSONObject()
            obj.put("number", item.number)
            obj.put("nameHi", item.nameHi)
            obj.put("nameEn", item.nameEn)
            obj.put("category", item.category.name)
            if (item.halfPrice != null) obj.put("halfPrice", item.halfPrice)
            if (item.fullPrice != null) obj.put("fullPrice", item.fullPrice)
            if (item.singlePrice != null) obj.put("singlePrice", item.singlePrice)
            if (item.singleLabelHi != null) obj.put("singleLabelHi", item.singleLabelHi)
            arr.put(obj)
        }
        return arr.toString()
    }

    private fun decodeMenu(raw: String): List<MenuItem> {
        val arr = JSONArray(raw)
        val list = ArrayList<MenuItem>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val cat = MenuCategory.valueOf(obj.getString("category"))
            list.add(
                MenuItem(
                    number = obj.getInt("number"),
                    nameHi = obj.getString("nameHi"),
                    nameEn = obj.getString("nameEn"),
                    category = cat,
                    halfPrice = if (obj.has("halfPrice")) obj.getInt("halfPrice") else null,
                    fullPrice = if (obj.has("fullPrice")) obj.getInt("fullPrice") else null,
                    singlePrice = if (obj.has("singlePrice")) obj.getInt("singlePrice") else null,
                    singleLabelHi = if (obj.has("singleLabelHi")) obj.getString("singleLabelHi") else null
                )
            )
        }
        return list
    }

    fun defaultMenuItems(): List<MenuItem> = listOf(
        // ==================== 1. सब्जियाँ (1 - 56) ====================
        MenuItem(1, "स्पेशल", "Special Sabji", MenuCategory.SABJIYAN, singlePrice = 270),
        MenuItem(2, "कड़ाई पनीर", "Kadai Paneer", MenuCategory.SABJIYAN, halfPrice = 130, fullPrice = 220),
        MenuItem(3, "काजू पनीर", "Kaju Paneer", MenuCategory.SABJIYAN, halfPrice = 140, fullPrice = 230),
        MenuItem(4, "काजू मसाला", "Kaju Masala", MenuCategory.SABJIYAN, halfPrice = 130, fullPrice = 220),
        MenuItem(5, "काजू करी", "Kaju Curry", MenuCategory.SABJIYAN, halfPrice = 150, fullPrice = 240),
        MenuItem(6, "पनीर भुज्जी", "Paneer Bhurji", MenuCategory.SABJIYAN, halfPrice = 160, fullPrice = 250),
        MenuItem(7, "खोया पनीर", "Khoya Paneer", MenuCategory.SABJIYAN, halfPrice = 110, fullPrice = 210),
        MenuItem(8, "शाही पनीर", "Shahi Paneer", MenuCategory.SABJIYAN, halfPrice = 130, fullPrice = 220),
        MenuItem(9, "पनीर प्याज", "Paneer Pyaz", MenuCategory.SABJIYAN, halfPrice = 130, fullPrice = 220),
        MenuItem(10, "मटर पनीर", "Matar Paneer", MenuCategory.SABJIYAN, halfPrice = 100, fullPrice = 180),
        MenuItem(11, "पालक पनीर", "Palak Paneer", MenuCategory.SABJIYAN, halfPrice = 100, fullPrice = 180),
        MenuItem(12, "छोला पनीर", "Chhola Paneer", MenuCategory.SABJIYAN, halfPrice = 100, fullPrice = 180),
        MenuItem(13, "पनीर मसाला", "Paneer Masala", MenuCategory.SABJIYAN, halfPrice = 130, fullPrice = 220),
        MenuItem(14, "मलाई कोफ्ता", "Malai Kofta", MenuCategory.SABJIYAN, halfPrice = 130, fullPrice = 220),
        MenuItem(15, "मलाई मटर", "Malai Matar", MenuCategory.SABJIYAN, halfPrice = 100, fullPrice = 170),
        MenuItem(16, "मलाई प्याज", "Malai Pyaz", MenuCategory.SABJIYAN, halfPrice = 110, fullPrice = 190),
        MenuItem(17, "चना मसाला", "Chana Masala", MenuCategory.SABJIYAN, halfPrice = 100, fullPrice = 170),
        MenuItem(18, "गट्टा मसाला", "Gatta Masala", MenuCategory.SABJIYAN, halfPrice = 100, fullPrice = 170),
        MenuItem(19, "भिंडी मसाला", "Bhindi Masala", MenuCategory.SABJIYAN, halfPrice = 90, fullPrice = 170),
        MenuItem(20, "गोभी मसाला", "Gobhi Masala", MenuCategory.SABJIYAN, halfPrice = 90, fullPrice = 170),
        MenuItem(21, "आलू मसाला", "Aloo Masala", MenuCategory.SABJIYAN, halfPrice = 90, fullPrice = 170),
        MenuItem(22, "मटर मसाला", "Matar Masala", MenuCategory.SABJIYAN, halfPrice = 90, fullPrice = 170),
        MenuItem(23, "टिंडा मसाला", "Tinda Masala", MenuCategory.SABJIYAN, halfPrice = 90, fullPrice = 170),
        MenuItem(24, "पालक मसाला", "Palak Masala", MenuCategory.SABJIYAN, halfPrice = 90, fullPrice = 170),
        MenuItem(25, "टमाटर मसाला", "Tamatar Masala", MenuCategory.SABJIYAN, halfPrice = 90, fullPrice = 170),
        MenuItem(26, "बटर दाल फ्राई", "Butter Dal Fry", MenuCategory.SABJIYAN, halfPrice = 100, fullPrice = 170),
        MenuItem(27, "पनीर बटर मसाला", "Paneer Butter Masala", MenuCategory.SABJIYAN, halfPrice = 130, fullPrice = 230),
        MenuItem(28, "आलू प्याज", "Aloo Pyaz", MenuCategory.SABJIYAN, halfPrice = 90, fullPrice = 170),
        MenuItem(29, "दम आलू", "Dum Aloo", MenuCategory.SABJIYAN, halfPrice = 110, fullPrice = 190),
        MenuItem(30, "लहसुन चटनी", "Lahsun Chutney", MenuCategory.SABJIYAN, halfPrice = 110, fullPrice = 200),
        MenuItem(31, "दाल फ्राई", "Dal Fry", MenuCategory.SABJIYAN, halfPrice = 80, fullPrice = 130),
        MenuItem(32, "दाल मखानी", "Dal Makhani", MenuCategory.SABJIYAN, halfPrice = 100, fullPrice = 180),
        MenuItem(33, "दाल तड़का", "Dal Tadka", MenuCategory.SABJIYAN, halfPrice = 90, fullPrice = 170),
        MenuItem(34, "कढ़ी पकौड़ा", "Kadhi Pakoda", MenuCategory.SABJIYAN, halfPrice = 70, fullPrice = 120),
        MenuItem(35, "दही फ्राई", "Dahi Fry", MenuCategory.SABJIYAN, halfPrice = 80, fullPrice = 130),
        MenuItem(36, "आलू गोभी", "Aloo Gobhi", MenuCategory.SABJIYAN, halfPrice = 80, fullPrice = 130),
        MenuItem(37, "आलू पालक", "Aloo Palak", MenuCategory.SABJIYAN, halfPrice = 80, fullPrice = 130),
        MenuItem(38, "टिंडा फ्राई", "Tinda Fry", MenuCategory.SABJIYAN, halfPrice = 80, fullPrice = 130),
        MenuItem(39, "गाजर मटर", "Gajar Matar", MenuCategory.SABJIYAN, halfPrice = 80, fullPrice = 130),
        MenuItem(40, "बेसन गट्टा", "Besan Gatta", MenuCategory.SABJIYAN, halfPrice = 80, fullPrice = 130),
        MenuItem(41, "भिंडी फ्राई", "Bhindi Fry", MenuCategory.SABJIYAN, halfPrice = 80, fullPrice = 130),
        MenuItem(42, "आलू छोला", "Aloo Chhola", MenuCategory.SABJIYAN, halfPrice = 70, fullPrice = 120),
        MenuItem(43, "आलू मटर", "Aloo Matar", MenuCategory.SABJIYAN, halfPrice = 70, fullPrice = 120),
        MenuItem(44, "टमाटर चटनी", "Tamatar Chutney", MenuCategory.SABJIYAN, halfPrice = 90, fullPrice = 170),
        MenuItem(45, "मिक्स वेज", "Mix Veg", MenuCategory.SABJIYAN, halfPrice = 100, fullPrice = 180),
        MenuItem(46, "पालक टमाटर", "Palak Tamatar", MenuCategory.SABJIYAN, halfPrice = 70, fullPrice = 120),
        MenuItem(47, "सेव टमाटर", "Sev Tamatar", MenuCategory.SABJIYAN, halfPrice = 90, fullPrice = 160),
        MenuItem(48, "सेव भाजी", "Sev Bhaji", MenuCategory.SABJIYAN, halfPrice = 100, fullPrice = 180),
        MenuItem(49, "जीरा आलू", "Jeera Aloo", MenuCategory.SABJIYAN, halfPrice = 90, fullPrice = 170),
        MenuItem(50, "हांडी पनीर", "Handi Paneer", MenuCategory.SABJIYAN, halfPrice = 140, fullPrice = 230),
        MenuItem(51, "मशरूम मसाला", "Mushroom Masala", MenuCategory.SABJIYAN, halfPrice = 140, fullPrice = 230),
        MenuItem(52, "रोस्टेड पनीर टिक्का", "Roasted Paneer Tikka", MenuCategory.SABJIYAN, singlePrice = 370),
        MenuItem(53, "मटर मशरूम", "Matar Mushroom", MenuCategory.SABJIYAN, halfPrice = 140, fullPrice = 230),
        MenuItem(54, "पनीर टिक्का लबाबदार", "Paneer Tikka Lababdar", MenuCategory.SABJIYAN, halfPrice = 140, fullPrice = 230),
        MenuItem(55, "पनीर कोरमा", "Paneer Korma", MenuCategory.SABJIYAN, halfPrice = 140, fullPrice = 240),
        MenuItem(56, "मलाई चाप ग्रेवी", "Malai Chaap Gravy", MenuCategory.SABJIYAN, halfPrice = 110, fullPrice = 210),

        // ==================== 2. स्पेशल दही रायता (57 - 65) ====================
        MenuItem(57, "बूंदी रायता", "Boondi Raita", MenuCategory.RAITA, halfPrice = 80, fullPrice = 130),
        MenuItem(58, "वेज रायता", "Veg Raita", MenuCategory.RAITA, halfPrice = 90, fullPrice = 140),
        MenuItem(59, "फ्रूट रायता", "Fruit Raita", MenuCategory.RAITA, singlePrice = 170),
        MenuItem(60, "दही", "Dahi", MenuCategory.RAITA, halfPrice = 40, fullPrice = 70),
        MenuItem(61, "दही (1 किग्रा)", "Dahi (1 Kg)", MenuCategory.RAITA, singlePrice = 150, singleLabelHi = "1 किग्रा"),
        MenuItem(62, "लस्सी मीठी", "Lassi Meethi", MenuCategory.RAITA, halfPrice = 70, fullPrice = 80),
        MenuItem(63, "लस्सी नमकीन", "Lassi Namkeen", MenuCategory.RAITA, halfPrice = 60, fullPrice = 70),
        MenuItem(64, "छाछ (पैकेट)", "Chaach Packet", MenuCategory.RAITA, halfPrice = 30, fullPrice = 40),
        MenuItem(65, "नमकीन छाछ", "Namkeen Chaach", MenuCategory.RAITA, halfPrice = 30, fullPrice = 40),

        // ==================== 3. रोटी नान पराठा (66 - 84) ====================
        MenuItem(66, "तन्दूरी रोटी", "Tandoori Roti", MenuCategory.ROTI, singlePrice = 8),
        MenuItem(67, "तन्दूरी बटर रोटी", "Tandoori Butter Roti", MenuCategory.ROTI, singlePrice = 10),
        MenuItem(68, "तवा रोटी", "Tawa Roti", MenuCategory.ROTI, singlePrice = 8),
        MenuItem(69, "तवा बटर रोटी", "Tawa Butter Roti", MenuCategory.ROTI, singlePrice = 10),
        MenuItem(70, "मिस्सी रोटी", "Missi Roti", MenuCategory.ROTI, singlePrice = 40),
        MenuItem(71, "पनीर पराठा", "Paneer Paratha", MenuCategory.ROTI, singlePrice = 90),
        MenuItem(72, "आलू पराठा", "Aloo Paratha", MenuCategory.ROTI, singlePrice = 60),
        MenuItem(73, "गोभी पराठा", "Gobhi Paratha", MenuCategory.ROTI, singlePrice = 60),
        MenuItem(74, "मूली पराठा", "Muli Paratha", MenuCategory.ROTI, singlePrice = 60),
        MenuItem(75, "स्टफ पराठा", "Stuff Paratha", MenuCategory.ROTI, singlePrice = 80),
        MenuItem(76, "प्लेन पराठा", "Plain Paratha", MenuCategory.ROTI, singlePrice = 30),
        MenuItem(77, "प्लेन नान", "Plain Naan", MenuCategory.ROTI, singlePrice = 35),
        MenuItem(78, "बटर नान", "Butter Naan", MenuCategory.ROTI, singlePrice = 45),
        MenuItem(79, "कश्मीरी नान", "Kashmiri Naan", MenuCategory.ROTI, singlePrice = 100),
        MenuItem(80, "गार्लिक नान", "Garlic Naan", MenuCategory.ROTI, singlePrice = 100),
        MenuItem(81, "स्टफ नान", "Stuff Naan", MenuCategory.ROTI, singlePrice = 90),
        MenuItem(82, "लच्छा पराठा", "Laccha Paratha", MenuCategory.ROTI, singlePrice = 40),
        MenuItem(83, "तन्दूरी आलू पराठा", "Tandoori Aloo Paratha", MenuCategory.ROTI, singlePrice = 60),
        MenuItem(84, "तन्दूरी आलू प्याज पराठा", "Tandoori Aloo Pyaz Paratha", MenuCategory.ROTI, singlePrice = 65),

        // ==================== 4. सलाद (85 - 90) ====================
        MenuItem(85, "ग्रीन सलाद", "Green Salad", MenuCategory.SALAD, singlePrice = 60),
        MenuItem(86, "टमाटर सलाद", "Tamatar Salad", MenuCategory.SALAD, singlePrice = 40),
        MenuItem(87, "ऑनियन सलाद", "Onion Salad", MenuCategory.SALAD, singlePrice = 40),
        MenuItem(88, "पापड़ सादा", "Papad Sada", MenuCategory.SALAD, singlePrice = 15),
        MenuItem(89, "फ्राई पापड़", "Fry Papad", MenuCategory.SALAD, singlePrice = 30),
        MenuItem(90, "पापड़ मसाला", "Papad Masala", MenuCategory.SALAD, singlePrice = 50),

        // ==================== 5. राइस व पुलाव (91 - 97) ====================
        MenuItem(91, "वेज बिरयानी", "Veg Biryani", MenuCategory.RICE, singlePrice = 130),
        MenuItem(92, "हैदराबादी बिरयानी", "Hyderabadi Biryani", MenuCategory.RICE, singlePrice = 150),
        MenuItem(93, "वेज पुलाव", "Veg Pulav", MenuCategory.RICE, singlePrice = 120),
        MenuItem(94, "मटर पुलाव", "Matar Pulav", MenuCategory.RICE, singlePrice = 120),
        MenuItem(95, "कश्मीरी पुलाव", "Kashmiri Pulav", MenuCategory.RICE, singlePrice = 170),
        MenuItem(96, "जीरा राइस", "Jeera Rice", MenuCategory.RICE, singlePrice = 100),
        MenuItem(97, "सादा राइस", "Sada Rice", MenuCategory.RICE, singlePrice = 70)
    )
}
