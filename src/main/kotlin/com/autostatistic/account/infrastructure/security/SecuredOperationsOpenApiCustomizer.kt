package com.autostatistic.account.infrastructure.security

import com.autostatistic.account.api.SessionController
import com.autostatistic.shared.api.OpenApiConfiguration
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.responses.ApiResponse
import io.swagger.v3.oas.models.responses.ApiResponses
import io.swagger.v3.oas.models.security.SecurityRequirement
import io.swagger.v3.oas.models.security.SecurityScheme
import org.springdoc.core.customizers.OpenApiCustomizer
import org.springframework.stereotype.Component

@Component
class SecuredOperationsOpenApiCustomizer : OpenApiCustomizer {
    override fun customise(openApi: OpenAPI) {
        openApi.components?.addSecuritySchemes(
            SessionController.REFRESH_SCHEME,
            SecurityScheme()
                .type(SecurityScheme.Type.APIKEY)
                .`in`(SecurityScheme.In.COOKIE)
                .name(SessionController.REFRESH_COOKIE),
        )
        openApi.paths.orEmpty().forEach { (path, item) ->
            item.readOperationsMap().forEach { (method, operation) ->
                if (!PublicEndpoints.matches(path, method.name)) {
                    operation.addSecurityItem(SecurityRequirement().addList(OpenApiConfiguration.BEARER_SCHEME))
                    val responses = operation.responses ?: ApiResponses().also { operation.responses = it }
                    responses.putIfAbsent(
                        "401",
                        ApiResponse().`$ref`("#/components/responses/${OpenApiConfiguration.UNAUTHENTICATED_RESPONSE}"),
                    )
                }
            }
        }
    }
}
