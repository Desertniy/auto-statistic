package com.autostatistic.account.infrastructure

import com.autostatistic.account.application.ConsentRepository
import com.autostatistic.account.domain.Consent
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.time.ZoneOffset
import java.util.UUID

@Repository
class JdbcConsentRepository(
    private val jdbc: JdbcClient,
) : ConsentRepository {
    override fun insert(consent: Consent) {
        jdbc
            .sql(
                """
                INSERT INTO user_consent (id, user_id, privacy_policy_version_id, consent_version_id, given_at, ip)
                VALUES (:id, :userId, :privacyPolicyVersion, :consentVersion, :givenAt, CAST(:ip AS inet))
                """.trimIndent(),
            ).param("id", UUID.randomUUID())
            .param("userId", consent.userId.value)
            .param("privacyPolicyVersion", consent.privacyPolicyVersion.value)
            .param("consentVersion", consent.consentVersion.value)
            .param("givenAt", consent.givenAt.atOffset(ZoneOffset.UTC))
            .param("ip", consent.ip.value)
            .update()
    }
}
