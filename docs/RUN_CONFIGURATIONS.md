# Run configuration preferences

Both preferences are enabled by default. Find them in **Settings → Tools →
KaryoForge → Run Configurations**. Apply saves changes for this IDE profile.

## Store new saved run configurations in project files

New permanent configurations managed by the IDE use its native project storage
in `.run/<name>-<unique-id>.run.xml`. A temporary configuration starts in local
workspace storage. Choosing **Save Configuration** while the preference is
enabled stores it in a project file if it was created with the preference
enabled.

Existing configurations keep their location. An explicit project storage
location takes precedence, and later changes in **Run → Edit Configurations**
are respected. Turning off the preference affects future saves. Configurations
created while it was off keep their location when the preference is enabled
again.

The IDE writes the XML when it saves the project. Review the files before adding
them to version control because run settings can contain local paths and
environment variables.

## Keep up to 25 temporary run configurations

The limit applies across the IDE profile. When a project opens or the
preference is applied, KaryoForge raises the platform default of 5 to 25.
An existing custom limit is kept. Turning the preference off restores the
previous limit if its value is still 25. Later manual values are kept.

Saving a temporary configuration makes it permanent and keeps it outside the
temporary limit.


## Shell pipelines

Choose **KaryoForge Shell pipeline** in **Run → Edit Configurations** to run a
local script or an executable with explicit arguments in a trusted project.
Defaults use `bash`, `pipeline.sh`, and the project directory. Choose an
installed executable appropriate for the script. Quote paths and arguments
that contain spaces.

**Executable and options** supplies the program and its initial options.
The IDE adds the optional **Script** and then **Arguments** as individual
process arguments. A relative script path resolves against **Working
directory**. With no script, supply explicit options or arguments.

Use the native environment dialog to edit multiline values; line breaks are
retained when values or inheritance preferences are applied.

**Environment variables** controls explicit values and inheritance from
the IDE. Output and exit status appear in the native **Run** tool window.
**Stop** terminates the pipeline process and its child processes. A saved
pipeline uses the same project or workspace storage as other native configurations.

## Nextflow workflows

Choose **KaryoForge Nextflow** in **Run → Edit Configurations** to run a local
workflow from a trusted project. The default launcher is **nextflow**, the
workflow script is **main.nf**, and the working directory is the project
directory. Set **Executable and options** to the installed launcher and any
global options if needed. The IDE adds **run**, the resolved workflow script
path, and the supplied **Arguments** as individual process arguments.

Relative workflow paths resolve against **Working directory**. Quote launcher
paths and arguments that contain spaces. The selected launcher needs access
to the working directory and workflow file. On Windows, use a launcher that
forwards the project paths to a POSIX runtime such as WSL.

The native **Run** tool window displays logs and exit status. **Stop** ends
the local launcher process and its directly managed child processes. The
configuration uses the standard project or workspace run configuration storage.

## Snakemake workflows

Choose **KaryoForge Snakemake** in **Run → Edit Configurations** to run a local
workflow from a trusted project. Defaults use **snakemake**, **Snakefile**,
the project working directory, and **--cores 1**. Choose an installed launcher
in **Executable and options** and adjust the core count in **Arguments**.

The IDE passes **--snakefile**, the resolved **Workflow script**, and
**Arguments** as separate process arguments. Relative workflow paths resolve
against **Working directory**. Quote launcher paths and arguments containing
spaces. **Environment variables** controls explicit values and inheritance.

Output and exit status appear in the native **Run** tool window. **Stop**
terminates the local launcher process and its directly managed child processes.
Saved configurations use the standard project or workspace storage.

## R scripts

Choose **KaryoForge R script** in **Run → Edit Configurations** to run a local
script from a trusted project. Defaults use **Rscript**, **main.R**, and the
project working directory. Select an installed Rscript executable in
**Executable and options**. Put interpreter options such as **--vanilla**
in that field and script arguments in **Arguments**.

The IDE resolves the **R script** path against **Working directory** and
passes it to Rscript before the script arguments. Quote paths and arguments
that contain spaces. **Environment variables** controls explicit values and
inheritance from the IDE.

The native **Run** tool window displays output, errors, and exit status.
**Stop** terminates the local process and its directly managed children.
Configurations use the standard project or workspace run configuration
storage.

## JupyterLab servers

