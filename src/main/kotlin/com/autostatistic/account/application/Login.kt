package com.autostatistic.account.application

import arrow.core.Either
import arrow.core.raise.either
import arrow.core.raise.ensure
import com.autostatistic.account.domain.AuthSession
import com.autostatistic.account.domain.LoginFailure
import com.autostatistic.account.domain.PasswordHasher
import com.autostatistic.account.domain.RawPassword
import com.autostatistic.account.domain.SessionId
import com.autostatistic.account.domain.UserId
import com.autostatistic.shared.application.SecretTokenGenerator
import com.autostatistic.shared.domain.EmailAddress
import com.autostatistic.shared.domain.SecretToken
import org.springframework.stereotype.Service
import java.time.Clock
import java.util.UUID

data class IssuedSession(
    val id: SessionId,
    val userId: UserId,
    val token: SecretToken,
)

@Service
class Login(
    private val users: UserRepository,
    private val hasher: PasswordHasher,
    private val tokenGenerator: SecretTokenGenerator,
    private val sessions: AuthSessionRepository,
    private val clock: Clock,
) {
    fun login(
        rawEmail: String,
        password: RawPassword,
    ): Either<LoginFailure, IssuedSession> =
        either {
            val user = EmailAddress.parse(rawEmail).getOrNull()?.let(users::findByEmail)
            if (user == null) {
                hasher.matchesDummy(password)
                raise(LoginFailure.UnknownEmail(rawEmail.trim()))
            }
            ensure(hasher.matches(password, user.passwordHash)) { LoginFailure.WrongPassword(user.id) }
            ensure(user.isEmailConfirmed) { LoginFailure.EmailNotConfirmed(user.id) }

            val token = tokenGenerator.generate()
            val id = SessionId(UUID.randomUUID())
            sessions.insert(AuthSession(id, user.id, token.hash(), clock.instant()))
            IssuedSession(id, user.id, token)
        }
}
