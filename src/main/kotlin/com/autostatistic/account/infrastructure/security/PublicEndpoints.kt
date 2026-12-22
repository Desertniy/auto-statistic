package com.autostatistic.account.infrastructure.security

import org.springframework.web.util.pattern.PathPatternParser

object PublicEndpoints {
    val patterns =
        listOf(
            "/actuator/health",
            "/actuator/health/**",
            "/actuator/info",
            "/api/v1/legal-documents/**",
            "/api/v1/auth/register",
            "/api/v1/auth/email-confirmation",
            "/api/v1/auth/email-confirmation/resend",
            "/api/v1/auth/login",
            "/api/v1/auth/refresh",
        )

    val postOnlyPaths = listOf("/api/v1/auth/forgot-password", "/api/v1/auth/reset-password")

    val documentationPatterns =
        listOf(
            "/v3/api-docs",
            "/v3/api-docs/**",
            "/v3/api-docs.yaml",
            "/swagger-ui.html",
            "/swagger-ui/**",
        )

    private val parsedPatterns = patterns.map(PathPatternParser.defaultInstance::parse)

    private val parsedPostPaths = postOnlyPaths.map(PathPatternParser.defaultInstance::parse)

    fun matches(
        path: String,
        method: String? = null,
    ): Boolean {
        val parsedPath =
            org.springframework.http.server.PathContainer
                .parsePath(path)
        return parsedPatterns.any { it.matches(parsedPath) } ||
            (method == "POST" && parsedPostPaths.any { it.matches(parsedPath) })
    }
}
