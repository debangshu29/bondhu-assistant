package com.bondhu.assistant.privacy

/**
 * Phase 4 Hard-Coded Official-Source Whitelist.
 * Card-filling & automated payment assistance ONLY run on verified official apps/domains.
 * Unknown/third-party apps or shady links are strictly refused so elderly users can't be tricked.
 */
object OfficialSourceWhitelist {

    val TRUSTED_PAYMENT_PACKAGES: Map<String, String> = mapOf(
        // Shopping & Grocery
        "in.amazon.mShop.android.shopping" to "Amazon",
        "com.flipkart.android" to "Flipkart",
        "com.bigbasket.mobileapp" to "BigBasket",
        "com.grofers.customerapp" to "Blinkit",
        "com.zeptoconsumerapp" to "Zepto",
        "com.jpl.jiomart" to "JioMart",
        // Food delivery
        "com.application.zomato" to "Zomato",
        "in.swiggy.android" to "Swiggy",
        // Cab & rides
        "com.ubercab" to "Uber",
        "com.olacabs.customer" to "Ola",
        "com.rapido.passenger" to "Rapido",
        // Telecom / Mobile recharge
        "com.jio.myjio" to "MyJio",
        "com.myairtelapp" to "Airtel Thanks",
        "com.mventus.selfcare.activity" to "Vi",
        // Gas booking (official oil PSUs)
        "cx.indianoil.in" to "IndianOil ONE (Indane)",
        "com.indianoil.indane" to "Indane",
        "com.hpcl.hpgas" to "HP Gas",
        "com.bpcl.smartfleet" to "Bharatgas",
        // Electricity (Bengal + major India utilities — verified real Play Store package for WBSEDCL!)
        "com.cesc.app" to "CESC",
        "in.wbsedcl.sahayogi" to "WBSEDCL Vidyut Sahayogi",
        "com.tatapower.app" to "Tata Power",
        // Trains, Insurance (optional backend) & Health
        "cris.org.in.prs.ima" to "IRCTC Rail Connect",
        "com.aranoah.healthkart.plus" to "Tata 1mg",
        "com.apollo.patientapp" to "Apollo 247",
        "com.practo.fabric" to "Practo",
        "com.lic.liccustomer" to "LIC Digital"
    )

    val TRUSTED_OFFICIAL_DOMAINS: Set<String> = setOf(
        "amazon.in", "flipkart.com", "zomato.com", "swiggy.com",
        "bigbasket.com", "blinkit.com", "zeptonow.com", "jiomart.com",
        "cx.indianoil.in", "myhpgas.in", "my.ebharatgas.com",
        "cesc.co.in", "wbsedcl.in", "bharatbillpay.com", "licindia.in",
        "irctc.co.in", "jio.com", "airtel.in", "myvi.in", "incometax.gov.in",
        "uber.com", "olacabs.com", "rapido.bike", "1mg.com", "apollo247.com"
    )

    val CATEGORY_APP_CANDIDATES: Map<String, List<Pair<String, String>>> = mapOf(
        "GAS" to listOf("cx.indianoil.in" to "IndianOil ONE", "com.hpcl.hpgas" to "HP Gas", "com.bpcl.smartfleet" to "Bharatgas", "com.jio.myjio" to "MyJio"),
        "ELECTRICITY" to listOf("in.wbsedcl.sahayogi" to "WBSEDCL Vidyut Sahayogi", "com.cesc.app" to "CESC", "com.tatapower.app" to "Tata Power", "com.jio.myjio" to "MyJio"),
        "RECHARGE" to listOf("com.jio.myjio" to "MyJio", "com.myairtelapp" to "Airtel Thanks", "com.mventus.selfcare.activity" to "Vi"),
        "AIRFIBER" to listOf("com.jio.myjio" to "MyJio", "com.myairtelapp" to "Airtel Thanks"),
        "FASTAG" to listOf("com.jio.myjio" to "MyJio", "com.myairtelapp" to "Airtel Thanks"),
        "GROCERY_10MIN" to listOf("com.flipkart.android" to "Flipkart", "com.grofers.customerapp" to "Blinkit", "com.zeptoconsumerapp" to "Zepto", "in.swiggy.android" to "Swiggy", "com.bigbasket.mobileapp" to "BigBasket", "com.aranoah.healthkart.plus" to "Tata 1mg", "com.apollo.patientapp" to "Apollo 247"),
        "LIC" to listOf("com.lic.liccustomer" to "LIC Digital", "com.jio.myjio" to "MyJio"),
        "CAB" to listOf("com.ubercab" to "Uber", "com.olacabs.customer" to "Ola", "com.rapido.passenger" to "Rapido"),
        "FOOD" to listOf("com.application.zomato" to "Zomato", "in.swiggy.android" to "Swiggy"),
        "GROCERY" to listOf("com.grofers.customerapp" to "Blinkit", "com.zeptoconsumerapp" to "Zepto", "com.flipkart.android" to "Flipkart", "com.bigbasket.mobileapp" to "BigBasket"),
        "SHOPPING" to listOf("in.amazon.mShop.android.shopping" to "Amazon", "com.flipkart.android" to "Flipkart"),
        "TRAIN" to listOf("cris.org.in.prs.ima" to "IRCTC Rail Connect"),
        "MEDICINE" to listOf("com.aranoah.healthkart.plus" to "Tata 1mg", "com.apollo.patientapp" to "Apollo 247", "com.grofers.customerapp" to "Blinkit", "com.zeptoconsumerapp" to "Zepto")
    )

    fun isTrustedPackageForPayment(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        if (PrivacyGatekeeper.isBlockedPackage(packageName)) return false
        return TRUSTED_PAYMENT_PACKAGES.containsKey(packageName)
    }

    fun friendlyNameForPackage(packageName: String?): String =
        TRUSTED_PAYMENT_PACKAGES[packageName] ?: packageName.orEmpty().ifBlank { "this app" }

    fun isTrustedUrl(url: String): Boolean {
        val low = url.trim().lowercase()
        val host = Regex("""^https://(?:www\.)?([^/:?#]+)""").find(low)?.groupValues?.get(1) ?: return false
        return TRUSTED_OFFICIAL_DOMAINS.any { host == it || host.endsWith(".$it") }
    }
}
