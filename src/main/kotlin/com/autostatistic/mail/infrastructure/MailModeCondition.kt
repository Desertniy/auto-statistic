package com.autostatistic.mail.infrastructure

import org.springframework.boot.context.properties.bind.Binder
import org.springframework.context.annotation.Condition
import org.springframework.context.annotation.ConditionContext
import org.springframework.core.type.AnnotatedTypeMetadata

/**
 * Выбор реализации `EmailSender` по `app.mail.mode` той же привязкой, что у [AppMailProperties] (замечание QA T03 З-1):
 * регистр не важен, пустое значение — [MailMode.DEFAULT], неизвестное — ошибка старта с `app.mail.mode` в причине.
 * `@ConditionalOnProperty` сравнивал бы сырую строку, и при пустом значении не создавался бы ни один отправитель.
 *
 * Условие вычисляется до создания бинов, поэтому читает только `Environment`.
 */
abstract class MailModeCondition(
    private val expected: MailMode,
) : Condition {
    override fun matches(
        context: ConditionContext,
        metadata: AnnotatedTypeMetadata,
    ): Boolean = modeOf(context) == expected

    private fun modeOf(context: ConditionContext): MailMode =
        Binder.get(context.environment).bind(PROPERTY, MailMode::class.java).orElse(MailMode.DEFAULT)
            ?: MailMode.DEFAULT

    private companion object {
        const val PROPERTY = "app.mail.mode"
    }
}

/** `app.mail.mode=stub`. */
class OnStubMailMode : MailModeCondition(MailMode.STUB)

/** `app.mail.mode=smtp`, пустое или не заданное значение. */
class OnSmtpMailMode : MailModeCondition(MailMode.SMTP)
