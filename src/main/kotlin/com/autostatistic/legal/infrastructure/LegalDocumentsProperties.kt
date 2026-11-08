package com.autostatistic.legal.infrastructure

import com.autostatistic.legal.domain.LegalDocumentDefinition
import com.autostatistic.legal.domain.LegalDocumentType
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.core.io.Resource
import org.springframework.format.annotation.DateTimeFormat
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.time.LocalDate

/**
 * Версии документов из конфигурации (`app.legal.documents`). Списки в Spring Boot заменяются целиком, поэтому файл
 * оператора перечисляет все версии — и прежние, и новую (см. README, «Документы политики и согласия»).
 */
@ConfigurationProperties("app.legal")
data class LegalDocumentsProperties(
    val documents: List<Definition> = emptyList(),
) {
    data class Definition(
        val id: String,
        val type: LegalDocumentType,
        @param:DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        val effectiveFrom: LocalDate,
        val stub: Boolean,
        val textLocation: Resource,
    ) {
        /** Нечитаемый `text-location` — ошибка конфигурации оператора: старт падает с понятным сообщением. */
        fun toDefinition(): LegalDocumentDefinition =
            LegalDocumentDefinition(
                id = id,
                type = type,
                effectiveFrom = effectiveFrom,
                content = readText(),
                stub = stub,
            )

        private fun readText(): String =
            try {
                textLocation.getContentAsString(StandardCharsets.UTF_8)
            } catch (e: IOException) {
                throw IllegalStateException(
                    "Cannot read text of legal document version '$id' from text-location " +
                        "${textLocation.description}: ${e.message}",
                    e,
                )
            }
    }
}
