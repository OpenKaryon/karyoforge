# Supported capabilities and validation boundaries

KaryoForge combines ordinary development, notebooks, local data inspection and
explicit scientific execution on the pinned IntelliJ Community platform. Roles
control recommendations and workflow visibility. They do not install providers,
select a profession, configure a runtime or execute a saved document.

## Capability map

| Capability | Delivered behavior and guide |
| --- | --- |
| Python development | Native PythonCore editing, interpreter/module setup, project creation, virtual environments, requirements/project installation, consoles, terminals, run, pytest/unittest and debugging. See [Python](PYTHON.md). |
| R and Nextflow editing | Optional native R provider; Nextflow grammar and optional official language server, including diagnostics and navigation. See [R](R.md) and [Nextflow](NEXTFLOW.md). |
| Other language integrations | Grammar/editor ownership and explicit external servers for Go, Rust, C/C++, C#, PHP, Makefile, Motorola 68k, Fortran, Haskell, Julia, WDL and CWL. See [language servers](LANGUAGE_SERVERS.md) for per-language prerequisites and limitations. |
| Project setup | Bounded technology assessment, scoped suggestions and explicit native setup with provider/runtime recommendations. See [project setup](PROJECT_SETUP.md). |
| Native execution | Nextflow, Snakemake, Rscript, Jupyter and Shell configurations with native output, exit status, cancellation and saved configuration identity. See [run configurations](RUN_CONFIGURATIONS.md). |
| Environments and containers | Explicit local venv, Conda/Mamba/Micromamba and renv selection; Docker/Podman and Apptainer/Singularity targets with owned process/container cleanup. See [run configurations](RUN_CONFIGURATIONS.md). |
| SSH and Slurm | Shared host profiles, explicit remote execution, logs, scheduler status/history and cancellation of selected owned work. See [remote hosts](REMOTE_HOSTS.md) and [runtime acceptance](REMOTE_TESTING.md). |
| Pipeline graphs | Explicit local DOT inspection with bounded parsing and native graph interactions. See [pipeline graphs](PIPELINE_GRAPHS.md). |
| Notebook documents | Bounded nbformat 4 model, cell editing, shared JSON Save/Undo, saved outputs, paging and malformed-file recovery. See [notebooks](NOTEBOOKS.md). |
| Notebook execution | Explicit local Python/kernel selection, local kernelspecs, authenticated existing Jupyter Servers, ordered execution, input/getpass and supported native interactive widgets. See [notebooks](NOTEBOOKS.md). |
| Record previews | Literal bounded CSV/TSV, FASTA/FASTQ, VCF, GFF/GTF, BED and log records, paging, compressed inputs and text fallback where supported. See [data previews](DATA_PREVIEWS.md). |
| Indexed genomic views | Explicit existing FAI/GZI, TBI/CSI, Tribble IDX, BAI/CSI, CRAI/reference and BCF 2.2 CSI queries with native tracks. See [Genome view](GENOME_VIEW.md). |
| Annotated variants | Local bounded indexed/filter/sort/query workflows, presets, details and explicit output publication with ownership and source-preservation checks. See [annotated variants](ANNOTATED_VARIANTS.md). |
| Study scaffolds | Explicit project creation for supported Nextflow, Snakemake and R studies, preserving input identities and rejecting existing destinations. See [studies](STUDIES.md). |
| Databases | SQLite, PostgreSQL, MySQL/MariaDB, DuckDB and ClickHouse profiles, schema browsing, SQL consoles/results and supported table operations. PostgreSQL can copy a shared SSH host into an independent saved tunnel snapshot. See [databases](DATABASES.md). |
| Presets and retained work | Combinable roles, independent optional modules/languages, application defaults and local project overrides; contextual actions/settings/windows retain management of active work. See [usage preferences](USAGE_MODEL.md). |
| Shared IDE preferences | Reversible editing/import defaults, native run storage/defaults and a context-aware workflow palette. See [editing](EDITING.md), [imports](BUILD_TOOL_IMPORTS.md), [run preferences](RUN_CONFIGURATIONS.md) and [palette](WORKFLOW_PALETTE.md). |
| Distributions | Branded standalone Windows portable/installer builds and a Linux amd64 Debian package with bundled Java and isolated profiles. See [Windows](WINDOWS_DISTRIBUTION.md), [Linux](LINUX_DISTRIBUTION.md) and [branding](BRANDING.md). |

The format-specific guides define supported suffixes, indexes, bounds, mutations
and cancellation behavior. A role cannot extend those contracts. Common file
controls stay available in General editing, Development, Science & data and
ML & AI, including the supported compressed and large-record cases.

## Provider and state boundaries

