package com.autostatistic.account.api

internal object PasswordRecoveryApiExamples {
    const val ACCEPTED = "Если аккаунт существует, мы отправили письмо."
    const val INVALID_TEXT = "Ссылка недействительна"
    const val EXPIRED_TEXT = "Срок действия ссылки истёк"
    const val UNAVAILABLE_TITLE = "Восстановление пароля временно недоступно"
    const val UNAVAILABLE_DETAIL = "Повторите запрос позже"
    const val INVALID = """
        {"type":"urn:auto-statistic:problem:link-invalid","title":"$INVALID_TEXT","status":400,
         "detail":"$INVALID_TEXT","code":"link-invalid"}
    """
    const val EXPIRED = """
        {"type":"urn:auto-statistic:problem:link-expired","title":"$EXPIRED_TEXT","status":400,
         "detail":"$EXPIRED_TEXT","code":"link-expired"}
    """
    const val UNAVAILABLE = """
        {"type":"urn:auto-statistic:problem:password-recovery-unavailable","title":"$UNAVAILABLE_TITLE","status":503,
         "detail":"$UNAVAILABLE_DETAIL","code":"password-recovery-unavailable"}
    """
    const val PASSWORD_VALIDATION = """
        {"type":"urn:auto-statistic:problem:validation-failed","title":"Некорректные данные","status":400,
         "detail":"Проверьте поля запроса","code":"validation-failed",
         "errors":[{"field":"newPassword","code":"REQUIRED","message":"Укажите новый пароль"}]}
    """
    const val MALFORMED = """
        {"type":"about:blank","title":"Bad Request","status":400,"detail":"Failed to read request"}
    """
    const val MEDIA_TYPE = """
        {"type":"about:blank","title":"Unsupported Media Type","status":415,"detail":"Content-Type is not supported."}
    """
}
