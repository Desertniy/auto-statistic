package com.autostatistic.legal.application

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.autostatistic.legal.domain.LegalDocument
import com.autostatistic.legal.domain.LegalDocumentType
import com.autostatistic.legal.domain.LegalDocumentVersionId
import com.autostatistic.legal.domain.currentOf
import com.autostatistic.legal.domain.document
import com.autostatistic.legal.domain.toDefinition
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicInteger

class LegalDocumentSynchronizerTest :
    FunSpec({
        // 2026-05-31 21:30 UTC = 2026-06-01 00:30 по Москве: «сегодня» считается по московской дате.
        val clock = Clock.fixed(Instant.parse("2026-05-31T21:30:00Z"), ZoneOffset.UTC)
        val policy = document("privacy-policy-stub-1", LegalDocumentType.PRIVACY_POLICY, "2026-01-01")
        val consent = document("personal-data-consent-stub-1", LegalDocumentType.PERSONAL_DATA_CONSENT, "2026-01-01")

        test("publishes new versions with the current instant") {
            val repository = InMemoryLegalDocumentRepository()

            LegalDocumentSynchronizer(repository, clock).synchronize(listOf(policy, consent).map { it.toDefinition() })

            repository.published shouldContainExactly
                listOf(policy to Instant.now(clock), consent to Instant.now(clock))
        }

        test("keeps the published text and starts when a published version is changed") {
            val repository = InMemoryLegalDocumentRepository(listOf(policy, consent))

            LegalDocumentSynchronizer(repository, clock)
                .synchronize(listOf(policy.copy(content = "changed"), consent).map { it.toDefinition() })

            repository.findAll() shouldContainExactly listOf(policy, consent)
        }

        test("treats a version effective on the Moscow date as current even before UTC midnight") {
            val future = document("privacy-policy-2", LegalDocumentType.PRIVACY_POLICY, "2026-06-01")
            val repository = InMemoryLegalDocumentRepository()

            LegalDocumentSynchronizer(repository, clock)
                .synchronize(listOf(future, consent).map { it.toDefinition() })

            repository.findCurrent(LegalDocumentType.PRIVACY_POLICY, LocalDate.parse("2026-06-01")) shouldBe future
        }

        test("fails startup when a document type has no version in effect") {
            val future = document("privacy-policy-2", LegalDocumentType.PRIVACY_POLICY, "2026-06-02")
            val repository = InMemoryLegalDocumentRepository()

            val error =
                shouldThrow<IllegalStateException> {
                    LegalDocumentSynchronizer(repository, clock)
                        .synchronize(listOf(future, consent).map { it.toDefinition() })
                }

            error.message shouldContain "No current PRIVACY_POLICY version"
        }

        context("operator diagnostics (AC-3: a clear error in the log)") {
            test("logs an ERROR naming the version and the changed field when a published version is changed") {
                val repository = InMemoryLegalDocumentRepository(listOf(policy, consent))

                val events =
                    capturedSynchronizerLog {
                        LegalDocumentSynchronizer(repository, clock)
                            .synchronize(listOf(policy.copy(stub = false), consent).map { it.toDefinition() })
                    }

                val error = events.single { it.level == Level.ERROR }
                error.formattedMessage shouldContain "'privacy-policy-stub-1' is already published and immutable"
                error.formattedMessage shouldContain "[stub]"
                repository.findAll() shouldContainExactly listOf(policy, consent)
            }

            test("logs an ERROR and skips a new version whose date is already taken for the type") {
                val sameDate = document("privacy-policy-other", LegalDocumentType.PRIVACY_POLICY, "2026-01-01")
                val repository = InMemoryLegalDocumentRepository(listOf(policy, consent))

                val events =
                    capturedSynchronizerLog {
                        LegalDocumentSynchronizer(repository, clock)
                            .synchronize(listOf(policy, consent, sameDate).map { it.toDefinition() })
                    }

                events.single { it.level == Level.ERROR }.formattedMessage shouldContain
                    "'privacy-policy-other' ignored: PRIVACY_POLICY already has a version effective from 2026-01-01"
                repository.findAll() shouldContainExactly listOf(policy, consent)
            }

            test("logs no ERROR and publishes nothing when the configuration matches the published versions") {
                val repository = InMemoryLegalDocumentRepository(listOf(policy, consent))

                val events =
                    capturedSynchronizerLog {
                        LegalDocumentSynchronizer(repository, clock)
                            .synchronize(listOf(policy, consent).map { it.toDefinition() })
                    }

                events.filter { it.level == Level.ERROR }.shouldBeEmpty()
                repository.published.shouldBeEmpty()
            }
        }

        test("keeps starting when a concurrently starting instance has already taken the version slot") {
            // given: план строится по пустой БД, но к моменту вставки сосед уже опубликовал свои версии
            val neighbourPolicy = document("privacy-policy-neighbour", LegalDocumentType.PRIVACY_POLICY, "2026-01-01")
            val repository = RacingLegalDocumentRepository(neighbour = listOf(neighbourPolicy, consent))

            // when: вставка возвращает false (ON CONFLICT DO NOTHING) — старт не падает
            val events =
                capturedSynchronizerLog {
                    LegalDocumentSynchronizer(repository, clock)
                        .synchronize(listOf(policy, consent).map { it.toDefinition() })
                }

            // then: текущие версии есть (соседа), о неопубликованной версии оператора — WARN с нейтральным текстом
            repository.findAll() shouldContainExactly listOf(neighbourPolicy, consent)
            val warning =
                events.first {
                    it.level == Level.WARN &&
                        it.formattedMessage.contains("'privacy-policy-stub-1'")
                }
            warning.formattedMessage shouldContain "not inserted: id or (type, effective-from) already taken"
            events.none { it.formattedMessage.contains("published concurrently") } shouldBe true
        }
    })

