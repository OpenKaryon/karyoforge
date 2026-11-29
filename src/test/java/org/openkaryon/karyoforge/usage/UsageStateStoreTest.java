package org.openkaryon.karyoforge.usage;

import com.intellij.openapi.util.JDOMUtil;
import org.jdom.Element;
import org.junit.Test;

import java.util.*;
import java.util.concurrent.*;

import static org.junit.Assert.*;
import static org.openkaryon.karyoforge.usage.UsageSnapshot.Onboarding.*;

public final class UsageStateStoreTest {
    private UsageSelection selection() {
        return new UsageSelection(Set.of("development", "science-data"), Set.of("databases"),
                Set.of("python", "go"), Map.of("remote-hpc", false));
    }
    private String xml(UsageStateStore store) { return JDOMUtil.writeElement(store.save()); }

    @Test public void freshPreferencesHaveUsefulOfflineDefaultsAndNoImplicitModules() {
        var store = new UsageStateStore(); var snapshot = store.snapshot();
        assertTrue(snapshot.readable()); assertEquals(1, snapshot.version());
        assertEquals(PENDING, snapshot.onboarding()); assertFalse(snapshot.migrationReviewed());
        assertFalse(snapshot.projectOverride()); assertEquals(UsageSelection.GENERAL, snapshot.selection());
    }

    @Test public void finishAndSkipRoundTripThroughActualXmlWithoutAnyProviderConfiguration() throws Exception {
        var store = new UsageStateStore(); store.apply(0, selection(), true, COMPLETED, true);
        var reloaded = new UsageStateStore(); reloaded.load(JDOMUtil.load(xml(store)));
        var result = reloaded.snapshot(); assertEquals(selection(), result.selection());
        assertTrue(result.projectOverride()); assertEquals(COMPLETED, result.onboarding()); assertTrue(result.migrationReviewed());
        reloaded.apply(result.revision(), UsageSelection.GENERAL, false, COMPLETED, true);
        assertEquals(UsageSelection.GENERAL, reloaded.snapshot().selection());
        assertEquals(COMPLETED, reloaded.snapshot().onboarding()); assertFalse(reloaded.snapshot().projectOverride());
    }

    @Test public void cancelDismissesOnlyAutomaticOnboardingAndNeverReplacesSelectedPreferences() {
        var store = new UsageStateStore(); store.apply(0, selection(), false, PENDING, false);
        store.dismissOnboarding(store.snapshot().revision());
        assertEquals(selection(), store.snapshot().selection()); assertEquals(DISMISSED, store.snapshot().onboarding());
        var before = xml(store); long revision = store.snapshot().revision(); store.dismissOnboarding(revision);
        assertEquals(before, xml(store)); assertEquals(revision, store.snapshot().revision());
        store.apply(revision, selection(), false, COMPLETED, true); store.dismissOnboarding(store.snapshot().revision());
        assertEquals(COMPLETED, store.snapshot().onboarding());
    }

    @Test public void newerAndMalformedSchemasAreRetainedExactlyAndRejectEveryMutation() throws Exception {
        for (String version : List.of("2", "2147483647", "new-format", "-1")) {
            var store = new UsageStateStore(); store.load(JDOMUtil.load("<usage version='" + version
                    + "' custom='retain'><future><nested value='original'/></future></usage>"));
            var before = xml(store); var snapshot = store.snapshot();
            assertFalse(snapshot.readable()); assertEquals(UsageSelection.GENERAL, snapshot.selection());
            assertThrows(IllegalStateException.class, () -> store.apply(snapshot.revision(), selection(), true, COMPLETED, true));
            assertThrows(IllegalStateException.class, () -> store.dismissOnboarding(snapshot.revision()));
            assertThrows(IllegalStateException.class, () -> store.clearProjectOverride(snapshot.revision()));
            assertEquals(before, xml(store));
        }
    }

    @Test public void knownSchemaRetainsUnknownIdsAttributesAndChildrenWhenAnOlderUiEditsKnownChoices() throws Exception {
        var store = new UsageStateStore(); store.load(JDOMUtil.load("""
                <usage version="1" custom="keep" onboarding="PENDING">
                  <roles extra="keep"><id value="development" detail="keep"/><id value="future-role"/></roles>
                  <modules><id value="databases"/><id value="console-agents"/><other value="keep"/></modules>
                  <languages><id value="future-language"/></languages>
                  <overrides extra="keep"><entry id="databases" value="true"/><entry id="future-capability" value="false"/></overrides>
                  <future><nested value="keep"/></future>
                </usage>"""));
        store.apply(store.snapshot().revision(), new UsageSelection(Set.of("development"), Set.of(), Set.of(), Map.of()), false, COMPLETED, true);
        var saved = store.save(); assertEquals("keep", saved.getAttributeValue("custom"));
        assertEquals("keep", saved.getChild("roles").getAttributeValue("extra"));
        assertEquals("keep", saved.getChild("roles").getChildren("id").getFirst().getAttributeValue("detail"));
        assertEquals("keep", saved.getChild("future").getChild("nested").getAttributeValue("value"));
        assertNotNull(saved.getChild("modules").getChild("other"));
        assertEquals(Set.of("console-agents"), store.snapshot().selection().modules());
        assertTrue(store.snapshot().selection().roles().contains("future-role"));
        assertEquals(Set.of("future-language"), store.snapshot().selection().languages());
        assertEquals(Map.of("future-capability", false), store.snapshot().selection().overrides());
    }

