package com.vknxworks.vaultctrl.data.bw

import java.net.URI

/**
 * Which logins fit the app or website that asks Android's autofill (Bitwarden's URI match detection: 0 base domain,
 * 1 host, 2 starts with, 3 exact, 4 regular expression, 5 never; no value means the default from Settings).
 *
 * - An app is only ever matched by an `androidapp://<package>` website on the login, never by guessing from the
 *   package name, so an app can't get the password of a website it merely resembles.
 * - A website is identified by the domain the browser reports. "Base domain" compares registrable domains; the
 *   public suffixes that matter for that are built in (the common two-level country suffixes and the shared hosting
 *   domains where unrelated sites sit side by side), not the whole Public Suffix List.
 */
object UriMatch {
    const val DOMAIN = 0
    const val HOST = 1
    const val STARTS_WITH = 2
    const val EXACT = 3
    const val REGEX = 4
    const val NEVER = 5

    /** Where the fill request comes from: an app's package, or a website's scheme and host. */
    data class Target(val packageName: String?, val webHost: String?, val webScheme: String? = "https") {
        val isWeb get() = !webHost.isNullOrBlank()
        val url: String get() = if (isWeb) "${webScheme ?: "https"}://${webHost!!.lowercase()}" else "androidapp://${packageName ?: ""}"
    }

    /** Suffixes under which every label is a separate owner (a subset of the Public Suffix List). */
    private val MULTI_SUFFIXES = setOf(
        "co.uk", "org.uk", "ac.uk", "gov.uk", "me.uk", "net.uk", "ltd.uk", "plc.uk", "sch.uk",
        "com.au", "net.au", "org.au", "edu.au", "gov.au", "co.nz", "org.nz", "net.nz", "govt.nz",
        "co.jp", "ne.jp", "or.jp", "ac.jp", "go.jp", "co.kr", "or.kr", "com.br", "net.br", "org.br", "gov.br",
        "com.cn", "net.cn", "org.cn", "gov.cn", "com.hk", "com.tw", "com.sg", "com.my", "co.in", "net.in", "org.in", "gov.in",
        "co.za", "org.za", "com.mx", "com.ar", "com.tr", "co.il", "org.il", "com.ua", "co.id", "or.id", "com.ph", "com.vn",
        "com.pl", "net.pl", "org.pl", "co.at", "or.at", "com.es", "com.pt", "com.gr", "com.ru", "com.sa", "com.eg",
        "gv.at", "ac.be", "co.th", "in.th",
        // Shared hosting: unrelated sites live under these.
        "github.io", "gitlab.io", "blogspot.com", "herokuapp.com", "netlify.app", "vercel.app", "pages.dev", "workers.dev",
        "web.app", "firebaseapp.com", "appspot.com", "azurewebsites.net", "cloudfront.net", "s3.amazonaws.com",
        "onrender.com", "fly.dev", "glitch.me", "repl.co", "wordpress.com", "tumblr.com", "neocities.org", "codeberg.page",
        "duckdns.org", "no-ip.org", "ddns.net", "dyndns.org", "myfritz.net", "synology.me", "tailscale.net", "ts.net",
    )

    /**
     * Second-level labels that, under a two-letter country TLD, are (nearly always) a public registry: "com.co",
     * "co.ke", "org.ng", "gob.mx"… (security review: without this, every site under a country suffix missing from
     * [MULTI_SUFFIXES] shared one "base domain", so a login for bank.com.co was offered on evil.com.co). Erring this
     * way only means two hosts under a rare private "co.xx"-style domain aren't treated as one site.
     */
    private val GENERIC_SLDS = setOf("com", "net", "org", "co", "ac", "gov", "govt", "edu", "or", "ne", "go", "gob", "mil", "nic", "ltd", "plc", "sch", "gv")

    /**
     * The apps whose reported website (AssistStructure's web domain) is believed: browsers. Any app can put any
     * domain in its own screen's structure (ViewStructure.setWebDomain), so a web domain from another app is
     * ignored and that app is treated as an app: only logins with its `androidapp://` package match, and you can
     * still search for a login yourself in "Open VaultCtrl" (security review: autofill phishing). Package names
     * only: a sideloaded app could take a browser's package name when that browser isn't installed.
     */
    val TRUSTED_BROWSERS = setOf(
        "com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary", "org.chromium.chrome",
        "org.mozilla.firefox", "org.mozilla.firefox_beta", "org.mozilla.fenix", "org.mozilla.fennec_aurora", "org.mozilla.fennec_fdroid",
        "org.mozilla.focus", "org.mozilla.klar", "org.mozilla.reference.browser", "us.spotco.fennec_dos", "org.ironfoxoss.ironfox",
        "io.github.forkmaintainers.iceraven", "org.torproject.torbrowser", "org.torproject.torbrowser_alpha", "org.gnu.icecat",
        "com.brave.browser", "com.brave.browser_beta", "com.brave.browser_nightly", "com.vivaldi.browser", "com.vivaldi.browser.snapshot",
        "com.opera.browser", "com.opera.browser.beta", "com.opera.mini.native", "com.opera.gx", "com.microsoft.emmx", "com.microsoft.emmx.beta",
        "com.duckduckgo.mobile.android", "com.sec.android.app.sbrowser", "com.sec.android.app.sbrowser.beta", "com.kiwibrowser.browser",
        "app.vanadium.browser", "org.bromite.bromite", "org.cromite.cromite", "com.ecosia.android", "com.yandex.browser", "com.naver.whale",
        "mark.via", "mark.via.gp", "com.mi.globalbrowser", "com.huawei.browser", "com.stoutner.privacybrowser.standard", "acr.browser.lightning",
        "net.slions.fulguris.full.fdroid", "net.slions.fulguris.full.download", "com.cookiegames.smartcookie", "de.baumann.browser",
        "com.qwant.liberty", "com.android.browser",
    )

