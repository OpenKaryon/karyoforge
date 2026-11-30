# Annotated variants

The `biology.variant` model interprets saved VCF header lines and individual data
rows. `VariantHeader` retains immutable declarations, source header lines and
sample order. `VariantSchema` supplies named columns, nullable display values,
transcript-choice notes and derived values. Source rows are supplied by the
caller; VariantHeader and VariantSchema perform no file I/O. VariantStore owns
local source/cache access as described below.

## Native Variant Filter editor

Local `.vcf`, `.vcf.gz`, `.vcf.bgz` and `.vcf.bgzf` files expose a **Variant
Filter** companion tab. Existing Text, Preview and indexed Genome editors remain
available. Merely constructing the tab creates no document or cache and starts no
worker. Selecting it imports a source snapshot in the background. BCF uses its
existing indexed Genome workflow.

Check available presets and enter an optional condition, then choose **Apply**.
Selected presets and the condition are joined with AND; each expression keeps
its grouping. Presets whose required columns are unavailable are disabled.
The applied expression is shown separately from the editable condition. User
regular expressions execute only in the bounded owned Java worker. **Stop**
cancels work; invalid expressions, failed reloads and stale or cancelled requests
retain the last completed table. Save unsaved Text changes before reading,
filtering or paging, then use **Reload** after changing the source.

Choose a **Sort column**, then **Sort ascending** or **Sort descending**, or
click a displayed column header to toggle its direction. Sorting applies to the
complete matching result. Its indicator follows the source column when headers
are dragged; the status names the active sort even if that column is hidden.
Changing the filter preserves the completed sort definition. **Source order**
keeps the accepted filter and returns its matches to source order. Failed or
cancelled sorts retain the completed selection, order and page together.

The table requests at most 100 matching records per page. **Previous page** and
**Next page** address match ordinals across the complete result. **First page**
returns explicitly to ordinal zero. Previous pages are materialized backwards
from the current first ordinal under the same text budget, so early page endings
do not cause navigation to jump over preceding matches. Filtering is
not limited to the displayed page. **Columns** selects 1 to 256 source/derived
columns. Drag table headers to rearrange them; paging preserves that order.
The initial view starts with **CHROM, POS, REF and ALT**. It then chooses the
first populated field from each preferred alias group, in this order: gene
symbol, consequence, impact, coding HGVS, protein HGVS, maximum gnomAD frequency,
clinical significance, maximum SpliceAI score, REVEL, AlphaMissense and CADD PHRED.
An empty higher-priority alias does not hide a populated alternative. Presence
counts cover the complete imported source, including records beyond the initial
type-inference window. Empty files retain the four fixed fields.

Populated names ending exactly in `:DP`, `:Zygosity` or `:VAF` follow the
annotations in schema order. Automatic selection keeps distinct columns and
shows at most 256; if more qualify, the status explains the limit. **Columns**
still lists every supported field in schema order, including empty and derived
fields, with literal labels identifying those properties. Hidden fields remain
available for explicit selection, filtering, sorting and export. **Reload**
restores the source's automatic column selection.

Selecting a row reads every populated schema field, including hidden table
columns, in the background. Its transcript-choice note appears before the fields.
Missing values are omitted. The source record number identifies the original
record even when the table is filtered or sorted. **Next fields** and **Previous
fields** navigate the complete schema; the detail status states the current range
and total, including positions of missing fields. An empty range is explicit.
Source annotation names, cells, details and preset names use literal Swing text.

Detail reads use their own cancellation identity. Changing the selected row,
replacing the table, **Stop** or closing the editor cancels pending details;
late replies cannot replace another row or source. A failed detail-page read or
Stop retains the completed field page for the same row and source. Save unsaved
Text changes and Reload before requesting details from a changed source.
A row selected during main work is read when that current operation finishes;
Stop, replacement and changed-source guards prevent automatic stale reads.

