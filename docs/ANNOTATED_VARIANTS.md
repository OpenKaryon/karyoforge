# Annotated variant data model

The `biology.variant` model interprets saved VCF header lines and individual data
rows. `VariantHeader` retains immutable declarations, source header lines and
sample order. `VariantSchema` supplies named columns, nullable display values,
transcript-choice notes and derived values. Source rows are supplied by the
caller; VariantHeader and VariantSchema perform no file I/O. VariantStore owns
local source/cache access as described below.

## Header-driven columns

The schema includes CHROM, POS, ID, REF, ALT, QUAL and FILTER, declared INFO
fields and packed annotation subfields described by `Format: a|b|c` or quoted
SnpEff-style lists. Transcript annotations prefer CSQ, ANN, BCSQ and vep, then a
packed field with Consequence or Annotation_Impact. Names are unique without
regard to case. INFO declarations colliding with selected annotation/fixed
columns receive an `INFO/` prefix; further collisions receive numeric suffixes.
Descriptions and declaration order are retained. A repeated source INFO/FORMAT
identifier uses its latest declaration in the original position.

Each row selects one transcript by MANE_SELECT, then MANE, CANONICAL=YES,
PICK=1 and the first entry. Missing markers do not select a transcript. Notes
identify the chosen entry when several are present. A schema without a selection
marker reports its first-transcript rule. Secondary packed annotations select
the entry for the chosen transcript's SYMBOL/Gene_Name when available; otherwise
their distinct nonmissing values are joined with `&` in source order.

The first 16 samples in original header order contribute declared GT, DP, GQ,
AD and AF fields. Source/sample columns remain separate when their names collide
with an annotation. Derived genotype fields use the actual sample origins.

## Value rules and derived fields

