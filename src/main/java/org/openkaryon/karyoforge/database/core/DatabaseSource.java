package org.openkaryon.karyoforge.database.core;

import java.net.IDN;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.file.Path;
import java.util.Objects;

public sealed interface DatabaseSource permits SqliteSource, PostgresqlSource, MysqlSource, DuckDbSource, ClickHouseSource {
    String name();
    Path driver();
    boolean writable();
    String engine();
    SqlText.Dialect dialect();
    default boolean usesPassword() { return false; }

    static String name(String value) {
        return text(value, "a data source name", 100);
    }

    static String text(String value, String label, int limit) {
        String checked = Objects.requireNonNull(value).strip();
        if (checked.isEmpty() || checked.length() > limit || checked.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Enter " + label + " of up to " + limit + " characters.");
        }
        return checked;
    }

    static Path absolute(Path path, String label) {
        if (path == null || !path.isAbsolute()) throw new IllegalArgumentException("Choose an absolute " + label + " path.");
        return path.normalize();
    }

    static String validatedHost(String value, boolean tls, String engine) {
        String host = text(value, "a " + engine + " host", 255);
        if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length() - 1);
        if (host.isEmpty()) throw new IllegalArgumentException("Enter a " + engine + " host.");
        if (!tls && host.equalsIgnoreCase("localhost")) return "127.0.0.1";
        if (!tls && !host.equals("127.0.0.1") && !host.equals("::1")) {
            throw new IllegalArgumentException("Plain " + engine + " connections require a numeric loopback address.");
        }
        try {
            if (host.indexOf(':') < 0) return IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES);
            if (!host.matches("[0-9a-fA-F:.]+")) throw new IllegalArgumentException();
            InetAddress.getByName(host);
            return host;
        } catch (IllegalArgumentException | UnknownHostException invalid) {
            throw new IllegalArgumentException("Enter one valid " + engine + " host name or IP address.");
        }
    }
}
