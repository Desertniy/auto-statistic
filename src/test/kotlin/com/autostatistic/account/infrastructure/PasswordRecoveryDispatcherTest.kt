package com.autostatistic.account.infrastructure

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class PasswordRecoveryDispatcherTest :
    FunSpec({
        test("executes away from the calling thread, drains in order and rejects overflow") {
            val configuration = PasswordRecoveryConfiguration()
            val executor = configuration.passwordRecoveryExecutor().apply { initialize() }
            val dispatcher = configuration.passwordRecoveryDispatcher(executor)
            val caller = Thread.currentThread()
            val onWorker = AtomicBoolean()
            val entered = CountDownLatch(1)
            val released = CountDownLatch(1)
            val lastFinished = CountDownLatch(1)
            val earlierFinished = CountDownLatch(63)
            val fifo = AtomicBoolean()

            try {
                dispatcher.accept {
                    onWorker.set(Thread.currentThread() !== caller)
                    entered.countDown()
                    released.await(10, TimeUnit.SECONDS)
                } shouldBe true
                entered.await(10, TimeUnit.SECONDS) shouldBe true
                onWorker.get() shouldBe true

                repeat(63) { dispatcher.accept(earlierFinished::countDown) shouldBe true }
                dispatcher.accept {
                    fifo.set(earlierFinished.count == 0L)
                    lastFinished.countDown()
                } shouldBe true
                val rejectedRan = AtomicBoolean()
                dispatcher.accept { rejectedRan.set(true) } shouldBe false
                rejectedRan.get() shouldBe false

                released.countDown()
                lastFinished.await(10, TimeUnit.SECONDS) shouldBe true
                fifo.get() shouldBe true
            } finally {
                released.countDown()
                executor.shutdown()
            }
            dispatcher.accept {} shouldBe false
        }
    })
