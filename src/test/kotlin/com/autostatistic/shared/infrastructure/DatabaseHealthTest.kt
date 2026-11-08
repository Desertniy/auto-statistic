package com.autostatistic.shared.infrastructure

import io.kotest.core.extensions.ApplyExtension
import io.kotest.core.spec.style.FunSpec
import io.kotest.extensions.spring.SpringExtension
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT
import org.springframework.core.ParameterizedTypeReference
import org.springframework.http.HttpStatus
import org.springframework.test.web.servlet.client.RestTestClient

@SpringBootTest(webEnvironment = RANDOM_PORT)
@AutoConfigureRestTestClient
@ApplyExtension(SpringExtension::class)
class DatabaseHealthTest(
    client: RestTestClient,
) : FunSpec({
        val jsonMap = object : ParameterizedTypeReference<Map<String, Any?>>() {}

        fun keysAtAllLevels(value: Any?): List<String> =
            when (value) {
                is Map<*, *> -> value.keys.map { it.toString() } + value.values.flatMap(::keysAtAllLevels)
                is List<*> -> value.flatMap(::keysAtAllLevels)
                else -> emptyList()
            }

        test("health reports database component UP without details") {
            val result =
                client
                    .get()
                    .uri("/actuator/health")
                    .exchange()
                    .returnResult(jsonMap)

            result.status.value() shouldBe HttpStatus.OK.value()
            val body = result.responseBody.shouldNotBeNull()
            body["status"] shouldBe "UP"
            val components = body["components"].shouldBeInstanceOf<Map<*, *>>()
            components["db"].shouldBeInstanceOf<Map<*, *>>()["status"] shouldBe "UP"
            keysAtAllLevels(body) shouldNotContain "details"
        }
    })
