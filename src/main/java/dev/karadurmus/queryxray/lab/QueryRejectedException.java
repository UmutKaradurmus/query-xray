package dev.karadurmus.queryxray.lab;

/** PostgreSQL refused or gave up on the visitor's statement. */
public class QueryRejectedException extends RuntimeException {

    private final String sqlState;

    public QueryRejectedException(String message, String sqlState) {
        super(message);
        this.sqlState = sqlState;
    }

    /** PostgreSQL's five-character error code. */
    public String sqlState() {
        return sqlState;
    }
}
