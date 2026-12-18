package com.autostatistic.shared.domain

import java.security.MessageDigest
import java.util.HexFormat

@JvmInline
value class SecretToken(
    val value: String,
) {
    override fun toString(): String = "SecretToken(***)"

    fun hash(): TokenHash =
        TokenHash(
            HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))),
        )

    companion object {
        private val FORMAT = Regex("^[A-Za-z0-9_-]{43}$")

        fun parse(raw: String): SecretToken? = raw.takeIf(FORMAT::matches)?.let(::SecretToken)
    }
}

@JvmInline
value class TokenHash(
    val value: String,
) {
    override fun toString(): String = "TokenHash(***)"
}
