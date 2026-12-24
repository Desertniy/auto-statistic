package com.autostatistic.shared.infrastructure

import org.springframework.web.util.UriComponentsBuilder

/**
 * Ссылки на веб-интерфейс от настроенного `app.web.base-url` (ADR-0011, п. 6). Путь добавляется к пути базового адреса
 * (с завершающим `/` или без), значения query-параметров кодируются строго (`+`, `=`, `&`, кириллица — percent-encoding).
 *
 * `path` — литерал из кода (например, `/confirm-email`) без `{` и `}`: он попадает в шаблон URI, и фигурные скобки
 * были бы восприняты как URI-переменные. Данные пользователя и токены передаются через `query` или кодируемое значение `fragment`.
 */
class WebLinks(
    properties: WebProperties,
) {
    private val baseUrl = properties.validatedBaseUrl

    fun link(
        path: String,
        query: Map<String, String> = emptyMap(),
        fragment: Pair<String, String>? = null,
    ): String {
        // Значения передаются как URI-переменные: только так encode() кодирует и зарезервированные символы.
        val params = query.entries.mapIndexed { index, (name, value) -> Triple(name, "p$index", value) }
        val builder = UriComponentsBuilder.fromUri(baseUrl).path("/").path(path)
        fragment?.let { (name, _) -> builder.fragment("$name={fragmentValue}") }
        val values = params.associate { (_, variable, value) -> variable to value }
        val variables = if (fragment == null) values else values + ("fragmentValue" to fragment.second)
        return params
            .fold(builder) { components, (name, variable, _) ->
                components.queryParam(name, "{$variable}")
            }.encode()
            .buildAndExpand(variables)
            .toUriString()
    }
}
