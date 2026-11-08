package com.autostatistic.shared.infrastructure

import com.autostatistic.support.DedicatedPostgresConfiguration
import io.kotest.core.extensions.ApplyExtension
import io.kotest.core.spec.style.FunSpec
import io.kotest.extensions.spring.SpringExtension
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT
import org.springframework.context.annotation.Import
import org.springframework.core.ParameterizedTypeReference
import org.springframework.http.HttpStatus
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.web.servlet.client.RestTestClient
import org.testcontainers.postgresql.PostgreSQLContainer
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTimedValue

// Останавливает БД — поэтому собственный контейнер и одноразовый контекст (ADR-0007).
// Повторный stop() контейнера при закрытии контекста идемпотентен (Testcontainers), ошибки не глушатся.
@SpringBootTest(webEnvironment = RANDOM_PORT)
@AutoConfigureRestTestClient
@Import(DedicatedPostgresConfiguration::class)
@DirtiesContext
@ApplyExtension(SpringExtension::class)
class DatabaseHealthDownTest(
    client: RestTestClient,
    container: PostgreSQLContainer,
) : FunSpec({
        val jsonMap = object : ParameterizedTypeReference<Map<String, Any?>>() {}

        test("health returns 503 with database component DOWN when database is unavailable") {
            // given: БД была доступна, затем остановлена
            container.stop()

            // when
            val (result, elapsed) =
                measureTimedValue {
                    client
                        .get()
                        .uri("/actuator/health")
                        .exchange()
                        .returnResult(jsonMap)
                }

            // then
            result.status.value() shouldBe HttpStatus.SERVICE_UNAVAILABLE.value()
            val body = result.responseBody.shouldNotBeNull()
            body["status"] shouldBe "DOWN"
            val components = body["components"].shouldBeInstanceOf<Map<*, *>>()
            components["db"].shouldBeInstanceOf<Map<*, *>>()["status"] shouldBe "DOWN"
            elapsed shouldBeLessThan 15.seconds
        }
    })
