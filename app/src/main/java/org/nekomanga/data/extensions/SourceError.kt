package org.nekomanga.data.extensions

import eu.kanade.tachiyomi.network.HttpException
import org.nekomanga.R

private val httpStatus = Regex("""(?i)\bHTTP(?:/\d(?:\.\d)?)?\s+(?:error\s*:?\s*)?(401|403)\b""")
private val signInRequired =
    Regex(
        """(?<!\p{L})(?:unauthorized|not authenticated|please (?:log in|sign in)|(?:login|log in|sign in|authentication|authorization) required|must (?:log in|sign in|be logged in)|войдите|авторизуйтесь|не авторизован[ыа]?|(?:нужна|требуется|необходима) авторизация|необходимо (?:войти|авторизоваться))(?!\p{L})""",
        RegexOption.IGNORE_CASE,
    )

// Keep only the most useful hint when details and chapters fail independently.
internal enum class SourceError(val messageRes: Int) {
    Other(R.string.mi_source_error),
    Restricted(R.string.mi_source_restricted),
    Challenge(R.string.mi_source_challenge),
    SignIn(R.string.mi_source_sign_in),
    WebLogin(R.string.mi_source_web_login),
}

internal class SourceUpdateFailure(val reason: SourceError) : Exception()

internal fun Throwable.sourceError(): SourceError {
    var result = SourceError.Other
    for (error in generateSequence(this) { it.cause }.take(8)) {
        if (error is SourceUpdateFailure) return error.reason
        val text = error.message.orEmpty().take(1024).lowercase()
        if (
            "cloudflare" in text &&
                listOf("challenge", "bypass", "verification", "проверк").any { it in text }
        )
            result = maxOf(result, SourceError.Challenge)
        // Some sources suggest WebView authentication even for HTTP 404.
        if (
            "webview" in text &&
                ("авториз" in text || "log in" in text || "login" in text || "sign in" in text)
        )
            return SourceError.WebLogin
        val code =
            (error as? HttpException)?.code
                ?: httpStatus.find(text)?.groupValues?.get(1)?.toIntOrNull()
        if (code == 401 || signInRequired.containsMatchIn(text)) result = SourceError.SignIn
        if (code == 403 || text == "forbidden") result = maxOf(result, SourceError.Restricted)
    }
    return result
}

internal fun Throwable.sourceErrorRes(): Int = sourceError().messageRes
