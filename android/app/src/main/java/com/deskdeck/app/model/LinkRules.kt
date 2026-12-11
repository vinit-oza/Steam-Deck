package com.deskdeck.app.model

/** Which links a phone tile may open. Schemes that can reach files or arbitrary app components are refused. */
object LinkRules {
    private val blocked = setOf("file", "content", "intent", "javascript", "data", "android-app", "jar", "about")
    private val schemeRe = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*):(.+)$")

    sealed interface Result {
        data class Ok(val uri: String, val scheme: String) : Result
        data class Invalid(val message: String) : Result
    }

    /** For PC website tiles: only http/https, "www.youtube.com" becomes "https://www.youtube.com". */
    fun checkWeb(input: String?): Result = when (val r = check(input)) {
        is Result.Invalid -> r
        is Result.Ok -> when {
            r.scheme != "http" && r.scheme != "https" -> Result.Invalid("Use a web address such as www.youtube.com")
            r.uri.substringAfter("://").substringBefore('/').substringBefore('?').let { h -> '@' in h || '.' !in h } -> Result.Invalid("That doesn't look like a web address")
            else -> r
        }
    }

    fun check(input: String?): Result {
        val raw = input?.trim().orEmpty()
        if (raw.isEmpty()) return Result.Invalid("Enter a link")
        if (raw.any { it.isWhitespace() }) return Result.Invalid("Links can't contain spaces")
        val m = schemeRe.find(raw)
        // "example.com/page" without a scheme means a web page.
        if (m == null || (m.groupValues[1].contains('.') && !raw.contains("://"))) {
            return if (raw.contains('.')) Result.Ok("https://$raw", "https") else Result.Invalid("Use a full link, such as https://example.com")
        }
        val scheme = m.groupValues[1].lowercase()
        if (scheme in blocked) return Result.Invalid("$scheme: links aren't supported for safety")
        if ((scheme == "http" || scheme == "https") && !raw.contains("://")) return Result.Invalid("Use a full link, such as https://example.com")
        return Result.Ok(raw, scheme)
    }
}
