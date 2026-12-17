package org.openkaryon.karyoforge.database.ui;

import com.intellij.openapi.ui.ComboBox;
import com.intellij.util.ui.JBUI;
import org.openkaryon.karyoforge.database.core.*;

import javax.swing.*;
import java.awt.Component;
import java.util.HashSet;
import java.util.List;

/** Describe a saved destination without looking up credentials or opening a connection. */
final class DatabaseSourcePresentation {
    private DatabaseSourcePresentation() {}

    static String destination(DatabaseSource source) {
        String location = switch (source) {
            case SqliteSource local -> local.database().toString();
            case DuckDbSource local -> local.database().toString();
            case ClickHouseSource click -> "127.0.0.1:" + click.port() + "/" + click.database();
            case MysqlSource mysql -> server(mysql.host(), mysql.port(), mysql.database(), mysql.verifiedTls());
            case PostgresqlSource pg -> server(pg.host(), pg.port(), pg.database(), pg.verifiedTls())
                    + (pg.forwarding() == null ? "" : " · SSH");
        };
        return source.engine() + " · " + location;
    }

    private static String server(String host, int port, String database, boolean tls) {
        return (host.contains(":") ? "[" + host + "]" : host) + ":" + port + "/" + database + (tls ? " · TLS" : "");
    }

    static void configure(ComboBox<?> picker, List<DatabaseSources.Profile> profiles) {
        var seen = new HashSet<String>();
        var duplicates = new HashSet<String>();
        for (var profile : profiles) {
            if (!seen.add(profile.source().name())) duplicates.add(profile.source().name());
        }
        var renderer = new DefaultListCellRenderer() {
            @Override public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                                     boolean selected, boolean focus) {
                String label = String.valueOf(value == null ? "" : value);
                if (value instanceof DatabaseSources.Profile profile && duplicates.contains(label)) {
                    label = profile.id().substring(0, Math.min(8, profile.id().length())) + " · " + label + " · " + destination(profile.source())
                            + (profile.source().writable() ? " · Read-write" : " · Read-only");
                }
                return super.getListCellRendererComponent(list, label, index, selected, focus);
            }
        };
        renderer.putClientProperty("html.disable", true);
        picker.setRenderer(renderer);
        picker.setPreferredSize(null);
        var size = picker.getPreferredSize();
        size.width = Math.min(JBUI.scale(310), size.width);
        picker.setPreferredSize(size);
        picker.setMinimumSize(size);
    }
}
