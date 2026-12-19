package com.autostatistic.account.infrastructure.security

import com.autostatistic.account.application.AuthenticateToken
import com.autostatistic.account.domain.AuthenticatedUser
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.security.authentication.AbstractAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.filter.OncePerRequestFilter

internal class BearerSessionAuthenticationFilter(
    private val authenticateToken: AuthenticateToken,
) : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain,
    ) {
        val header = request.getHeader(HttpHeaders.AUTHORIZATION)
        if (header != null && header.startsWith(BEARER_PREFIX, ignoreCase = true)) {
            val principal = authenticateToken.authenticate(header.substring(BEARER_PREFIX.length))
            if (principal != null) {
                val contextHolder = SecurityContextHolder.getContextHolderStrategy()
                val context = contextHolder.createEmptyContext()
                context.authentication = SessionAuthenticationToken(principal)
                contextHolder.context = context
            }
        }
        filterChain.doFilter(request, response)
    }

    private companion object {
        const val BEARER_PREFIX = "Bearer "
    }
}

private class SessionAuthenticationToken(
    private val user: AuthenticatedUser,
) : AbstractAuthenticationToken(emptyList()) {
    init {
        super.setAuthenticated(true)
    }

    override fun getPrincipal(): AuthenticatedUser = user

    override fun getCredentials(): Any? = null
}