Each detail page spans at most 64 schema fields and carries at most 2 MiB of
value/note text. Individual values are bounded to 64 KiB of UTF-8, transcript
notes to 4 KiB and rendered field names to 512 bytes. Clipped prefixes keep whole
Unicode code points and have explicit markers. Field navigation remains available
when the combined text budget ends a page early. Complete model values remain
available through TSV export; the source is never changed by inspection.

**Export VCF** saves the complete accepted selection in original source order;
a `.gz` filename writes BGZF. **Export TSV** saves complete model values from all
matching records in the accepted table order, using the selected columns in their
current dragged header order. Editing the condition without **Apply** does not
change either export. The native save dialog supports cancellation and confirms
replacement of an existing target. **Stop**, editor disposal, a changed source or
unsaved Text changes before publication retain the previous target. The completed
table remains available during export and after a failure.

**Save as preset** stores the current selected predicates and condition.
**Manage presets** edits names and ordered alternatives, removes presets or
restores the built-in catalog. Each alternative has its own multiline editor.
Changes validate before acceptance, preserve stable identities and reject a
stale catalog draft when another editor has saved newer settings. The application
settings persist the resulting catalog as described below.

Reload adopts a complete new session and first page together, then disposes the
previous session. Failed or abandoned imports close only their own candidate.
Closing the editor cancels pending work and asynchronously disposes its source
cache. Late requests cannot publish into a closed editor or replace a newer
result. Native file context supports ordinary IDE actions without borrowing a
text document or adding the read-only table to undo history.

## Owned detail queries

`VariantDetails.Query` addresses a zero-based source row and first schema column.
`VariantRuntime.Session.details` validates those coordinates against its immutable
summary before starting a child. Its default 30-second deadline includes the
operation-gate wait and worker execution. It uses the same source/cache ownership,
cancellation and unchanged-source checks as other owned operations.

The strict detail request carries no filter, order, write budget or output path.
Replies bind the request/cache identity, exact source row and field cursor, source
row count and schema size. The bounded field list must be strictly increasing and
fall inside the reported range. Duplicate fields, missing values, invalid flags,
text/count limits, truncation and trailing data are rejected. Every nonterminal
page advances its schema cursor, including ranges containing only missing values.

The child parses the complete source row and obtains its defensive value array
once per query. It sends supported non-null fields in schema order under the
page/prefix limits. Names are resolved from the parent's frozen summary rather
than repeated in worker replies. The native panel has a separate request identity,
owner, source row, modification stamp and field-navigation history. Completion
also checks unsaved Text, project/editor lifetime and current request ownership.
Queued or late work cannot populate a replaced selection or a reloaded source.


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

`VariantRuntime.open` first checks for abandoned marked caches at least one day
old, then imports a selected VCF into an IDE-owned cache and returns
an immutable summary with column kinds, present counts, descriptions, warnings
and cache size. Import, summary refresh and page reads execute in separate Java
processes using the current IDE runtime. The IDE creates the ownership marker.
Recovery runs on an explicit native variant open, rather than on a timer or
IDE startup. The standard open path first validates the source and the usual
256 MiB free-space reserve; recovery is not an out-of-disk rescue operation. A live creator or independent worker holding the operating-system
lock protects a cache from recovery; unknown or redirected files remain untouched.
An abrupt creator or worker exit is recovered on a later open after the retention
period and lock checks. Normal worker exit releases the operation lock while
retaining the cache between requests. Closing the session cancels its active
operation and asynchronously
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

## Filter expressions and retained selections

`VariantFilter.parse` accepts blank expressions (all source rows), parentheses,
`and`/`or`/`not` and their `&&`/`||`/`!` aliases, numeric/text comparisons,
`in`/`not in`, `contains`/`not contains`, regular expressions with `~`/`!~` and
`is missing`/`is present` tests. Single `&`/`|` also join conditions. `not` binds
before `and`, which binds before `or`. Single/double quotes delimit values;
backticks delimit unusual column names. A backslash quotes the following
character inside any quoted token, so a literal regex backslash needs escaping.
`SyntaxError.position()` is a character offset suitable for an editor diagnostic.

