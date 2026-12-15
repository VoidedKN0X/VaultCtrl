package com.vknxworks.vaultctrl.autofill

import android.app.assist.AssistStructure
import android.text.InputType
import android.view.View
import android.view.autofill.AutofillId

/**
 * Finds the login fields in a screen another app (or a browser) asks Android to fill: password fields by their
 * autofill hints, input type or HTML type, username fields by their hints, input type, HTML type and name, or as the
 * text field just before a password field. Also the website's domain, when the screen is a web page.
 */
class AutofillParser(structure: AssistStructure) {
    val usernameIds = mutableListOf<AutofillId>()
    val passwordIds = mutableListOf<AutofillId>()
    var webDomain: String? = null
        private set
    var webScheme: String? = null
        private set
    val packageName: String = structure.activityComponent?.packageName ?: ""
    /** Every text field in order, for "the field before the password". */
    private val textFields = mutableListOf<Pair<AutofillId, Boolean>>()

    init {
        for (i in 0 until structure.windowNodeCount) walk(structure.getWindowNodeAt(i).rootViewNode)
        if (usernameIds.isEmpty() && passwordIds.isNotEmpty()) {
            val firstPw = textFields.indexOfFirst { it.second }
            if (firstPw > 0) usernameIds += textFields[firstPw - 1].first
        }
    }

    val isEmpty get() = usernameIds.isEmpty() && passwordIds.isEmpty()
    val allIds get() = (usernameIds + passwordIds).distinct()

    private fun walk(node: AssistStructure.ViewNode) {
        if (webDomain == null && !node.webDomain.isNullOrBlank()) {
            webDomain = node.webDomain
            webScheme = node.webScheme
        }
        val id = node.autofillId
        if (id != null && node.autofillType == View.AUTOFILL_TYPE_TEXT && node.visibility == View.VISIBLE) {
            val kind = classify(node)
            when (kind) {
                Kind.PASSWORD -> passwordIds += id
                Kind.USERNAME -> usernameIds += id
                Kind.OTHER -> {}
            }
            if (kind != Kind.OTHER || isPlainText(node)) textFields += id to (kind == Kind.PASSWORD)
        }
        for (i in 0 until node.childCount) walk(node.getChildAt(i))
    }

    private enum class Kind { USERNAME, PASSWORD, OTHER }

    private fun isPlainText(node: AssistStructure.ViewNode): Boolean {
        val t = node.inputType
        return t and InputType.TYPE_MASK_CLASS == InputType.TYPE_CLASS_TEXT || node.htmlInfo?.attributes?.any { it.first == "type" && it.second == "text" } == true
    }

    private fun classify(node: AssistStructure.ViewNode): Kind {
        val hints = node.autofillHints?.map { it.lowercase() } ?: emptyList()
        if (hints.any { it.contains("password") }) return if (hints.any { it.contains("new") }) Kind.PASSWORD else Kind.PASSWORD
        if (hints.any { it == "username" || it.contains("email") || it == "emailaddress" || it == View.AUTOFILL_HINT_USERNAME.lowercase() }) return Kind.USERNAME
        val html = node.htmlInfo?.attributes?.associate { it.first.lowercase() to (it.second ?: "").lowercase() } ?: emptyMap()
        when (html["type"]) {
            "password" -> return Kind.PASSWORD
            "email" -> return Kind.USERNAME
        }
        val autocomplete = html["autocomplete"] ?: ""
        if (autocomplete.contains("password")) return Kind.PASSWORD
        if (autocomplete.contains("username") || autocomplete.contains("email")) return Kind.USERNAME
        val t = node.inputType
        val variation = t and InputType.TYPE_MASK_VARIATION
        val cls = t and InputType.TYPE_MASK_CLASS
        if (cls == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD)) return Kind.PASSWORD
        if (cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD) return Kind.PASSWORD
        if (cls == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS)) return Kind.USERNAME
        val words = listOfNotNull(node.idEntry, node.hint, html["name"], html["id"]).joinToString(" ").lowercase()
        if (words.contains("password") || words.contains("passwd") || words.contains("wachtwoord") || words.contains("passwort") || words.contains("mot de passe")) return Kind.PASSWORD
        if (listOf("user", "email", "e-mail", "login", "account", "gebruiker", "benutzer", "identifiant").any { words.contains(it) }) return Kind.USERNAME
        return Kind.OTHER
    }
}
