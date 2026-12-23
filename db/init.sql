-- Runs once, as the superuser, when the data directory is created.
-- The passwords are for a demo database that only listens on 127.0.0.1.

-- Owns the demo schema. Used for migrations and, inside transactions that are always rolled back,
-- to build candidate indexes.
CREATE ROLE xray_owner LOGIN PASSWORD 'xray_owner';
-- Runs the visitor's SQL: may read the demo tables and nothing else.
CREATE ROLE xray_reader LOGIN PASSWORD 'xray_reader';
-- Lets the owner drop to the reader inside a transaction (SET LOCAL ROLE).
GRANT xray_reader TO xray_owner;

ALTER ROLE xray_reader SET default_transaction_read_only = on;
ALTER ROLE xray_reader SET statement_timeout = '15s';
ALTER ROLE xray_reader SET lock_timeout = '2s';
ALTER ROLE xray_reader SET search_path = bookshop, public;
ALTER ROLE xray_owner SET search_path = bookshop, public;

CREATE EXTENSION hypopg;

CREATE SCHEMA bookshop AUTHORIZATION xray_owner;
CREATE SCHEMA xray AUTHORIZATION xray_owner;
GRANT USAGE ON SCHEMA bookshop, xray TO xray_reader;
ALTER DEFAULT PRIVILEGES FOR ROLE xray_owner IN SCHEMA bookshop GRANT SELECT ON TABLES TO xray_reader;

-- Functions a single SELECT could use to change its own limits or to disturb other sessions.
REVOKE EXECUTE ON FUNCTION pg_catalog.set_config(text, text, boolean) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION pg_catalog.pg_cancel_backend(integer) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION pg_catalog.pg_terminate_backend(integer, bigint) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION pg_catalog.pg_advisory_lock(bigint) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION pg_catalog.pg_advisory_lock(integer, integer) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION pg_catalog.pg_advisory_lock_shared(bigint) FROM PUBLIC;
REVOKE EXECUTE ON FUNCTION pg_catalog.pg_advisory_lock_shared(integer, integer) FROM PUBLIC;
-- Flyway restores search_path with set_config.
GRANT EXECUTE ON FUNCTION pg_catalog.set_config(text, text, boolean) TO xray_owner;
