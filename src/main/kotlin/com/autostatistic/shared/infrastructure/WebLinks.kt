package com.autostatistic.shared.infrastructure

import org.springframework.web.util.UriComponentsBuilder

/**
 * Ссылки на веб-интерфейс от настроенного `app.web.base-url` (ADR-0011, п. 6). Путь добавляется к пути базового адреса
 * (с завершающим `/` или без), значения query-параметров кодируются строго (`+`, `=`, `&`, кириллица — percent-encoding).
 */
class WebLinks(
    properties: WebProperties,
) {
    private val baseUrl = properties.validatedBaseUrl

    fun link(
        path: String,
        query: Map<String, String> = emptyMap(),
    ): String {
        // Значения передаются как URI-переменные: только так encode() кодирует и зарезервированные символы.
        val params = query.entries.mapIndexed { index, (name, value) -> Triple(name, "p$index", value) }
        return params
            .fold(UriComponentsBuilder.fromUri(baseUrl).path("/").path(path)) { builder, (name, variable, _) ->
                builder.queryParam(name, "{$variable}")
            }.encode()
            .buildAndExpand(params.associate { (_, variable, value) -> variable to value })
            .toUriString()
    }
}
