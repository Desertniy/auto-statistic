package com.autostatistic.shared.application

import com.autostatistic.shared.domain.SecretToken

fun interface SecretTokenGenerator {
    fun generate(): SecretToken
}
