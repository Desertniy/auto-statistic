package com.autostatistic.legal.infrastructure

import com.autostatistic.legal.application.LegalDocumentSynchronizer
import org.springframework.beans.factory.SmartInitializingSingleton
import org.springframework.stereotype.Component

/**
 * Синхронизация версий документов при старте: после создания всех бинов (миграции Flyway уже применены) и до того,
 * как веб-сервер начнёт принимать запросы. Ошибка конфигурации роняет старт.
 */
@Component
class LegalDocumentStartupSync(
    private val properties: LegalDocumentsProperties,
    private val synchronizer: LegalDocumentSynchronizer,
) : SmartInitializingSingleton {
    override fun afterSingletonsInstantiated() {
        synchronizer.synchronize(properties.documents.map { it.toDefinition() })
    }
}
