package com.autostatistic.account.application

import com.autostatistic.shared.domain.RequestContext
import com.autostatistic.shared.domain.SecretToken
import org.springframework.stereotype.Service

@Service
class RefreshSession(
    private val credentials: SessionCredentials,
) {
    fun refresh(
        raw: String?,
        request: RequestContext,
    ): IssuedSession? = raw?.let(SecretToken::parse)?.let { credentials.refresh(it, request) }
}
