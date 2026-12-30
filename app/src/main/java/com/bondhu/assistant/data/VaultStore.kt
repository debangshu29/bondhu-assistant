package com.bondhu.assistant.data

import android.content.Context
import android.util.Log
import com.bondhu.assistant.model.AiProviderConfig
import com.bondhu.assistant.model.AiProviderType
import com.bondhu.assistant.model.BillCategory
import com.bondhu.assistant.model.BillingCycle
import com.bondhu.assistant.model.EmergencyContact
import com.bondhu.assistant.model.HouseholdBillProfile
import com.bondhu.assistant.model.VaultCard
import com.bondhu.assistant.model.VaultEntry
import com.bondhu.assistant.security.CryptoVault
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Strictly offline encrypted storage for:
 * - Family Vault entries (names, phone numbers, [ADDRESS_1], [ADDRESS_2], IDs — never ATM PINs!)
 * - Free AI API keys (Gemini / Groq / OpenRouter)
 * - Family Setup PIN hash
 */
class VaultStore(context: Context) {
    private val prefs = context.getSharedPreferences("bondhu_vault_enc", Context.MODE_PRIVATE)

    // ----- Family PIN -----
    fun hasFamilyPin(): Boolean = !prefs.getString(KEY_PIN_HASH, null).isNullOrBlank()

    fun setFamilyPin(pin: String) {
        val salt = CryptoVault.generateSaltHex()
        val hash = CryptoVault.hashPin(pin.trim(), salt)
        prefs.edit()
            .putString(KEY_PIN_SALT, salt)
            .putString(KEY_PIN_HASH, hash)
            .apply()
    }

    fun verifyFamilyPin(pin: String): Boolean {
        val salt = prefs.getString(KEY_PIN_SALT, null) ?: return false
        val expected = prefs.getString(KEY_PIN_HASH, null) ?: return false
        val ok = CryptoVault.verifyPin(pin.trim(), salt, expected)
        if (ok && CryptoVault.isLegacyPinHash(expected)) {
            // Seamlessly upgrade legacy SHA-256 hash to 100,000-iteration PBKDF2!
            setFamilyPin(pin.trim())
        }
        return ok
    }

