package com.autostatistic.account.api

internal object AccountApiExamples {
    const val CONFIRMED = "Email подтверждён. Теперь можно войти."
    const val RESEND_ACCEPTED = "Если для этого адреса нужно подтверждение, мы отправили новое письмо."
    const val LINK_INVALID = "confirmation-link-invalid"
    const val LINK_USED = "confirmation-link-used"
    const val LINK_EXPIRED = "confirmation-link-expired"
    const val INVALID_TITLE = "Ссылка недействительна"
    const val USED_DETAIL = "Ссылка уже использована или недействительна"
    const val EXPIRED_TITLE = "Срок действия ссылки истёк"
    const val EXPIRED_DETAIL = "Срок действия ссылки истёк. Запросите новое письмо"
    const val TOKEN_REQUIRED = "Укажите токен подтверждения"
    const val BAD_EMAIL_FORMAT = "Некорректный формат email"
    const val CONFIRM_PATH = "/api/v1/auth/email-confirmation"
    const val RESEND_PATH = "$CONFIRM_PATH/resend"
    const val TOKEN_EXAMPLE = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"
    const val EMAIL_EXAMPLE = "user@example.com"

    private const val PROBLEM_URN = "urn:auto-statistic:problem:"
    private const val VALIDATION = "validation-failed"
    private const val VALIDATION_HEADER = """
        {"type":"${PROBLEM_URN}$VALIDATION","title":"Некорректные данные","status":400,
        "detail":"Проверьте поля запроса","code":"$VALIDATION",
    """
    const val MISSING_TOKEN_EXAMPLE = """
        $VALIDATION_HEADER "instance":"$CONFIRM_PATH",
        "errors":[{"field":"token","code":"REQUIRED","message":"$TOKEN_REQUIRED"}]}
    """
    const val BAD_EMAIL_EXAMPLE = """
        $VALIDATION_HEADER "instance":"$RESEND_PATH",
        "errors":[{"field":"email","code":"INVALID_FORMAT","message":"$BAD_EMAIL_FORMAT"}]}
    """
    const val INVALID_EXAMPLE = """
        {"type":"${PROBLEM_URN}$LINK_INVALID","title":"$INVALID_TITLE","status":400,"detail":"$INVALID_TITLE",
        "instance":"$CONFIRM_PATH","code":"$LINK_INVALID"}
    """
    const val USED_EXAMPLE = """
        {"type":"${PROBLEM_URN}$LINK_USED","title":"$INVALID_TITLE","status":400,"detail":"$USED_DETAIL",
        "instance":"$CONFIRM_PATH","code":"$LINK_USED"}
    """
    const val EXPIRED_EXAMPLE = """
        {"type":"${PROBLEM_URN}$LINK_EXPIRED","title":"$EXPIRED_TITLE","status":400,"detail":"$EXPIRED_DETAIL",
        "instance":"$CONFIRM_PATH","code":"$LINK_EXPIRED"}
    """
    const val CONFIRM_MALFORMED_EXAMPLE = """
        {"type":"about:blank","title":"Bad Request","status":400,
        "detail":"Failed to read request","instance":"$CONFIRM_PATH"}
    """
    const val RESEND_MALFORMED_EXAMPLE = """
        {"type":"about:blank","title":"Bad Request","status":400,
        "detail":"Failed to read request","instance":"$RESEND_PATH"}
    """
}
