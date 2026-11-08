package com.autostatistic.legal.application

import arrow.core.Either
import arrow.core.raise.either
import arrow.core.raise.ensureNotNull
import com.autostatistic.legal.domain.LegalDocument
import com.autostatistic.legal.domain.LegalDocumentError
import com.autostatistic.legal.domain.LegalDocumentType
import com.autostatistic.legal.domain.LegalDocumentVersionId
import com.autostatistic.shared.domain.BusinessTime
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.LocalDate

data class CurrentLegalDocuments(
    val privacyPolicy: LegalDocument,
    val consent: LegalDocument,
)

/** Чтение версий документов: текущие (на московскую дату) и по идентификатору. Используется API и регистрацией (T04). */
@Service
class LegalDocumentQueries(
    private val repository: LegalDocumentRepository,
    private val clock: Clock,
) {
    fun current(): CurrentLegalDocuments {
        val today = LocalDate.now(clock.withZone(BusinessTime.ZONE))
        return CurrentLegalDocuments(
            privacyPolicy = currentOf(LegalDocumentType.PRIVACY_POLICY, today),
            consent = currentOf(LegalDocumentType.PERSONAL_DATA_CONSENT, today),
        )
    }

    /** Синтаксически неверный id — тоже [LegalDocumentError.NotFound]: такой версии не может существовать. */
    fun byId(raw: String): Either<LegalDocumentError, LegalDocument> =
        either {
            val id = LegalDocumentVersionId.parse(raw).mapLeft { LegalDocumentError.NotFound(raw) }.bind()
            ensureNotNull(repository.findById(id)) { LegalDocumentError.NotFound(raw) }
        }

    // Инвариант обеспечивает синхронизация при старте: без текущей версии каждого типа приложение не запускается.
    private fun currentOf(
        type: LegalDocumentType,
        today: LocalDate,
    ): LegalDocument = checkNotNull(repository.findCurrent(type, today)) { "No current $type version on $today" }
}
