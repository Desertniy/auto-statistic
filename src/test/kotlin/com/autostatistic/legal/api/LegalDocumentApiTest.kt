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

        context("unknown version id answers 404 legal-document-not-found (AC-4)") {
            withTests(
                "privacy-policy-404" to "nonexistent id",
                "Not_A-Valid.ID" to "syntactically invalid id",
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
