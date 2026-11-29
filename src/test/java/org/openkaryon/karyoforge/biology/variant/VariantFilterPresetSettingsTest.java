package org.openkaryon.karyoforge.biology.variant;

import com.intellij.configurationStore.ComponentStoreImpl;
import com.intellij.configurationStore.StoreUtilKt;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.impl.stores.ComponentStoreOwner;
import com.intellij.openapi.util.JDOMUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.xmlb.XmlSerializer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.assertThrows;

public final class VariantFilterPresetSettingsTest extends BasePlatformTestCase {
    private VariantFilterPresetSettings settings;
    private VariantFilterPresetSettings.Snapshot previous;
    private boolean wroteStorage;
    @Override protected void setUp() throws Exception {super.setUp();settings=VariantFilterPresetSettings.getInstance();previous=settings.getState();settings.resetDefaults();}
    @Override protected void tearDown() throws Exception {
        try{settings.loadState(previous);if(wroteStorage)store().saveComponent(settings);}finally{super.tearDown();}
    }
    private ComponentStoreImpl store(){return (ComponentStoreImpl)((ComponentStoreOwner)ApplicationManager.getApplication()).getComponentStore();}
    private static VariantFilterPresetSettings.Entry entry(String id,String name,String... expressions) {var entry=new VariantFilterPresetSettings.Entry();entry.id=id;entry.name=name;entry.expressions=new ArrayList<>(List.of(expressions));return entry;}
    private static VariantFilterPresetSettings.Snapshot snapshot(VariantFilterPresetSettings.Entry... entries){var state=new VariantFilterPresetSettings.Snapshot();state.presets=new ArrayList<>(List.of(entries));return state;}
    private static VariantFilterPresetSettings restored(VariantFilterPresetSettings.Snapshot state){var result=new VariantFilterPresetSettings();result.loadState(XmlSerializer.deserialize(XmlSerializer.serialize(state),VariantFilterPresetSettings.Snapshot.class));return result;}
    public void testSaveReplacesExactNamesAtEndAndPreservesStableIdentity() throws Exception {
        var first=settings.save(" Review ","POS > 1");var replacement=settings.save("Review","POS > 2");assertEquals(first.id(),replacement.id());assertEquals(10,settings.presets().size());assertEquals(replacement,settings.presets().getLast());
        var builtin=settings.presets().getFirst();var changed=settings.save(builtin.name(),"POS > 3");assertEquals(builtin.id(),changed.id());assertEquals(changed,settings.presets().getLast());assertEquals(10,settings.presets().size());settings.save("review","POS > 4");assertEquals(11,settings.presets().size());
    }
    public void testRemovedBuiltinsAndExplicitlyEmptyCatalogSurviveNativeXmlRoundTrips() {
        String removed=settings.presets().getFirst().id();assertTrue(settings.remove(removed));assertFalse(settings.remove("unknown"));var copy=restored(settings.getState());assertEquals(settings.presets(),copy.presets());assertFalse(copy.presets().stream().anyMatch(preset->preset.id().equals(removed)));
        assertTrue(settings.replace(settings.presets(),List.of()));copy=restored(settings.getState());assertTrue(copy.presets().isEmpty());settings.resetDefaults();assertEquals(9,settings.presets().size());
    }
    public void testSnapshotsAndReadAccessorsCannotMutateLiveSettings() throws Exception {
        settings.save("User","POS > 1");var expected=settings.presets();var state=settings.getState();state.presets.getLast().name="Changed outside";state.presets.getLast().expressions.clear();state.presets.clear();assertEquals(expected,settings.presets());
        var input=snapshot(entry("custom-test","Custom","POS > 2"));settings.loadState(input);var copied=settings.presets();input.presets.getFirst().expressions.add("POS > 3");input.presets.getFirst().name="Changed input";input.presets.clear();assertEquals(copied,settings.presets());assertThrows(UnsupportedOperationException.class,()->settings.presets().clear());assertThrows(UnsupportedOperationException.class,()->settings.presets().getFirst().expressions().clear());
    }
    public void testStaleDraftCannotOverwriteNewPresetsAndInvalidEditsAreAtomic() throws Exception {
        var original=settings.presets();settings.save("New while editing","POS > 1");assertFalse(settings.replace(original,List.of()));var current=settings.presets();assertThrows(IllegalArgumentException.class,()->settings.replace(current,List.of(current.getFirst(),current.getFirst())));assertEquals(current,settings.presets());var edited=new ArrayList<>(current);edited.removeFirst();assertTrue(settings.replace(current,edited));var accepted=settings.presets();edited.clear();assertEquals(accepted,settings.presets());
    }
    public void testMalformedProvisionedEntriesRecoverValidAlternativesAndKeepTheirOrder() {
        var broken=entry("broken","Broken","T =");var valid=entry("valid","Valid","T ~ '['","POS > 0");var invalid=entry("../bad","Bad","POS > 0");var partial=entry("partial","Partial","bad\ud800","POS < 10");var duplicate=entry("valid","Later duplicate","POS=4");var raw=snapshot(invalid,broken,valid,partial,duplicate);raw.presets.add(null);settings.loadState(raw);
        assertEquals(List.of("broken","valid","partial"),settings.presets().stream().map(VariantFilterPresets.Preset::id).toList());assertEquals(List.of("POS < 10"),settings.presets().getLast().expressions());assertFalse(settings.loadWarnings().isEmpty());assertTrue(settings.loadWarnings().size()<=16);assertThrows(UnsupportedOperationException.class,()->settings.loadWarnings().clear());
        var summary=new VariantRuntime.Summary(0,false,0,null,false,List.of(new VariantRuntime.Column("T",VariantSchema.Kind.TEXT,0,"",false,false)));assertNull(VariantFilterPresets.resolve(settings.presets().getFirst(),summary));assertEquals("T ~ '['",VariantFilterPresets.resolve(settings.presets().get(1),summary));
    }
    public void testMalformedNonemptyOrMissingListsDoNotEraseExistingPresets() throws Exception {
        settings.save("Keep","POS > 0");var expected=settings.presets();settings.loadState(snapshot(entry("../bad","Bad","POS=1")));assertEquals(expected,settings.presets());assertFalse(settings.loadWarnings().isEmpty());var missing=new VariantFilterPresetSettings.Snapshot();missing.presets=null;settings.loadState(missing);assertEquals(expected,settings.presets());settings.loadState(snapshot());assertTrue(settings.presets().isEmpty());
    }
    public void testLimitsBoundLoadedWorkAndRejectNewSavesWithoutChangingTheCatalog() throws Exception {
        var definitions=new ArrayList<VariantFilterPresets.Preset>();for(int index=0;index<128;index++)definitions.add(new VariantFilterPresets.Preset("id-"+index,"Preset "+index,List.of("POS > 0")));assertTrue(settings.replace(settings.presets(),definitions));var expected=settings.presets();assertThrows(IllegalArgumentException.class,()->settings.save("Extra","POS > 1"));assertEquals(expected,settings.presets());assertThrows(VariantFilter.SyntaxError.class,()->settings.save("Broken","POS ="));assertThrows(IllegalArgumentException.class,()->settings.save("Blank",""));assertEquals(expected,settings.presets());
        var calls=new AtomicInteger();var state=new VariantFilterPresetSettings.Snapshot();state.presets=new java.util.AbstractList<>(){@Override public int size(){return Integer.MAX_VALUE;}@Override public VariantFilterPresetSettings.Entry get(int index){calls.incrementAndGet();return entry("same","One","POS > 0");}};settings.loadState(state);assertEquals(512,calls.get());assertEquals(1,settings.presets().size());assertTrue(settings.loadWarnings().size()<=16);
    }
    public void testProvisionedMissingIdentitiesBecomeStableAcrossNativeSerialization() throws Exception {
        var state=snapshot(entry("","Provisioned","UNKNOWN = 1","POS > 2"));settings.loadState(state);var first=settings.presets().getFirst();assertTrue(first.id().startsWith("imported-"));settings.loadState(state);assertEquals(first,settings.presets().getFirst());settings.save("Quoted é🙂", "POS > 1\nand T = 'a<&\"🙂'");assertEquals(settings.presets(),restored(settings.getState()).presets());
    }
    public void testCombinedInputBudgetBoundsInspectionOfOversizedProvisionedText() {
        String text="T = '"+"x".repeat(65528)+"'";assertEquals(65534,text.length());var inspected=new AtomicInteger();var state=new VariantFilterPresetSettings.Snapshot();state.presets=new ArrayList<>();
        for(int index=0;index<512;index++){var entry=entry("raw-"+index,"Raw "+index,"POS=1");entry.expressions=new java.util.AbstractList<>(){@Override public int size(){return 16;}@Override public String get(int item){inspected.incrementAndGet();return text;}};state.presets.add(entry);}
        settings.loadState(state);assertTrue(inspected.get()<=33);assertTrue(settings.loadWarnings().stream().anyMatch(message->message.contains("inspection budget")));assertTrue(settings.loadWarnings().size()<=16);
    }
    public void testEncodedTextPreservesSupplementaryUnicodeAndRejectsMalformedUtf8WithoutFallbackCorruption() throws Exception {
        var saved=settings.save("Unicode 🙂", "T = 'é🙂'\nand POS > 1");var encoded=settings.getState();var entry=encoded.presets.getLast();assertEquals("utf8-base64",entry.encoding);assertFalse(entry.name.contains("🙂"));assertEquals(saved,restored(encoded).presets().getLast());
        var malformed=entry("encoded","Encoded","wyg=",java.util.Base64.getEncoder().encodeToString("POS > 1".getBytes(java.nio.charset.StandardCharsets.UTF_8)));malformed.encoding="utf8-base64";malformed.name=java.util.Base64.getEncoder().encodeToString("Encoded".getBytes(java.nio.charset.StandardCharsets.UTF_8));settings.loadState(snapshot(malformed));assertEquals(List.of("POS > 1"),settings.presets().getFirst().expressions());assertFalse(settings.loadWarnings().isEmpty());
        var unknown=entry("unknown","Unknown","POS>0");unknown.encoding="future-format";var before=settings.presets();settings.loadState(snapshot(unknown));assertEquals(before,settings.presets());assertFalse(settings.loadWarnings().isEmpty());
    }
    public void testActualComponentStoreWritesPublicProvisionableXmlAndReloadsItsSnapshot() throws Exception {
        assertSame(settings,VariantFilterPresetSettings.getInstance());settings.save("Native storage fixture","POS > 10");settings.save("Native supplementary 🙂", "POS > 1\nand T = 'é🙂'");Path target=StoreUtilKt.getPersistentStateComponentStorageLocation(VariantFilterPresetSettings.class);assertNotNull(target);target=target.toAbsolutePath().normalize();Path checkout=Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();assertTrue("Native settings writes must remain inside the isolated checkout sandbox: "+target,target.startsWith(checkout));assertEquals("karyoforge-variant-filters.xml",target.getFileName().toString());
        wroteStorage=true;store().saveComponent(settings);assertTrue(Files.isRegularFile(target));var application=JDOMUtil.load(target);var component=application.getChildren("component").stream().filter(element->"org.openkaryon.karyoforge.variant.filters".equals(element.getAttributeValue("name"))).findFirst().orElseThrow();var loaded=XmlSerializer.deserialize(component,VariantFilterPresetSettings.Snapshot.class);var restored=new VariantFilterPresetSettings();restored.loadState(loaded);assertEquals(settings.presets(),restored.presets());assertTrue(Files.readString(target).contains("Native storage fixture"));
    }
}
