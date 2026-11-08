package com.autostatistic.support

import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.context.annotation.Bean
import org.testcontainers.postgresql.PostgreSQLContainer

/**
 * Собственный контейнер PostgreSQL для `@SpringBootTest`: `@Import(DedicatedPostgresConfiguration::class)`.
 * `@ServiceConnection` важнее `spring.datasource.*` профиля `test`; контейнер стартует и останавливается вместе с контекстом.
 */
@TestConfiguration(proxyBeanMethods = false)
class DedicatedPostgresConfiguration {
    @Bean
    @ServiceConnection
    fun dedicatedPostgresContainer(): PostgreSQLContainer = PostgresContainers.newContainer()
}
