package com.autostatistic.shared.api

import io.kotest.core.extensions.ApplyExtension
import io.kotest.core.spec.style.FunSpec
import io.kotest.extensions.spring.SpringExtension
import io.kotest.matchers.string.shouldNotContain
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT
import org.springframework.test.web.servlet.client.RestTestClient

@SpringBootTest(webEnvironment = RANDOM_PORT)
@AutoConfigureRestTestClient
@ApplyExtension(SpringExtension::class)
class OpenApiDisabledByDefaultTest(
    client: RestTestClient,
) : FunSpec({
        test("API documentation is unavailable by default") {
            listOf("/v3/api-docs", "/v3/api-docs.yaml", "/swagger-ui.html", "/swagger-ui/index.html").forEach { path ->
                val response =
                    client
                        .get()
                        .uri(
                            path,
                        ).exchange()
                        .expectStatus()
                        .isUnauthorized
                        .returnResult(String::class.java)
                response.responseBody.orEmpty() shouldNotContain "openapi:"
                response.responseBody.orEmpty() shouldNotContain "\"openapi\""
            }
        }
    })
