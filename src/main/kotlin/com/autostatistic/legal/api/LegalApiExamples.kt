package com.autostatistic.legal.api

/** Примеры для спецификации OpenAPI (ADR-0013); совпадают с ответами API и таблицами architecture.md F-002. */
object LegalApiExamples {
    const val VERSION_ID = "privacy-policy-stub-1"

    const val LEGAL_DOCUMENT_NOT_FOUND = """{
  "type": "urn:auto-statistic:problem:legal-document-not-found",
  "title": "Документ не найден",
  "status": 404,
  "detail": "Версия документа не найдена",
  "instance": "/api/v1/legal-documents/unknown-1",
  "code": "legal-document-not-found"
}"""
}
