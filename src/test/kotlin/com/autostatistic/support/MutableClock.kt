package com.autostatistic.support

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicReference

class MutableClock private constructor(
    private val current: AtomicReference<Instant>,
    private val timeZone: ZoneId,
) : Clock() {
    constructor(initial: Instant) : this(AtomicReference(initial), ZoneOffset.UTC)

    override fun getZone(): ZoneId = timeZone

    override fun withZone(zone: ZoneId): Clock = MutableClock(current, zone)

    override fun instant(): Instant = current.get()

    fun set(instant: Instant) {
        current.set(instant)
    }

    fun advance(duration: Duration) {
        current.updateAndGet { it + duration }
    }
}
