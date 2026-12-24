package com.flowget.app.core.common

/** URL/Header/日志脱敏：token、sign、cookie、Authorization 等参数。 */
object Redactor {
    private val sensitive = listOf("token", "sign", "signature", "cookie", "authorization", "auth", "key", "password", "pwd", "access_key", "secret")
    private val urlRegex = Regex("([?&])(${sensitive.joinToString("|")})=([^&#]*)", RegexOption.IGNORE_CASE)
    private val headerRegex = Regex("(?i)(cookie|authorization|x-auth[^:]*|token|sign)\\s*[:=]\\s*[^,;\\s]+")

    fun redactUrl(url: String): String = urlRegex.replace(url) { m -> "${m.groupValues[1]}${m.groupValues[2]}=***" }

    fun redactHeaders(headers: Map<String, String>): Map<String, String> = headers.mapValues { (k, v) ->
        if (sensitive.any { k.equals(it, true) || k.contains(it, true) }) "***" else v
    }

    fun redactText(text: String): String {
        var result = urlRegex.replace(text) { m -> "${m.groupValues[1]}${m.groupValues[2]}=***" }
        result = headerRegex.replace(result) { "***" }
        return result
    }
}
