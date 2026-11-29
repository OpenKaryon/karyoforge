# Annotated variant data model

The `biology.variant` model interprets saved VCF header lines and individual data
rows. `VariantHeader` retains immutable declarations, source header lines and
sample order. `VariantSchema` supplies named columns, nullable display values,
transcript-choice notes and derived values. Source rows are supplied by the
caller; the annotation model performs no file I/O.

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
