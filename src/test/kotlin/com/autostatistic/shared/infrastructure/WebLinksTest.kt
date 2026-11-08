package com.autostatistic.shared.infrastructure

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.datatest.withTests
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

// AC-6: ссылки в письмах строятся от настроенного адреса веб-интерфейса.
class WebLinksTest :
    FunSpec({
        fun links(baseUrl: String) = WebLinks(WebProperties(URI.create(baseUrl)))

        context("joins the path to the base URL") {
            withTests(
                "https://app.example.org" to "https://app.example.org/confirm-email",
                "https://app.example.org/" to "https://app.example.org/confirm-email",
                "https://example.org/app" to "https://example.org/app/confirm-email",
                "https://example.org/app/" to "https://example.org/app/confirm-email",
                "http://localhost:3000" to "http://localhost:3000/confirm-email",
            ) { (base, expected) ->
                links(base).link("/confirm-email") shouldBe expected
            }
        }

        test("accepts a path without the leading slash") {
            links("https://example.org/app").link("confirm-email") shouldBe "https://example.org/app/confirm-email"
        }

        test("encodes query values strictly: '+', '=', '&', spaces and Cyrillic") {
            val value = "a+b=c&d e/ф"

            val link = links("https://app.example.org").link("/confirm-email", mapOf("token" to value, "x" to "1"))

            link shouldBe "https://app.example.org/confirm-email?token=a%2Bb%3Dc%26d%20e%2F%D1%84&x=1"
            val encodedToken =
                URI
                    .create(link)
                    .rawQuery
                    .substringAfter("token=")
                    .substringBefore("&")
            URLDecoder.decode(encodedToken.replace("+", "%2B"), StandardCharsets.UTF_8) shouldBe value
        }

        test("keeps a URL-safe token as is") {
            links("https://app.example.org").link("/confirm-email", mapOf("token" to "AbC-_09")) shouldBe
                "https://app.example.org/confirm-email?token=AbC-_09"
        }

        context("WebProperties validation") {
            test("requires the base URL") {
                shouldThrow<IllegalArgumentException> { WebProperties(null) }.message shouldContain
                    "app.web.base-url (APP_WEB_BASE_URL) must be set"
            }

            withTests("/relative", "ftp://files.example.org", "mailto:user@example.org", "https:///no-host") { raw ->
                shouldThrow<IllegalArgumentException> { WebProperties(URI.create(raw)) }.message shouldContain
                    "must be an absolute http(s) URL"
            }
        }
    })
