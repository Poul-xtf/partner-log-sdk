package dev.applog.sdk.core

import java.util.Locale

/** Removes common credentials before a record leaves the target process. */
class RedactionPolicy(
    headerNames: Set<String> = DEFAULT_HEADER_NAMES,
    queryNames: Set<String> = DEFAULT_QUERY_NAMES,
) {
    private val privateHeaders = headerNames.mapTo(mutableSetOf()) { it.lowercase(Locale.ROOT) }
    private val privateQueries = queryNames.mapTo(mutableSetOf()) { it.lowercase(Locale.ROOT) }

    fun header(name: String, value: String): String =
        if (name.lowercase(Locale.ROOT) in privateHeaders) REDACTED else value

    fun isPrivateQuery(name: String): Boolean = name.lowercase(Locale.ROOT) in privateQueries

    companion object {
        const val REDACTED = "[REDACTED]"

        val DEFAULT_HEADER_NAMES = setOf(
            "authorization", "proxy-authorization", "cookie", "set-cookie",
            "x-api-key", "x-auth-token",
        )
        val DEFAULT_QUERY_NAMES = setOf(
            "token", "access_token", "refresh_token", "api_key", "apikey", "password", "secret",
            "accesstoken", "refreshtoken", "id_token", "client_secret", "secret_key", "authorization",
            "passcode", "pin", "otp",
        )
    }
}
