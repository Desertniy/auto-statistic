package com.autostatistic.account.infrastructure

import com.autostatistic.account.domain.SessionPolicy
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Duration

private const val DEFAULT_IDLE_DAYS = 30L
private const val DEFAULT_ABSOLUTE_DAYS = 90L
private const val DEFAULT_ACCESS_MINUTES = 15L

@ConfigurationProperties("app.auth.session")
data class SessionLifetimeProperties(
    val idleTimeout: Duration = Duration.ofDays(DEFAULT_IDLE_DAYS),
    val absoluteTimeout: Duration = Duration.ofDays(DEFAULT_ABSOLUTE_DAYS),
    val accessTokenTtl: Duration = Duration.ofMinutes(DEFAULT_ACCESS_MINUTES),
)

@Configuration(proxyBeanMethods = false)
class SessionLifetimeConfiguration {
    @Bean
    fun sessionPolicy(properties: SessionLifetimeProperties): SessionPolicy =
        SessionPolicy(properties.idleTimeout, properties.absoluteTimeout, properties.accessTokenTtl)
}
