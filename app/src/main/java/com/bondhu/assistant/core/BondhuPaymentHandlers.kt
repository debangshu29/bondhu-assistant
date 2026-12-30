package com.bondhu.assistant.core

import android.content.Context
import com.bondhu.assistant.accessibility.BondhuAccessibilityService
import com.bondhu.assistant.actions.CheckoutFeeInspector
import com.bondhu.assistant.actions.FamilyAlertHelper
import com.bondhu.assistant.actions.PaymentGateDecision
import com.bondhu.assistant.actions.PhoneActions
import com.bondhu.assistant.actions.PlannedCardFieldFill
import com.bondhu.assistant.actions.PlannedFieldFill
import com.bondhu.assistant.actions.SafeCardPaymentEngine
import com.bondhu.assistant.actions.VaultFormFiller
import com.bondhu.assistant.data.AppLogsStore
import com.bondhu.assistant.data.AppPrefs
import com.bondhu.assistant.data.VaultStore
import com.bondhu.assistant.model.BillCategory
import com.bondhu.assistant.privacy.AppLegitimacyChecker
import com.bondhu.assistant.privacy.OfficialSourceWhitelist

/**
 * Checkout fee checks, safe offline card-fill, cash selection, household bill shortcuts,
 * and offline vault form-fill handlers extracted from BondhuEngine.
 */
internal object BondhuPaymentHandlers {

    fun listPaymentOptions(
        appContext: Context,
        logsStore: AppLogsStore,
        respond: (String, Boolean) -> Unit
    ) {
        val svc = BondhuAccessibilityService.instance
        if (svc == null) {
            respond("পেমেন্ট অপশন দেখতে Family Setup → Auto-Tap Helper চালু করুন।", false)
            return
        }
        val local = svc.captureLocalOnlyScreenElements()
        if (local == null) {
            respond("এই পেমেন্ট স্ক্রিনটি নিরাপত্তা কারণে লক করা আছে।", false)
            return
        }
        val (pkg, els) = local
        val report = CheckoutFeeInspector.inspect(els.joinToString("\n") { it.label })
        val trust = AppLegitimacyChecker.evaluate(appContext, pkg)
        if (report.isP2PTransferScreen) {
            logsStore.logActivity("Blocked P2P transfer screen on ${trust.appLabel}", "PRIVACY")
            respond("নিরাপত্তার জন্য অন্য কাউকে সরাসরি টাকা পাঠানো (Send Money / P2P) আমি করি না। শুধু ভেরিফায়েড বিল বা অর্ডার পেমেন্টে সাহায্য করি।", false)
            return
        }
        val trustNote = if (!trust.isTrusted) " (সতর্কতা: ${trust.reason}) " else ""
        respond(trustNote + report.buildOptionsPrompt(trust.appLabel), true)
    }

    fun checkCheckoutFees(
        appContext: Context,
        respond: (String, Boolean) -> Unit
    ) {
        val svc = BondhuAccessibilityService.instance
        if (svc == null) {
            respond("চেকআউট ফি দেখতে Family Setup → Auto-Tap Helper চালু করুন।", false)
            return
        }
        val local = svc.captureLocalOnlyScreenElements()
        if (local == null) {
            respond("এই পেমেন্ট স্ক্রিনটি নিরাপত্তা কারণে লক করা আছে।", false)
            return
        }
        val (pkg, els) = local
        val report = CheckoutFeeInspector.inspect(els.joinToString("\n") { it.label })
        val trust = AppLegitimacyChecker.evaluate(appContext, pkg)
        if (report.hasExtraCashFee) {
            respond(report.buildWarningMessage(trust.appLabel), true)
        } else {
            val tip = report.smartFeeAdvice()
            val base = report.buildOptionsPrompt(trust.appLabel)
            respond(if (tip != null) "$tip $base" else base, true)
        }
    }