Choose **KaryoForge Jupyter** in **Run → Edit Configurations** to start an
installed JupyterLab server for a trusted project. Defaults use **jupyter**
and port **8888**. Select the installed launcher in **Executable and options**.
The IDE adds **lab**, disables automatic browser opening, binds to
**127.0.0.1**, selects the configured port without retries, and serves the
selected **Working directory**. An optional notebook path resolves against
that directory.

**Port** accepts values from 1 to 65535. **Arguments** supplies additional
JupyterLab or Jupyter Server options, and **Environment variables** controls
explicit values and inheritance. Jupyter's authentication settings apply.
The native **Run** console displays the server URL, logs, and exit status.
**Stop** terminates the local launcher and its directly managed child processes.

To use the running server with native notebook editing, select an existing
Jupyter Server connection in the notebook controls and supply its URL and
credentials. Saved launch configurations use standard project or workspace
storage.

## Conda, Mamba, and Micromamba environments

The native Shell, Nextflow, Snakemake, R, and Jupyter configurations support
an existing Conda-family environment. Select its manager in **Run environment**,
enter the existing **Environment prefix**, and provide the installed manager
and its initial options in **Manager command**. The prefix must contain
**conda-meta**. Relative prefixes resolve against **Working directory** and
project path macros are expanded.

The IDE invokes the manager with **run --prefix**, followed by the configured
tool and its arguments. Conda also receives **--no-capture-output** so its
output appears in the Run console. The selected manager activates the
environment for that invocation. Explicit environment variables and parent
environment inheritance are passed to the manager.

**Local** runs the configured executable directly. Existing configurations
default to Local when they contain no environment selection. Switching back
to Local retains the manager and prefix fields for later use. The IDE uses
the selected existing environment without creating or modifying it.
Restrictions imposed by the installed manager still apply, including
restrictions on environment names and paths.

## R renv projects

In a **KaryoForge R script** configuration, choose **R renv project** in
**Run environment**. Set **Environment prefix** to an existing project
directory containing **renv.lock**. A relative project directory resolves
against **Working directory**. Install renv into a library visible to the
selected Rscript before using this mode.

The runner adds **--vanilla** and loads the selected project through the
installed **renv::load(project=...)** function before sourcing the script
with **chdir=FALSE**. Script arguments are passed after the expression.
Project and script paths are escaped as R string literals. Loading a project
can initialize its library and cache according to renv settings.

**Manager command** is disabled for this mode. The selected project and
mode are saved with the native run configuration.

## Python virtual environments

Choose **Python venv** in **Run environment** to use an existing environment
in a native Shell, Nextflow, Snakemake, R, or Jupyter configuration. Set
**Environment prefix** to the directory containing **pyvenv.cfg** and a
**Scripts** or **bin** directory. Relative paths resolve against the working
directory. **Manager command** is disabled for this mode.

The runner sets **VIRTUAL_ENV** and prepends the environment's executable
directory to **PATH**. Explicit PATH values and the parent-environment
inheritance preference are respected. Python executable names such as
**python**, **python3**, and **python3.14** select the environment's Python.
Other relative launcher names use an installed executable in that environment
when available.

Snakemake and Jupyter require their named launcher to exist inside the
selected environment. An explicit Python module command can also use tools
installed in that environment. Output, stopping, and exit status use the
native Run console.

## Find existing environments

In a trusted project's native run editor, **Find existing environments**
reads the selected **Working directory** in the background. Project path
macros and relative working directories use the same resolution as execution.
The scan recognizes **pyvenv.cfg**, **conda-meta**, and **renv.lock**, with
renv results offered only for R script configurations.

Project traversal has a depth limit of three and stops after 1024 visited
directories. It skips generated build, package, Git, and renv library
directories, and does not traverse directory links below the selected root. Deeper environments remain
selectable by entering their paths manually.

With **Conda**, **Mamba**, or **Micromamba** selected, discovery also runs
the chosen **Manager command** with **env list --json**. Explicit variables
and the parent-environment inheritance preference apply to that query.
Installed prefixes from its **envs** array are combined with project results;
duplicate entries are removed. The query has a ten-second timeout and can be
cancelled. Closing the editor cancels its active query. A failed manager
query leaves readable project results available.

The results chooser requires an explicit selection. Closing it retains the
current mode and prefix. Choosing a result fills the editor; normal
**Apply**, **OK**, or **Run** stores the configuration. Discovery does not
create, install, activate, or automatically choose an environment.

## Docker and Podman targets

