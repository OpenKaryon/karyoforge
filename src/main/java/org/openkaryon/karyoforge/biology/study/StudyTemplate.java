package org.openkaryon.karyoforge.biology.study;

import org.openkaryon.karyoforge.notebook.model.CellType;
import org.openkaryon.karyoforge.notebook.model.NotebookDocument;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Runnable examples with explicit inputs and no tool installation or execution. */
public enum StudyTemplate {
    SEQUENCE_QC("Sequence QC / Nextflow"),
    VARIANT_REVIEW("Variant review / Snakemake"),
    EXPRESSION_COUNTS("Expression counts / R");

    private final String title;
    StudyTemplate(String title) { this.title = title; }
    @Override public String toString() { return title; }

    public Map<String, String> files() {
        var files = new LinkedHashMap<String, String>();
        files.put(".gitignore", "work/\nresults/\n.nextflow/\n.nextflow.history\n.snakemake/\n.ipynb_checkpoints/\n.idea/\n.venv/\n");
        files.put("README.md", "# " + title + "\n\n" + """
                This KaryoForge study contains tiny demonstration inputs. Replace them explicitly with your study data.
                Creation installs no software, environments or packages and runs no code.
                Choose an existing environment in the scientific run configuration before starting an external tool.
                Run the commands below from this study folder. Open analysis.ipynb and select an existing Python
                interpreter or kernel explicitly to run its example cells.

                """ + instructions());
        files.put("data/README.md", "# Study inputs\n\nKeep original inputs separate from generated results. Included data is for demonstration only.\n");
        String analysis;
        switch (this) {
            case SEQUENCE_QC -> {
                files.put("data/sequences.fa", ">alpha\nACGTACGT\n>beta\nGGCC\n>gamma\nATAT\n");
                files.put("scripts/count_sequences.py", """
                        from pathlib import Path
                        import sys

                        path = Path(sys.argv[1] if len(sys.argv) > 1 else "data/sequences.fa")
                        with path.open(encoding="utf-8") as stream:
                            print(sum(line.startswith(">") for line in stream))
                        """);
                files.put("main.nf", """
                        nextflow.enable.dsl=2

                        params.input = 'data/sequences.fa'

                        process COUNT_SEQUENCES {
                            publishDir 'results', mode: 'copy'
                            input:
                            path 'sequences.fa'
                            path 'count_sequences.py'
                            output:
                            path 'count.txt'
                            script:
                            \"\"\"
                            python count_sequences.py sequences.fa > count.txt
                            \"\"\"
                        }

                        workflow {
                            COUNT_SEQUENCES(Channel.fromPath(params.input, checkIfExists: true),
                                file("${projectDir}/scripts/count_sequences.py"))
                        }
                        """);
                files.put("nextflow.config", "process.executor = 'local'\n\n// Choose a prepared environment explicitly before running.\n");
                analysis = "from pathlib import Path\nwith Path('data/sequences.fa').open(encoding='utf-8') as stream:\n    count = sum(line.startswith('>') for line in stream)\ncount";
            }
            case VARIANT_REVIEW -> {
                files.put("data/example.vcf", """
                        ##fileformat=VCFv4.3
                        ##contig=<ID=chr1,length=1000>
                        #CHROM\tPOS\tID\tREF\tALT\tQUAL\tFILTER\tINFO
                        chr1\t10\t.\tA\tG\t60\tPASS\t.
                        chr1\t20\t.\tC\tT\t50\tPASS\t.
                        """);
                files.put("scripts/count_variants.py", """
                        from pathlib import Path
                        import sys

                        path = Path(sys.argv[1] if len(sys.argv) > 1 else "data/example.vcf")
                        with path.open(encoding="utf-8") as stream:
                            print(sum(bool(line.strip()) and not line.startswith("#") for line in stream))
                        """);
                files.put("Snakefile", """
                        rule all:
                            input: 'results/variant_count.txt'

                        rule variant_count:
                            input:
                                vcf='data/example.vcf',
                                script='scripts/count_variants.py'
                            output: 'results/variant_count.txt'
                            shell: 'python {input.script:q} {input.vcf:q} > {output:q}'
                        """);
                analysis = "from pathlib import Path\nwith Path('data/example.vcf').open(encoding='utf-8') as stream:\n    count = sum(bool(line.strip()) and not line.startswith('#') for line in stream)\ncount";
            }
            case EXPRESSION_COUNTS -> {
                files.put("data/counts.tsv", "gene\tsample_a\tsample_b\nGENE_A\t10\t12\nGENE_B\t5\t7\nGENE_C\t0\t2\n");
                files.put("data/samples.tsv", "sample\tcondition\nsample_a\tcontrol\nsample_b\ttreated\n");
                files.put("scripts/summary.R", """
                        counts <- read.delim('data/counts.tsv', check.names = FALSE)
                        samples <- read.delim('data/samples.tsv', check.names = FALSE)
                        stopifnot(identical(names(counts)[-1], samples$sample))
                        stopifnot(all(vapply(counts[-1], is.numeric, logical(1))))
                        summary <- data.frame(gene = counts$gene, total = rowSums(counts[-1]))
                        dir.create('results', showWarnings = FALSE)
                        write.table(summary, 'results/count_summary.tsv', sep = '\\t', quote = FALSE, row.names = FALSE)
                        print(summary)

                        # This is a count-table summary, not a differential-expression analysis.
                        """);
                analysis = "import csv\nfrom pathlib import Path\nwith Path('data/counts.tsv').open(encoding='utf-8', newline='') as stream:\n    rows = list(csv.DictReader(stream, delimiter='\\t'))\nrows";
            }
            default -> throw new IllegalStateException("Unknown study template");
        }
        var notebook = NotebookDocument.create();
        notebook.insertCell(0, CellType.MARKDOWN, "# " + title + "\n\nTiny demonstration inputs. Select an existing Python interpreter or kernel explicitly before Run.");
        notebook.insertCell(1, CellType.CODE, analysis);
        files.put("analysis.ipynb", notebook.toJson());
        return Collections.unmodifiableMap(files);
    }

    private String instructions() {
        return switch (this) {
            case SEQUENCE_QC -> """
                    Run `python scripts/count_sequences.py` (expected: 3).
                    With Nextflow and Python already available, run `nextflow run main.nf`.
                    The pipeline writes 3 to `results/count.txt`.
                    This example counts FASTA records; it does not assess sequencing quality.
                    """;
            case VARIANT_REVIEW -> """
                    Run `python scripts/count_variants.py` (expected: 2).
                    With Snakemake and Python already available, run `snakemake --cores 1`.
                    The workflow writes 2 to `results/variant_count.txt`.
                    Open data/example.vcf in Preview, Genome or Variant Filter to inspect it.
                    This example does not call or annotate variants.
                    """;
            case EXPRESSION_COUNTS -> """
                    With an existing R environment, run `Rscript scripts/summary.R`.
                    Open data/counts.tsv and data/samples.tsv in Preview.
                    The script validates sample order and numeric columns, then writes totals 22, 12 and 2
                    to `results/count_summary.tsv`. It is a descriptive sum, not differential expression.
                    """;
        };
    }
}