    fun payWithCash(
        appContext: Context,
        allowExtraFee: Boolean,
        setCashAppName: (String) -> Unit,
        respond: (String, Boolean) -> Unit,
        askConfirm: (String, String, String) -> Unit
    ) {
        val svc = BondhuAccessibilityService.instance
        if (svc == null) {
            respond("Cash বেছে নিতে Family Setup → Auto-Tap Helper চালু করুন।", false)
            return
        }
        val local = svc.captureLocalOnlyScreenElements()
        if (local == null) {
            respond("এই স্ক্রিনটি পড়তে পারছি না — দয়া করে নিজে Cash বেছে নিন।", false)
            return
        }
        val (pkg, els) = local
        val report = CheckoutFeeInspector.inspect(els.joinToString("\n") { it.label })
        val trust = AppLegitimacyChecker.evaluate(appContext, pkg)
        setCashAppName(trust.appLabel)
        if (report.hasExtraCashFee && !allowExtraFee) {
            respond(report.buildWarningMessage(trust.appLabel), true)
            return
        }
        val addrNote = report.deliveryAddressHint?.let { " ডেলিভারি ঠিকানা: '$it'।" }.orEmpty()
        val feeNote = if (report.hasExtraCashFee && allowExtraFee) {
            " (অতিরিক্ত ${report.codExtraFeeRs?.let { "₹$it" } ?: "ফি"} সহ)"
        } else ""
        val totalStr = report.totalAmountRs?.let { " (₹$it)" }.orEmpty()
        askConfirm(
            "${trust.appLabel}-এ Cash on Delivery$totalStr$feeNote বেছে নেব?$addrNote Yes বা No বলুন।",
            "CASH_SELECT_CONFIRMED",
            "Choose Cash"
        )
    }

    fun payWithCard(
        appContext: Context,
        prefs: AppPrefs,
        vaultStore: VaultStore,
        logsStore: AppLogsStore,
        cardHint: String,
        userOverrodeWarning: Boolean,
        setPendingPlan: (List<PlannedCardFieldFill>, String, Int?) -> Unit,
        respond: (String, Boolean) -> Unit,
        askConfirm: (String, String, String) -> Unit
    ) {
        val svc = BondhuAccessibilityService.instance
        if (svc == null) {
            respond("কার্ড বসানোর জন্য Family Setup → Auto-Tap Helper চালু করুন।", false)
            return
        }
        val cards = vaultStore.loadCards()
        val chosen = SafeCardPaymentEngine.pickCard(cards, cardHint)
        if (chosen == null) {
            respond("Family Setup → Vault-এ আগে একটি Debit বা Credit কার্ড সেভ করে দিন।", false)
            return
        }
        val local = svc.captureLocalOnlyScreenElements()
        if (local == null) {
            respond("ব্যাংক বা লক করা পেমেন্ট স্ক্রিনটি অটো-ফিল করা যায় না — দয়া করে নিজে লিখুন বা ফ্যামিলিকে ডাকুন।", false)
            return
        }
        val (pkg, els) = local
        val report = CheckoutFeeInspector.inspect(els.joinToString("\n") { it.label })
        val trust = AppLegitimacyChecker.evaluate(appContext, pkg)
        val decision = SafeCardPaymentEngine.evaluateGate(
            trust = trust,
            amountRs = report.totalAmountRs,
            maxLimitRs = prefs.maxPaymentLimitRs,
            isP2PTransfer = report.isP2PTransferScreen,
            userOverrodeWarning = userOverrodeWarning
        )
        when (decision) {
            is PaymentGateDecision.HardBlocked -> {
                logsStore.logActivity("Blocked payment on ${trust.appLabel}: ${decision.reason.take(60)}", "PRIVACY")
                FamilyAlertHelper.postLocalAlert(appContext, "Bondhu Payment Stopped", decision.reason)
                respond(decision.reason, false)
                return
            }
            is PaymentGateDecision.NeedsWarningOverride -> {
                logsStore.logActivity("Trust/cap warning on ${trust.appLabel} (${trust.level})", "PRIVACY")
                askConfirm(decision.warning, "OVERRIDE_CARD_PAY:$cardHint", "Confirm Payment")
                return
            }
            PaymentGateDecision.Allowed -> { /* proceed safely */ }
        }
        val plan = SafeCardPaymentEngine.planCardFill(els, chosen)
        if (plan.isEmpty()) {
            respond("এই স্ক্রিনে কার্ড নম্বর/CVV ঘরগুলো দেখতে পাচ্ছি না। কার্ড অপশনটি খুললে আবার বলুন 'Pay with card'।", false)
            return
        }
        setPendingPlan(plan, pkg, report.totalAmountRs)
        val amtText = report.totalAmountRs?.let { " ₹$it দিতে" } ?: ""
        val addrNote = report.deliveryAddressHint?.let { " ডেলিভারি ঠিকানা: '$it'।" }.orEmpty()
        val masked = SafeCardPaymentEngine.maskedCardSummary(chosen)
        askConfirm(
            "${trust.appLabel}-এ$amtText $masked কার্ডের তথ্য অফলাইনে বসাব?$addrNote (কোনো তথ্য AI-তে যাবে না, OTP এলে আগে জিজ্ঞেস করব!) Yes বা No বলুন।",
            "CARD_FILL_CONFIRMED",
            "Fill $masked"
        )
    }

