package com.autostatistic.legal.application

import com.autostatistic.legal.domain.LegalDocumentDefinition
import com.autostatistic.legal.domain.LegalDocumentType
import com.autostatistic.legal.domain.SyncConflict
import com.autostatistic.legal.domain.currentOf
import com.autostatistic.legal.domain.planSync
import com.autostatistic.shared.domain.BusinessTime
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

/**
 * Публикация версий документов из конфигурации оператора (только добавление). Конфликты (попытка изменить
 * опубликованную версию, занятая дата, неверное определение) пишутся в лог ERROR и старт не роняют; отсутствие
 * текущей версии любого типа — ошибка конфигурации, старт падает.
 */
@Service
class LegalDocumentSynchronizer(
    private val repository: LegalDocumentRepository,
    private val clock: Clock,
) {
    fun synchronize(configured: List<LegalDocumentDefinition>) {
        val plan = planSync(repository.findAll(), configured)
        val now = Instant.now(clock)
        plan.toInsert.forEach { document ->
            if (repository.insertIfAbsent(document, now)) {
                log.info(
                    "Legal document version '${document.id}' (${document.type}, " +
                        "effective from ${document.effectiveFrom}) published",
                )
            } else {
                // ON CONFLICT без цели: занят id или пара (type, effective-from) — возможно, другой версией соседа.
                log.warn(
                    "Legal document version '${document.id}' not inserted: " +
                        "id or (type, effective-from) already taken (concurrent start?)",
                )
            }
        }
        plan.conflicts.forEach { log.error(it.message()) }
        ensureCurrentVersions()
    }

    private fun ensureCurrentVersions() {
        val today = LocalDate.now(clock.withZone(BusinessTime.ZONE))
        val stored = repository.findAll()
        LegalDocumentType.entries.forEach { type ->
            checkNotNull(currentOf(stored, type, today)) {
                "No current $type version: add app.legal.documents entry with effective-from <= today"
            }
        }
    }

    private fun SyncConflict.message(): String =
        when (this) {
            is SyncConflict.ChangedPublishedVersion -> {
                "Legal document version '$id' is already published and immutable; configured change of " +
                    "${changedFields.map { it.label }} ignored. Publish the new text as a new version with a new id"
            }

            is SyncConflict.DuplicateEffectiveDate -> {
                "Legal document version '$id' ignored: $type already has a version effective from $effectiveFrom"
            }

            is SyncConflict.InvalidDefinition -> {
                "Legal document definition app.legal.documents[$index] ignored: $reason"
            }
        }

    private companion object {
        private val log = LoggerFactory.getLogger(LegalDocumentSynchronizer::class.java)
    }
}
