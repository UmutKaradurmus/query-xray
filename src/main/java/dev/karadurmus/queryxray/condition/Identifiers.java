package dev.karadurmus.queryxray.condition;

import java.util.regex.Pattern;

/** Quoting of SQL identifiers that end up in generated DDL. */
public final class Identifiers {

    private static final Pattern PLAIN = Pattern.compile("[a-z_][a-z0-9_]*");

    private Identifiers() {
    }

    public static String quote(String name) {
        return PLAIN.matcher(name).matches() ? name : "\"" + name.replace("\"", "\"\"") + "\"";
    }
}