    fun billOrServiceShortcut(
        appContext: Context,
        vaultStore: VaultStore,
        logsStore: AppLogsStore,
        category: String,
        respond: (String) -> Unit
    ) {
        val env = PhoneEnvironmentInspector.inspect(appContext)
        if (category == "INCOME_TAX") {
            val bill = vaultStore.loadHouseholdBills().firstOrNull { it.category == BillCategory.INCOME_TAX }
            val dueText = if (bill?.dueMonth != null && bill.dueDay != null) {
                "Reminder set for ${bill.dueDay}/${bill.dueMonth} every year."
            } else {
                "You can set the yearly Income Tax reminder inside Family Setup → Bills."
            }
            respond("Income Tax is a yearly reminder (incometax.gov.in). $dueText")
            return
        }
        if (category == "CREDIT_CARD_BILL") {
            val bbpsHub = env.bestBbpsBillHub
            if (bbpsHub != null) {
                logsStore.logActivity("Opened BBPS hub ${bbpsHub.second} for Credit Card Bill", "PAYMENT")
                respond(PhoneActions.openAppByPackage(appContext, bbpsHub.first, bbpsHub.second) + " Go to Bill Pay (BBPS) → Credit Card Bill to pay with Debit Card + OTP (or use your card issuer's official portal).")
            } else {
                respond("For Credit Card bills, use your card issuer's official Quick-Pay / BillDesk portal or BBPS inside MyJio/Airtel Thanks (RuPay/Debit Card + OTP). For bank apps, say 'Banking mode' first.")
            }
            return
        }
        if (category == "RECHARGE" && env.bestRechargeApp != null) {
            val (pkg, label) = env.bestRechargeApp
            logsStore.logActivity("Opened SIM-matched recharge app: $label (${env.simCarrier})", "PAYMENT")
            respond(PhoneActions.openAppByPackage(appContext, pkg, label) + " (Detected SIM: ${env.simCarrier}.) Check your active plan, pick your recharge plan, and say 'Check fees' or 'Pay with card' at checkout.")
            return
        }
        val candidates = OfficialSourceWhitelist.CATEGORY_APP_CANDIDATES[category].orEmpty()
        val installed = candidates.firstOrNull { (pkg, _) ->
            appContext.packageManager.getLaunchIntentForPackage(pkg) != null
        } ?: env.bestBbpsBillHub
        if (installed != null) {
            logsStore.logActivity("Opened official $category app: ${installed.second}", "PAYMENT")
            respond(PhoneActions.openAppByPackage(appContext, installed.first, installed.second) + " When you reach the payment page, say 'Check fees' or 'Pay with card'.")
        } else {
            val suggestions = candidates.joinToString(" / ") { it.second }.ifBlank { "MyJio / official provider app" }
            respond("Could not find an official app for $category. Please install $suggestions (for safety I never use unknown payment links).")
        }
    }

    fun triggerFillForm(
        vaultStore: VaultStore,
        logsStore: AppLogsStore,
        setFormPlan: (List<PlannedFieldFill>) -> Unit,
        respond: (String) -> Unit,
        askConfirm: (String, String, String) -> Unit
    ) {
        val svc = BondhuAccessibilityService.instance
        if (svc == null) {
            respond("ফর্ম পূরণ করতে Family Setup → Auto-Tap Helper চালু করুন।")
            return
        }
        val snap = svc.captureScreenMap()
        if (snap == null || snap.elements.isEmpty()) {
            respond("এই স্ক্রিনে কোনো ফর্ম খুঁজে পাইনি।")
            return
        }
        if (snap.isBlocked) {
            logsStore.logActivity("Blocked form-fill on payment/banking screen: ${snap.packageName}", "PRIVACY")
            respond("এটি ব্যাংক বা পেমেন্ট স্ক্রিন — নিরাপত্তার জন্য এখানে অটো-ফিল করছি না।")
            return
        }
        val plan = VaultFormFiller.planFormFill(snap.elements, vaultStore.loadEntries())
        if (plan.isEmpty()) {
            respond("এই ফর্মের কোনো ঘরের সাথে Vault-এর তথ্য মেলেনি।")
            return
        }
        setFormPlan(plan)
        val fieldsSummary = plan.joinToString(", ") { it.safeMask }
        askConfirm(
            "আমি অফলাইনে এই ঘরগুলো পূরণ করতে পারি: $fieldsSummary। পূরণ করব? (Submit করব না!) Yes বা No বলুন।",
            "FILL_FORM_CONFIRMED",
            "Fill ${plan.size} field(s)"
        )
    }
}
