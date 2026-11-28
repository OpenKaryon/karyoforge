# Indexed FASTA genome view

A supported local FASTA file offers an additional **Genome** tab alongside
**Preview**. Uncompressed sources also retain their ordinary **Text** editor.
Opening or selecting Genome performs no
query, source scan, helper startup, index generation or download. Prepare a
consistent `source.fa.fai` index explicitly before querying the saved source.
BGZF-compressed FASTA additionally requires its existing `.gzi` index, such as
`source.fa.bgz.fai` and `source.fa.bgz.gzi` for `source.fa.bgz`.

Enter `contig:start-end` with 1-based inclusive coordinates, then use **Query
locus** or Enter. Coordinates must be positive 32-bit integers and a query may
cover at most 1,000,000 bases. Commas are accepted in coordinates. The native
canvas shows a coordinate ruler and the reference interval; selecting its row
shows the uppercase sequence prefix. **Zoom in** and **Zoom out** query a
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

## Owned decoder runtime

Each explicit query owns a child of the current IDE Java runtime, with an
explicit plugin classpath and ambient Java options removed. The helper has a
192 MiB heap, 64 MiB metaspace, 32 MiB direct-memory and 32 MiB code-cache caps.
At most two queries run concurrently, with cancellation-aware waiting and a
30-second deadline including queue time. Its length-checked UTF-8 binary
response is limited to 9 MiB and stderr to 64 KiB. The track model bounds its
record count to 2,000, names to 256 bytes and details to 4,096 bytes; FASTA
produces one reference interval. Cancellation, timeout and disposal terminate
only the owned helper and its observed descendants.

Genome accepts FASTA (`.fa`, `.fasta`, `.fna`, `.faa`, `.fas`), including
uppercase names and `.gz`, `.bgz` or `.bgzip` suffixes. Indexed compressed
queries require BGZF with FAI/GZI. Ordinary gzip and BGZF FASTA retain their
separate record preview behavior independently of any genomic index.
