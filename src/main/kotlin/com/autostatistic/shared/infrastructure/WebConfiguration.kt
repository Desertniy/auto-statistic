package com.autostatistic.shared.infrastructure

import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/** Общая для контекстов конфигурация ссылок на веб-интерфейс (используют `mail`, `account`). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(WebProperties::class)
class WebConfiguration {
    @Bean
    fun webLinks(properties: WebProperties): WebLinks = WebLinks(properties)
}