The native Shell, Nextflow, Snakemake, R, and Jupyter configurations can use
a Linux container. Choose **Docker** or **Podman** in **Run target**, enter
the installed host CLI and optional context arguments in **Container runtime
command**, and select an **Existing image**. The IDE does not install a
runtime or pull an image: each launch uses **run --pull=never --rm --init**.
Projects must be trusted before execution.

The selected host **Working directory** is mounted read/write at
**/workspace**, which becomes the container working directory. Relative
script and environment paths resolve under that mount. Absolute host paths
inside the selected directory map to the corresponding container path.
Absolute POSIX paths can refer to tools, scripts, or environments already
in the image. Other host paths outside the mount and mount paths containing
commas are rejected. The runner replaces the image ENTRYPOINT with the
configured executable.

Tools, Python venvs, Conda-family prefixes, and renv installations must be
compatible with Linux and already available in the selected image or mount.
The configured environment manager runs inside the container. Venv mode uses
its **bin/python** for Python commands and prepends its executable directory
through a fixed wrapper whose user-supplied values remain literal arguments.
Environment discovery is available only for Local targets.

Explicit environment variables are passed by name through the host CLI.
The parent-environment preference controls inheritance by that CLI; it does
not forward the entire host environment into the container. Image defaults
remain in effect for other container variables. Jupyter listens on all
interfaces inside the container and publishes only the configured port on
the engine host's loopback interface. Notebook server authentication still
applies.

Output and exit status use the native Run console. Each launch owns a unique
container name and ownership label. **Stop** checks that label, stops the
owned container, and terminates its CLI. CLI exit also triggers bounded
cleanup retries for creation races. Cleanup checks the label before removal
and confirms absence; failures are reported in the console. Other containers
are retained.

## Apptainer and Singularity targets

All five native scientific configurations also support **Apptainer** and
**Singularity**. Choose the installed runtime command and an existing local
SIF in **Existing image or local SIF**. Download or build images separately;
image download URIs and running instances are not accepted.

The runner uses **exec --no-eval**, binds the selected directory at
**/workspace**, and runs the configured executable with literal arguments.
Explicit variables use the runtime's **--env** option with a CSV record
that preserves commas, quotes, equals signs and newlines.
Disabling parent-environment inheritance also adds **--cleanenv**.
Image-defined environment defaults still apply.

On native Linux, leave **Linux working directory (WSL bridge)** empty to
use the selected working directory directly. With an explicit bridge such
as **wsl --distribution Science --exec apptainer**, enter its absolute Linux
mapping, for example **/mnt/d/project**. The IDE does not infer or create
that mapping, install WSL, or synchronize files. Bind paths containing
colons or commas are rejected. A project-relative SIF must already exist
under the local working directory and maps under the Linux directory;
otherwise enter the SIF's existing absolute Linux path.

Script and environment paths use the same **/workspace** mapping and
Linux-image tool requirements as Docker/Podman. Jupyter listens on
loopback for these targets; no OCI port publishing is added.
Output and exit status use the native Run console. **Stop** terminates the
owned launcher process tree. A custom bridge may keep work outside that
tree; this target does not manage persistent instances or provide a
remote-session cancellation guarantee.