/** Сообщения логгера синхронизатора (с уровнями), записанные за время блока. */
private fun capturedSynchronizerLog(block: () -> Unit): List<ILoggingEvent> {
    val logger = LoggerFactory.getLogger(LegalDocumentSynchronizer::class.java) as Logger
    val appender = ListAppender<ILoggingEvent>().apply { start() }
    logger.addAppender(appender)
    try {
        block()
    } finally {
        logger.detachAppender(appender)
        appender.stop()
    }
    return appender.list.toList()
}

/** Гонка двух экземпляров: первый `findAll` (план) — пустая БД, далее — версии соседа; вставка всегда проигрывает. */
private class RacingLegalDocumentRepository(
    private val neighbour: List<LegalDocument>,
) : LegalDocumentRepository {
    private val reads = AtomicInteger()

    override fun findAll(): List<LegalDocument> = if (reads.getAndIncrement() == 0) emptyList() else neighbour

    override fun findById(id: LegalDocumentVersionId): LegalDocument? = neighbour.find { it.id == id }

    override fun findCurrent(
        type: LegalDocumentType,
        today: LocalDate,
    ): LegalDocument? = currentOf(neighbour, type, today)

    override fun insertIfAbsent(
        document: LegalDocument,
        publishedAt: Instant,
    ): Boolean = false
}

/** In-memory порт: вставка только при свободных id и паре (тип, дата), как `ON CONFLICT DO NOTHING`. */
private class InMemoryLegalDocumentRepository(
    initial: List<LegalDocument> = emptyList(),
) : LegalDocumentRepository {
    private val rows = initial.map { it to Instant.EPOCH }.toMutableList()

    val published: List<Pair<LegalDocument, Instant>> get() = rows.filter { it.second != Instant.EPOCH }

    override fun findAll(): List<LegalDocument> = rows.map { it.first }

    override fun findById(id: LegalDocumentVersionId): LegalDocument? = findAll().find { it.id == id }

    override fun findCurrent(
        type: LegalDocumentType,
        today: LocalDate,
    ): LegalDocument? = currentOf(findAll(), type, today)

    override fun insertIfAbsent(
        document: LegalDocument,
        publishedAt: Instant,
    ): Boolean =
        findAll()
            .none { it.id == document.id || (it.type == document.type && it.effectiveFrom == document.effectiveFrom) }
            .also { free -> if (free) rows += document to publishedAt }
}
