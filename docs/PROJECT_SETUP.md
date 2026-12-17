# Project setup and recommendations

Choose **Tools > KaryoForge > Set Up Project...**, or use the workflow palette.
The IDE inspects file names and existing settings, then presents explicit choices.
Opening this command also checks discovered local Python interpreters for their
version and the availability of `ipykernel` and `jupyter_client`. It installs no
tools or packages. No pipelines or notebook cells are started by assessment.

**Apply Selected** configures only checked items. **Close** discards the draft,
including an edited startup-offer checkbox. A missing runtime or language server
does not prevent opening supported files or using existing syntax support.

## Detected technologies

The scan recognizes Python, Jupyter, R, Nextflow, Snakemake, WDL, CWL, Fortran,
Haskell, Julia, Go, Rust, C/C++, C#, PHP, Makefile and Motorola 68k projects.
Evidence comes from language-owned file suffixes and markers such as
`pyproject.toml`, `DESCRIPTION`, `renv.lock`, `nextflow.config`, `Snakefile`,
`fpm.toml`, `stack.yaml`, `Project.toml`, `go.mod`, `Cargo.toml`, `CMakeLists.txt`,
`App.csproj` and `composer.json`. Each section shows a count and up to three
example paths as literal text. File contents are not read or executed for detection.

The breadth-first scan defaults to depth 6, 4,000 directory entries and 10 seconds
of cooperative scanning. Known version-control, environment, dependency, build
and generated directories are excluded. Symbolic links, escaped paths and
directory cycles are skipped. Cancellation is checked throughout the scan.
If a limit is reached, the dialog states that evidence is partial.

## Interpreter and server choices

The editable field contains only the executable path. The line below shows
the discovery source, detected Python version and kernel package check when
available. Editing a path does not run it. An unrecognized value is marked
as unchecked. Module rows show the existing SDK name and inheritance, even
when the previous interpreter is unavailable. Use **Select all** or **Clear
selection** to change the draft for several eligible modules at once.

Python candidates include marked `.venv`, `venv`, `env` and `.env` directories
under project/module roots, local registered SDKs and PATH. Existing Conda prefixes
are recognized by `conda-meta`; their Python executable can be at the prefix root
on Windows. Invocation paths are retained so a virtual environment is not collapsed
to its base interpreter. Explicit discovery also reads the Windows `py -0p` list;
Microsoft Store app-execution aliases are ignored.

Each explicit launcher/interpreter probe has an eight-second deadline,
cancellation and a 65,536-character combined-output limit. Timeout, cancellation
and output overflow terminate that owned process. Terminal escape sequences do
not bypass raw-output accounting. Several candidates may be probed in one
assessment. Passive startup assessment uses process-free discovery instead.

Choose an interpreter and the modules to configure. Batch setup skips modules
with ready Python interpreters or a different SDK, including inherited JDKs
and JDK references that cannot be resolved on this machine. A missing Python
environment can still be replaced. To deliberately change a single module's
SDK, use **Choose Python Interpreter**.

Applying uses PythonCore's SDK initialization and reuses a registered
SDK for the same invocation path. Changes to SDK selection, inheritance or the
name of an unresolved SDK invalidate an older draft. If a virtual environment
moves, reopen setup and select a working interpreter at the new location.
See [Python development](PYTHON.md) for the existing
module interpreter, environment and editor workflows.

Go, Rust, C/C++, C#, Fortran, Haskell, Julia, WDL and CWL can offer known installed
server executables. Discovery uses PATH and conventional installation directories;
it does not launch language servers. A previously chosen disabled executable
comes first, retaining its arguments. Advanced profile fields and unselected
profiles are preserved. PHP, Makefile and Motorola 68k retain manual server
guidance when no configured executable exists.

Nextflow setup selects an existing Java runtime and language-server JAR. Language
server choices affect application settings and use the existing native lifecycle;
applying may start or restart a server for already open matching files in trusted
projects. An older profile or Nextflow draft cannot overwrite newer settings.
LSP4IJ is optional: without it, core assessment/Python setup remain available and
server sections point to Plugins. See [language servers](LANGUAGE_SERVERS.md) and
[Nextflow](NEXTFLOW.md) for the underlying integrations.

R reports existing `Rscript` locations and the optional R Language editor plugin.
Snakemake reports whether SnakeCharm is actually loaded. Notebook guidance keeps
kernel selection in the notebook toolbar. These informational sections install
or configure nothing automatically.

## Run configuration recommendations

Existing root markers and existing tools are both required:

| Evidence | Available tool | Proposed command |
| --- | --- | --- |
| `stack.yaml` | `stack` | `stack run` |
| `cabal.project` or a root `*.cabal` file | `cabal` | `cabal run` |
| `fpm.toml` | `fpm` | `fpm run` |
| `main.jl`, otherwise `run.jl` | `julia` | `julia --project=. main.jl` or `run.jl` |

Checked recommendations create native Shell pipeline configurations in the
project directory without running them. Existing same-name configurations are
preserved. New configurations use the native template and existing storage/default
preferences, and the last newly created configuration is selected. Review the
environment and target in Run Configurations before execution. See
[run configuration preferences](RUN_CONFIGURATIONS.md).

## Startup offers and persistence

Automatic recommendations wait until preset onboarding is completed or dismissed.
They follow explicit language focuses and the optional Bioinformatics module;
General editing with no language focus produces no unrelated tool suggestions.
Each detected technology is filtered independently. Existing global/project
Don't Ask choices remain effective. See [presets and local preferences](USAGE_MODEL.md).

By default, opening a project can offer a nonmodal **Set Up Project...**
notification when Python needs setup, an installed server can be enabled or a
new run recommendation is available. The startup check reads names, filesystem
metadata and existing IDE state. It launches no interpreter probes, installs
nothing and applies no choices.

**Don't Ask for This Project** persists a workspace dismissal. The global
**Offer project setup when opening projects** preference is available in the
dialog and **Settings > Tools > KaryoForge > Project Setup**. It is saved only
with Apply. Explicit **Set Up Project...** remains available when offers are
disabled or every detected technology is already configured.

Newer assessment requests supersede older work. Cancellation, a closed project
or a replaced request cannot open a late dialog or publish an obsolete offer.
All selected paths and native settings are validated before changes; Python SDK
preparation is followed by another check before adopting selected configurations.
