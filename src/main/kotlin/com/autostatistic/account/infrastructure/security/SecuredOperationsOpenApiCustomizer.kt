package com.autostatistic.account.infrastructure.security

import com.autostatistic.shared.api.OpenApiConfiguration
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.responses.ApiResponse
import io.swagger.v3.oas.models.responses.ApiResponses
import io.swagger.v3.oas.models.security.SecurityRequirement
import org.springdoc.core.customizers.OpenApiCustomizer
import org.springframework.stereotype.Component

@Component
class SecuredOperationsOpenApiCustomizer : OpenApiCustomizer {
    override fun customise(openApi: OpenAPI) {
        openApi.paths.orEmpty().forEach { (path, item) ->
            if (!PublicEndpoints.matches(path)) {
                item.readOperations().forEach { operation ->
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
