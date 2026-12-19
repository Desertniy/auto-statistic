package com.autostatistic.account.infrastructure.security

import com.autostatistic.shared.api.ApiProblems
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType.APPLICATION_PROBLEM_JSON_VALUE
import org.springframework.security.core.AuthenticationException
import org.springframework.security.web.AuthenticationEntryPoint
import tools.jackson.databind.json.JsonMapper
import java.net.URI

internal class ProblemDetailAuthenticationEntryPoint(
    private val json: JsonMapper,
) : AuthenticationEntryPoint {
    override fun commence(
        request: HttpServletRequest,
        response: HttpServletResponse,
        exception: AuthenticationException,
    ) {
        val problem = ApiProblems.unauthenticated().apply { instance = URI.create(request.requestURI) }
        response.status = HttpStatus.UNAUTHORIZED.value()
        response.contentType = APPLICATION_PROBLEM_JSON_VALUE
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
        json.writeValue(response.outputStream, problem)
    }
}