Empty values and a single dot are missing. INFO, annotation and sample display
values decode percent-encoded UTF-8 after source delimiters are split. Decoding
is one pass; a plus stays literal and malformed escapes/runs stay as written.
Fixed VCF fields retain their source spelling. These rules follow the
[VCF specification](https://samtools.github.io/hts-specs/VCFv4.5.pdf).

Declared numeric fields retain their numeric kind. Other column kinds are
inferred from at most 20,000 rows, using constant-size counters per column.
Comma/ampersand numeric lists use the largest usable value for numeric
comparisons; scientific spelling and VCF Inf/Infinity/NaN spellings are
recognized. Empty inferred columns remain explicitly undecided so a complete
import can resolve them with `resolved`, without moving any columns.

Columns containing `label(score)` values expose labels and a numeric `_score`
column. `gnomAD_max_AF` is the maximum across matching numeric/open frequency
columns, preserving the winning scalar's spelling. `SpliceAI_max` uses the
selected gene's delta-score fields. Missing annotation values remain missing.
`<sample>:Zygosity` yields ref, het, hom, hemi or partial from called alleles;
an incomplete reference call stays missing. `<sample>:VAF` sums alternate AD
and divides by complete nonnegative finite total AD, rounded to four decimal
places. Missing or invalid depths produce a missing fraction.

## Bounds and ownership

Header parsing validates the eight standard columns, FORMAT/sample shape,
unique nonempty sample names, quoted metadata and Unicode. Header content is
bounded to 2 MiB, 100,000 lines and 4,096 INFO/FORMAT declarations. Packed
declarations and complete schemas each retain at most 4,096 columns. All
materialized column names together are bounded to 4 MiB, including repeated
secondary-annotation prefixes and derived names. Individual
rows are bounded to 16 MiB of UTF-8 and 65,536 interpreted annotation/sample
parts before allocating split collections. Row width must match its header.
Only the first 16 sample value columns are materialized.

Inference accepts one row at a time and commits its counters only after that
row completes. Failed or cancelled rows leave its statistics unchanged.
Cancellation is checked while parsing annotations and evaluating columns.
Header collections and returned row arrays protect their owned state from
caller mutation. The literal record Preview and indexed Genome workflows keep
their existing source formats and semantics.

## Disk-backed variant store

`VariantStore.open` imports a selected local VCF into a marked per-session cache.
Plain sources retain byte cursors; BGZF retains virtual cursors through the
shared CRC-validating block reader. Ordinary gzip is explicitly decompressed
into the owned cache for random access. Complete source rows remain independent
of decoded annotation display values. Header and row parsing retain the bounds
above; gzip/BGZF corruption, invalid UTF-8 and missing column headers fail the
import. Source paths are bounded to 64 KiB of UTF-8 in cache metadata.

The first 20,000 data rows and cursors are spooled to disk while streaming type
counters are built. Once the schema is known, the spool feeds the column writer
and the original reader continues from its existing position. Source rows are
not retained as a collection. Empty inferred columns settle their kinds after
the complete import. Numeric columns use binary doubles; text columns use
dictionary codes while capacity permits. Higher-cardinality columns fall back
to complete source-row reads without dropping display or filter values.

Default limits share 8 MiB of conservatively accounted dictionary memory across
all columns, at most 100,000 distinct values per dictionary, 4 MiB of column
buffers and 32 open append channels. The cumulative cache-write budget uses the
cache filesystem's available space with 256 MiB reserved; it includes temporary
spooling and decompression. Limits can be supplied explicitly by the caller.
Cache counts support nonnegative signed 32-bit row indexes. Numeric values and
dictionary codes are visited in bounded streaming scans rather than whole-column
arrays. Callers publish scan results only after the complete operation succeeds.

Each row offset retains its complete UTF-8 byte length and CRC. Numeric/code
columns, dictionaries and metadata have SHA-256 checks. Source size, modification
time, creation time and file identity are checked across import and later reads;
cache-file identities are checked across operations. Semantic row parsing has a
final source-identity check. Changed inputs or corrupted cache data fail without
silently rebuilding it or selecting another source from metadata.

`Inference.state` retains only defensive counter arrays. Validated `restore`
reconstructs identical column extraction before complete-import kinds are
applied. `detach` releases a store's files/operation lock and returns its owned
handle; `reopen` requires that handle and the explicitly selected original path.
This permits a fresh Java process to read the same plain/gzip/BGZF cache without
retaining import-time objects. `close` removes its owned session cache.

Cache folders have UUID names, ownership tokens, creator PID/start identity and
an operating-system file lock. Cleanup validates every direct child before
deleting files; unexpected or redirected children are retained. The cache is
flat and never recursively sweeps arbitrary neighboring folders. Automatic
cleanup considers marked sessions older than one day, skips live creators
between worker operations, and acquires the operation lock before removal.
Cancellation and failed imports close their handles and remove their owned
partial files. An unsuccessful reopen preserves the retained cache for its owner.

## Owned variant sessions

Recovery runs on an explicit native variant open after source and free-space
validation. Live creators and independent worker locks protect active caches;
unknown or redirected files are retained. The standard import still requires
256 MiB of reserved free space. Recovery does not run on IDE startup or a timer.

`VariantRuntime.open` checks for abandoned marked caches at least one day old,
then imports a selected VCF into an IDE-owned cache and returns
an immutable summary with column kinds, present counts, descriptions, warnings
and cache size. Import, summary refresh and page reads execute in separate Java
processes using the current IDE runtime. The IDE creates the ownership marker;
worker exit releases the operation lock while retaining the cache between
requests. Closing the session cancels its active operation and asynchronously
removes only that session's validated cache. `disposal()` reports completion or
cleanup failure. Callers perform operations and wait for disposal off the UI
thread. Progress callbacks run on the response-reading thread.

The shared `OwnedJavaProcess` controller permits two concurrent genomic/variant
workers in total. Each child has a 192 MiB Java heap, 64 MiB metaspace, 32 MiB
direct-memory and 32 MiB code-cache cap. Its explicit classpath accepts guarded
local classes/JARs; inherited Java option variables and CLASSPATH are removed.
Request writes, response reads and 64 KiB-bounded stderr drain independently so
a blocked pipe cannot bypass cancellation or deadlines. Cancellation and failed
operations terminate the owned process and observed descendants. Genomic queries
retain their existing 30-second default; variant imports default to ten minutes
and reads to 30 seconds. Explicit deadlines cannot exceed 15 minutes, and queued
time counts toward the operation deadline.

The versioned binary protocol binds every progress event and result to its
request, operation and cache token. It rejects malformed UTF-8, truncated or
trailing data, invalid flags, counts and mismatched replies. Each direction is
bounded to 9 MiB. Summary column names share the schema's 4 MiB limit, descriptions
share 1 MiB and individual descriptions/warnings are limited to 4 KiB, with
explicit clipping indicators. Every operation rechecks the selected source's
identity before accepting a result.

Pages request at most 200 consecutive source rows and 256 distinct columns in
caller-specified order. Decoded cells and row notes retain complete Unicode code
points within 4 KiB each, carry explicit clipping indicators and share a 2 MiB
page text budget. `next` identifies the continuation when the text budget yields
a shorter page. Missing values remain distinct from empty text. Clipped display
values do not alter the complete source rows or store values. Invalid page
requests fail without replacing the source or discarding a healthy cache.
