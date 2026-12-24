package com.autostatistic.account.infrastructure.security

import com.autostatistic.account.application.AuthenticateToken
import jakarta.servlet.DispatcherType
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.Environment
import org.springframework.http.HttpMethod
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher
import org.springframework.security.web.util.matcher.OrRequestMatcher
import tools.jackson.databind.json.JsonMapper

@Configuration(proxyBeanMethods = false)
class SecurityConfiguration {
    @Bean
    fun securityFilterChain(
        http: HttpSecurity,
        authenticateToken: AuthenticateToken,
        environment: Environment,
        json: JsonMapper,
    ): SecurityFilterChain {
        // Keep documentation closed when the explicit configuration is missing.
        val documentationEnabled = environment.getProperty("springdoc.api-docs.enabled", Boolean::class.java, false)
        val publicPaths =
            if (documentationEnabled) {
                PublicEndpoints.patterns + PublicEndpoints.documentationPatterns
            } else {
                PublicEndpoints.patterns
            }
        val matcher = PathPatternRequestMatcher.withDefaults()
        val publicMatchers =
            (
                publicPaths.map(matcher::matcher) +
                    PublicEndpoints.postOnlyPaths.map { matcher.matcher(HttpMethod.POST, it) }
            ).toTypedArray()
        return http
            .csrf { it.disable() }
            .httpBasic { it.disable() }
            .formLogin { it.disable() }
            .logout { it.disable() }
            .requestCache { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .authorizeHttpRequests {
                it.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                it.requestMatchers(*publicMatchers).permitAll()
                it.anyRequest().authenticated()
            }.exceptionHandling { it.authenticationEntryPoint(ProblemDetailAuthenticationEntryPoint(json)) }
            .addFilterBefore(
                BearerSessionAuthenticationFilter(authenticateToken, OrRequestMatcher(*publicMatchers)),
                AnonymousAuthenticationFilter::class.java,
            ).build()
    }
}
