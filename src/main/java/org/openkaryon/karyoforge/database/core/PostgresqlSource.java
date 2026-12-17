package org.openkaryon.karyoforge.database.core;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

public record PostgresqlSource(String name, String host, int port, String database, String user, Path driver,
                               boolean writable, Path caFile, SshForwarding forwarding) implements DatabaseSource {
    public PostgresqlSource(String name, String host, int port, String database, String user, Path driver, boolean writable) {
        this(name, host, port, database, user, driver, writable, null, null);
    }

    public PostgresqlSource(String name, String host, int port, String database, String user, Path driver,
                            boolean writable, Path caFile) {
        this(name, host, port, database, user, driver, writable, caFile, null);
    }

    public PostgresqlSource {
        name = DatabaseSource.name(name);
        host = DatabaseSource.validatedHost(host, caFile != null, "PostgreSQL");
        if (port < 1 || port > 65535) throw new IllegalArgumentException("Enter a port between 1 and 65535.");
        database = DatabaseSource.text(database, "a PostgreSQL database name", 255);
        user = DatabaseSource.text(user, "a PostgreSQL user name", 255);
        driver = DatabaseSource.absolute(driver, "driver");
        if (caFile != null) caFile = DatabaseSource.absolute(caFile, "CA certificate");
        if (forwarding != null && caFile == null && !forwarding.loopbackTarget()) {
            throw new IllegalArgumentException("An SSH forward to a non-loopback PostgreSQL target requires verified TLS.");
        }
    }

    public boolean verifiedTls() { return caFile != null; }

    String jdbcUrl() {
        String authority = host.indexOf(':') < 0 ? host : "[" + host + "]";
        return "jdbc:postgresql://" + authority + ":" + port + "/"
                + URLEncoder.encode(database, StandardCharsets.UTF_8).replace("+", "%20");
    }

    @Override public boolean usesPassword() { return true; }
    @Override public String engine() { return "PostgreSQL"; }

    @Override public SqlText.Dialect dialect() { return SqlText.Dialect.POSTGRESQL; }
}
