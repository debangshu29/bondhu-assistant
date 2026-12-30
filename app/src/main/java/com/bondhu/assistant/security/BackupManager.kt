package com.bondhu.assistant.security

import android.content.Context
import com.bondhu.assistant.data.AppLogsStore
import com.bondhu.assistant.data.AppPrefs
import com.bondhu.assistant.data.VaultStore
import com.bondhu.assistant.model.AiProviderConfig
import com.bondhu.assistant.model.AiProviderType
import com.bondhu.assistant.model.BillCategory
import com.bondhu.assistant.model.BillingCycle
import com.bondhu.assistant.model.EmergencyContact
import com.bondhu.assistant.model.HouseholdBillProfile
import com.bondhu.assistant.model.LanguagePref
import com.bondhu.assistant.model.ListeningMode
import com.bondhu.assistant.model.ReminderItem
import com.bondhu.assistant.model.VaultCard
import com.bondhu.assistant.model.VaultEntry
import com.bondhu.assistant.reminders.BillAlarmScheduler
import com.bondhu.assistant.reminders.ReminderScheduler
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class BackupSummary(
    val apiKeyCount: Int,
    val vaultEntries: Int,
    val cards: Int,
    val emergencyContacts: Int,
    val bills: Int,
    val reminders: Int
)

/**
 * Portable, passphrase-encrypted Backup & Restore (PBKDF2WithHmacSHA256 100k iter + AES-256-GCM).
 * Works across ANY phone or fresh reinstall (unlike device-bound Android Keystore!).
 * Pure crypto + JSON helpers stay JVM unit-testable (uses java.util.Base64, API 26+).
 */
object BackupManager {

    private const val FORMAT_VERSION = 1
    private const val PBKDF2_ITERATIONS = 100_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val GCM_TAG_BITS = 128

