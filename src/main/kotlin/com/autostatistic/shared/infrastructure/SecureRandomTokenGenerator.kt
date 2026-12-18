package com.autostatistic.shared.infrastructure

import com.autostatistic.shared.application.SecretTokenGenerator
import com.autostatistic.shared.domain.SecretToken
import org.springframework.stereotype.Component
import java.security.SecureRandom
import java.util.Base64

@Component
class SecureRandomTokenGenerator : SecretTokenGenerator {
    private val random = SecureRandom()
    private val encoder = Base64.getUrlEncoder().withoutPadding()

    override fun generate(): SecretToken =
        SecretToken(encoder.encodeToString(ByteArray(TOKEN_BYTES).also(random::nextBytes)))

    private companion object {
        const val TOKEN_BYTES = 32
    }
}