PythonCore remains a common mandatory provider. R and LSP editor integrations
use their documented optional dependencies; external toolchains, servers and
interpreters require explicit configuration. Hiding an entry does not unload a
provider or remove its upstream Settings pages. Reopen Settings after changing
application choices to refresh the supported dynamic tree.

The web/frontend focus retains the available text/grammar editing. A complete
native JavaScript/TypeScript IDE stack is not bundled or implied by that focus.
Native widget support covers the types described in the notebook guide;
unsupported custom widget frontends keep an explicit fallback. Existing Jupyter
Server access uses the documented token/TLS contract, without browser-based
JupyterHub/SSO login or automatic remote-server provisioning.

Usage preferences do not own SDKs, credentials, database profiles, saved runs or
kernel sessions. Choosing roles or hiding a workflow preserves those stores and
the controls needed for retained work. Application Settings have application
scope even when two projects have different local overrides. Opening data never
persists a module/language selection or runs saved notebook content.

Generic OS preset hints are not imported automatically. Explicit Linux package
provisioning remains administrator-controlled as described in the Linux guide.
Agent CLI/session integrations and official agent-provider entry points are
outside this supported capability set.

## Executed evidence

The current production source/resource set matches the rebuilt artifacts accepted
by the 828-check default native regression and strict pinned-platform plugin verification.
The verifier reports Compatible with the recorded seven scheduled-removal, two
deprecated and six experimental API diagnostics.

Optional runtime checks are separate from that default task. The runtime audit
enumerates 50 gated classes, including dynamically selected container engines,
and records 137 successful methods across their accepted reports. Relevant
source bodies and current applicability/settings changes were checked together;
these counts are not a claim that every external runtime ran in one Gradle task.
Fresh PostgreSQL acceptance includes five JDBC methods and TLS forwarding through
an authenticated OpenSSH listener with hostname/host-key rejection and retry.

Isolated Windows VM evidence covers the named editing/execution features and
data workflows. Recent checks explicitly exercised two simultaneous projects,
common files and notebook execution in every role, retained database/Slurm work,
and large/compressed/indexed viewers in every role. Source hashes and native
query ownership are asserted by those scenarios. The [GUI guide](../uitest/README.md)
defines the individual selectors and isolation contract.

The cache-recovery build also passed native VCF filter/detail/export interactions
on the isolated Windows VM. Abrupt creator/worker termination checks confirm that
explicit opening reclaims old abandoned caches while protecting live or locked
sessions and unrelated files.

Both General editing and Development passed the rebuilt Linux amd64 package's
headless Settings/provider startup checks. The preceding product build's Windows startup measurements contain
three fresh/warm pairs per selected public artifact with identified JVM/PID
metadata and a free-space precondition. See [runtime observations](RUNTIME_BASELINE.md)
for the raw-evidence layout, ranges and instrumentation limits.

One notebook runtime attempt failed during temporary-directory cleanup after its
body assertions; the unchanged targeted rerun passed. That fixture flake remains
recorded and is not claimed fixed. Earlier failed or interrupted attempts remain
diagnostics; acceptance uses their explicitly identified successful methods or
completed replacement reports. Historical reference reports alone are not
public-product acceptance.

## User-owned environment acceptance

| Environment | Established evidence and remaining local acceptance |
| --- | --- |
| Real SSH/HPC accounts | Owned-key loopback fixtures verify transport, trust rejection and lifecycle. A user's identity, host trust, network route and site authentication policy need acceptance with that account. |
| Production Slurm clusters | Owned fixtures submit actual jobs, inspect logs/status and cancel selected work while preserving an independent job. Site accounting retention, resource permissions and scheduler policy require cluster-specific acceptance. |
| Existing Jupyter installations | Authenticated TLS fixtures and supported widgets are exercised. The user's certificates, account permissions, deployment URL and proxy behavior need validation against that deployment. Unsupported login protocols remain outside the documented contract. |
| OS credential stores | Native temporary-entry tests verify key scoping. Persistence, OS unlock and account-specific backend behavior require acceptance in the intended login profile. |
| Container/SIF hosts | Real runtime fixtures cover the documented targets. Host namespace/bind policies and access to user-owned devices or accelerators require acceptance on the target host. |
| Linux graphical desktops | Package installation and headless startup are verified. Desktop integration, graphics/fonts and device behavior require a graphical session on the intended distribution; Windows GUI evidence does not establish those Linux interactions. |
| Installation UI and visual fidelity | Portable IDE interactions and packaged startup have their own evidence. Installer/uninstaller wizard interaction and pixel-level visual comparisons require their separately named acceptance. |

These environment checks do not replace implemented behavior or relax a failed
feature test. They identify conditions that the owned fixtures cannot certify.
