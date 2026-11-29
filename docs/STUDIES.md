# Study scaffolds

Choose **Tools > KaryoForge > New KaryoForge Study...**, or find the command in
the workflow palette. Select a template, an existing local parent folder and a
new folder name. Creation runs in the background and opens the new README.
Opening or creating a study does not import a project, install tools or packages,
create an environment or run its notebook or pipeline.

| Template | Demonstration inputs | Explicit run | Expected result |
| --- | --- | --- | --- |
| Sequence QC / Nextflow | Three-record FASTA | `python scripts/count_sequences.py` or `nextflow run main.nf` | Count 3; Nextflow publishes `results/count.txt` |
| Variant review / Snakemake | Two-record VCF | `python scripts/count_variants.py` or `snakemake --cores 1` | Count 2; Snakemake writes `results/variant_count.txt` |
| Expression counts / R | Three genes, two sample columns and a sample-order table | `Rscript scripts/summary.R` | Gene totals 22, 12 and 2 in `results/count_summary.tsv` |

Run these commands from the new study folder with already available tools.
The Nextflow example uses DSL2 and the local executor; Python must be available
to its process. The Snakemake rule quotes input/output paths and tracks its
Python script as an input. The R script validates sample order and numeric
columns before writing a descriptive summary.

The sequence example counts FASTA records; it does not assess sequencing quality.
The variant example does not call or annotate variants. The R summary is not a
differential-expression analysis. Replace the tiny inputs explicitly with study
data and choose suitable analysis methods separately.

Every template includes `.gitignore`, `README.md`, `data/README.md` and a two-cell
`analysis.ipynb`. The notebook uses the public nbformat model, contains a markdown
introduction and a Python example, and starts with no execution count or outputs.
Choose an existing interpreter or kernel explicitly before execution. Existing
[notebook](NOTEBOOKS.md), [data preview](DATA_PREVIEWS.md),
[variant filtering](ANNOTATED_VARIANTS.md) and
[scientific run configuration](RUN_CONFIGURATIONS.md) workflows remain available.

## Creation and partial results

Only a new direct child of the selected existing parent is created. Existing
files or folders are refused. Names must be single portable components, without
path separators, control characters, Windows device names, trailing dots or
surrounding whitespace. Concurrent files are protected by exclusive creation.

Creation checks the canonical parent and every owned directory before writes.
New directories have per-operation temporary ownership markers, including on
filesystems that do not expose file keys. Unexpected existing subdirectories,
replaced directories and redirected paths stop creation. Successful creation
removes the markers. Cleanup removes only verified markers belonging to this
operation; it does not traverse or delete a replaced directory.

Cancel before creation leaves no study folder. Cancellation or failure after
creation retains completed files and reports the new folder. Inspect that partial
folder explicitly; retrying the same name does not overwrite it. No rollback
deletes study files.
