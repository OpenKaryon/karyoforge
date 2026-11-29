package org.openkaryon.karyoforge.biology.variant;

import org.junit.Test;
import java.util.List;
import static org.junit.Assert.*;

public final class VariantValuesTest {
    @Test public void missingValuesAreDistinctFromZeroAndTextNaN() {
        assertTrue(VariantValues.missing(null));assertTrue(VariantValues.missing(""));assertTrue(VariantValues.missing("."));
        for(String value:List.of("0","NaN"," ",".,."))assertFalse(value,VariantValues.missing(value));
    }
    @Test public void percentEscapesDecodeOnceAfterTokenizationWithUtf8AndLiteralPlus() {
        assertEquals("a;b:c=d,e%f\r\n\t",VariantValues.decode("a%3Bb%3Ac%3Dd%2Ce%25f%0D%0A%09"));
        assertEquals("p.Gly%3D+é🙂",VariantValues.decode("p.Gly%253D+%c3%a9%F0%9F%99%82"));assertNull(VariantValues.decode(null));
        assertEquals("literal%GG%2%FF%F0%9F%3D",VariantValues.decode("literal%GG%2%FF%F0%9F%3D"));
    }
    @Test public void numbersUseTheLargestNonmissingListOrLabelScoreAndVcfSpecialFloats() {
        assertEquals(.9,VariantValues.number("0.01&probably_damaging(0.9),."),0);assertEquals(-2,VariantValues.number("-3,-2&."),0);
        assertEquals(6.84182e-7,VariantValues.number("6.84182e-07"),0);assertTrue(Double.isNaN(VariantValues.number(".,.&bad")));
        assertEquals(Double.POSITIVE_INFINITY,VariantValues.number("-Inf,+iNf"),0);assertEquals(Double.NEGATIVE_INFINITY,VariantValues.number("-INFINITY"),0);
        assertTrue(VariantValues.numeric("-INF,.,nAn,0.3"));assertTrue(VariantValues.numeric(".,."));assertFalse(VariantValues.numeric("score(0.9)"));assertFalse(VariantValues.numeric("0.3,bad"));
    }
    @Test public void scoredLabelsAndTextTermsKeepTheirSourceMeaning() {
        assertTrue(VariantValues.labelled("benign(0.01)&damaging(0.9)"));assertFalse(VariantValues.labelled("benign(bad)"));assertFalse(VariantValues.labelled("plain"));
        assertEquals("benign&damaging",VariantValues.label("benign(0.01)&damaging(0.9)"));assertEquals("0.5",VariantValues.label("0.5"));
        assertEquals("likely benign",VariantValues.normalized(" Likely_benign "));assertEquals(List.of("Benign","Likely_benign"),VariantValues.terms("Benign/Likely_benign",VariantValues.separators("CLNSIG")));
        assertEquals(List.of("a","b","c"),VariantValues.terms("a,,b&.&,c",VariantValues.separators("SYMBOL")));assertEquals(List.of("q10","s50"),VariantValues.terms("q10;s50",VariantValues.separators("FILTER")));
    }
    @Test public void genotypeStatesHandleMixedPloidyMissingCallsAndInvalidAlleles() {
        assertEquals("het",VariantSchema.zygosity("1|2"));assertEquals("hom",VariantSchema.zygosity("01/1"));assertEquals("ref",VariantSchema.zygosity("0/0/0"));assertEquals("hemi",VariantSchema.zygosity("2"));
        assertEquals("partial",VariantSchema.zygosity(".|1"));assertNull(VariantSchema.zygosity("0/."));assertNull(VariantSchema.zygosity("./."));
        for(String value:List.of("a/1","-1/1","0//1","1/2147483648"))assertNull(value,VariantSchema.zygosity(value));
    }
    @Test public void fractionNeedsCompleteNonnegativeFiniteAllelicDepths() {
        assertEquals("0.3333",VariantSchema.fraction("10,5"));assertEquals("0.6667",VariantSchema.fraction("10,5,15"));assertEquals("1",VariantSchema.fraction("0,20"));
        for(String value:List.of(".","10","10,.","-1,2","NaN,1","Inf,1","0,0","1,","0.1,bad"))assertNull(value,VariantSchema.fraction(value));
    }
}