See the official [Apptainer exec documentation](https://apptainer.org/docs/user/latest/cli/apptainer_exec.html)
and [SingularityCE exec documentation](https://docs.sylabs.io/guides/latest/user-guide/cli/singularity_exec.html).

## SSH targets

The native Shell, Nextflow, Snakemake, R, and Jupyter configurations can run
on a saved [SSH host](REMOTE_HOSTS.md). Select **SSH** in **Run target**,
choose **Saved SSH host**, and optionally override **Remote working directory
(profile default if empty)**. **Edit SSH hosts** opens the shared profile
settings. Applying the run editor saves the profile ID and directory; it
does not connect.

**Working directory** remains the local project path anchor. Relative script
and environment paths map below the selected remote directory. Absolute
local paths inside the anchor map to the same relative location on the host;
absolute POSIX paths can refer to existing remote files. Local paths outside
the anchor and relative paths escaping it are rejected. The remote directory
must already exist and allow creation of execution receipts. Prepare scripts,
tools, images and environments on the host separately: this target does not
upload files, install tools, or synchronize projects. Environment discovery
is available only for Local targets.

The selected OpenSSH client uses noninteractive batch mode, strict host-key
checking, and no shared control connection. Configure trusted host keys and
key or agent authentication before running. An explicit identity restricts
offered identities to the configured file and matching agent keys. No password
or host-key acceptance prompt is opened by the runner. Remote commands and
explicit variable values are delivered through standard input as quoted shell
data rather than embedded in the local client command line.

Environment inheritance refers to the remote login environment. Turning it
off starts the remote tool with a minimal **PATH=/usr/bin:/bin** plus the
explicit variables. The Windows or Linux IDE environment is not copied to
the remote command. Existing Linux venv, Conda-family and renv selections
are applied on the host; their interpreters and managers must be installed
there. Jupyter binds to remote loopback. Arrange a separate SSH tunnel and
an authenticated notebook connection if access from the IDE is needed.

Output, errors and the verified remote exit status appear in the native
**Run** console. Each launch snapshots its host profile: later profile edits
do not redirect its status or cancellation requests. The console identifies
the execution and its **.karyoforge-runs/ssh-<id>** receipt directory.
A remote command that exits with code 255 is distinguished from an SSH
transport failure by verifying its exit receipt through a second connection.

**Stop**, console detach and project close request cancellation of the
owned remote process group through a separate SSH connection, then close
the owned local client. The remote Linux host needs **/bin/sh**, **setsid**,
**/usr/bin/env**, **/bin/kill**, the usual shell file utilities and readable
**/proc** process identity data. Cancellation validates the receipt owner,
boot ID, process start time, group/session and execution marker before
signalling; a resistant group is escalated from TERM to KILL. A writable
receipt directory and reachable host are required for confirmation.

If the host becomes unreachable or a receipt identity cannot be verified,
the console reports unknown remote state and retains the receipt location
for manual recovery. Closing the local client alone does not prove remote
cancellation. Programs that deliberately start a separate session, submit
scheduler jobs, or delegate work to another service are outside the owned
process group. Completed receipts remain on the host; remove them separately
after checking that the execution has ended.


## Slurm targets

The native Shell, Nextflow, Snakemake, R, and Jupyter configurations support
**Slurm** in **Run target**. Select a saved SSH host and an existing remote
working directory as for [SSH targets](#ssh-targets). The editor also saves
**Slurm job name**, optional **Partition**, **Time limit**, **CPUs per task**, optional
**Memory**, and **Remote log directory**. Applying or reopening a configuration
does not connect or submit work.

The default request is one CPU for thirty minutes. An empty partition uses
the scheduler default; empty memory leaves memory selection to the scheduler.
Time uses Slurm's numeric day/hour/minute/second form, and memory accepts a
numeric size with an optional K, M, G, T, or P suffix. The log
directory is an absolute remote POSIX path or a path relative to the remote
working directory; its default is **.karyoforge-slurm**. It is created before
submission. Literal percent characters in log paths are escaped for Slurm.

Run submits a single batch job through **sbatch --parsable**. The batch script
and explicit variables travel over SSH standard input; arguments retain their
literal values. Relative script and environment paths, remote environment
inheritance, installed tool requirements and explicit project synchronization
have the same meaning as for SSH. The target does not upload files, request
interactive allocations, submit job arrays or expose arbitrary scheduler flags.
Jupyter binds to remote loopback; access requires separately arranged forwarding.

The native Run console follows the scheduler job rather than the short-lived
SSH submission client. It shows scheduler state, separate stdout/stderr and
the verified final command exit status. It queries **squeue**, then **sacct**
and the controller's retained job record when accounting is unavailable.
Disappeared or ambiguous records and final records without a verified exit
status remain unknown rather than reporting success.

Each submission has a unique ownership comment and a server receipt under
**.karyoforge-runs/slurm-<id>**. The project workspace retains the original host
profile, working directory, log paths and submission identity. Later host
profile edits do not redirect status, log or cancellation requests. A lost
submission acknowledgement is recovered from the original server receipt;
recovery never submits a replacement job. Loading workspace history makes
no connection and does not resume monitoring automatically.

**Stop**, console detach and project close request cancellation through a
separate SSH connection. A cancellation marker covers the interval while
**sbatch** is still running. Cancellation checks the scheduler's dedicated
job ID and ownership comment before sending **scancel**; matching text in a
job name does not establish ownership. A sent request alone does not prove
cancellation. If the host or controller is unreachable, the console retains
the receipt and reports that the job may still be running.

Live log reads retain independent byte offsets and UTF-8 character fragments.
Each SSH response is bounded to 2 MiB; bursts beyond that limit produce an
explicit console warning. Complete files remain at the recorded remote log
paths. Receipts, logs and workspace history are retained after completion;
remove remote files separately after verifying that the job has ended.
