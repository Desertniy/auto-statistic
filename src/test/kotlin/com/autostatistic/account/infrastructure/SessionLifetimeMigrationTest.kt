package com.autostatistic.account.infrastructure

import com.autostatistic.support.PostgresContainers
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.flywaydb.core.Flyway
import java.sql.Connection
import java.sql.ResultSet
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

class SessionLifetimeMigrationTest :
    FunSpec({
        test("preserves old session history and terminates active V005 sessions at migration") {
            PostgresContainers.newContainer().use { database ->
                database.start()
                val legacy =
                    Flyway
                        .configure()
                        .dataSource(database.jdbcUrl, database.username, database.password)
                        .target("005")
                        .load()
                legacy.migrate()
                val source = legacy.configuration.dataSource
                val created = OffsetDateTime.parse("2026-01-01T12:00:00Z")
                val previousRevocation = created.plusDays(2)
                val active = LegacySession(UUID.randomUUID(), "a".repeat(64), null)
                val revoked = LegacySession(UUID.randomUUID(), "b".repeat(64), previousRevocation)
                val oldRows = listOf(active, revoked)
                source.connection.use { connection ->
                    connection.seedLegacy(created, oldRows)
                }

                Flyway
                    .configure()
                    .dataSource(source)
                    .load()
                    .migrate()
                source.connection.use { connection ->
                    connection.verifyMigrated(created, oldRows)
                }
            }
        }
    })

private data class LegacySession(
    val id: UUID,
    val hash: String,
    val revokedAt: OffsetDateTime?,
)

private fun Connection.seedLegacy(
    created: OffsetDateTime,
    oldRows: List<LegacySession>,
) {
    val userId = UUID.randomUUID()
    prepareStatement(
        "INSERT INTO app_user (id, email, password_hash, created_at) VALUES (?, ?, ?, ?)",
    ).use { statement ->
        statement.setObject(1, userId)
        statement.setString(2, "legacy@example.com")
        statement.setString(3, "fixture")
        statement.setObject(4, created)
        statement.executeUpdate() shouldBe 1
    }
    prepareStatement(
        "INSERT INTO auth_session (id, user_id, token_hash, created_at, revoked_at) VALUES (?, ?, ?, ?, ?)",
    ).use { statement ->
        oldRows.forEach { row ->
            statement.setObject(1, row.id)
            statement.setObject(2, userId)
            statement.setString(3, row.hash)
            statement.setObject(4, created)
            statement.setObject(5, row.revokedAt)
            statement.executeUpdate() shouldBe 1
        }
    }
}

private fun Connection.verifyMigrated(
    created: OffsetDateTime,
    oldRows: List<LegacySession>,
) {
    prepareStatement(
        """
        SELECT session_id, token_hash, kind, access_expires_at, last_activity_at, absolute_expires_at, revoked_at
        FROM auth_session JOIN auth_session_token ON auth_session.id = auth_session_token.session_id
        ORDER BY token_hash
        """.trimIndent(),
    ).use { statement ->
        statement.executeQuery().use { rows ->
            oldRows.forEach { expected ->
                rows.next() shouldBe true
                rows.getObject("session_id", UUID::class.java) shouldBe expected.id
                rows.getString("token_hash") shouldBe expected.hash
                rows.getString("kind") shouldBe "ACCESS"
                rows.timestamp("last_activity_at") shouldBe created.toInstant()
                rows.timestamp("access_expires_at") shouldBe created.toInstant()
                rows.timestamp("absolute_expires_at") shouldBe created.toInstant().plus(Duration.ofDays(90))
                val revokedAt = rows.getObject("revoked_at", OffsetDateTime::class.java).shouldNotBeNull().toInstant()
                expected.revokedAt?.let { revokedAt shouldBe it.toInstant() }
            }
            rows.next() shouldBe false
        }
    }
}

private fun ResultSet.timestamp(column: String) = getObject(column, OffsetDateTime::class.java).toInstant()
