package com.autostatistic.account.infrastructure

import com.autostatistic.account.domain.PasswordHash
import com.autostatistic.account.domain.PasswordHasher
import com.autostatistic.account.domain.RawPassword
import com.autostatistic.account.domain.ValidPassword
import com.autostatistic.shared.application.SecretTokenGenerator
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder
import org.springframework.security.crypto.password.DelegatingPasswordEncoder
import org.springframework.stereotype.Component

@Component
class Argon2PasswordHasher(
    tokens: SecretTokenGenerator,
) : PasswordHasher {
    private val encoder =
        DelegatingPasswordEncoder(
            ID,
            mapOf(ID to Argon2PasswordEncoder(SALT_BYTES, HASH_BYTES, LANES, MEMORY_KIB, ITERATIONS)),
        )
    private val dummyHash = encoder.encode(tokens.generate().value)

    override fun hash(password: ValidPassword): PasswordHash =
        PasswordHash(checkNotNull(encoder.encode(password.value)))

    override fun matches(
        password: RawPassword,
        hash: PasswordHash,
    ): Boolean = encoder.matches(password.value, hash.value)

    override fun matchesDummy(password: RawPassword) {
        encoder.matches(password.value, dummyHash)
    }

    private companion object {
        const val ID = "argon2id-v1"
        const val SALT_BYTES = 16
        const val HASH_BYTES = 32
        const val LANES = 1
        const val MEMORY_KIB = 19456
        const val ITERATIONS = 2
    }
}
