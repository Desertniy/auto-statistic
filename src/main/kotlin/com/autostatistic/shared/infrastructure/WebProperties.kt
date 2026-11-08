package com.autostatistic.shared.infrastructure

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI

/**
 * Базовый адрес веб-интерфейса (`app.web.base-url`, окружение `APP_WEB_BASE_URL`), от которого строятся ссылки в письмах.
 * Обязателен во всех режимах (умолчания в эксплуатационной конфигурации нет; в профилях `local`/`test` задан):
 * без него или с неабсолютным/не-http(s) адресом старт завершается ошибкой конфигурации (ADR-0011, п. 5).
 */
@ConfigurationProperties("app.web")
data class WebProperties(
    val baseUrl: URI? = null,
) {
    /** Проверенный базовый адрес: абсолютный `http`/`https` URL с хостом. */
    val validatedBaseUrl: URI = validate(baseUrl)

    private companion object {
        private val SCHEMES = setOf("http", "https")

        private fun validate(baseUrl: URI?): URI {
            requireNotNull(baseUrl) {
                "app.web.base-url (APP_WEB_BASE_URL) must be set: base URL of the web interface for links in emails"
            }
            require(baseUrl.isAbsolute && baseUrl.scheme.lowercase() in SCHEMES && !baseUrl.host.isNullOrEmpty()) {
                "app.web.base-url (APP_WEB_BASE_URL) must be an absolute http(s) URL, got '$baseUrl'"
            }
            return baseUrl
        }
    }
}
