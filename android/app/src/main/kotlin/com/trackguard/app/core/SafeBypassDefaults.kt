package com.trackguard.app.core

/**
 * HARD ZERO-TOUCH SAFETY LIST:
 * Standalone payment, UPI, wallet, and major banking apps are excluded via
 * VpnService.Builder.addDisallowedApplication() so their packets NEVER even
 * enter TrackGuard's local VPN tunnel.
 */
object SafeBypassDefaults {

    /** Known standalone UPI, payment, wallet, and major Indian banking packages. */
    val ZERO_TOUCH_PAYMENT_PACKAGES: Set<String> = setOf(
        // UPI & Payment apps
        "com.google.android.apps.nbu.paisa.user", // Google Pay
        "com.phonepe.app",                        // PhonePe
        "net.one97.paytm",                        // Paytm
        "com.paytm.business",                     // Paytm for Business
        "in.org.npci.upiapp",                     // BHIM
        "com.dreamplug.androidapp",               // CRED
        "com.mobikwik_new",                       // MobiKwik
        "com.freecharge.android",                 // Freecharge
        "com.csam.icici.bank.imobile",            // ICICI iMobile Pay
        "in.amazon.mShop.android.business.shopping", // Amazon Business (if any)
        "com.naviapp",                            // Navi
        "indwin.c3.shareapp",                     // Slice
        "money.jupiter",                          // Jupiter
        "com.epifi.paisa",                        // Fi Money
        "com.popclub.android",                    // POP UPI
        "com.super.money",                        // super.money
        "com.fampay.in",                          // FamPay
        "com.bharatpe.app",                       // BharatPe
        "com.razorpay.payments",                  // Razorpay
        "com.pine.labs",                          // Pine Labs
        "com.whatsapp.w4b",                       // (optional safe payment check)

        // Major Indian Banks
        "com.sbi.lotusintouch",                   // SBI YONO
        "com.sbi.SBIFreedomPlus",                 // YONO Lite SBI
        "com.snapwork.hdfc",                      // HDFC Bank MobileBanking
        "com.hdfcbank.payzapp",                   // PayZapp
        "com.axis.mobile",                        // Axis Mobile
        "com.msf.kbank.mobile",                   // Kotak 811 / Mobile Banking
        "com.kotak.bank",                         // Kotak Neo/Bank
        "com.Version1",                           // PNB One
        "com.bankofbaroda.mconnect",              // bob World
        "com.canarabank.mobility",                // Canara ai1
        "com.infrasoft.uboi",                     // Union Bank Vyom
        "com.idbi.mpassbook",                     // IDBI
        "com.idfcfirstbank.optimus",              // IDFC FIRST
        "com.indusind.mobile",                    // IndusMobile
        "com.yesbank",                            // YES Bank
        "com.rblbank.mobank",                     // RBL MoBank
        "com.fedmobile",                          // FedMobile
        "com.fss.pnbpsp",                         // PNB UPI
        "com.aubank.aumobile",                    // AU 0101
        "com.bandhanbank.mobile",                 // Bandhan Bank
        "com.sc.mobile.in",                       // Standard Chartered IN
        "com.citi.mobile.in",                     // Citibank IN
        "com.hsbc.hsbcindia",                     // HSBC India

        // International payment/banking
        "com.paypal.android.p2pmobile",
        "com.venmo",
        "com.squareup.cash",
        "com.revolut.revolut",
        "com.wise.android"
    )

    /**
     * Core shopping/super-apps that bundle UPI inside the same APK as retail shopping.
     * They are NOT excluded by default so their shopping trackers can be blocked,
     * and the UI highlights a 1-tap "Pause 5 min for payment" reminder for them.
     */
    val HYBRID_SHOPPING_UPI_PACKAGES: Set<String> = setOf(
        "com.flipkart.android",
        "in.amazon.mShop.android.shopping",
        "com.amazon.mShop.android.shopping",
        "com.myntra.android",
        "com.meesho.supply",
        "com.ril.ajio",
        "com.application.zomato",
        "in.swiggy.android",
        "com.bigbasket.mobileapp",
        "com.grofers.customerapp"
    )

    /** Critical system apps that should never be tunnel-broken (e.g., emergency/IMS/Play Store updates). */
    val SYSTEM_SAFE_PACKAGES: Set<String> = setOf(
        "com.android.vending", // Play Store downloads (optional user override if desired)
        "com.google.android.gms.location.history",
        "com.android.phone",
        "com.android.mms",
        "com.android.server.telecom"
    )

    /** Fallback push/connectivity allowlist (merged with trackers_core.json safeAllowlist). */
    val DEFAULT_SAFE_ALLOWLIST: Set<String> = setOf(
        "mtalk.google.com",
        "fcm.googleapis.com",
        "fcmtoken.googleapis.com",
        "connectivitycheck.gstatic.com",
        "connectivitycheck.android.com",
        "npci.org.in",
        "upi.npci.org.in"
    )

    private val PAYMENT_NAME_KEYWORDS = listOf(
        "upi", "bhim", "paytm", "phonepe", "gpay", "google pay", "payzapp",
        "netbanking", "mobile banking", "imobile", "yono", "hdfc bank", "icici",
        "sbi ", "axis mobile", "kotak", "idfc", "indusind", "canara", "bob world",
        "bank of ", "union bank", "federal bank", "rbl bank", "au 0101", "cred"
    )

    private val PAYMENT_PACKAGE_TOKENS = listOf(
        ".upi", ".bank", "banking", "netbank", "mobank", "imobile",
        "payzapp", "phonepe", "paytm", "paisa", "wallet", "npci", "bhim"
    )

    /**
     * Heuristic helper so newly installed bank/UPI apps are automatically flagged
     * as payment-sensitive and offered/protected under Zero-Touch bypass.
     */
    fun isLikelyPaymentOrBankingApp(packageName: String, appLabel: String): Boolean {
        val pkg = packageName.lowercase()
        if (pkg in ZERO_TOUCH_PAYMENT_PACKAGES) return true
        if (pkg in HYBRID_SHOPPING_UPI_PACKAGES) return false

        val label = appLabel.lowercase()
        if (PAYMENT_PACKAGE_TOKENS.any { pkg.contains(it) }) return true
        return PAYMENT_NAME_KEYWORDS.any { label.contains(it) }
    }

    fun isHybridShoppingUpi(packageName: String): Boolean {
        return packageName.lowercase() in HYBRID_SHOPPING_UPI_PACKAGES
    }
}
