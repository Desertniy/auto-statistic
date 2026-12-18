package com.autostatistic.account.domain

import com.autostatistic.shared.domain.EmailAddress
import io.kotest.assertions.arrow.core.shouldBeLeft
import io.kotest.assertions.arrow.core.shouldBeRight
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class PasswordPolicyTest :
    FunSpec({
        val common = CommonPasswords { it.value.equals("password1234", ignoreCase = true) }
        val email = EmailAddress.parse("contact@example.com").shouldBeRight()

        fun validate(value: String) = PasswordPolicy.validate(RawPassword(value), email, common)

        test("length is counted in Unicode code points and whitespace is preserved") {
            validate("🙂".repeat(11)).shouldBeLeft(PasswordViolation.TooShort)
            validate("🙂".repeat(12)).shouldBeRight().value shouldBe "🙂".repeat(12)
            validate("x".repeat(128)).shouldBeRight()
            validate("x".repeat(129)).shouldBeLeft(PasswordViolation.TooLong)
            validate(" надёжная фраза ").shouldBeRight().value shouldBe " надёжная фраза "
        }

        test("the password cannot equal the email or a known common password") {
            validate("CONTACT@example.com").shouldBeLeft(PasswordViolation.EqualsEmail)
            validate("PASSWORD1234").shouldBeLeft(PasswordViolation.Common)
            PasswordPolicy.validate(RawPassword("contact@example.com"), null, common).shouldBeRight()
        }

        test("display names are optional and limited to 100 code points") {
            DisplayName.parse("   ").shouldBeRight() shouldBe null
            DisplayName.parse("🙂".repeat(100)).shouldBeRight()
            DisplayName.parse("🙂".repeat(101)).shouldBeLeft(DisplayNameError.TooLong)
        }
    })
