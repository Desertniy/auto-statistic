package com.autostatistic.support

/**
 * Обязательные параметры почты и ссылок эксплуатационной конфигурации (F-002/T03, ADR-0011) — для тестов, которые
 * запускают приложение без профиля `test` и проверяют другое (БД). SMTP-хост не открывается: `JavaMailSender`
 * подключается только при отправке письма.
 */
object ProductionMailSettings {
    val args: Array<String> =
        arrayOf(
            "--app.web.base-url=https://app.example.org",
            "--app.mail.from-address=noreply@example.org",
            "--spring.mail.host=127.0.0.1",
        )
}