    @Test public void unversionedNativeStateIsReadWithoutStartupRewritingAndMigratesOnlyOnExplicitApply() throws Exception {
        var store = new UsageStateStore(); store.load(JDOMUtil.load("<usage custom='keep'><roles><id value='development'/></roles></usage>"));
        String original = xml(store); assertEquals(0, store.snapshot().version()); assertTrue(store.snapshot().readable());
        assertEquals(Set.of("development"), store.snapshot().selection().roles()); assertEquals(original, xml(store));
        store.apply(store.snapshot().revision(), store.snapshot().selection(), false, COMPLETED, true);
        assertEquals(1, store.snapshot().version()); assertEquals("keep", store.save().getAttributeValue("custom"));
    }

    @Test public void staleDraftAndReloadCannotOverwriteNewerChoicesAndInvalidBatchChangesNothing() {
        var store = new UsageStateStore(); long draft = store.snapshot().revision();
        store.apply(draft, selection(), false, COMPLETED, true); String after = xml(store);
        assertThrows(ConcurrentModificationException.class, () -> store.apply(draft, UsageSelection.GENERAL, true, COMPLETED, true));
        assertEquals(after, xml(store));
        long beforeLoad = store.snapshot().revision(); store.load(store.save());
        assertThrows(ConcurrentModificationException.class, () -> store.dismissOnboarding(beforeLoad));
        long valid = store.snapshot().revision();
        assertThrows(NullPointerException.class, () -> store.apply(valid, selection(), true, null, false));
        assertEquals(after, xml(store)); assertEquals(valid, store.snapshot().revision());
    }

    @Test public void nativeStateElementsAreDeepCopiesInBothDirections() {
        var store = new UsageStateStore(); var input = new Element("usage").setAttribute("version", "1");
        input.addContent(new Element("future").setAttribute("value", "keep")); store.load(input);
        input.getChild("future").setAttribute("value", "changed");
        var saved = store.save(); saved.getChild("future").setAttribute("value", "also changed");
        assertEquals("keep", store.save().getChild("future").getAttributeValue("value"));
    }

    @Test public void incompleteExtensionEntriesAreInertAndSurviveAnExplicitKnownChoice() throws Exception {
        var store = new UsageStateStore(); store.load(JDOMUtil.load("""
                <usage version="1"><roles><id/><id value=""/></roles>
                <modules><id/></modules><languages><id/></languages>
                <overrides><entry/><entry id="future" value="unknown"/></overrides></usage>"""));
        assertEquals(UsageSelection.GENERAL, store.snapshot().selection());
        store.apply(store.snapshot().revision(), selection(), false, COMPLETED, true);
        assertEquals(selection(), store.snapshot().selection());
        assertEquals(3, store.save().getChild("overrides").getChildren("entry").size());
        assertTrue(store.save().getChild("roles").getChildren("id").stream().anyMatch(e -> e.getAttributeValue("value") == null));
    }

    @Test public void duplicateKnownOverridesCannotDefeatAnExplicitAppliedValue() throws Exception {
        var store = new UsageStateStore(); store.load(JDOMUtil.load("""
                <usage version="1"><overrides><entry id="databases" value="true" detail="first"/>
                <entry id="databases" value="false" detail="second"/></overrides></usage>"""));
        store.apply(store.snapshot().revision(), new UsageSelection(Set.of(), Set.of(), Set.of(), Map.of("databases", true)), false, COMPLETED, true);
        assertEquals(Map.of("databases", true), store.snapshot().selection().overrides());
        assertEquals(List.of("first", "second"), store.save().getChild("overrides").getChildren("entry").stream()
                .map(e -> e.getAttributeValue("detail")).toList());
    }

    @Test public void projectStoresRemainIndependentAndResetDoesNotEraseTheLocalDraft() {
        var first = new UsageStateStore(); var second = new UsageStateStore();
        first.apply(0, selection(), true, COMPLETED, true);
        assertEquals(UsageSelection.GENERAL, second.snapshot().selection()); assertFalse(second.snapshot().projectOverride());
        first.clearProjectOverride(first.snapshot().revision());
        assertFalse(first.snapshot().projectOverride()); assertEquals(selection(), first.snapshot().selection());
    }

    @Test public void simultaneousDraftsHaveOnlyOneWinner() throws Exception {
        var store = new UsageStateStore(); var barrier = new CyclicBarrier(2); var pool = Executors.newFixedThreadPool(2);
        Callable<Boolean> apply = () -> {
            barrier.await();
            try { store.apply(0, selection(), true, COMPLETED, true); return true; }
            catch (ConcurrentModificationException stale) { return false; }
        };
        try {
            var first = pool.submit(apply); var second = pool.submit(apply);
            assertNotEquals(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS));
            assertEquals(1L, store.snapshot().revision()); assertEquals(selection(), store.snapshot().selection());
        } finally { pool.shutdownNow(); }
    }
}
