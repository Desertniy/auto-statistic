package com.autostatistic.shared.domain

@JvmInline
value class IpAddress(
    val value: String,
)

@JvmInline
value class UserAgent(
    val value: String,
)

data class RequestContext(
    val ip: IpAddress,
    val userAgent: UserAgent?,
)
