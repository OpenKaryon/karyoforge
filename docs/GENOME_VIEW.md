# Local indexed genome view

Local FASTA and BGZF-compressed VCF, BED, GFF/GFF3 and GTF files offer an
additional **Genome** tab alongside **Preview**. Local BAM, CRAM and BCF files open the native
Genome editor. Uncompressed FASTA also retains its ordinary **Text** editor.
Opening or selecting Genome performs no
query, source scan, helper startup, index generation or download. Prepare a
consistent `source.fa.fai` index explicitly before querying the saved source.
BGZF-compressed FASTA additionally requires its existing `.gzi` index, such as
`source.fa.bgz.fai` and `source.fa.bgz.gzi` for `source.fa.bgz`. Compressed
VCF/BED/GFF/GTF use an existing TBI or text CSI index instead. Index names
append to the complete source filename, such as `variants.vcf.bgz.tbi`.

Enter `contig:start-end` with 1-based inclusive coordinates, then use **Query
locus** or Enter. Coordinates must be positive 32-bit integers and a query may
cover at most 1,000,000 bases. Commas are accepted in coordinates. The native
canvas shows a coordinate ruler and the selected reference interval or overlapping records; selecting a row shows
its sequence prefix or literal source record. **Zoom in** and **Zoom out** query a
smaller or larger interval around the current center. **Stop query** cancels
the active operation. A new query replaces its predecessor; stopped, replaced
and closed editors cannot publish a late result. A failed query retains the
last completed track and its selected details.

The source remains read-only in Genome, without creating an editor document or
Undo operation. Save unsaved Text changes before querying. Missing, stale or
changed indexes and out-of-range loci are reported rather than repaired.
External source/index identity changes during a query invalidate its result.
The ordinary record preview remains available independently of the index.

Native file actions use Genome's own source from its locus field, canvas,
details, status and toolbar controls. This context does not create a source
Document or expose a Text editor, and is removed when the viewer is disposed.

## Local indexed reads