    // ----- Vault Entries -----
    fun loadEntries(): List<VaultEntry> {
        val enc = prefs.getString(KEY_VAULT_ENTRIES, "") ?: ""
        if (enc.isBlank()) return emptyList()
        val jsonStr = CryptoVault.decrypt(enc)
        if (jsonStr.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(jsonStr)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        VaultEntry(
                            id = obj.getString("id"),
                            placeholderKey = obj.getString("placeholderKey"),
                            label = obj.getString("label"),
                            category = obj.getString("category"),
                            secretValue = obj.getString("secretValue")
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Log.w("BondhuVault", "loadEntries JSON error: ${e.javaClass.simpleName}")
            emptyList()
        }
    }

    internal fun saveEntries(entries: List<VaultEntry>) {
        val arr = JSONArray()
        entries.forEach { entry ->
            arr.put(
                JSONObject().apply {
                    put("id", entry.id)
                    put("placeholderKey", entry.placeholderKey)
                    put("label", entry.label)
                    put("category", entry.category)
                    put("secretValue", entry.secretValue)
                }
            )
        }
        prefs.edit().putString(KEY_VAULT_ENTRIES, CryptoVault.encrypt(arr.toString())).apply()
    }

    fun upsertEntry(
        id: String? = null,
        placeholderKey: String,
        label: String,
        category: String,
        secretValue: String
    ): VaultEntry {
        val cleanKey = placeholderKey
            .trim()
            .uppercase()
            .replace(Regex("[^A-Z0-9_]"), "_")
            .trim('_')
            .ifBlank { "${category.uppercase()}_${System.currentTimeMillis() % 1000}" }
        val current = loadEntries().toMutableList()
        val entry = VaultEntry(
            id = id ?: UUID.randomUUID().toString(),
            placeholderKey = cleanKey,
            label = label.trim(),
            category = category.trim().uppercase(),
            secretValue = secretValue.trim()
        )
        val idx = current.indexOfFirst { it.id == entry.id }
        if (idx >= 0) current[idx] = entry else current.add(entry)
        saveEntries(current)
        return entry
    }

    fun deleteEntry(id: String) {
        saveEntries(loadEntries().filterNot { it.id == id })
    }

    /** Suggests the next friendly placeholder key, e.g. ADDRESS_1, ADDRESS_2. */
    fun nextPlaceholderKey(category: String): String {
        val prefix = category.uppercase()
        val existingKeys = loadEntries().map { it.placeholderKey }.toSet()
        var n = 1
        while (existingKeys.contains("${prefix}_$n")) n++
        return "${prefix}_$n"
    }

    // ----- Free AI Provider Configs (Keys stay encrypted on device) -----
    fun loadProviders(): List<AiProviderConfig> {
        val enc = prefs.getString(KEY_PROVIDERS, "") ?: ""
        val decoded = if (enc.isNotBlank()) CryptoVault.decrypt(enc) else ""
        if (decoded.isBlank()) {
            return AiProviderType.entries.map {
                AiProviderConfig(
                    type = it,
                    enabled = it == AiProviderType.GEMINI,
                    apiKey = "",
                    model = it.defaultModel
                )
            }
        }
        return try {
            val arr = JSONArray(decoded)
            val saved = mutableMapOf<AiProviderType, AiProviderConfig>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val type = AiProviderType.fromId(obj.getString("type"))
                val legacyPrimary = obj.optString("apiKey", "").trim()
                val legacyBackup = obj.optString("backupApiKey", "").trim()
                val keysArr = obj.optJSONArray("apiKeys")
                val dynamicKeys = buildList {
                    if (keysArr != null) {
                        for (k in 0 until keysArr.length()) {
                            val v = keysArr.optString(k, "").trim()
                            if (v.isNotBlank()) add(v)
                        }
                    }
                    if (isEmpty()) {
                        if (legacyPrimary.isNotBlank()) add(legacyPrimary)
                        if (legacyBackup.isNotBlank()) add(legacyBackup)
                    }
                }.distinct()
                saved[type] = AiProviderConfig(
                    type = type,
                    enabled = obj.optBoolean("enabled", false),
                    apiKey = dynamicKeys.getOrNull(0).orEmpty(),
                    backupApiKey = dynamicKeys.getOrNull(1).orEmpty(),
                    apiKeys = dynamicKeys,
                    model = obj.optString("model", type.defaultModel).ifBlank { type.defaultModel }
                )
            }
            AiProviderType.entries.map { type ->
                saved[type] ?: AiProviderConfig(
                    type = type,
                    enabled = false,
                    apiKey = "",
                    model = type.defaultModel
                )
            }
        } catch (e: Exception) {
            Log.w("BondhuVault", "loadProviders JSON error: ${e.javaClass.simpleName}")
            AiProviderType.entries.map {
                AiProviderConfig(
                    type = it,
                    enabled = it == AiProviderType.GEMINI,
                    apiKey = "",
                    model = it.defaultModel
                )
            }
        }
    }

    fun saveProviders(providers: List<AiProviderConfig>) {
        val arr = JSONArray()
        providers.forEach { cfg ->
            val cleanList = cfg.allKeys()
            val arrKeys = JSONArray()
            cleanList.forEach { arrKeys.put(it) }
            arr.put(
                JSONObject().apply {
                    put("type", cfg.type.id)
                    put("enabled", cfg.enabled)
                    put("apiKey", cleanList.getOrNull(0).orEmpty())
                    put("backupApiKey", cleanList.getOrNull(1).orEmpty())
                    put("apiKeys", arrKeys)
                    put("model", cfg.model.trim().ifBlank { cfg.type.defaultModel })
                }
            )
        }
        prefs.edit().putString(KEY_PROVIDERS, CryptoVault.encrypt(arr.toString())).apply()
    }