Column names resolve without case sensitivity and accept optional `INFO/`
prefixes. Text equality checks both the complete value and its individual terms,
ignoring case and treating underscores as spaces. FILTER terms use semicolons;
clinical-significance fields also split slash and pipe separators. Other text
lists use ampersands and commas. Contains checks the normalized complete cell;
regex checks the original decoded cell with case-insensitive matching. Missing
values do not match ordinary comparisons, including negative comparisons; use
explicit missing/present tests or boolean negation when including them. Numeric
columns compare their retained numeric values, including the existing maximum
of usable list terms. A numeric NaN is missing. Comparison targets use Java
floating-point spelling, including `Infinity` and `NaN`.

`check` validates every branch against the complete schema before column data
is scanned. Unknown columns include up to five similar names; text/number misuse,
invalid numeric targets and regex syntax have explicit diagnostics. Expressions
are bounded to 64 KiB of valid UTF-8, 4,096 tokens, 64 nesting levels and 1,024
values per comparison list. The parsed expression and reported column set do
not expose mutable syntax structures.

`select(expression, store, writeBudget, cancellation)` runs synchronously and
returns an owned `VariantSelection`. Numeric columns and dictionary codes are
streamed; each text dictionary value is tested once. High-cardinality columns
read complete source-backed values only for rows still in the current domain.
AND conditions prioritize indexed work; OR evaluates remaining rows and NOT
complements its current domain. Callers run this disk I/O away from the UI thread.
For user-supplied expressions, use `VariantRuntime.Session.select` below. A Java
regex matcher cannot be reliably preempted by a cancellation callback alone;
the owned process supplies the hard deadline and termination boundary.

Intermediate masks live on disk. Each fixed block represents 8,192 source rows
with a prefix match count and a SHA-256 bound to the cache token, selection ID,
schema fingerprint, source row count and block position. Invalid ranks, nonzero
padding and changed/truncated blocks fail. At most 256 intermediate files and
64 retained selections are supported per cache. The caller's positive disk-write
budget accounts for all intermediate and final writes, including files later
removed. Failed or cancelled evaluations remove their own intermediate files
and preserve previously retained selections.

A retained selection stores immutable expression/ownership metadata and source
order. `page(firstMatch, count)` returns at most 200 source row indexes using
ranked blocks; match ordinals are distinct from source row indexes. Paging
validates the blocks it touches, including binary-search probes. A complete
`scan` validates every block and rank. Callers publish scan output only after the
operation succeeds. Neither operation allocates an array for the entire result.
`detach` preserves files for another owned worker; `reopen` requires the explicit
store and original handle. `close` deletes only that selection's owned files,
even when its original source changed. Cache shutdown checks every direct child
before deleting anything. It waits up to one second for transient foreign entries
to disappear and retains persistent unknown files. Windows empty-directory
removal retries preserve directory identity and never delete additional children.

## Worker filters and selected pages

`VariantRuntime.Session.select` evaluates an expression in an owned variant Java
process and returns an adopted selection handle. It defaults to two minutes and
a cumulative disk-write budget based on the cache filesystem's available space
with 256 MiB reserved. The explicit overload accepts a positive write budget and
a deadline up to 15 minutes. Null and blank expressions select all source rows.
The existing per-session operation gate and shared two-worker process limit
apply; queued time counts toward the deadline. Filtering never compiles or runs
user regex patterns in the IDE process.

Syntax failures arrive as `VariantFilter.SyntaxError`, including the exact
character position and a bounded message. Truncated, malformed, wrong-operation,
wrong-request or wrong-cache replies fail before adoption. A selection's ID is
chosen by the parent request. The worker streams the final ranked mask under
that ID, binding its checksums to the requested cache/schema/source ownership.
Only complete results with the original source identity are adopted. Up to 64
selections may be retained in a session; explicitly `release` unused handles.