    /**
     * The fill target for a request from [packageName]: its website only when the app is a browser ([TRUSTED_BROWSERS]),
     * otherwise the app itself, whatever domain it claims.
     */
    fun target(packageName: String, webDomain: String?, webScheme: String?): Target =
        if (!webDomain.isNullOrBlank() && packageName in TRUSTED_BROWSERS) Target(null, webDomain, webScheme)
        else Target(packageName, null, null)

    fun isIp(host: String): Boolean = host.contains(':') || host.split('.').let { p -> p.size == 4 && p.all { it.toIntOrNull() in 0..255 } }

    /** The registrable domain ("login.example.co.uk" → "example.co.uk"); an IP address stays as it is. */
    fun baseDomain(host: String): String {
        val h = host.trim().trimEnd('.').lowercase()
        if (isIp(h)) return h
        val labels = h.split('.')
        // The longest built-in suffix the host ends with decides; otherwise the last two labels.
        for (n in 3 downTo 2) {
            if (labels.size >= n && labels.takeLast(n).joinToString(".") in MULTI_SUFFIXES) {
                return if (labels.size > n) labels.takeLast(n + 1).joinToString(".") else h
            }
        }
        // A country registry's generic second level ("com.co", "co.ke"): one label more.
        if (labels.size >= 3 && labels.last().length == 2 && labels[labels.size - 2] in GENERIC_SLDS) return labels.takeLast(3).joinToString(".")
        return if (labels.size <= 2) h else labels.takeLast(2).joinToString(".")
    }

    private fun parse(uri: String): URI? {
        val s = uri.trim()
        if (s.isEmpty()) return null
        val withScheme = if (s.contains("://")) s else "https://$s"
        return runCatching { URI(withScheme) }.getOrNull()
    }

    /** Whether one saved website [u] fits [t]. [defaultMatch] is the setting for websites without their own. */
    fun matches(u: Uri, t: Target, defaultMatch: Int?): Boolean {
        val type = u.match ?: defaultMatch ?: DOMAIN
        if (type == NEVER) return false
        val raw = u.uri.trim()
        if (raw.isEmpty()) return false
        if (type == REGEX) {
            if (raw.length > 1000) return false
            return runCatching { Regex(raw, RegexOption.IGNORE_CASE).containsMatchIn(t.url) }.getOrDefault(false)
        }
        if (raw.lowercase().startsWith("androidapp://")) {
            val pkg = raw.substring("androidapp://".length).trimEnd('/')
            return !t.isWeb && t.packageName != null && pkg.equals(t.packageName, ignoreCase = true)
        }
        if (!t.isWeb) return false
        val parsed = parse(raw) ?: return false
        if (parsed.scheme != "http" && parsed.scheme != "https") return false
        val host = parsed.host?.lowercase() ?: return false
        val page = t.webHost!!.lowercase().trimEnd('.')
        return when (type) {
            HOST -> host == page && parsed.port == -1
            STARTS_WITH -> {
                // Autofill only knows the page's scheme and host, so "starts with" can only be checked up to the end
                // of the host: a saved "https://bank.com" must not match "https://bank.com.evil.net" (security
                // review: a plain prefix test did), and a saved path can't be confirmed, so it doesn't match.
                val r = raw.lowercase().trimEnd('/')
                r == t.url
            }
            EXACT -> {
                val r = raw.lowercase().trimEnd('/')
                r == t.url
            }
            else -> host == page || baseDomain(host) == baseDomain(page)
        }
    }

    /** The live logins that fit [t], best first (an exact host before a base-domain match), then by name. */
    fun logins(items: List<Item>, t: Target, defaultMatch: Int?): List<Item> = items
        .filter { it.kind == ItemType.LOGIN && it.deleted == null && !it.broken && it.login.uris.any { u -> matches(u, t, defaultMatch) } }
        .sortedWith(compareBy({ item -> if (item.login.uris.any { u -> t.isWeb && parse(u.uri)?.host?.lowercase() == t.webHost?.lowercase() }) 0 else 1 }, { it.name.lowercase() }))
}
