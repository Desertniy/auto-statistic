package com.autostatistic.shared.domain

import io.kotest.assertions.arrow.core.shouldBeLeft
import io.kotest.assertions.arrow.core.shouldBeRight
import io.kotest.core.spec.style.FunSpec
import io.kotest.datatest.withTests
import io.kotest.matchers.shouldBe

class EmailAddressTest :
    FunSpec({
        // Адрес заданной длины: локальная часть 64 символа, домен из меток по 63 символа (+ «.ru» в конце).
        fun addressOfLength(length: Int): String {
            val local = "a".repeat(64)
            val domainLength = length - local.length - 1
            val labels = generateSequence { "b".repeat(63) }.take(domainLength / 64).toList()
            val tail = "c".repeat(domainLength - labels.size * 64 - 3)
            return "$local@" + (labels + "$tail.ru").joinToString(".")
        }

        test("normalizes by trimming and lowercasing") {
            EmailAddress.parse("  User.Name+Tag@Example.COM \t").shouldBeRight().value shouldBe
                "user.name+tag@example.com"
        }

        test("accepts an address of exactly 254 characters") {
            val raw = addressOfLength(254)
            raw.length shouldBe 254

            EmailAddress.parse(raw).shouldBeRight().value shouldBe raw
        }

        test("rejects an address of 255 characters as TooLong") {
            val raw = addressOfLength(255)
            raw.length shouldBe 255

            EmailAddress.parse(raw).shouldBeLeft() shouldBe EmailAddressError.TooLong
        }

        test("checks the length after trimming") {
            EmailAddress.parse("  ${addressOfLength(254)}  ").shouldBeRight()
        }

        context("rejects blank input") {
            test("empty string") { EmailAddress.parse("").shouldBeLeft() shouldBe EmailAddressError.Blank }

            // Пробельные строки — обычными тестами: Kotest не допускает пустое имя data-теста.
            test("spaces only") { EmailAddress.parse("   ").shouldBeLeft() shouldBe EmailAddressError.Blank }

            test("tabs and line breaks only") {
                EmailAddress.parse("\t\n  ").shouldBeLeft() shouldBe EmailAddressError.Blank
            }
        }

        context("accepts valid formats") {
            withTests(
                "a@b.co",
                "first.last@sub.example.org",
                "o'brien!#\$%&*/=?^_`{|}~-@example.com",
                "user@my-domain.example",
                "${"a".repeat(64)}@example.com",
                "user@${"d".repeat(63)}.com",
            ) { raw -> EmailAddress.parse(raw).shouldBeRight() }
        }

        context("rejects invalid formats") {
            withTests(
                "plainaddress",
                "@example.com",
                "user@",
                "user@@example.com",
                "us@er@example.com",
                "user@localhost",
                ".user@example.com",
                "user.@example.com",
                "us..er@example.com",
                "user@-example.com",
                "user@example-.com",
                "user@example..com",
                "user name@example.com",
                "пользователь@example.com",
                "user@пример.рф",
                "${"a".repeat(65)}@example.com",
                "user@${"d".repeat(64)}.com",
            ) { raw -> EmailAddress.parse(raw).shouldBeLeft() shouldBe EmailAddressError.InvalidFormat }
        }
    })
