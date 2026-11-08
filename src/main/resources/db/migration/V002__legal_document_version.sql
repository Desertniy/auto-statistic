-- F-002/T02: версии политики конфиденциальности и согласия на обработку ПДн (architecture.md, «Модель данных»).
-- Опубликованная версия неизменяема: на неё ссылаются согласия пользователей (user_consent, T04).
CREATE TABLE legal_document_version
(
    id             varchar(64) PRIMARY KEY
        CONSTRAINT legal_document_version_id_format CHECK (id ~ '^[a-z0-9][a-z0-9.-]{0,63}$'),
    type           varchar(32) NOT NULL
        CONSTRAINT legal_document_version_type_check CHECK (type IN ('PRIVACY_POLICY', 'PERSONAL_DATA_CONSENT')),
    effective_from date        NOT NULL,
    content        text        NOT NULL
        CONSTRAINT legal_document_version_content_check CHECK (length(content) > 0),
    stub           boolean     NOT NULL,
    published_at   timestamptz NOT NULL,
    -- Индекс ограничения обслуживает и выбор текущей версии (type = :type AND effective_from <= :today ORDER BY effective_from DESC).
    CONSTRAINT legal_document_version_type_effective_from_uk UNIQUE (type, effective_from)
);

CREATE FUNCTION legal_document_version_immutable() RETURNS trigger
    LANGUAGE plpgsql
AS
$$
BEGIN
    RAISE EXCEPTION 'legal_document_version is immutable';
END;
$$;

CREATE TRIGGER legal_document_version_immutable
    BEFORE UPDATE OR DELETE
    ON legal_document_version
    FOR EACH ROW
EXECUTE FUNCTION legal_document_version_immutable();

-- Строчный триггер не срабатывает на TRUNCATE — закрываем и его.
CREATE TRIGGER legal_document_version_no_truncate
    BEFORE TRUNCATE
    ON legal_document_version
    FOR EACH STATEMENT
EXECUTE FUNCTION legal_document_version_immutable();