`Session.page(selection, firstMatch, count, columns, cancellation)` decodes an
entire selected page in one child process. Match ordinals remain separate from
the source row indexes carried by each returned row. Rows retain source order;
columns retain caller order. The same 200-row, 256-column, 4 KiB cell/note and
2 MiB combined text limits apply, with clipping flags and a `next` match ordinal
for continuation. Foreign, forged, released and closed-session handles are
rejected. A failed page read preserves the retained selection.

Cancellation, deadline, protocol failure or a source change terminates the owned
worker before parent cleanup acquires the cache lock. Cleanup removes that
request's unfinished result and recognized temporary masks, retaining previously
adopted selections and unknown neighboring files. This also covers cancellation
after result metadata was committed but before the IDE accepted its reply.
Explicit release deletes only owned selection files and does not require the
original source to still exist. Session close cancels active work and reclaims
its cache asynchronously through `disposal()`.

## Filter preset catalog and native settings

`VariantFilterPresets` supplies nine named filters over existing annotations:

| Preset | Condition and alternative fields |
| --- | --- |
| Not common | `gnomAD_max_AF < 0.05` or missing |
| Rare or absent | `gnomAD_max_AF < 0.01` or missing |
| High or moderate impact | `IMPACT` or `Annotation_Impact` in `HIGH, MODERATE` |
| Splicing | `SpliceAI_max >= 0.2` |
| ClinVar pathogenic terms | `clinvar_ClinicalSignificance`, `CLNSIG`, `ClinVar_CLNSIG` or `CLIN_SIG` in `pathogenic, likely pathogenic` |
| Exclude ClinVar benign terms | Negate membership in `benign, likely benign` using the same aliases |
| REVEL score | `REVEL` or `REVEL_score >= 0.644` |
| AlphaMissense score | `am_pathogenicity`, `AlphaMissense_score` or `AlphaMissense >= 0.564` |
| Passed caller filters | `FILTER = PASS` |

The first alternative whose referenced columns exist is used, including optional
`INFO/` prefixes and case-insensitive field matching. Availability checks field
existence, including empty columns. They preserve alternative order and parse
syntax without compiling regex or evaluating column types. Invalid filter-language syntax and
missing fields skip an alternative; a preset with no usable alternative is
unavailable. `resolveAll` builds one bounded column index for a complete catalog
using the worker's summary, without opening the VCF in the IDE.

