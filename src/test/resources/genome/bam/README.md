# Synthetic indexed BAM fixtures

These local-only datasets were generated with samtools 1.16.1 using
`samtools view --no-PG -b` and `samtools index` (BAI or `-c` for CSI).
`alignment.expected.sam` records the overlapping reads for `chr1:10-12`.
`many.bam` contains 2,001 four-base reads at position 10, alternating strand,
for the 2,000-item display limit. No original sample data is included.
