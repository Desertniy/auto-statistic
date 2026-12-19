package com.autostatistic.shared.application

import arrow.core.Either
import org.springframework.transaction.support.TransactionTemplate

class TransactionRunner(
    private val transaction: TransactionTemplate,
) {
    fun <E, A> inTransaction(block: () -> Either<E, A>): Either<E, A> =
        checkNotNull(
            transaction.execute { status ->
                block().also { if (it is Either.Left) status.setRollbackOnly() }
            },
        )
}
