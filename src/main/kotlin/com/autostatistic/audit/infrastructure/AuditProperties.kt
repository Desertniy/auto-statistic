package com.autostatistic.audit.infrastructure

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties("app.audit")
data class AuditProperties(
    val retention: Duration = Duration.parse("P365D"),
    val purgeCron: String = "0 30 3 * * *",
)
