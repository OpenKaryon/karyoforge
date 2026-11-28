# Synthetic indexed CRAM fixtures

The CRAM 3.0 alignment and codec datasets and CRAI indexes were generated with samtools 1.16.1.
The small alignment contains the two reads in `alignment.expected.sam`.
The explicit plain and BGZF FASTA references have existing FAI and GZI indexes.

Each codec dataset contains 2,048 deterministic 64-base reads at position 10.
`codec-bzip2.cram` uses actual BZIP2 external blocks and `codec-lzma.cram` uses
actual LZMA external blocks. Both exercise the 2,000-record display limit.
They were encoded with `samtools view --no-PG -O cram` and respectively
`use_bzip2=1,use_lzma=0,use_rans=0` or
`use_bzip2=0,use_lzma=1,use_rans=0`.

The headers were rewritten with `samtools reheader --no-PG`, preserving their
sequence dictionary and MD5, then indexed again. Their reference URI is the
intentionally unused `https://example.invalid/reference.fa`; decoding must use
the reference selected by the caller. The manifest records independent
samtools overlap counts, boundary reads and content hashes. No sample data or
machine-specific path is included.

`version-2-1.cram` and `version-3-1.cram` each contain the same 2,048 reads.
They were encoded with `samtools view --no-PG -O cram,version=2.1` or
`version=3.1`. Their headers were rewritten with HTSJDK's CramIO and Container
APIs to preserve the original version and encoded blocks while replacing the
file ID and reference URI with synthetic values. Samtools independently
reindexed and decoded each result. The 3.1 dataset exercises actual
NAME_TOKENISER blocks; the 2.1 dataset exercises GZIP blocks.
