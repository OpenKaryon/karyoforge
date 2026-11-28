# Local data previews

Open a supported local CSV, TSV, TAB, FASTA, FASTQ, VCF, GFF/GFF3, GTF, BED, LOG, OUT or ERR
file to see its saved records in the **Preview** tab. For uncompressed files,
the IDE's ordinary **Text** tab remains available for editing and uses the
platform's large file editor when applicable. The preview neither loads a source
document nor changes its bytes.

Native file actions receive the source file of the focused Preview widget,
including its table, details and toolbar controls. Each viewer publishes its
own file/editor context rather than relying on a neighboring Text tab.

The first CSV or TSV record supplies column headings. CSV fields can contain
commas or line breaks inside quotes, and doubled quotes represent a literal
quote. TSV preserves quotes literally and splits on tabs. Values remain
strings, so leading zeros, precision and empty fields are preserved. Select a
row to see its values and the original byte offset.

**Next page** reads at the next record boundary. **Previous page** retains up to
64 page positions. **Stop reading** cancels the current request. Use
**Reload preview** after a saved edit or external file change. When the native
editor has unsaved changes, save them before reading the preview.

Each page holds up to 200 records and 256 displayed columns. A table or VCF
field retains at most a complete 4 KiB UTF-8 prefix while its full source value
is consumed. Long fields and omitted columns have explicit row warnings, with
the complete field count when a row is too wide. Header clipping warnings stay
with that immutable header snapshot on every page. A page can end early to bound
its retained text and source scan between records; selected-row details are
clipped at 32 Ki UTF-16 code units.

CSV quoted fields preserve embedded newlines and doubled quotes. A quote inside
an unquoted field or characters after a closing quote remain literal with visible
warnings. Empty physical data lines are skipped without shifting actual record
offsets; a quoted empty value remains a record. Values such as 0001, NA and null
stay strings. Unclosed quoted fields, invalid UTF-8 and NUL remain errors.

The reader accepts UTF-8 with an optional byte order mark and LF, CRLF or CR
line endings. Errors identify source/decoded positions as appropriate. A loaded
page remains available if the next read fails. Complete records may require
substantial I/O, with cooperative Stop and bounded retained memory.

The additional [Genome view](GENOME_VIEW.md) provides explicit FAI/GZI
queries for FASTA and TBI/CSI queries for BGZF VCF/BED/GFF/GTF, with native
coordinate tracks. Plain VCF also uses existing Tribble IDX, BAM uses BAI/CSI,
CRAM uses CRAI with a selected local FASTA reference, and BCF 2.2 uses CSI.
Record previews remain available without a genomic index.

## FASTA sequences

FASTA previews open local .fa, .fasta, .fna, .faa and .fas files, including
their supported compressed forms. Each record shows its identifier, description,
complete sequence length, GC percentage and at most a 4 KiB UTF-8 sequence
prefix. Wrapped and unwrapped lines are streamed completely. Spaces and tabs
are excluded from FASTA sequence length, displayed sequence text and GC counts.
GC is C/G over the complete non-whitespace sequence, formatted with a decimal
point; an empty sequence has no percentage. The preview does not infer whether
the input is DNA or protein.

Empty sequences, missing identifiers and symbols outside letters, *, - and ?
produce row warnings while retaining the source. Long definitions are clipped
for display after their complete source line is consumed. Clipping warnings
distinguish displayed prefixes from the complete length and GC calculation.
Blank lines before definitions are skipped without shifting their byte offsets.

## FASTQ reads

FASTQ previews open local .fq and .fastq files, including supported compressed
forms. Each record shows its identifier, description, complete sequence length
and at most a 4 KiB UTF-8 prefix of its sequence and raw quality. Both fields
may wrap across lines. Leading @ and + quality characters remain quality data;
no Phred encoding is inferred.

The reader compares complete sequence and quality byte lengths before returning
a record. A missing + separator or unequal lengths remains a structural error.
Empty sequences, nonstandard sequence/quality characters, clipped definitions
and differing repeated + definitions have visible row warnings. Spaces and tabs
within FASTQ payloads are retained and counted, with appropriate warnings.

Sequence readers retain bounded text while consuming complete records, including
records larger than 64 MiB. Early page scan/text boundaries are checked between
records and keep exact Next cursors. Long records may require substantial I/O;
Stop remains cooperative during streaming. Strict UTF-8/NUL checks, source
identity and cancellation apply throughout the consumed data. Memory limits
do not claim to limit aggregate record I/O or total JVM process RSS.

## VCF variants

VCF previews retain original POS, INFO, FORMAT and sample strings without numeric
conversion, percent decoding or biological inference. Metadata and column
declarations are literal. Comments and repeated declarations encountered between
records update only the current snapshot; Previous does not inherit later headers.

**Metadata / headers** shows retained comments and declarations, bounded to
256 entries and 64 Ki UTF-16 code units, with at most a complete 4 KiB UTF-8
prefix per line. Further metadata remains in the source, and omitted metadata
does not prevent reading a later column declaration.

Missing #CHROM declarations use standard fallback headings with an explicit
warning. Nonstandard column/sample declarations, short or ragged rows and a
nonpositive/noninteger POS have visible warnings while preserving source values.
Large INFO/sample values and columns beyond the displayed bound are clipped
with warnings after their complete source records are scanned. This record
viewer helps inspect questionable files; it is not a VCF validator. Use Text
to inspect or edit the complete file.


