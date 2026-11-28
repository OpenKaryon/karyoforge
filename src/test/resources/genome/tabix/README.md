# Indexed genomic text fixtures

These synthetic VCF, BED, GFF3 and GTF records were compressed with bgzip and
indexed with tabix using both TBI and CSI. The expected rows are the literal
output of `tabix <source> chr1:10-12`. The manifest records tool versions,
relative filenames and SHA-256 digests. Fixtures contain no sample genomes
or user data. Native and GUI checks use the same resource directory.
