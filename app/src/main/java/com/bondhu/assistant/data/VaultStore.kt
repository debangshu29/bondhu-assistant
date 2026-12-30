package com.bondhu.assistant.data

import android.content.Context
import com.bondhu.assistant.model.AiProviderConfig
import com.bondhu.assistant.model.AiProviderType
import com.bondhu.assistant.model.EmergencyContact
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
        return CryptoVault.hashPin(pin.trim(), salt) == expected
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
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveEntries(entries: List<VaultEntry>) {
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
        } catch (_: Exception) {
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
        } catch (_: Exception) {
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
        } catch (_: Exception) {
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

    companion object {
        private const val KEY_PIN_SALT = "pin_salt"
        private const val KEY_PIN_HASH = "pin_hash"
        private const val KEY_VAULT_ENTRIES = "vault_entries"
        private const val KEY_PROVIDERS = "ai_providers"
        private const val KEY_EMERGENCY_LIST = "emergency_contacts_v1"
        private const val KEY_CARDS = "vault_cards_v1"
    }
}