These are comparisons over annotation values. The ClinVar exclusion keeps
missing values; its positive pathogenic-term counterpart requires a matching
term. The AlphaMissense numeric filter includes the exact value `0.564`. The
provider's separately supplied class uses a strict `> 0.564` cutoff, as documented
in its [data README](https://storage.googleapis.com/dm_alphamissense/README.pdf).
Existing annotation class values and original source rows remain unchanged.

`combine` joins selected available presets and the free condition with AND,
parenthesizing individual parts to preserve OR precedence. The free condition
is parsed first for its own syntax offsets; the combined expression must still
fit the normal syntax, nesting and 64 KiB bounds. Evaluation uses the owned
session commands above.

`VariantFilterPresetSettings` is a native application service stored in
`options/karyoforge-variant-filters.xml` under component name
`org.openkaryon.karyoforge.variant.filters`, with roaming disabled. Presets and
snapshots are defensively copied. Saving the same trimmed name replaces that
preset at the end of the list while keeping its identity. Names are matched
exactly; case-distinct names remain distinct. Removal, an explicitly empty
catalog and custom alternatives survive reload. A stale settings draft cannot
overwrite a catalog changed by another editor. Reset restores the nine defaults.

A catalog supports 128 presets, 16 alternatives per preset, 256 UTF-8 bytes per
name, 64 KiB per expression and 1 MiB of combined identity/name/expression text.
Names exclude control characters; persisted text must use supported Unicode.
State normalization inspects at most 512 entries, 2,097,152 expression input
UTF-16 units and 2 MiB of decoded expression text, retaining bounded valid entries in
order and at most 16 diagnostics. Malformed alternatives and duplicate entries
are omitted; syntax-invalid text is retained for editing but skipped during
availability resolution. Malformed nonempty input with no usable entries keeps
the existing catalog. Missing provisioned identities are generated deterministically.

Ordinary settings remain readable XML. Entries containing supplementary Unicode
use bounded, strictly decoded UTF-8 Base64 fields so native XML serialization
preserves complete names and expressions. Existing plain-text entries remain
supported; unsupported encodings produce a load diagnostic. For machine
provisioning, copy a configured profile's options file into
`/etc/karyoforge/defaults/options/` or `/etc/karyoforge/managed/options/` using the
[launcher provisioning rules](LINUX_DISTRIBUTION.md#machine-provisioning).

## Disk-backed selection orders

`VariantOrder.sort` creates an independently retained numeric or text order of a
`VariantSelection.Handle`. Its handle binds the exact source cache, selection,
column, direction and a unique order identity. Sorting does not change the
source-ordered selection or the `FilteredPage` contract. `page` returns at most
200 source row IDs by sorted match ordinal; `scan` streams the complete order.
`detach` retains the files, and `reopen` validates the source, parent selection,
schema and metadata. Releasing the parent invalidates ordered reads. `close`
removes only that order's files and still works after the source changes.

Numbers use Java double comparison. Text uses Java's Unicode case-insensitive
comparison, including supplementary case pairs. Missing values remain last in
both directions. Equal keys retain ascending source row order in both
directions, including different case spellings; dictionary-backed and source
fallback text use the same rule. Keys are complete display-model values rather
than clipped table strings, so long common prefixes and text beyond 4 KiB affect
the result correctly.

The sorter reads numeric/code columns sequentially alongside a bounded ranked-mask
cursor. Text with a retained dictionary stores each selected dictionary key once;
high-cardinality fallback reads selected complete source values. Normalized text
keys live in checksummed 1024-code-point blocks on disk. The reader retains only
four key blocks, so merging long keys does not retain one complete string per
input. Input records use a checksummed spool, at most 32768 entries per in-memory
run, a 16-way merge fan-in and eight bounded merge levels. No row-count-sized
number or row-index array is created. At most 128 scratch files and 64 retained
orders are supported per source cache.

The cumulative disk-write budget includes keys, every intermediate merge pass,
final row blocks and metadata. Cancellation and failures reclaim newly created
files without changing existing selections or orders. Parent request preparation
refuses reused final or scratch identities; post-worker cleanup is restricted
to the exact request namespace and recognized filenames. Unknown neighbors are
retained. Final row blocks include source-bound checksums, validate source row
ranges and expose explicit match ordinals independently of source row order.

## Owned ordering commands

`VariantRuntime.Session.sort` runs complete-result ordering in an owned Java
child with an explicit cumulative write budget and deadline. The default sort
deadline is fifteen minutes and the default budget reserves 256 MiB of free
space. Parent source sessions adopt at most 64 known orders. A reply must match
the exact parent selection, request identity, source column and direction before
adoption. Cancellation, timeout, malformed output and late completion reclaim
only that new request's files after its child exits. Closing a session cancels
work and purges all its owned selections, orders and scratch files.

Ordered pages have their own typed result, distinct from ascending-source
`FilteredPage` data. Every row ID is in range and distinct within its page;
selection/order ownership, requested columns, match ordinals and text limits
remain validated. Filtered and ordered page-before commands use an exact end
ordinal, at most 200 source IDs and the same 2 MiB text budget. Neither navigation
path retains an unbounded page history or a complete result array.

Orders must be released before their parent selection. Releasing an order or
selection validates session ownership but does not need the original source to
remain readable. Unknown, forged, released and dependent handles fail without
changing completed views. The native editor creates and reads new orders off the
UI thread, adopts filter/order/page replacements together and releases the prior
order before its selection. Untrusted column names and cell values remain
literal native text.
Release requests wait at most 30 seconds for the session gate. If that wait fails
or the session is closing, the editor leaves the owned files for session cleanup
rather than deleting data used by another operation. The session retains at most
64 selections and 64 orders; reaching a limit reports an explicit error. Closing
or reloading the source reclaims its retained session data. Immediate reclamation
during a busy operation is not guaranteed.

## Complete transactional export API

`VariantExport.vcf` writes a retained selection in source order, independently of
the table's active sort. It preserves the original header and selected record
text, including encoded annotation values; blank source lines are omitted and
line endings become LF. A `KaryoForgeFilter` metadata line immediately before
the column header records the selection's applied expression. Backslashes and
quotes are escaped, and both CR and LF become spaces so metadata occupies one
line. A target filename ending in `.gz` selects BGZF with an explicit JDK
deflater. No index or sidecar is created and no optional native codec is loaded.

`VariantExport.tsv` accepts distinct source-column indexes in output order and
an optional retained `VariantOrder`. Without an order, matches follow source
order. With an order, the complete matching result follows that order. Values
come from the complete annotation model, including derived and decoded fields;
the editor's clipping and page limits do not truncate exports. Null cells are
empty. Tabs and LF inside cells become spaces; other characters, including CR,
are preserved. Column names form the first row with the same tab/LF
normalization. An empty selection still writes
the complete VCF or selected-column TSV header.

Both APIs require an explicit positive budget for encoded output bytes; BGZF
counts compressed bytes, including its terminator. Rows, source cursors and
selection masks are streamed without a whole-result array. Source-ordered
exports use one sequential source pass and verify every retained cursor,
record checksum, header and final row count. Ordered TSV reads complete source
rows in retained order. Source, selection and order ownership remain validated.

Output is staged beside the target with a unique name. A hard-link witness
checks actual temporary-file identity even where file keys are unavailable.
The selected local filesystem must support hard links and atomic replacement;
unsupported filesystems fail explicitly without a non-atomic fallback. The
staged output is flushed, checked against its byte count and SHA-256, and the
source is validated again before publication. A changed or newly appeared
target is rejected. The result reports rows, encoded bytes and SHA-256.

Cancellation or failure before publication retains any previous target and
reclaims the operation's temporary files. Replaced temporary files and unrelated
neighbors are retained. The final atomic move is the commit point; concurrent
external edits after the final target check are outside this API's locking
contract. Original source paths, aliases and owned-cache destinations are
refused. These methods are the data export API; editor controls are documented
with the native editor features above.

## Owned export and parent publication

`VariantRuntime.Session.export` accepts an owned selection, an optional TSV
order, explicit columns, format, local target and a final publication callback.
It runs `EXPORT_VCF`, `EXPORT_BGZF` or `EXPORT_TSV` in an owned Java child with
an explicit HTSJDK dependency and JDK compression. The worker receives no user
target path. It writes only `export-<request-UUID>.data` inside its owned cache
and reports the exact selection, order, columns, rows, bytes and SHA-256.

Preparation refuses a reused request identity. The bounded wire rejects foreign
contexts, inconsistent operation fields, malformed optional-order flags,
truncation, trailing bytes, changed view bindings, wrong row counts and output
over the requested budget. TSV supports up to the schema's 4096 distinct columns;
the native editor retains its 256-column selection limit. VCF/BGZF reject table
columns and ordered views because their records always follow source order.

The parent waits for its child to exit, validates the reply and copies the exact
artifact through a 64 KiB buffer into its independently owned target staging.
It verifies the reported digest and byte count, source/session state, artifact
stamp and final publication callback before the atomic move. Child cancellation,
deadline, malformed output, stale sources and abandoned publication reclaim only
that request's recognized cache artifact and the parent's own staging files.

The default deadline is fifteen minutes across gate wait, worker execution,
parent copying and publication checks. The output cap is bounded by available
space on both cache and target filesystems, retaining 256 MiB of free space;
when both share a filesystem, the budget accounts for artifact and target staging
together. Explicit budgets can lower that cap. Closing the source session
cancels the operation and asynchronously purges its recognized export artifacts.
Native export captures the completed filter/order and view-to-source column
mapping on the UI thread, then performs I/O off that thread. Its final callback
checks unsaved Text and source context under an IDE read action.