The decoder reads an existing UTF-8 FAI, bounded to 8 MiB with 4,096-byte rows,
and uses its byte offset and wrapped-line geometry to seek directly to the
requested locus. It validates the selected ASCII sequence and line endings
without scanning preceding FASTA data. The selected uncompressed byte window
is limited to 16 MiB. Complete requested bases are counted, while selected sequence text
retains at most 4,096 bytes. The displayed status includes actual data and
index bytes read. LF, CRLF and CR line endings are supported when they match
the existing index. FAI field definitions follow the
[HTSlib faidx format](https://www.htslib.org/doc/faidx.html).

## BGZF block lookup

Compressed indexed queries use both FAI and GZI. The streamed GZI is bounded
to 64 MiB; its exact count, increasing compressed/decoded offsets and local
integer ranges are validated without retaining all entries. The selected GZI
mapping resolves directly to the requested BGZF block. Preceding compressed
data is not scanned or inflated. A missing block mapping, malformed index or
ordinary gzip stream fails without falling back to sequential decompression.
The binary layout follows the [HTSlib GZI format](https://www.htslib.org/doc/bgzip.html#GZI_FORMAT).

The shared BGZF decoder validates block boundaries, CRC and decoded member
sizes, with a 128 MiB raw-byte budget for each indexed query. It retains at
most a single 64 KiB decoded member. The FAI-selected decoded window remains
bounded to 16 MiB and selected sequence text to 4 KiB. The byte counters report
actual compressed source reads and the combined FAI/GZI bytes read. Both
indexes must be at least as recent as the source; their identity snapshots
and the source snapshot are checked before publishing the result. No missing
index is created and no compressed source is rewritten.

## TBI and CSI text tracks

VCF, BED, GFF/GFF3 and GTF indexed tracks require a local BGZF source. An
existing `.tbi` index is selected before `.csi` when both are present. The
selected index must be at least as recent as its source. For each index family,
the complete source suffix is preferred, followed by a sibling name with the
last source extension removed (`variants.vcf.bgz.tbi`, then `variants.vcf.tbi`).
Missing or stale indexes are reported without generating replacements or silently switching
past a stale preferred index. Plain VCF record previews remain independent
of this indexed transport.

The parser accepts plain or gzip/BGZF-compressed TBI and text CSI indexes,
with 64 MiB limits on both physical index reads and decoded index bytes.
It bounds contig names to 1 MiB, reference counts to 100,000 and selected
chunks to 16,384 before merging overlapping or adjacent ranges. CSI text
auxiliary metadata supplies contig names. Index layouts follow the
[Tabix specification](https://samtools.github.io/hts-specs/tabix.pdf) and
[CSI specification](https://samtools.github.io/hts-specs/CSIv1.pdf).

Queries seek directly to indexed BGZF chunks, with a cumulative 128 MiB raw
source budget across all seeks and a separate 128 MiB text decode budget.
Every decoded member is CRC checked. UTF-8 rows retain their literal tab
fields, are limited to 64 KiB and are validated before publishing any result.
Record names retain at most 256 UTF-8 bytes and selected details at most
4,096 bytes, clipped only at complete UTF-8 boundaries. At most 2,000
overlapping records appear; an additional overlap marks the result limited.

VCF intervals use POS and REF length, with a literal INFO `END` override.
BED starts convert from 0-based half-open source coordinates to 1-based
inclusive display; empty BED intervals contribute no bases. GFF/GTF retain
their 1-based start/end and strand. Each selected row shows its original
source text. These are indexed tracks, without annotation expansion or
variant interpretation. Data and selected index identities are checked
again before returning from the decoder and before UI publication.

## Indexed BAM alignments

Local `.bam` files, including uppercase names, use existing BAI or CSI indexes.
For each family, the complete filename is tried before the name with `.bam`
removed; BAI is preferred to CSI. A stale preferred index is reported rather
than bypassed. Index creation, sorting, scans without an index and network
retrieval never occur. An explicit locus must exist in the alignment sequence
dictionary and remain within its contig length.

Overlapping reads display their 1-based alignment span and strand, with read
name, CIGAR, mapping quality, flags and a prefix of at most 1,024 read bases.
CIGAR text retains at most 1,024 UTF-8 bytes and names 256 bytes. A 2,001st
overlapping record marks the 2,000-item result limited. Missing or changed
indexes and decode errors leave the last completed track available.

HTSJDK 6.0.0 runs only in the owned query worker, with strict validation,
asynchronous I/O disabled and explicit local seekable source/index streams.
The BAM source has a cumulative 128 MiB physical-read budget; its selected
index has a cumulative 64 MiB physical-read budget and a 64 MiB file limit.
Canonical BGZF source members are bounded to 64 KiB before vendor decoding,
and their deflate stream, decoded size and CRC are checked, including header
members. Only the current raw member and an 8 KiB validation buffer are kept.
All physical seeks preserve the same budget and cancellation checks.

JDK inflation is selected inside the owned worker before HTSJDK initializes;
optional HTS native compression libraries are not bundled or loaded. Other
indexed formats retain their standard Java decoders. The unmodified HTSJDK
runtime JAR ships with its checksum-pinned full release source archive
(including build scripts), original source notices and referenced license
text under `licenses/htsjdk` in the plugin directory, separate from the runtime
classpath. See the repository `NOTICE` for
upstream attribution. No HTS runtime or source archive is committed here.

## Indexed CRAM alignments

Local `.cram` files use an existing CRAI and an explicitly selected local
FASTA reference. The complete source suffix (`reads.cram.crai`) is preferred
to the sibling basename (`reads.crai`), with the same freshness and 64 MiB
index-file checks as BAM. The native reference field and file chooser appear
for CRAM sources. Opening the editor remains passive.

The reference needs its existing `.fai`; a BGZF reference also needs `.gzi`.
Queries validate the chosen local reference against the CRAM reference MD5.
Header URIs and MD5-based reference services are not consulted. A mismatch,
missing index or changed input retains the last completed track. Changing the
reference selection cancels the pending query, and the status identifies the
reference used by the last completed track. Unsaved reference Text changes
prevent a query or a late publication until the reference is saved.

CRAM uses the same bounded alignment records and owned Java worker as BAM.
The local CRAM source has a cumulative 128 MiB physical-read budget and CRAI
has a cumulative 64 MiB physical-read budget. Reference requests return the
complete uppercase sequence window, limited to 16 MiB of bases and 48 MiB of
wrapped uncompressed FASTA geometry per request. FAI/GZI reads retain their
existing index limits; reference windows use the shared seekable plain/BGZF
reader. Decoder reference bases are independent of the 4 KiB preview prefix.
Source, CRAI, reference and reference-index identities are checked across the
query, and reference identity is also checked between windows and on close.
Data/index counters include the reference and its indexes.

HTSJDK 6.0.0 supplies CRAM decoding. Regression data covers CRAM 2.1, 3.0 and
3.1, including GZIP, BZIP2, LZMA and NAME_TOKENISER blocks. Pure Java BZIP2/XZ
support uses pinned Apache Commons Compress 1.28.0, Commons IO 2.22.0,
Commons Lang 3.22.0 and XZ for Java 1.12. These dependencies are added only to
the owned alignment helpers' explicit classpaths. Their unmodified notices are retained
in the runtime JARs; XZ's original 0BSD `COPYING` ships under `licenses/xz`.
See [XZ for Java](https://tukaani.org/xz/java.html) and the repository `NOTICE`.

## Owned decoder runtime

Each explicit query owns a child of the current IDE Java runtime, with an
explicit plugin classpath and ambient Java options removed. The helper has a
192 MiB heap, 64 MiB metaspace, 32 MiB direct-memory and 32 MiB code-cache caps.
Serial garbage collection, compilation limited to tier 1 and a 512 KiB
thread stack reduce startup work for the short-lived decoder.
At most two queries run concurrently, with cancellation-aware waiting and a
30-second deadline including queue time. Its length-checked UTF-8 binary
response is limited to 9 MiB and stderr to 64 KiB. The track model bounds its
record count to 2,000, names to 256 bytes and details to 4,096 bytes; FASTA
produces one reference interval and indexed text produces overlapping tracks. Cancellation, timeout and disposal terminate
only the owned helper and its observed descendants.

Genome accepts FASTA (`.fa`, `.fasta`, `.fna`, `.faa`, `.fas`), including
uppercase names and `.gz`, `.bgz` or `.bgzip` suffixes. Indexed compressed
queries require BGZF with FAI/GZI. Ordinary gzip and BGZF FASTA retain their
separate record preview behavior independently of any genomic index. BGZF
VCF/BED/GFF/GTF additionally offer indexed text tracks with TBI/CSI; other
source formats retain their currently registered editors. Local BAM additionally
uses existing BAI/CSI indexes through its native read-only Genome editor.
Local CRAM uses CRAI and the explicit local FASTA reference selected in Genome.

## Plain VCF with Tribble IDX

An uncompressed `.vcf` offers an explicit Genome tab alongside Text and Preview.
Opening or selecting the tab starts no query and creates no index. Query locus
requires an existing `file.vcf.idx`, or `file.idx` when the complete name is
absent. A stale, malformed or oversized preferred index is reported directly.
Prepare a consistent file/index pair with existing tools; the IDE never
builds an index or scans the data to replace it.

Tribble linear and interval indexes, versions 1–3, locate byte ranges in the
selected local file. Embedded source names are opaque metadata: they never
select another file, provider or network address. Recorded source size, index
geometry, counts, offsets, row boundaries and UTF-8 are checked. Overlapping
chunks are merged before reading. Linear longest-feature metadata preserves
variants that begin before the locus and overlap it; REF length and explicit
INFO/END determine the displayed 1-based inclusive interval. Details retain
literal VCF columns, including percent-encoded annotations and sample values.

The existing owned Java decoder applies its 30-second deadline, 192 MiB heap,
two-worker limit and cancellation. Physical source reads are cumulatively
limited to 128 MiB, index files to 64 MiB, index strings and source rows to
64 KiB, and selected disjoint chunks to 16,384. Details retain at most 4 KiB
per record and names 256 bytes; one additional overlap marks the 2,000-record
cap. Empty index selections read no source bytes. Source and index identity
are checked before publishing results. Unsaved Text edits must be saved first;
query failures preserve the last completed track and its locus.

## Owned alignment runtime

The unmodified HTSJDK 6.0.0 release runs in the existing owned Java boundary.
Both BAM and CRAM helpers explicitly include the existing pure Java Commons
Compress, IO, Lang and XZ dependencies; no optional native inflater is bundled
or selected. The classpath is assembled from the actual packaged code sources,
without changing IDE-wide stream factories or Java options. Heap, deadlines,
cancellation, explicit indexes/references and cumulative local I/O limits remain
as documented above. Original source notices and the checksum-pinned complete
release source ship under `licenses/htsjdk`, outside the runtime classpath.

## Indexed BCF variants

Local `.bcf` files, including uppercase names, use BGZF BCF 2.2 and an existing
CSI index. `variants.bcf.csi` is preferred to `variants.csi`. A missing, stale,
malformed or oversized preferred index fails without rebuilding, scanning the
source sequentially or switching past it. Legacy BCF versions require explicit
conversion with existing tools. Ordinary gzip and `.bcf.gz` are not supported.

Query locus uses the BCF contig dictionary, including sparse IDX identifiers,
and merges overlapping or adjacent CSI chunks. The canvas displays each
overlapping variant's 1-based span and identifier. Details are VCF-style output
from the pinned HTSJDK 6.0.0 codec and encoder. Numeric spelling and field order
may differ from another VCF encoder. Missing values, vector ends, allele
indexes, mixed ploidy and phase are retained; the frame's reference span also
preserves symbolic deletion overlaps. Unknown contigs are reported.

The header is bounded to 2 MiB and each complete record to 16 MiB before
semantic decoding. CSI has independent 64 MiB physical/decoded limits and
at most 16,384 selected chunks. Source reads and selected decoded records each
have a cumulative 128 MiB budget across seeks. At most 2,000 overlaps are
returned; one additional overlap marks the result limited. Record names retain
256 UTF-8 bytes and details 4 KiB, clipped at complete UTF-8 boundaries.

Genotype previews retain the first 32 samples in original header order. Each
INFO/FORMAT vector or string retains at most 4,096 elements or UTF-8 bytes
before the vendor allocates semantic values; complete allele strings remain
inside the record bound. Status reports the original sample count, selected
sample names and whether record values were shortened. These are bounded
previews, not complete cohort exports or annotation interpretation.

The vendor's reserved AD/PL integer setters discard partial missing vectors.
A memory-only header adapter gives those dictionary names collision-free
generic aliases and restores only FILTER/INFO/FORMAT keys when rendering.
Literal values and real source field names remain intact. Numeric dictionary
indexes are preserved, including names shared between metadata categories.
Neither source files nor the packaged vendor JAR are modified.

BCF uses the existing 192 MiB owned worker, 30-second deadline and cooperative
cancellation. The editor opens passively, has no reference selector and creates
no source Document or Undo operation. Source/index identity changes invalidate
the result; failed queries preserve the last completed track and its details.