## Genomic feature annotations

Local **.gff**, **.gff3** and **.gtf** previews show the nine literal feature
fields, including the original attributes. GFF/GTF start and end remain
1-based inclusive coordinates. Quoted GTF attributes and percent-encoded GFF
values are shown as written. The reader does not infer annotation semantics
or rewrite coordinates. Missing/extra fields and invalid coordinate intervals
produce row warnings while retaining the original displayed values.

Comments and directives appear under **Metadata / headers**, including those
encountered between feature rows. Metadata belongs to the current page's
snapshot: returning to a previous page does not inherit directives encountered
later. An exact **##FASTA** directive in GFF/GFF3 ends the feature preview before
embedded sequence records. The status identifies that boundary; Text retains
the complete file.

Local **.bed** previews accept whitespace-separated intervals, optional BED
columns and additional fields. **chromStart** remains 0-based and **chromEnd**
remains exclusive. Standard optional headings through **blockStarts** are used
when present. Comments and **track**/**browser** directives are retained as
metadata, while invalid coordinates and short rows have explicit row warnings.

These annotation previews accept UTF-8 text with the same BOM,
line-ending, source-identity and cancellation behavior as other previews.
Each displayed field is clipped to a complete UTF-8 prefix of at most 4 KiB;
the rest of its source record is consumed without retaining it. BED line
previews retain at most 64 KiB before splitting fields. Clipping and columns
beyond the 256-column bound produce visible warnings. Metadata is bounded to
256 entries and 64 Ki UTF-16 code units. A page retains at most 200 records,
with early source/text budget boundaries and exact Next/Previous cursors.
A large annotation record is consumed with bounded retained text and cooperative
cancellation. Source bytes are unchanged on success,
warning, failure or cancellation.


## Logs and explicit tail snapshots

Local **.log**, **.out** and **.err** files offer a native Preview beside Text.
Each row shows its line number and literal text, with the source byte offset
in its details. Blank lines remain records, and LF, CRLF and CR endings are
accepted. Displayed text retains at most a complete 4 KiB UTF-8 prefix per
line, with a visible warning when clipped; reading consumes the full line.
Shared page text/scan boundaries apply between complete records.

**Tail 64 KiB** starts a new snapshot using at most the final 64 KiB of the
saved file. Raw byte alignment omits a partial first line before validating
the selected text, so it does not scan or decode the preceding file. A final
line longer than that window is omitted if it has no complete beginning.
**Metadata / headers** identifies the window and its relative line numbers.
Next and Previous page within this snapshot; Reload returns to the beginning.

Tail is an explicit read rather than an automatically updating view. Run it
again to inspect newly saved output. Paging rejects a changed source snapshot,
and unsaved Text changes must be saved before any read. Stop and closing the
editor cancel owned reads without publishing a late page. These viewers leave
source bytes unchanged and do not create a source Document or an Undo context.
Tail is offered only for uncompressed logs.


## Compressed text records

Every supported record format also accepts a single **.gz**, **.bgz** or
**.bgzip** suffix, including CSV/TSV, sequences, annotations, VCF and logs.
Recognition is case-insensitive and uses the underlying filename extension;
opening an unrelated archive does not claim it as a record file.
The preview reads directly without temporary extraction or source mutation.
Unknown compressed types remain binary, so they do not acquire a Text editor
for gzip bytes. Existing user and platform file associations stay authoritative.

The status identifies the actual transport:

- **Gzip sequential decompression** reopens the gzip stream and discards its
  decoded prefix to reach each saved record cursor. Paging uses bounded memory
  but can take longer as the prefix grows; it is not indexed access. Prefix
  replay checks cancellation between bounded read buffers.
- **BGZF block seek** retains a virtual block/byte cursor for Next and Previous,
  allowing direct local block reads without replaying earlier blocks. Blocks
  may split records or UTF-8 characters. Empty embedded BGZF blocks are skipped.

Record details show **Decoded byte** offsets in the uncompressed stream.
CSV multiline records, original annotation coordinates, metadata/header
snapshots, field/page limits and strict UTF-8 validation retain their normal
behavior. Compressed logs use record paging; Tail remains available only for
uncompressed logs. The preview creates no source Document or Undo context.

Gzip uses the JDK streaming inflater. BGZF validates member boundaries, CRC and
decoded sizes, rejects declared or actual blocks over 64 KiB before retaining
their data. Complete-record streaming measures raw member reads without an
aggregate request ceiling; cancellation is checked throughout. It supports the
BC subfield alongside additional gzip extra subfields. See the
[BGZF format specification](https://samtools.github.io/hts-specs/SAMv1.pdf).
CRC checks occur as the corresponding stream/member data is decoded; a loaded
page does not claim that the unvisited remainder of a file is valid.

Compressed source size, timestamps and file identity are checked before and
after each page. Changed snapshots, malformed streams and cancelled reads keep
the last completed page visible. Reload explicitly starts from the current
saved source. Closing an editor releases its read without publishing a late page.

See [Biological file icons](FILE_ICONS.md) for native project-tree format glyphs.
