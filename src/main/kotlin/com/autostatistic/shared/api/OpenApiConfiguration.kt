package com.autostatistic.shared.api

import io.swagger.v3.oas.models.Components
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.headers.Header
import io.swagger.v3.oas.models.info.Info
import io.swagger.v3.oas.models.media.Content
import io.swagger.v3.oas.models.media.MediaType
import io.swagger.v3.oas.models.media.Schema
import io.swagger.v3.oas.models.media.StringSchema
import io.swagger.v3.oas.models.responses.ApiResponse
import io.swagger.v3.oas.models.security.SecurityScheme
import io.swagger.v3.oas.models.servers.Server
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON_VALUE

/**
 * Общая часть спецификации OpenAPI (ADR-0013). Значения константны, чтобы `docs/api/openapi.yaml` был детерминирован:
 * `info.version` — версия контракта (префикс `/api/v1`), а не версия приложения; `servers` — относительный `/`, а не
 * `http://localhost:<порт>`.
 */
@Configuration(proxyBeanMethods = false)
class OpenApiConfiguration {
    @Bean
    fun openApi(): OpenAPI =
        OpenAPI()
            .info(
                Info()
                    .title(TITLE)
                    .version(API_VERSION)
                    .description(DESCRIPTION),
            ).servers(listOf(Server().url("/")))
            .components(
                Components()
                    .addSecuritySchemes(
                        BEARER_SCHEME,
                        SecurityScheme()
                            .type(SecurityScheme.Type.HTTP)
                            .scheme("bearer")
                            .bearerFormat("opaque")
                            .description(BEARER_DESCRIPTION),
                    ).addResponses(UNAUTHENTICATED_RESPONSE, unauthenticatedResponse()),
            )

    private fun unauthenticatedResponse(): ApiResponse {
        val problem = ApiProblems.unauthenticated()
        val example =
            mapOf(
                "type" to problem.type.toString(),
                "title" to problem.title,
                "status" to problem.status,
                "detail" to problem.detail,
                "code" to problem.properties?.get("code"),
            )
        return ApiResponse()
            .description(problem.title)
            .addHeaderObject(HttpHeaders.WWW_AUTHENTICATE, Header().schema(StringSchema().example("Bearer")))
            .content(
                Content().addMediaType(
                    APPLICATION_PROBLEM_JSON_VALUE,
                    MediaType().schema(Schema<Any>().`$ref`("#/components/schemas/ProblemDetail")).example(example),
                ),
            )
    }

    companion object {
        const val API_VERSION = "v1"
        const val BEARER_SCHEME = "bearerAuth"
        const val UNAUTHENTICATED_RESPONSE = "Unauthenticated"
        private const val BEARER_DESCRIPTION =
            "Токен из POST /api/v1/auth/login (поле accessToken), " +
                "заголовок Authorization: Bearer <token>. Полномочия ограничены по времени."
        private const val TITLE = "auto-statistic API"
        private const val DESCRIPTION =
            "Ошибки — RFC 7807 ProblemDetail: type urn:auto-statistic:problem:<code>, расширение code; " +
                "ошибки полей — errors[]"
    }
}
