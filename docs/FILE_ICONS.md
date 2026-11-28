# Biological file icons

The project tree uses native format glyphs and descriptive icon tooltips for
these filename families:

| Glyph | File family |
| --- | --- |
| FA | FASTA sequences (`fa`, `fasta`, `fna`, `faa`, `fas`) |
| FQ | FASTQ reads (`fq`, `fastq`) |
| VC | VCF and BCF variants |
| GF | GFF/GFF3 and GTF annotations |
| BE | BED intervals |
| BA | BAM alignments |
| CR | CRAM alignments |
| H5 | H5AD matrices |

Names are case-insensitive. FASTA, FASTQ, VCF, GFF/GTF and BED keep their glyphs
with `.gz`, `.bgz` or `.bgzip` suffixes. BAM, CRAM, BCF and H5AD use their ordinary
terminal suffixes. Folders, unrelated formats and archive suffixes retain their
normal icons. A language plugin that owns a file type keeps its own icon,
including user-configured language associations.

The glyphs are drawn from native vector geometry and system text fonts, follow
the current text color and UI scale, and work during indexing. Choosing a
format glyph does not load a source Document, build an index or launch a tool.
An icon identifies a format; available editors and indexed-query support are
described in [Local data previews](DATA_PREVIEWS.md) and the
[Indexed FASTA genome view](GENOME_VIEW.md).

Unknown local BAM, CRAM, BCF and H5AD names receive explicit binary file types
with their own native glyphs. This keeps real binary data on the same icon
path as format-name probes and avoids content detection for type selection.
Filename matching reads no bytes and allocates no source Document. Existing
user or language file-type associations take precedence; folders, remote
virtual files, compressed suffixes on these binary names and unrelated formats
are unaffected. H5AD recognition identifies a filename family, without adding
matrix decoding. Other editors and query support retain their documented scope.