    fun encryptBackup(plainJson: String, passphrase: String): String {
        require(passphrase.length >= 4) { "Passphrase must be at least 4 characters." }
        val rng = SecureRandom()
        val salt = ByteArray(SALT_BYTES).also { rng.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { rng.nextBytes(it) }
        val keyBytes = deriveKey(passphrase, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        val ct = cipher.doFinal(plainJson.toByteArray(Charsets.UTF_8))
        val enc = Base64.getEncoder()
        return JSONObject().apply {
            put("app", "bondhu")
            put("formatVersion", FORMAT_VERSION)
            put("kdf", "PBKDF2WithHmacSHA256")
            put("iter", PBKDF2_ITERATIONS)
            put("salt", enc.encodeToString(salt))
            put("iv", enc.encodeToString(iv))
            put("data", enc.encodeToString(ct))
            put("createdAtMs", System.currentTimeMillis())
        }.toString(2)
    }

    fun decryptBackup(envelopeJson: String, passphrase: String): String {
        val env = JSONObject(envelopeJson)
        require(env.optString("app") == "bondhu") { "Not a valid Bondhu backup file." }
        val iter = env.optInt("iter", PBKDF2_ITERATIONS).coerceIn(10_000, 500_000)
        val dec = Base64.getDecoder()
        val salt = dec.decode(env.getString("salt"))
        val iv = dec.decode(env.getString("iv"))
        val ct = dec.decode(env.getString("data"))
        val keyBytes = deriveKey(passphrase, salt, iter)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        return String(cipher.doFinal(ct), Charsets.UTF_8)
    }

    private fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int = PBKDF2_ITERATIONS): ByteArray {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, KEY_BITS)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    fun buildEncryptedBackup(
        prefs: AppPrefs,
        vaultStore: VaultStore,
        logsStore: AppLogsStore,
        passphrase: String
    ): Pair<String, BackupSummary> {
        val providers = vaultStore.loadProviders()
        val entries = vaultStore.loadEntries()
        val cards = vaultStore.loadCards()
        val contacts = vaultStore.loadEmergencyContacts(prefs.emergencyContactName, prefs.emergencyContactPhone)
        val bills = vaultStore.loadHouseholdBills()
        val reminders = logsStore.loadReminders()

        val root = JSONObject().apply {
            put("version", FORMAT_VERSION)
            put("prefs", JSONObject().apply {
                put("language", prefs.languagePref.id)
                put("listeningMode", prefs.listeningMode.id)
                put("speechRate", prefs.speechRate.toDouble())
                put("offlineOnly", prefs.offlineOnlyMode)
                put("autoFollowUp", prefs.autoListenFollowUp)
                put("autoAnnounce", prefs.autoAnnounceMessages)
                put("useGroqWhisper", prefs.useGroqWhisper)
                put("biometricEnabled", prefs.biometricEnabled)
                put("maxPaymentLimitRs", prefs.maxPaymentLimitRs)
                put("updateManifestUrl", prefs.updateManifestUrl)
                put("emergencyName", prefs.emergencyContactName)
                put("emergencyPhone", prefs.emergencyContactPhone)
            })
            put("providers", JSONArray().apply {
                providers.forEach { cfg ->
                    put(JSONObject().apply {
                        put("type", cfg.type.id)
                        put("enabled", cfg.enabled)
                        put("model", cfg.model)
                        put("apiKeys", JSONArray(cfg.allKeys()))
                    })
                }
            })
            put("vaultEntries", JSONArray().apply {
                entries.forEach { e ->
                    put(JSONObject().apply {
                        put("id", e.id)
                        put("placeholderKey", e.placeholderKey)
                        put("label", e.label)
                        put("category", e.category)
                        put("secretValue", e.secretValue)
                    })
                }
            })
            put("cards", JSONArray().apply {
                cards.forEach { c ->
                    put(JSONObject().apply {
                        put("id", c.id)
                        put("nickname", c.nickname)
                        put("bankName", c.bankName)
                        put("cardType", c.cardType)
                        put("holderName", c.holderName)
                        put("cardNumber", c.cardNumber)
                        put("expiry", c.expiry)
                        put("cvv", c.cvv)
                    })
                }
            })
            put("emergencyContacts", JSONArray().apply {
                contacts.forEach { c ->
                    put(JSONObject().apply {
                        put("id", c.id)
                        put("name", c.name)
                        put("phone", c.phone)
                    })
                }
            })
            put("bills", JSONArray().apply {
                bills.forEach { b ->
                    put(JSONObject().apply {
                        put("id", b.id)
                        put("nickname", b.nickname)
                        put("category", b.category.id)
                        put("provider", b.provider)
                        put("consumerId", b.consumerId)
                        put("registeredPhone", b.registeredPhone)
                        put("billingCycle", b.billingCycle.id)
                        put("typicalAmountRs", b.typicalAmountRs ?: 0)
                        put("dueDay", b.dueDay ?: 0)
                        put("dueMonth", b.dueMonth ?: 0)
                        put("enabled", b.enabled)
                        put("reminderOnly", b.reminderOnly)
                    })
                }
            })
            put("reminders", JSONArray().apply {
                reminders.forEach { r ->
                    put(JSONObject().apply {
                        put("id", r.id)
                        put("title", r.title)
                        put("hour", r.hour)
                        put("minute", r.minute)
                        put("category", r.category)
                        put("repeatDaily", r.repeatDaily)
                        put("enabled", r.enabled)
                        put("lastTakenDate", r.lastTakenDate)
                    })
                }
            })
        }

        val summary = BackupSummary(
            apiKeyCount = providers.sumOf { it.allKeys().size },
            vaultEntries = entries.size,
            cards = cards.size,
            emergencyContacts = contacts.size,
            bills = bills.size,
            reminders = reminders.size
        )
        return encryptBackup(root.toString(), passphrase) to summary
    }

    fun restoreFromEncryptedBackup(
        context: Context,
        prefs: AppPrefs,
        vaultStore: VaultStore,
        logsStore: AppLogsStore,
        envelopeJson: String,
        passphrase: String
    ): BackupSummary {
        val plain = decryptBackup(envelopeJson, passphrase)
        val root = JSONObject(plain)

        root.optJSONObject("prefs")?.let { p ->
            prefs.languagePref = LanguagePref.fromId(p.optString("language", prefs.languagePref.id))
            prefs.listeningMode = ListeningMode.fromId(p.optString("listeningMode", prefs.listeningMode.id))
            prefs.speechRate = p.optDouble("speechRate", prefs.speechRate.toDouble()).toFloat()
            prefs.offlineOnlyMode = p.optBoolean("offlineOnly", prefs.offlineOnlyMode)
            prefs.autoListenFollowUp = p.optBoolean("autoFollowUp", prefs.autoListenFollowUp)
            prefs.autoAnnounceMessages = p.optBoolean("autoAnnounce", prefs.autoAnnounceMessages)
            prefs.useGroqWhisper = p.optBoolean("useGroqWhisper", prefs.useGroqWhisper)
            prefs.biometricEnabled = p.optBoolean("biometricEnabled", prefs.biometricEnabled)
            prefs.maxPaymentLimitRs = p.optInt("maxPaymentLimitRs", prefs.maxPaymentLimitRs)
            val url = p.optString("updateManifestUrl", "").trim()
            if (url.startsWith("https://")) prefs.updateManifestUrl = url
            prefs.emergencyContactName = p.optString("emergencyName", prefs.emergencyContactName)
            prefs.emergencyContactPhone = p.optString("emergencyPhone", prefs.emergencyContactPhone)
        }

        var keyCount = 0
        root.optJSONArray("providers")?.let { arr ->
            val map = mutableMapOf<AiProviderType, AiProviderConfig>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val type = AiProviderType.fromId(o.optString("type"))
                val keys = buildList {
                    val ka = o.optJSONArray("apiKeys")
                    if (ka != null) {
                        for (k in 0 until ka.length()) {
                            val v = ka.optString(k, "").trim()
                            if (v.isNotBlank()) add(v)
                        }
                    }
                }.distinct()
                keyCount += keys.size
                map[type] = AiProviderConfig(
                    type = type,
                    enabled = o.optBoolean("enabled", false),
                    apiKey = keys.getOrNull(0).orEmpty(),
                    backupApiKey = keys.getOrNull(1).orEmpty(),
                    apiKeys = keys,
                    model = o.optString("model", type.defaultModel).ifBlank { type.defaultModel }
                )
            }
            vaultStore.saveProviders(
                AiProviderType.entries.map { t ->
                    map[t] ?: AiProviderConfig(t, enabled = t == AiProviderType.GEMINI, apiKey = "", model = t.defaultModel)
                }
            )
        }

        val entries = mutableListOf<VaultEntry>()
        root.optJSONArray("vaultEntries")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                entries.add(
                    VaultEntry(
                        id = o.getString("id"),
                        placeholderKey = o.getString("placeholderKey"),
                        label = o.getString("label"),
                        category = o.getString("category"),
                        secretValue = o.getString("secretValue")
                    )
                )
            }
            vaultStore.saveEntries(entries)
        }

        val cards = mutableListOf<VaultCard>()
        root.optJSONArray("cards")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                cards.add(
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
            vaultStore.saveCards(cards)
        }

        val contacts = mutableListOf<EmergencyContact>()
        root.optJSONArray("emergencyContacts")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                contacts.add(EmergencyContact(o.getString("id"), o.getString("name"), o.getString("phone")))
            }
            vaultStore.saveEmergencyContacts(contacts)
            contacts.firstOrNull()?.let {
                prefs.emergencyContactName = it.name
                prefs.emergencyContactPhone = it.phone
            }
        }

        val bills = mutableListOf<HouseholdBillProfile>()
        root.optJSONArray("bills")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val cat = BillCategory.fromId(o.optString("category"))
                bills.add(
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
            vaultStore.saveHouseholdBills(bills)
            BillAlarmScheduler.syncAll(context, bills)
        }

        val reminders = mutableListOf<ReminderItem>()
        root.optJSONArray("reminders")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                reminders.add(
                    ReminderItem(
                        id = o.getString("id"),
                        title = o.getString("title"),
                        hour = o.getInt("hour"),
                        minute = o.getInt("minute"),
                        category = o.optString("category", "MEDICINE"),
                        repeatDaily = o.optBoolean("repeatDaily", true),
                        enabled = o.optBoolean("enabled", true),
                        lastTakenDate = o.optString("lastTakenDate", "")
                    )
                )
            }
            logsStore.saveReminders(reminders)
            reminders.forEach { if (it.enabled) ReminderScheduler.schedule(context, it) }
        }

        return BackupSummary(
            apiKeyCount = keyCount,
            vaultEntries = entries.size,
            cards = cards.size,
            emergencyContacts = contacts.size,
            bills = bills.size,
            reminders = reminders.size
        )
    }
}
