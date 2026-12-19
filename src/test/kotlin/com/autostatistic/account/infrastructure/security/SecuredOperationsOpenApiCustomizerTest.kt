package com.autostatistic.account.infrastructure.security

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.Operation
import io.swagger.v3.oas.models.PathItem
import io.swagger.v3.oas.models.responses.ApiResponse
import io.swagger.v3.oas.models.responses.ApiResponses

class SecuredOperationsOpenApiCustomizerTest :
    FunSpec({
        test("keeps public templates open and adds protection without replacing an explicit 401") {
            val public = Operation()
            val protected = Operation()
            val explicit401 = ApiResponse().description("Custom")
            val protectedWith401 = Operation().responses(ApiResponses().addApiResponse("401", explicit401))
            val spec =
                OpenAPI()
                    .path("/api/v1/legal-documents/{versionId}", PathItem().get(public))
                    .path("/api/v1/account/me", PathItem().get(protected))
                    .path("/api/v1/protected", PathItem().post(protectedWith401))

            SecuredOperationsOpenApiCustomizer().customise(spec)
            public.security shouldBe null
            public.responses shouldBe null
            protected.security.single().keys shouldBe setOf("bearerAuth")
            protected.responses["401"]?.`$ref` shouldBe "#/components/responses/Unauthenticated"
            protectedWith401.responses["401"] shouldBe explicit401
        }
    })
