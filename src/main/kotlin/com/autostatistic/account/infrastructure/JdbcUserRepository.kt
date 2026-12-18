package com.autostatistic.account.infrastructure

import arrow.core.Either
import com.autostatistic.account.application.EmailTaken
import com.autostatistic.account.application.UserRepository
import com.autostatistic.account.domain.DisplayName
import com.autostatistic.account.domain.PasswordHash
import com.autostatistic.account.domain.User
import com.autostatistic.account.domain.UserId
import com.autostatistic.shared.domain.EmailAddress
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

@Repository
class JdbcUserRepository(
    private val jdbc: JdbcClient,
) : UserRepository {
    override fun findByEmail(email: EmailAddress): User? =
        jdbc
            .sql(
                "SELECT id, email, display_name, password_hash, email_confirmed_at, created_at FROM app_user WHERE email = :email",
            ).param("email", email.value)
            .query { result, _ -> result.toUser() }
            .optional()
            .orElse(null)

    override fun insert(user: User): Either<EmailTaken, Unit> {
        val inserted =
            jdbc
                .sql(
                    """
                    INSERT INTO app_user (id, email, display_name, password_hash, email_confirmed_at, created_at)
                    VALUES (:id, :email, :displayName, :passwordHash, :emailConfirmedAt, :createdAt)
                    ON CONFLICT (email) DO NOTHING
                    """.trimIndent(),
                ).param("id", user.id.value)
                .param("email", user.email.value)
                .param("displayName", user.displayName?.value)
                .param("passwordHash", user.passwordHash.value)
                .param("emailConfirmedAt", user.emailConfirmedAt?.atOffset(ZoneOffset.UTC))
                .param("createdAt", user.createdAt.atOffset(ZoneOffset.UTC))
                .update()
        return if (inserted == 0) Either.Left(EmailTaken) else Either.Right(Unit)
    }

    private fun ResultSet.toUser(): User =
        User(
            id = UserId(getObject("id", UUID::class.java)),
            email = checkNotNull(EmailAddress.parse(getString("email")).getOrNull()) { "Invalid stored email" },
            displayName =
                DisplayName
                    .parse(
                        getString("display_name"),
                    ).fold({ error("Invalid stored display name") }, { it }),
            passwordHash = PasswordHash(getString("password_hash")),
            emailConfirmedAt = getObject("email_confirmed_at", OffsetDateTime::class.java)?.toInstant(),
            createdAt = getObject("created_at", OffsetDateTime::class.java).toInstant(),
        )
}
