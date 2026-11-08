package com.autostatistic.legal

import com.autostatistic.support.AppRunner
import com.autostatistic.support.LogCapture
import com.autostatistic.support.PostgresContainers
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.core.ParameterizedTypeReference
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.web.client.RestClient

// Добавляет версии и перезапускает приложение на одной БД — поэтому собственный контейнер (ADR-0007).
class LegalDocumentVersioningTest :
    FunSpec({
        val container = PostgresContainers.newContainer()

        beforeSpec { container.start() }
        afterSpec { container.stop() }

        val jsonMap = object : ParameterizedTypeReference<Map<String, Any?>>() {}

        fun ConfigurableApplicationContext.getJson(path: String): Map<String, Any?> =
            RestClient
                .create("http://localhost:${environment.getRequiredProperty("local.server.port")}")
                .get()
                .uri(path)
                .retrieve()
                .body(jsonMap)
                .shouldNotBeNull()

        fun ConfigurableApplicationContext.currentVersionIds(): List<Any?> =
            getJson("/api/v1/legal-documents/current")["documents"]
                .shouldBeInstanceOf<List<*>>()
                .map { it.shouldBeInstanceOf<Map<*, *>>()["versionId"] }

        fun ConfigurableApplicationContext.storedContent(id: String): String =
            getBean(JdbcClient::class.java)
                .sql("SELECT content FROM legal_document_version WHERE id = :id")
                .param("id", id)
                .query(String::class.java)
                .single()

        fun additionalConfig(name: String) = "--spring.config.additional-location=classpath:legal-versioning/$name"

        test("operator adds versions by configuration while published versions stay immutable") {
            // given: первый запуск — версии-умолчания
            val stubText =
                AppRunner.run(container).use { app ->
                    app.currentVersionIds() shouldContainExactly
                        listOf("privacy-policy-stub-1", "personal-data-consent-stub-1")
                    app.storedContent("privacy-policy-stub-1")
                }

            // when: оператор добавил privacy-policy-2 и перезапустил приложение (AC-2)
            AppRunner.run(container, additionalConfig("v2.yaml")).use { app ->
                // then: текущая политика — новая, прежняя доступна по id
                app.currentVersionIds() shouldContainExactly listOf("privacy-policy-2", "personal-data-consent-stub-1")
                val previous = app.getJson("/api/v1/legal-documents/privacy-policy-stub-1")
                previous["versionId"] shouldBe "privacy-policy-stub-1"
                previous["text"] shouldBe stubText
                app.getJson("/api/v1/legal-documents/privacy-policy-2")["stub"] shouldBe false
            }

            // when: оператор меняет текст опубликованной версии, сохранив id (AC-3)
            val captured =
                LogCapture.capture {
                    AppRunner.run(container, additionalConfig("changed.yaml")).use { app ->
                        // then: приложение запущено и отвечает, текст в БД прежний
                        app.currentVersionIds() shouldContainExactly
                            listOf("privacy-policy-2", "personal-data-consent-stub-1")
                        app.storedContent("privacy-policy-stub-1") shouldBe stubText
                    }
                }
            captured.result.getOrThrow()
            captured.text shouldContain
                "Legal document version 'privacy-policy-stub-1' is already published and immutable; " +
                "configured change of [content] ignored"
        }

        test("startup fails with a clear message when a text-location cannot be read") {
            // when
            val failure =
                runCatching { AppRunner.run(container, additionalConfig("missing-text.yaml")).close() }
                    .exceptionOrNull()
                    .shouldNotBeNull()

            // then: в цепочке причин — id версии и путь к нечитаемому файлу
            val messages = generateSequence(failure) { it.cause }.joinToString("\n") { it.message.orEmpty() }
            messages shouldContain "Cannot read text of legal document version 'privacy-policy-3'"
            messages shouldContain "does-not-exist.md"
        }

        // Не зависит от порядка: privacy-policy-2 есть в списке, конфликт даты определяется и по БД, и внутри конфигурации.
        test("publishes a future-dated version as non-current and rejects a new id on a taken date with an ERROR") {
            // when: оператор добавил согласие с датой 2099-01-01 и (по ошибке) вторую политику на 2026-06-01
            val captured =
                LogCapture.capture {
                    AppRunner.run(container, additionalConfig("future-and-duplicate.yaml")).use { app ->
                        // then: текущие версии не изменились
                        app.currentVersionIds() shouldContainExactly
                            listOf("privacy-policy-2", "personal-data-consent-stub-1")

                        // будущая версия опубликована и доступна по id
                        val future = app.getJson("/api/v1/legal-documents/personal-data-consent-2099")
                        future["effectiveFrom"] shouldBe "2099-01-01"
                        future["stub"] shouldBe false

                        // версия на занятую дату не опубликована
                        RestClient
                            .create("http://localhost:${app.environment.getRequiredProperty("local.server.port")}")
                            .get()
                            .uri("/api/v1/legal-documents/privacy-policy-duplicate-date")
                            .exchange { _, response -> response.statusCode.value() } shouldBe 404
                    }
                }
            captured.result.getOrThrow()
            captured.text shouldContain
                "Legal document version 'privacy-policy-duplicate-date' ignored: " +
                "PRIVACY_POLICY already has a version " +
                "effective from 2026-06-01"
        }
    })
