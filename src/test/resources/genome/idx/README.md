# Plain VCF IDX fixtures

Synthetic VCF 4.2 records exercise an INFO/END deletion, a REF-span deletion,
a distant variant and another contig. The sample and annotations are invented.
HTSJDK 5.0.2 IndexFactory generated linear (initial 10-base bins) and interval
(one feature per interval) Tribble version 3 indexes. Automatic optimization
left two 40,960-base bins for chr1 and one 10-base bin for chr2. Before relocating opaque
source metadata, independent VCFFileReader queries returned `span` and
`deletion` for `chr1:10-12`; expected IDs are retained beside each file.

The embedded index source name was replaced with the portable
`file:///synthetic/variants.vcf`. Runtime queries ignore that name and read only
the explicitly selected local VCF. The manifest records final fixture hashes.
No index is generated or rebuilt by the product.
