# Annotation model fixtures

`annotated.vcf` is synthetic VCF 4.3 data with four records, two samples, packed VEP-style CSQ and secondary SpliceAI declarations. GENE_A through GENE_E are placeholder symbols. The fixture exercises MANE/CANONICAL/PICK selection, a stale duplicate INFO declaration name, source column collisions, percent escapes, label(score), missing values, phased and mixed-ploidy calls and multiallelic depths. It is software test data, with no interpretation of a real person's variants.

Expected columns and cells are asserted in VariantSchemaTest. Separately compiled read-only reference classes produced the same 46 columns, kinds, order and every nullable cell for these four rows. VariantHeaderTest adds SnpEff and generic declarations; generated test rows exercise malformed input, name collisions, 17-sample selection and inference limits. VariantInferenceMemoryTest processes 20,000 distinct 6 KiB rows without retaining the source strings.
