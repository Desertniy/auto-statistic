package com.autostatistic.shared.api

import com.autostatistic.account.infrastructure.security.PublicEndpoints
import io.kotest.assertions.fail
import io.kotest.core.extensions.ApplyExtension
import io.kotest.core.spec.style.FunSpec
import io.kotest.extensions.spring.SpringExtension
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT
import org.springframework.test.web.servlet.client.RestTestClient
import tools.jackson.databind.json.JsonMapper
import java.nio.file.Files
import java.nio.file.Path

@SpringBootTest(webEnvironment = RANDOM_PORT, properties = ["springdoc.api-docs.enabled=true"])
@AutoConfigureRestTestClient
@ApplyExtension(SpringExtension::class)
class OpenApiSpecificationTest(
    client: RestTestClient,
    json: JsonMapper,
) : FunSpec({
        test("the generated OpenAPI describes implemented operations and matches the checked-in YAML") {
            val response =
                client
                    .get()
                    .uri(
                        "/v3/api-docs.yaml",
                    ).exchange()
                    .expectStatus()
                    .isOk
                    .returnResult(String::class.java)
            val generated = normalizeYaml(response.responseBody.shouldNotBeNull())
            generated shouldContain "operationId: getCurrentLegalDocuments"
            generated shouldContain "operationId: getLegalDocumentVersion"
            generated shouldContain "operationId: register"
            generated shouldContain "operationId: confirmEmail"
            generated shouldContain "operationId: resendEmailConfirmation"
            generated shouldContain "operationId: login"
            generated shouldContain "operationId: logout"
            generated shouldContain "operationId: getCurrentAccount"
            generated shouldContain "version: v1"
            generated shouldContain "url: /"
            generated shouldNotContain "/actuator"

            val path = Path.of(System.getProperty("openapi.spec.path") ?: fail("Run OpenAPI verification via Gradle"))
            checkOrUpdateSpec(path, generated)
        }

        test("generated security matches the allowlist and uses the reusable unauthenticated response") {
            val response =
                client
                    .get()
                    .uri("/v3/api-docs")
                    .exchange()
                    .returnResult(String::class.java)
            response.status.value() shouldBe 200
            val spec = json.readTree(response.responseBody.shouldNotBeNull())
            spec.at("/components/securitySchemes/bearerAuth/scheme").asString() shouldBe "bearer"
            val logoutAll = spec.at("/paths/~1api~1v1~1auth~1logout-all/post")
            logoutAll.path("operationId").asString() shouldBe "logoutAll"
            logoutAll.has("requestBody") shouldBe false
            logoutAll.at("/responses/204/headers/Set-Cookie/schema/type").asString() shouldBe "string"
            logoutAll.at("/responses/204").has("content") shouldBe false
            val changePassword = spec.at("/paths/~1api~1v1~1auth~1change-password/post")
            changePassword.path("operationId").asString() shouldBe "changePassword"
            changePassword.at("/requestBody/required").asBoolean() shouldBe true
            changePassword.at("/responses/204").has("content") shouldBe false
            changePassword.at("/responses/204").has("headers") shouldBe false
            val forgot = spec.at("/paths/~1api~1v1~1auth~1forgot-password/post")
            forgot.path("operationId").asString() shouldBe "forgotPassword"
            forgot.at("/responses").has("503") shouldBe true
            forgot.at("/responses").has("401") shouldBe false
            val reset = spec.at("/paths/~1api~1v1~1auth~1reset-password/post")
            reset.path("operationId").asString() shouldBe "resetPassword"
            reset.at("/responses/204").has("content") shouldBe false
            reset.at("/responses/204").has("headers") shouldBe false
            reset.at("/responses").has("401") shouldBe false
            val resetRequest = spec.at("/components/schemas/ResetPasswordRequest")
            listOf("token", "newPassword").forEach { field ->
                resetRequest.path("required").any { it.asString() == field } shouldBe true
                resetRequest.at("/properties/$field/writeOnly").asBoolean() shouldBe true
            }
            resetRequest.at("/properties/newPassword/format").asString() shouldBe "password"
            val passwordRequest = spec.at("/components/schemas/ChangePasswordRequest")
            listOf("currentPassword", "newPassword").forEach { field ->
                passwordRequest.path("required").any { it.asString() == field } shouldBe true
                passwordRequest.at("/properties/$field/format").asString() shouldBe "password"
                passwordRequest.at("/properties/$field/writeOnly").asBoolean() shouldBe true
            }
            spec.path("paths").properties().forEach { (path, operations) ->
                operations.properties().filter { it.value.has("operationId") }.forEach { (method, operation) ->
                    if (path == "/api/v1/auth/refresh") {
                        operation.path("security").path(0).has("refreshCookie") shouldBe true
                        operation.path("security").path(0).has("bearerAuth") shouldBe false
                        spec.at("/components/securitySchemes/refreshCookie/in").asString() shouldBe "cookie"
                    } else if (PublicEndpoints.matches(path, method.uppercase())) {
                        operation.has("security") shouldBe false
                    } else {
                        operation.path("security").path(0).has("bearerAuth") shouldBe true
                        operation.at("/responses/401/\$ref").asString() shouldBe
                            "#/components/responses/Unauthenticated"
                    }
                }
            }
        }
    })

private const val REGENERATE = "Run ./gradlew updateOpenApiSpec (Windows: gradlew.bat updateOpenApiSpec)"

private fun normalizeYaml(yaml: String): String = yaml.replace("\r\n", "\n").trimEnd() + "\n"

private fun checkOrUpdateSpec(
    path: Path,
    generated: String,
) {
    if (System.getProperty("openapi.spec.update").toBoolean()) {
        Files.createDirectories(path.parent)
        Files.writeString(path, generated)
        return
    }
    if (!Files.isRegularFile(path)) fail("docs/api/openapi.yaml not found. $REGENERATE")
    val expectedLines = normalizeYaml(Files.readString(path)).lines()
    expectedLines.none { it.trimStart().startsWith("/") && it.contains("audit", ignoreCase = true) } shouldBe true
    val actualLines = generated.lines()
    val difference =
        (0 until maxOf(expectedLines.size, actualLines.size)).firstOrNull {
            expectedLines.getOrNull(it) != actualLines.getOrNull(it)
        }
    if (difference != null) {
        fail(
            "OpenAPI differs at line ${difference + 1}. " +
                "Checked in: ${expectedLines.getOrNull(
                    difference,
                )}. Generated: ${actualLines.getOrNull(difference)}. $REGENERATE",
        )
    }
}
