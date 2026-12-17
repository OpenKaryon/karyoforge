package org.openkaryon.karyoforge.database.ui;

import com.intellij.openapi.util.JDOMUtil;
import com.intellij.util.xmlb.XmlSerializer;
import org.openkaryon.karyoforge.database.core.DatabaseSource;
import org.openkaryon.karyoforge.database.core.DatabaseTimeouts;
import org.openkaryon.karyoforge.database.core.JdbcSession;
import org.openkaryon.karyoforge.database.core.ResultLimits;

import static org.junit.Assert.*;

/** Recreate the application service from XML before connecting with separately supplied credentials. */
public final class TransferredDatabaseProfile {
    private TransferredDatabaseProfile() {}

    public static JdbcSession reopen(DatabaseSource source) {
        var original = new DatabaseSources();
        var id = original.save(null, source);
        original.saveLimits(id, new ResultLimits(150, 1000, 262144, 2048, 64, 500), new DatabaseTimeouts(20, 40));
        var xml = XmlSerializer.serialize(original.getState());
        var text = JDOMUtil.writeElement(xml);
        assertFalse(text.contains("name=\"password\""));
        assertFalse(text.contains("trustCertificateKeyStorePassword"));
        var restored = new DatabaseSources();
        restored.loadState(XmlSerializer.deserialize(xml, DatabaseSources.Snapshot.class));
        var profile = restored.profile(id);
        assertEquals(original.profile(id), profile);
        assertTrue(DatabaseCredentials.sameDestination(original.profile(id), profile));
        return new JdbcSession(profile.source(), profile.limits(), profile.timeouts());
    }
}
