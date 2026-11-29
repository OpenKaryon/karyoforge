# KaryoForge

KaryoForge is an OpenKaryon project for a local-first development, science/data
and machine-learning workbench based on IntelliJ IDEA Community.

## Available in this repository

This source snapshot provides native Python editing, run/test/debug support,
native R editing through an optional R Language plugin, native Nextflow editing,
Fortran, Haskell, Julia, WDL, CWL, and Motorola 68k syntax highlighting, optional language servers for
Nextflow, Go, Rust, C/C++, C#, PHP, Makefile, Fortran, Haskell, Julia, WDL, CWL, and Motorola 68k,
native Python project creation, existing/created local environments,
requirements and standard project installation, module consoles and terminals,
explicit module interpreter setup, notebook creation/cell editing with shared
JSON Save/Undo, explicit local Python kernels, ordered execution, input/getpass
and bounded passive rich-output previews, reversible spell-checking preferences,
bounded local CSV/TSV, FASTA, FASTQ, VCF, GFF/GTF, BED and log previews,
explicit project assessment/setup and Nextflow/Snakemake/R study scaffolds, SQLite browsing, typed
queries and explicit transactions, direct local PostgreSQL access, a pinned
IntelliJ plugin foundation and local validation tools. The plugin identity is
`org.openkaryon.karyoforge`. The reference implementation is supplied separately
when running its audit.

- [Architecture and package ownership](docs/ARCHITECTURE.md)
- [Windows distribution and installer](docs/WINDOWS_DISTRIBUTION.md)
- [Debian package and Linux launcher](docs/LINUX_DISTRIBUTION.md)
- [Product branding](docs/BRANDING.md)
- [Python development](docs/PYTHON.md)
- [R editing](docs/R.md)
- [Nextflow editing](docs/NEXTFLOW.md)
- [Language servers](docs/LANGUAGE_SERVERS.md)
- [Jupyter notebook files](docs/NOTEBOOKS.md)
- [Local data previews](docs/DATA_PREVIEWS.md)
- [Databases](docs/DATABASES.md)
- [Presets, modules and local preferences](docs/USAGE_MODEL.md)
- [Project setup and recommendations](docs/PROJECT_SETUP.md)
- [Study scaffolds](docs/STUDIES.md)
- [Pipeline graphs](docs/PIPELINE_GRAPHS.md)
- [Workflow palette](docs/WORKFLOW_PALETTE.md)
- [Editing preferences](docs/EDITING.md)
- [Run configuration preferences](docs/RUN_CONFIGURATIONS.md)
- [Gradle and Maven imports](docs/BUILD_TOOL_IMPORTS.md)
- [Build and validation commands](docs/DEVELOPMENT.md)
- [Executed local validation](docs/VALIDATION.md)
- [Reference interface and dependency audit](docs/REFERENCE_AUDIT.md)
- [Runtime baseline evidence and measurement protocol](docs/RUNTIME_BASELINE.md)
- [Generated reference inventory](docs/audit/reference-inventory.json)
- [Contribution conventions](CONTRIBUTING.md)

## Local commands

Python 3.10 or newer and GNU Make run the source checks without third-party
Python dependencies. Install JDK 21 and set `JAVA_HOME` to build the plugin.
The checked-in verified Gradle wrapper obtains the pinned build tool itself.

```sh
make help
make check
make build
make test-ide
make verify
make audit-reference-check REFERENCE_DIR="/path/to/reference-ide"
```

`make lint`, `make test` and `make audit` also run independently. On systems
without Make, use `python tools/tasks.py help` and the equivalent task name.
Set `PYTHON` to select another Python executable.

`make build` creates the plugin ZIP under `build/distributions`; `make run`
opens a separate development IDE profile with KaryoForge application branding.
`make branding` builds its resource overlay; `make test-branding` checks native
metadata, splash resources and SVG scaling without opening a window. The first build downloads Gradle,
the pinned IntelliJ Community distribution, PythonCore, R Language, LSP4IJ and verification/test dependencies.
Later builds reuse their caches. On Windows x64, `make package-windows` builds
a standalone IDE installer with bundled Java/PythonCore; `make zip-windows`
creates a portable application ZIP. See the Windows distribution guide for
output paths and separate user profiles. On Debian-based amd64 systems,
`make package-linux` produces the standalone Debian package and
`make verify-dist-linux` checks its packaged launcher.

Notebook acceptance has separate explicit commands on Windows x64:

```sh
make notebook-runtime PYTHON_EXECUTABLE="C:/path/to/base-python-3.14.exe"
make test-notebook PYTHON_EXECUTABLE="C:/path/printed/by/notebook-runtime/python.exe"
make gui-bundle
```

The runtime target creates an owned virtual environment from SHA-256-locked
offline wheels. It installs no packages into the supplied base Python. The GUI
suite runs only on an explicitly configured Windows VM; see its acceptance guide.
Notebook files themselves never install packages or start Python on opening.

All project-owned packages use `org.openkaryon.karyoforge`. Reference audit
identifiers are explicitly projected into that namespace; their fingerprints
still describe original reference bytes. See the audit's technical contract.

The project uses [Apache-2.0](LICENSE). See [NOTICE](NOTICE) for attribution.