    // ----- Priority Emergency Contacts (strictly offline, max 10) -----
    fun loadEmergencyContacts(fallbackName: String = "", fallbackPhone: String = ""): List<EmergencyContact> {
        val enc = prefs.getString(KEY_EMERGENCY_LIST, "") ?: ""
        val decoded = if (enc.isNotBlank()) CryptoVault.decrypt(enc) else ""
        if (decoded.isBlank()) {
            return if (fallbackPhone.isNotBlank()) {
                listOf(EmergencyContact(UUID.randomUUID().toString(), fallbackName.ifBlank { "Family" }, fallbackPhone))
            } else emptyList()
        }
        return try {
            val arr = JSONArray(decoded)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(EmergencyContact(o.getString("id"), o.getString("name"), o.getString("phone")))
                }
            }
        } catch (e: Exception) {
            Log.w("BondhuVault", "loadEntries JSON error: ${e.javaClass.simpleName}")
            emptyList()
        }
    }

    fun saveEmergencyContacts(list: List<EmergencyContact>) {
        val arr = JSONArray()
        list.take(10).forEach { c ->
            arr.put(JSONObject().apply {
                put("id", c.id)
                put("name", c.name.trim())
                put("phone", c.phone.trim())
            })
        }
        prefs.edit().putString(KEY_EMERGENCY_LIST, CryptoVault.encrypt(arr.toString())).apply()
    }

    // ----- Encrypted 2-Card Vault (Credit / Debit — NEVER stores ATM PIN!) -----
    fun loadCards(): List<VaultCard> {
        val enc = prefs.getString(KEY_CARDS, "") ?: ""
        val decoded = if (enc.isNotBlank()) CryptoVault.decrypt(enc) else ""
        if (decoded.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(decoded)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        VaultCard(
                            id = o.getString("id"),
                            nickname = o.optString("nickname", "Card"),
                            bankName = o.optString("bankName", ""),
                            cardType = o.optString("cardType", "DEBIT"),
                            holderName = o.optString("holderName", ""),
                            cardNumber = o.optString("cardNumber", ""),
                            expiry = o.optString("expiry", ""),
                            cvv = o.optString("cvv", "")
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Log.w("BondhuVault", "loadEntries JSON error: ${e.javaClass.simpleName}")
            emptyList()
        }
    }

    fun saveCards(cards: List<VaultCard>) {
        val arr = JSONArray()
        cards.take(2).forEach { c ->
            arr.put(JSONObject().apply {
                put("id", c.id)
                put("nickname", c.nickname.trim())
                put("bankName", c.bankName.trim())
                put("cardType", c.cardType.trim().uppercase())
                put("holderName", c.holderName.trim())
                put("cardNumber", c.cardNumber.filter { it.isDigit() })
                put("expiry", c.expiry.trim())
                put("cvv", c.cvv.filter { it.isDigit() }.take(4))
            })
        }
        prefs.edit().putString(KEY_CARDS, CryptoVault.encrypt(arr.toString())).apply()
    }

    // ----- Household Bills & Recurring Services (encrypted offline; LIC kept optional/dormant by default) -----
    fun loadHouseholdBills(): List<HouseholdBillProfile> {
        val enc = prefs.getString(KEY_HOUSEHOLD_BILLS, "") ?: ""
        val decoded = if (enc.isNotBlank()) CryptoVault.decrypt(enc) else ""
        if (decoded.isBlank()) return defaultHouseholdBillTemplates()
        return try {
            val arr = JSONArray(decoded)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val cat = BillCategory.fromId(o.optString("category"))
                    add(
                        HouseholdBillProfile(
                            id = o.getString("id"),
                            nickname = o.optString("nickname", cat.displayName),
                            category = cat,
                            provider = o.optString("provider", ""),
                            consumerId = o.optString("consumerId", ""),
                            registeredPhone = o.optString("registeredPhone", ""),
                            billingCycle = BillingCycle.fromId(o.optString("billingCycle", cat.defaultCycle.id)),
                            typicalAmountRs = o.optInt("typicalAmountRs", 0).takeIf { it > 0 },
                            dueDay = o.optInt("dueDay", 0).takeIf { it in 1..28 },
                            dueMonth = o.optInt("dueMonth", 0).takeIf { it in 1..12 },
                            enabled = o.optBoolean("enabled", true),
                            reminderOnly = o.optBoolean("reminderOnly", cat.defaultReminderOnly)
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Log.w("BondhuVault", "loadHouseholdBills JSON error: ${e.javaClass.simpleName}")
            defaultHouseholdBillTemplates()
        }
    }

    fun saveHouseholdBills(list: List<HouseholdBillProfile>) {
        val arr = JSONArray()
        list.forEach { b ->
            arr.put(JSONObject().apply {
                put("id", b.id)
                put("nickname", b.nickname.trim())
                put("category", b.category.id)
                put("provider", b.provider.trim())
                put("consumerId", b.consumerId.trim())
                put("registeredPhone", b.registeredPhone.trim())
                put("billingCycle", b.billingCycle.id)
                put("typicalAmountRs", b.typicalAmountRs ?: 0)
                put("dueDay", b.dueDay ?: 0)
                put("dueMonth", b.dueMonth ?: 0)
                put("enabled", b.enabled)
                put("reminderOnly", b.reminderOnly)
            })
        }
        prefs.edit().putString(KEY_HOUSEHOLD_BILLS, CryptoVault.encrypt(arr.toString())).apply()
    }

    private fun defaultHouseholdBillTemplates(): List<HouseholdBillProfile> = listOf(
        HouseholdBillProfile("tpl_mobile", "Mobile Prepaid", BillCategory.MOBILE_PREPAID, provider = "Jio", billingCycle = BillingCycle.MONTHLY, enabled = true),
        HouseholdBillProfile("tpl_airfiber", "Jio AirFiber", BillCategory.BROADBAND_AIRFIBER, provider = "Jio AirFiber (MyJio)", billingCycle = BillingCycle.MONTHLY, enabled = true),
        HouseholdBillProfile("tpl_elec", "Home Electricity", BillCategory.ELECTRICITY, provider = "WBSEDCL", billingCycle = BillingCycle.MONTHLY, enabled = true),
        HouseholdBillProfile("tpl_gas", "Indane LPG Gas", BillCategory.GAS_LPG, provider = "IndianOil ONE", billingCycle = BillingCycle.AS_NEEDED, enabled = true),
        HouseholdBillProfile("tpl_cc", "Credit Card Bill", BillCategory.CREDIT_CARD_BILL, provider = "Issuer Portal / BBPS", billingCycle = BillingCycle.MONTHLY, enabled = true),
        HouseholdBillProfile("tpl_fastag", "FASTag Recharge", BillCategory.FASTAG, provider = "BBPS / MyJio", billingCycle = BillingCycle.AS_NEEDED, enabled = true),
        HouseholdBillProfile("tpl_grocery", "Groceries & Medicines", BillCategory.GROCERY_MEDICINE, provider = "Flipkart Minutes / Blinkit / Zepto", billingCycle = BillingCycle.AS_NEEDED, enabled = true),
        HouseholdBillProfile("tpl_health_ins", "Health Insurance", BillCategory.HEALTH_INSURANCE, provider = "Auto-debit monthly", billingCycle = BillingCycle.AUTO_DEBIT, enabled = true, reminderOnly = true),
        HouseholdBillProfile("tpl_itr", "Income Tax (ITR)", BillCategory.INCOME_TAX, provider = "Yearly Filing Reminder", billingCycle = BillingCycle.YEARLY, dueDay = 15, dueMonth = 7, enabled = true, reminderOnly = true),
        // Kept dormant in backend so it's ready later when needed (zero clutter today!)
        HouseholdBillProfile("tpl_lic", "LIC Premium", BillCategory.LIC, provider = "LIC Digital", billingCycle = BillingCycle.YEARLY, enabled = false, reminderOnly = true)
    )

    companion object {
        private const val KEY_PIN_SALT = "pin_salt"
        private const val KEY_PIN_HASH = "pin_hash"
        private const val KEY_VAULT_ENTRIES = "vault_entries"
        private const val KEY_PROVIDERS = "ai_providers"
        private const val KEY_EMERGENCY_LIST = "emergency_contacts_v1"
        private const val KEY_CARDS = "vault_cards_v1"
        private const val KEY_HOUSEHOLD_BILLS = "household_bills_v1"
    }
}
