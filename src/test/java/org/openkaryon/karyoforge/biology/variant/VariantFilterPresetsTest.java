package org.openkaryon.karyoforge.biology.variant;

import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;

public final class VariantFilterPresetsTest {
    private static VariantRuntime.Summary columns(String... names) {return new VariantRuntime.Summary(0,false,0,null,false,java.util.Arrays.stream(names).map(name->new VariantRuntime.Column(name,VariantSchema.Kind.TEXT,0,"",false,false)).toList());}
    private static VariantFilterPresets.Preset preset(String id) {return VariantFilterPresets.defaults().stream().filter(preset->preset.id().equals(id)).findFirst().orElseThrow();}
    @Test public void nineDefaultsHaveStableIdentitiesAndCompleteOrderedAlternatives() throws Exception {
        var defaults=VariantFilterPresets.catalog(VariantFilterPresets.defaults());assertEquals(9,defaults.size());assertEquals(defaults,VariantFilterPresets.defaults());
        assertEquals(List.of("gnomad-not-common","gnomad-rare","impact","spliceai","clinvar-pathogenic","clinvar-not-benign","revel","alphamissense","caller-pass"),defaults.stream().map(VariantFilterPresets.Preset::id).toList());
        assertEquals(4,preset("clinvar-pathogenic").expressions().size());assertEquals(3,preset("alphamissense").expressions().size());for(var preset:defaults)for(String expression:preset.expressions())VariantFilter.parse(expression);
        assertThrows(UnsupportedOperationException.class,()->defaults.clear());assertThrows(UnsupportedOperationException.class,()->defaults.getFirst().expressions().clear());
    }
    @Test public void firstAvailableAliasWinsAndUnavailableFieldsStayUnavailable() {
        var impact=preset("impact");assertEquals("Annotation_Impact in (HIGH, MODERATE)",VariantFilterPresets.resolve(impact,columns("Annotation_Impact")));assertEquals("IMPACT in (HIGH, MODERATE)",VariantFilterPresets.resolve(impact,columns("Annotation_Impact","IMPACT")));
        assertEquals("CLNSIG in (pathogenic, \"likely pathogenic\")",VariantFilterPresets.resolve(preset("clinvar-pathogenic"),columns("CLNSIG")));assertNull(VariantFilterPresets.resolve(preset("revel"),columns("UNRELATED")));
        var result=VariantFilterPresets.resolveAll(VariantFilterPresets.defaults(),columns("FILTER"));assertEquals(1,result.stream().filter(VariantFilterPresets.Resolution::available).count());assertEquals("caller-pass",result.stream().filter(VariantFilterPresets.Resolution::available).findFirst().orElseThrow().preset().id());assertThrows(UnsupportedOperationException.class,()->result.clear());
    }
    @Test public void columnMatchingKeepsInfoAliasesCaseInsensitivityAndUnicodeCaseRules() {
        var preset=new VariantFilterPresets.Preset("test","Test",List.of("INFO/σ = yes"));assertEquals("INFO/σ = yes",VariantFilterPresets.resolve(preset,columns("ς")));assertEquals("INFO/σ = yes",VariantFilterPresets.resolve(preset,columns("INFO/Σ")));
        assertEquals("FILTER = PASS",VariantFilterPresets.resolve(preset("caller-pass"),columns("info/filter")));
    }
    @Test public void availabilityParsesSavedSyntaxWithoutCompilingRegexOrCheckingColumnTypes() {
        var preset=new VariantFilterPresets.Preset("test","Test",List.of("broken syntax","UNKNOWN = yes","T ~ '['","POS > 0"));assertEquals("T ~ '['",VariantFilterPresets.resolve(preset,columns("T","POS")));
        var number=new VariantFilterPresets.Preset("typed","Typed",List.of("T >= 2"));assertEquals("T >= 2",VariantFilterPresets.resolve(number,columns("T")));
        var broken=new VariantFilterPresets.Preset("broken","Broken",List.of("T ="));assertNull(VariantFilterPresets.resolve(broken,columns("T")));
    }
    @Test public void compositionPreservesOrPrecedenceAndChecksTheFreeConditionFirst() throws Exception {
        var first=new VariantFilterPresets.Resolution(new VariantFilterPresets.Preset("a","A",List.of("A=1 or A=2")),"A=1 or A=2");var second=new VariantFilterPresets.Resolution(new VariantFilterPresets.Preset("b","B",List.of("B=3")),"B=3");var unavailable=new VariantFilterPresets.Resolution(second.preset(),null);
        assertEquals("(A=1 or A=2) and (B=3) and (C=4)",VariantFilterPresets.combine(List.of(first,second)," C=4 "));assertEquals("A=1 or A=2",VariantFilterPresets.combine(List.of(first,unavailable),""));assertEquals("C=4",VariantFilterPresets.combine(List.of()," C=4 "));assertEquals("",VariantFilterPresets.combine(List.of(unavailable),null));
        var error=assertThrows(VariantFilter.SyntaxError.class,()->VariantFilterPresets.combine(List.of(first),"  C ="));assertEquals(5,error.position());
    }
    @Test public void combiningIndividuallyValidExpressionsCannotBypassGlobalBounds() {
        String expression="T = '"+"x".repeat(40000)+"'";var definition=new VariantFilterPresets.Preset("large","Large",List.of(expression));var resolved=new VariantFilterPresets.Resolution(definition,expression);
        assertThrows(VariantFilter.SyntaxError.class,()->VariantFilterPresets.combine(List.of(resolved,resolved),""));assertThrows(IllegalArgumentException.class,()->VariantFilterPresets.combine(java.util.Collections.nCopies(129,resolved),""));
        String nested="(".repeat(63)+"T=1"+")".repeat(63);var deep=new VariantFilterPresets.Resolution(new VariantFilterPresets.Preset("deep","Deep",List.of(nested)),nested);assertThrows(VariantFilter.SyntaxError.class,()->VariantFilterPresets.combine(List.of(deep),"POS>0"));
    }
    @Test public void presetShapeAndAggregateLimitsAreValidatedBeforeCatalogMutation() {
        for(String name:List.of(""," \t ","bad\nname","🙂".repeat(65),"bad\ud800"))assertThrows(IllegalArgumentException.class,()->new VariantFilterPresets.Preset("test",name,List.of("T=a")));
        for(String expression:List.of("T='bad\0text'","T='bad\u0001text'","T='bad\ufffetext'"))assertThrows(IllegalArgumentException.class,()->new VariantFilterPresets.Preset("test","Name",List.of(expression)));
        assertThrows(IllegalArgumentException.class,()->new VariantFilterPresets.Preset("../bad","Name",List.of("T=a")));assertThrows(IllegalArgumentException.class,()->new VariantFilterPresets.Preset("test","Name",List.of()));assertThrows(IllegalArgumentException.class,()->new VariantFilterPresets.Preset("test","Name",java.util.Collections.nCopies(17,"T=a")));assertThrows(IllegalArgumentException.class,()->new VariantFilterPresets.Preset("test","Name",List.of("é".repeat(32769))));
        var definitions=new ArrayList<VariantFilterPresets.Preset>();for(int index=0;index<17;index++)definitions.add(new VariantFilterPresets.Preset("id-"+index,"Name "+index,List.of("x".repeat(65536))));assertThrows(IllegalArgumentException.class,()->VariantFilterPresets.catalog(definitions));assertThrows(IllegalArgumentException.class,()->VariantFilterPresets.catalog(java.util.Collections.nCopies(129,definitions.getFirst())));
    }
    @Test public void recordsAndCatalogsCannotBeMutatedThroughCallerOwnedLists() {
        var expressions=new ArrayList<>(List.of("T=a"));var preset=new VariantFilterPresets.Preset("test"," Name ",expressions);expressions.set(0,"T=b");assertEquals("Name",preset.name());assertEquals(List.of("T=a"),preset.expressions());var list=new ArrayList<>(List.of(preset));var saved=VariantFilterPresets.catalog(list);list.clear();assertEquals(List.of(preset),saved);
        assertThrows(IllegalArgumentException.class,()->VariantFilterPresets.catalog(List.of(preset,preset)));assertThrows(IllegalArgumentException.class,()->VariantFilterPresets.catalog(List.of(preset,new VariantFilterPresets.Preset("other","Name",List.of("T=b")))));
    }
}
