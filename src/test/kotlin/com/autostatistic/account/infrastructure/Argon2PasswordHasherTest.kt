package com.autostatistic.account.infrastructure

import com.autostatistic.account.domain.CommonPasswords
import com.autostatistic.account.domain.PasswordPolicy
import com.autostatistic.account.domain.RawPassword
import com.autostatistic.shared.application.SecretTokenGenerator
import com.autostatistic.shared.domain.SecretToken
import io.kotest.assertions.arrow.core.shouldBeRight
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldStartWith

class Argon2PasswordHasherTest :
    FunSpec({
        test("Argon2id encodes configured parameters and generates a new salt for each hash") {
            val hasher = Argon2PasswordHasher(SecretTokenGenerator { SecretToken("x".repeat(43)) })
            val raw = RawPassword(" надёжная тестовая фраза ")
            val valid = PasswordPolicy.validate(raw, null, CommonPasswords { false }).shouldBeRight()
            val first = hasher.hash(valid)
            val second = hasher.hash(valid)

            first.value shouldStartWith "{argon2id-v1}\$argon2id\$v=19\$m=19456,t=2,p=1\$"
            first shouldNotBe second
            hasher.matches(raw, first) shouldBe true
            hasher.matches(RawPassword(raw.value.trim()), first) shouldBe false
            hasher.matchesDummy(raw)
        }
    })
