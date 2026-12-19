CREATE TABLE security_audit_event (
    id uuid PRIMARY KEY,
    occurred_at timestamptz NOT NULL,
    event_type varchar(64) NOT NULL,
    outcome varchar(64) NOT NULL,
    user_id uuid,
    subject_email varchar(254),
    ip inet,
    user_agent varchar(512)
);

CREATE INDEX security_audit_event_occurred_at_idx ON security_audit_event (occurred_at);

CREATE FUNCTION security_audit_event_no_update() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    RAISE EXCEPTION 'security_audit_event is append-only';
END;
$$;

CREATE TRIGGER security_audit_event_no_update
    BEFORE UPDATE ON security_audit_event
    FOR EACH ROW EXECUTE FUNCTION security_audit_event_no_update();
