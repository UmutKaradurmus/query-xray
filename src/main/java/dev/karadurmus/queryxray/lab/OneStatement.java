package dev.karadurmus.queryxray.lab;

/**
 * Refuses a string that PostgreSQL or the JDBC driver could read as more than one statement. The driver splits
 * at semicolons by itself, so this is checked before the text reaches it.
 *
 * <p>Deliberately stricter than SQL: outside {@code '...'} and {@code "..."} there may be no semicolon, no
 * comment, no dollar sign and no escape string, none of which the application writes.
 */
final class OneStatement {

    private OneStatement() {
    }

    static void require(String sql) {
        char quote = 0;
        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            char next = i + 1 < sql.length() ? sql.charAt(i + 1) : 0;
            if (quote != 0) {
                // A doubled quote closes and reopens, which comes to the same.
                quote = c == quote ? 0 : quote;
            } else if (c == '\'' || c == '"') {
                if (c == '\'' && i > 0 && "eE".indexOf(sql.charAt(i - 1)) >= 0
                        && (i < 2 || !Character.isJavaIdentifierPart(sql.charAt(i - 2)))) {
                    throw refused();
                }
                quote = c;
            } else if (c == ';' || c == '$' || (c == '-' && next == '-') || (c == '/' && next == '*')) {
                throw refused();
            }
        }
        if (quote != 0) {
            throw refused();
        }
    }

    private static IllegalStateException refused() {
        return new IllegalStateException("Not a single plain statement");
    }
}
