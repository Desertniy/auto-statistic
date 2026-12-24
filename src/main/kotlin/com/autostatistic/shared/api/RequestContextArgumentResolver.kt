package com.autostatistic.shared.api

import com.autostatistic.shared.domain.IpAddress
import com.autostatistic.shared.domain.RequestContext
import com.autostatistic.shared.domain.UserAgent
import jakarta.servlet.http.HttpServletRequest
import org.springframework.context.annotation.Configuration
import org.springframework.core.MethodParameter
import org.springframework.web.bind.support.WebDataBinderFactory
import org.springframework.web.context.request.NativeWebRequest
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.method.support.ModelAndViewContainer
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer

class RequestContextArgumentResolver : HandlerMethodArgumentResolver {
    override fun supportsParameter(parameter: MethodParameter): Boolean =
        parameter.parameterType == RequestContext::class.java

    override fun resolveArgument(
        parameter: MethodParameter,
        mavContainer: ModelAndViewContainer?,
        webRequest: NativeWebRequest,
        binderFactory: WebDataBinderFactory?,
    ): RequestContext {
        val request = checkNotNull(webRequest.getNativeRequest(HttpServletRequest::class.java))
        return request.requestContext()
    }
}

private const val MAX_USER_AGENT_LENGTH = 512

fun HttpServletRequest.requestContext(): RequestContext =
    RequestContext(
        IpAddress(remoteAddr),
        getHeader("User-Agent")?.take(MAX_USER_AGENT_LENGTH)?.let(::UserAgent),
    )

@Configuration(proxyBeanMethods = false)
class SharedWebMvcConfiguration : WebMvcConfigurer {
    override fun addArgumentResolvers(resolvers: MutableList<HandlerMethodArgumentResolver>) {
        resolvers.add(RequestContextArgumentResolver())
    }
}
