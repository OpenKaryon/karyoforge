# Local data previews

Open a supported local CSV, TSV, TAB, FASTA, FASTQ, VCF, GFF/GFF3, GTF, BED, LOG, OUT or ERR
file to see its saved records in the **Preview** tab. The IDE's ordinary **Text** tab remains available for editing and uses the
platform's large file editor when applicable. The preview neither loads a source
document nor changes its bytes.

The first CSV or TSV record supplies column headings. CSV fields can contain
commas or line breaks inside quotes, and doubled quotes represent a literal
quote. TSV preserves quotes literally and splits on tabs. Values remain
strings, so leading zeros, precision and empty fields are preserved. Select a
row to see its values and the original byte offset.

**Next page** reads at the next record boundary. **Previous page** retains up to
64 page positions. **Stop reading** cancels the current request. Use
**Reload preview** after a saved edit or external file change. When the native
editor has unsaved changes, save them before reading the preview.

Each page holds up to 200 records. A CSV/TSV or VCF field is limited to 16 KiB, a record
to 128 KiB, and a record to 256 columns. A page can end early to bound its
retained text, and selected-row details are clipped at 32 Ki UTF-16 code units.
The status identifies an early page boundary when more source data remains.
Oversized or malformed CSV/TSV and VCF input produces a message with its source
byte offset.
The reader accepts UTF-8, including an optional byte order mark, with LF, CRLF or
CR line endings. A previously loaded page stays visible if the next read fails.

## FASTA sequences

FASTA previews open local .fa, .fasta, .fna, .faa and .fas files. Each record
shows its identifier, description, complete sequence length and the first 512
sequence characters. The reader streams wrapped and unwrapped sequence lines
and excludes spaces and tabs from the displayed sequence and length. Headers
can contain UTF-8 descriptions. Sequence characters are printable ASCII.

A page request reads up to 64 MiB of source data. If a single record exceeds
that limit, the preview reports its position and Text remains available.

## FASTQ reads

FASTQ previews open local .fq and .fastq files. Each record shows its
identifier, description, sequence length and the first 512 characters of
the sequence and quality. Both fields can span multiple lines. Quality is
shown as raw printable ASCII, including leading @ or + characters. The
reader compares full sequence and quality lengths before displaying the record.

## VCF variants

Open a local .vcf file to see the original columns and record values. Each row
keeps POS as written and retains INFO, FORMAT and sample strings. The
**Metadata / headers** control shows the original double-hash lines. The pane
retains up to 256 lines and 64 Ki UTF-16 code units, and points to Text when
further lines are available there.

The preview checks the column header, field counts and the shape of POS and
reports the location of a malformed row. Use Text to inspect or edit the full
file.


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

These annotation previews accept uncompressed UTF-8 text with the same BOM,
line-ending, source-identity and cancellation behavior as other previews.
Each displayed field is clipped to a complete UTF-8 prefix of at most 4 KiB;
the rest of its source record is consumed without retaining it. BED line
previews retain at most 64 KiB before splitting fields. Clipping and columns
beyond the 256-column bound produce visible warnings. Metadata is bounded to
256 entries and 64 Ki UTF-16 code units. A page retains at most 200 records,
with early source/text budget boundaries and exact Next/Previous cursors.
The shared 64 MiB per-request read ceiling still applies, including to a
single very large annotation record. Source bytes are unchanged on success,
warning, failure or cancellation.


## Logs and explicit tail snapshots

Local **.log**, **.out** and **.err** files offer a native Preview beside Text.
Each row shows its line number and literal text, with the source byte offset
in its details. Blank lines remain records, and LF, CRLF and CR endings are
accepted. Displayed text retains at most a complete 4 KiB UTF-8 prefix per
line, with a visible warning when clipped; reading consumes the full line.
The shared page and 64 MiB per-request read limits apply.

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
