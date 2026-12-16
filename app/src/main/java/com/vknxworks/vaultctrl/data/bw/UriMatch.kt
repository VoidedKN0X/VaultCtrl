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
     * still search for a login yourself in "Open VaultCtrl" (security review: autofill phishing). The name alone
     * isn't enough (a sideloaded app could take a browser's package name when that browser isn't installed): the
     * app's signing certificate is checked too, see [BROWSER_CERTS] and the autofill package's BrowserTrust.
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
    /**
     * The SHA-256 of the signing certificates of the browsers above, where they are published: Google's list of
     * browsers allowed to ask for passkeys (gstatic.com/gpm-passkeys-privileged-apps/apps.json) and Bitwarden's
     * community list (F-Droid builds), read on 2026-12-16; release certificates only. A browser in
     * [TRUSTED_BROWSERS] without an entry here has no published certificate: it counts when it came with the phone,
     * or after you confirmed it once.
     */
    val BROWSER_CERTS: Map<String, Set<String>> = mapOf(
        "app.vanadium.browser" to setOf("c6adb8b83c6d4c17d292afde56fd488a51d316ff8f2c11c5410223bff8a7dbb3"),
        "com.android.browser" to setOf("c9009d01ebf9f5d0302bc71b2fe9aa9a47a432bba17308a3111b75d7b2149025"),
        "com.android.chrome" to setOf("f0fd6c5b410f25cb25c3b53346c8972fae30f8ee7411df910480ad6b2d60db83"),
        "com.brave.browser" to setOf("9c2db70513515fdbfbbc585b3edf3d7123d4dc67c94ffd306361c1d79bbf18ac"),
        "com.brave.browser_beta" to setOf("9c2db70513515fdbfbbc585b3edf3d7123d4dc67c94ffd306361c1d79bbf18ac"),
        "com.brave.browser_nightly" to setOf("9c2db70513515fdbfbbc585b3edf3d7123d4dc67c94ffd306361c1d79bbf18ac"),
        "com.chrome.beta" to setOf("3d7a1223019aa39d9ea0e3436ab7c0896bfb4fb679f4de5fe7c23f326c8f994a", "da633d34b69e63ae2103b49d53ce052fc5f7f3c53aab94fdc2a208bdfd14249c"),
        "com.chrome.canary" to setOf("2019dfa1fb23efbf70c5bcd1443c5beab04f3f2ff4366e9ac1e3457639a24cfc"),
        "com.chrome.dev" to setOf("3d7a1223019aa39d9ea0e3436ab7c0896bfb4fb679f4de5fe7c23f326c8f994a", "9044ee5fee4bbc5e21dd44665431c4eb1f1f71a32716a0bc927bcbb39233cabf"),
        "com.duckduckgo.mobile.android" to setOf("bb7bb31c573c46a1da7fc5c528a6acf432108456feec50810c7f33694eb3d2d4"),
        "com.microsoft.emmx" to setOf("01e1999710a82c2749b4d50c445dc85d670b6136089d0a766a73827c82a1eac9"),
        "com.microsoft.emmx.beta" to setOf("01e1999710a82c2749b4d50c445dc85d670b6136089d0a766a73827c82a1eac9"),
        "com.naver.whale" to setOf("0b8b8523bb4aeffa346e4bdd4fbf7d193450569aa14aaad4adfd94a3f7b227bb"),
        "com.opera.browser" to setOf("5d6afbf87f652af04647ada0df634cf22370900b164b09d50bd23aa2cb5285b8"),
        "com.opera.browser.beta" to setOf("5d6afbf87f652af04647ada0df634cf22370900b164b09d50bd23aa2cb5285b8"),
        "com.opera.mini.native" to setOf("57acbc525f1b2ebd19196cd6f014397cc910fd18841e0ae850febc3e1e593ff2"),
        "com.sec.android.app.sbrowser" to setOf("34df0e7a9f1cf1892e45c056b4973cd81ccf148a4050d11aea4ac5a65f900a42"),
        "com.sec.android.app.sbrowser.beta" to setOf("34df0e7a9f1cf1892e45c056b4973cd81ccf148a4050d11aea4ac5a65f900a42"),
        "com.vivaldi.browser" to setOf("e8a78544655ba8c09817f732768f5689b1662ec4b2bc5a0bc0ec138d33ca3d1e"),
        "com.vivaldi.browser.snapshot" to setOf("e8a78544655ba8c09817f732768f5689b1662ec4b2bc5a0bc0ec138d33ca3d1e"),
        "com.yandex.browser" to setOf("aca405ded8b25cb2e8c6da69425d2b4307d087c1276fc06ad5942731ccc51dba"),
        "io.github.forkmaintainers.iceraven" to setOf("9c0d22379f487b70a4f9f8bec0173cf91a1644f08f93385b5b782ce37660ba81"),
        "org.chromium.chrome" to setOf("c6adb8b83c6d4c17d292afde56fd488a51d316ff8f2c11c5410223bff8a7dbb3"),
        "org.cromite.cromite" to setOf("633fa41d8211d6d0916a819b89668c6de92e64232da67f9d16fd81c3b7e923ff"),
        "org.ironfoxoss.ironfox" to setOf("c5e291b5a571f9c8cd9a9799c2c94e02ec9703948893f2ca756d67b94204f904"),
        "org.mozilla.fenix" to setOf("5004779088e7f988d5bc5cc5f8798febf4f8cd084a1b2a46efd4c8ee4aeaf211"),
        "org.mozilla.fennec_aurora" to setOf("bc0488838d06f4ca6bf32386daab0dd8ebcf3e7730787459f62fb3cd14a1baaa"),
        "org.mozilla.fennec_fdroid" to setOf("06665358efd8ba05be236a47a12cb0958d7d75dd939d77c2b31f5398537ebdc5"),
        "org.mozilla.firefox" to setOf("a78b62a5165b4494b2fead9e76a280d22d937fee6251aece599446b2ea319b04"),
        "org.mozilla.firefox_beta" to setOf("a78b62a5165b4494b2fead9e76a280d22d937fee6251aece599446b2ea319b04"),
        "org.mozilla.focus" to setOf("6203a473be36d64ee37f87fa500edbc79eab930610ab9b9fa4ca7d5c1f1b4ffc"),
        "org.mozilla.klar" to setOf("6203a473be36d64ee37f87fa500edbc79eab930610ab9b9fa4ca7d5c1f1b4ffc"),
        "org.mozilla.reference.browser" to setOf("b00990e30f9d815d2ebc7b9bb221ce47e5c9d517aac70e7fd595b1e53e9a4b14"),
    )

    /** What is known about the app that asks: decided from its name and its signing certificates. */
    enum class Browser { TRUSTED, UNVERIFIED, NO }

    /**
     * Whether [packageName], signed with [certs] (SHA-256, lower-case hex), is one of the browsers: with the
     * published certificate; or, for a browser without one, preinstalled ([system]) or confirmed by you with this
     * certificate ([confirmed]). [UNVERIFIED][Browser.UNVERIFIED]: a browser's name, but nothing to back it.
     */
    fun browser(packageName: String, certs: Set<String>, system: Boolean, confirmed: String?): Browser {
        if (packageName !in TRUSTED_BROWSERS) return Browser.NO
        if (certs.isEmpty()) return Browser.UNVERIFIED
        val known = BROWSER_CERTS[packageName]
        if (known != null && certs.any { it in known }) return Browser.TRUSTED
        // The phone's maker put it there (their own build of it): it can't be a later sideload.
        if (system) return Browser.TRUSTED
        if (confirmed != null && confirmed in certs) return Browser.TRUSTED
        return Browser.UNVERIFIED
    }

    /**
     * The fill target for a request from [packageName]: its website only when the app is a browser whose identity
     * checked out ([trusted], from [browser]), otherwise the app itself, whatever domain it claims.
     */
    fun target(packageName: String, webDomain: String?, webScheme: String?, trusted: Boolean): Target =
        if (!webDomain.isNullOrBlank() && trusted && packageName in TRUSTED_BROWSERS) Target(null, webDomain, webScheme)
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
