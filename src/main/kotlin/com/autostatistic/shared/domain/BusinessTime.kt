package com.autostatistic.shared.domain

import java.time.ZoneId

/** Зона бизнес-дат (NFR-2): «сегодня» для пользователя и оператора — московская дата, а не дата UTC. */
object BusinessTime {
    const val ZONE_ID = "Europe/Moscow"
    val ZONE: ZoneId = ZoneId.of(ZONE_ID)
}
