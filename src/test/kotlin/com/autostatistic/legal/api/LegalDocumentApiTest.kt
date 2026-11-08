package com.autostatistic.legal.api

import io.kotest.core.extensions.ApplyExtension
import io.kotest.core.spec.style.FunSpec
import io.kotest.datatest.withTests
import io.kotest.extensions.spring.SpringExtension
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT
import org.springframework.core.ParameterizedTypeReference
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.client.RestTestClient

// Общий контейнер: только чтение версий-умолчаний, глобальное состояние не меняется.
@SpringBootTest(webEnvironment = RANDOM_PORT)
@AutoConfigureRestTestClient
@ApplyExtension(SpringExtension::class)
class LegalDocumentApiTest(
    client: RestTestClient,
) : FunSpec({
        val jsonMap = object : ParameterizedTypeReference<Map<String, Any?>>() {}

        fun get(path: String) =
            client
                .get()
                .uri(path)
                .exchange()
                .returnResult(jsonMap)

        test("current returns both stub documents with every field to an anonymous client (AC-1, AC-5)") {
            // when: запрос без заголовка Authorization
            val result = get("/api/v1/legal-documents/current")

            // then
            result.status.value() shouldBe HttpStatus.OK.value()
            val documents =
                result.responseBody
                    .shouldNotBeNull()["documents"]
                    .shouldBeInstanceOf<List<*>>()
                    .map { it.shouldBeInstanceOf<Map<*, *>>() }
            documents.map { it["type"] } shouldContainExactly listOf("PRIVACY_POLICY", "PERSONAL_DATA_CONSENT")
            documents.map { it["versionId"] } shouldContainExactly
                listOf("privacy-policy-stub-1", "personal-data-consent-stub-1")
            documents.forEach { document ->
                document.keys shouldBe setOf("type", "versionId", "effectiveFrom", "text", "stub")
                document["effectiveFrom"] shouldBe "2026-01-01"
                document["stub"] shouldBe true
                document["text"].shouldBeInstanceOf<String>() shouldContain "Текст-заглушка"
            }
        }

        test("a published version is available by id to an anonymous client (AC-5)") {
            val result = get("/api/v1/legal-documents/personal-data-consent-stub-1")

            result.status.value() shouldBe HttpStatus.OK.value()
            val body = result.responseBody.shouldNotBeNull()
            body["type"] shouldBe "PERSONAL_DATA_CONSENT"
            body["versionId"] shouldBe "personal-data-consent-stub-1"
            body["stub"] shouldBe true
        }

        test("documents stay public when the client sends an arbitrary Authorization header (AC-5)") {
            // when: токен невалиден — публичный ресурс не должен его проверять
            val result =
                client
                    .get()
                    .uri("/api/v1/legal-documents/current")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer not-a-real-token")
                    .exchange()
                    .returnResult(jsonMap)

            // then
            result.status.value() shouldBe HttpStatus.OK.value()
            val documents = result.responseBody.shouldNotBeNull()["documents"].shouldBeInstanceOf<List<*>>()
            documents.size shouldBe 2
        }

        test("a version is served as JSON with every field and the effective date in ISO format (AC-1)") {
            val result = get("/api/v1/legal-documents/privacy-policy-stub-1")

            result.responseHeaders.getFirst(HttpHeaders.CONTENT_TYPE).shouldNotBeNull() shouldContain
                MediaType.APPLICATION_JSON_VALUE
            result.responseBody.shouldNotBeNull() shouldContainExactly
                mapOf(
                    "type" to "PRIVACY_POLICY",
                    "versionId" to "privacy-policy-stub-1",
                    "effectiveFrom" to "2026-01-01",
                    "text" to
                        "# Политика конфиденциальности (текст-заглушка)\n\n" +
                        "Текст-заглушка. Юридический текст политики конфиденциальности " +
                        "будет опубликован владельцем сервиса.\n",
                    "stub" to true,
                )
        }

        context("unknown version id answers 404 legal-document-not-found (AC-4)") {
            withTests(
                "privacy-policy-404" to "nonexistent id",
                "Not_A-Valid.ID" to "syntactically invalid id",
                "PRIVACY-POLICY-STUB-1" to "existing id in another case (ids are case-sensitive)",
                "privacy-policy-stub-1.md" to "existing id with a suffix",
                "a" + "b".repeat(64) to "id one character longer than allowed",
                "a" + "b".repeat(63) to "well-formed id of the maximum length",
            ) { (versionId, _) ->
                // when
                val result = get("/api/v1/legal-documents/$versionId")

                // then: ProblemDetail в формате ADR-0008
                result.status.value() shouldBe HttpStatus.NOT_FOUND.value()
                result.responseHeaders.getFirst(HttpHeaders.CONTENT_TYPE) shouldBe
                    MediaType.APPLICATION_PROBLEM_JSON_VALUE
                result.responseBody.shouldNotBeNull() shouldContainExactly
                    mapOf(
                        "type" to "urn:auto-statistic:problem:legal-document-not-found",
                        "title" to "Документ не найден",
                        "status" to 404,
                        "detail" to "Версия документа не найдена",
                        "instance" to "/api/v1/legal-documents/$versionId",
                        "code" to "legal-document-not-found",
                    )
            }
        }
    })
