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
                val r = raw.lowercase()
                val pageUrl = t.url
                pageUrl.startsWith(r) || "$pageUrl/".startsWith(r)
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
