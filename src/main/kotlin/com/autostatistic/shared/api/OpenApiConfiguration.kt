package com.autostatistic.shared.api

import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.info.Info
import io.swagger.v3.oas.models.servers.Server
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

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

    companion object {
        const val API_VERSION = "v1"
        private const val TITLE = "auto-statistic API"
        private const val DESCRIPTION =
            "Ошибки — RFC 7807 ProblemDetail: type urn:auto-statistic:problem:<code>, расширение code; " +
                "ошибки полей — errors[]"
    }
}
