ALTER TABLE security_audit_event
    ADD COLUMN revoked_session_count integer,
    ADD CONSTRAINT security_audit_event_revoked_session_count_check CHECK (
        (event_type = 'LOGOUT_ALL' AND revoked_session_count IS NOT NULL AND revoked_session_count > 0)
        OR (event_type <> 'LOGOUT_ALL' AND revoked_session_count IS NULL)
    );
