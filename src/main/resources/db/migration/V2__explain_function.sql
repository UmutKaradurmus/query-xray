-- The only way visitor SQL reaches the database. It arrives as a parameter, and the server parses it:
-- a PL/pgSQL cursor refuses anything that is not exactly one row-returning statement, before running it.
CREATE FUNCTION xray.explain(statement text, options text) RETURNS text
    LANGUAGE plpgsql
AS $$
DECLARE
    probe refcursor;
    plan  json;
BEGIN
    -- Opening plans the statement but returns no rows: rejects "SELECT 1; DROP ...", DML and utility commands.
    OPEN probe FOR EXECUTE statement;
    CLOSE probe;
    -- "options" comes from the application, never from the visitor.
    OPEN probe FOR EXECUTE 'EXPLAIN (' || options || ', FORMAT JSON) ' || statement;
    FETCH probe INTO plan;
    CLOSE probe;
    RETURN plan::text;
END
$$;

-- Builds a candidate index for the proof, as the caller (the table owner). Inside a function PostgreSQL does not
-- allow COMMIT or ROLLBACK, so nothing run here can outlive the proof's transaction.
CREATE FUNCTION xray.build_index(definition text) RETURNS void
    LANGUAGE plpgsql
    SET search_path = pg_catalog, pg_temp
AS $$
BEGIN
    EXECUTE definition;
END
$$;

REVOKE EXECUTE ON FUNCTION xray.build_index(text) FROM PUBLIC;
