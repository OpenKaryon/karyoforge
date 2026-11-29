# Remote hosts

Enable **Remote / HPC** in **Tools > KaryoForge > Presets & Modules**, then
reopen Settings to expose the application **Remote Hosts** page. A project
override controls its own remote workflow; it does not change application-page
visibility. Existing runs and retained job/session management remain available
when the workflow is subsequently hidden.

Open **Settings → Tools → KaryoForge → Remote Hosts** to add, edit or remove
saved OpenSSH profiles. Apply settings to save the changes in the local IDE
profile. A profile stores a name, a host name, numeric address or OpenSSH
alias, the port, an optional user, and an absolute POSIX working directory.
The OpenSSH executable is either the system `ssh` command or a selected
absolute path. Each profile can also store the local paths of an identity
file and a known-hosts file. Saving settings stores the paths and leaves the
contents of those files on disk. Editing profiles makes no network requests.

In a PostgreSQL source, open **Configure SSH → Saved SSH host**, choose a
profile, and press **Copy Host Settings**. The database source stores a copy
of the resulting tunnel settings. Reopen the tunnel form and copy again to
apply changes to the shared profile. The forwarding target and PostgreSQL
TLS identity remain properties of the database source. PostgreSQL requires a
direct SSH host address, explicit SSH user, absolute OpenSSH executable, and
separate identity and known-hosts files.
[PostgreSQL connection details](DATABASES.md#postgresql).

## Remote tools

Open **View → Tool Windows → KaryoForge Remote**, or **Tools → KaryoForge →
Open Remote Tools**. The same command is available in the workflow palette.
Use the **SSH tools** tab for commands and interpreter probes. Opening the
panel, choosing a profile and reloading the saved list are local
operations. A host must be selected explicitly; removing it leaves the
selection empty rather than choosing another destination.

Choose **Saved SSH host** and keep its remote directory or enter an explicit
absolute POSIX override. **Configure hosts** edits the shared settings.
**Reload profiles** retains an override for the same profile ID. Choosing a
different host fills that host's default directory. Files and installed tools
must already exist on the selected host.

**Run SSH** executes **Command and arguments** without an implicit shell.
Quote paths and arguments containing spaces; an empty quoted argument is kept.
Shell punctuation remains literal data. To run a shell program, select the
shell explicitly and provide its **-c** argument.

**Probe Python** uses **Python command** and reports its executable, version
and prefix. **Probe R** uses **R command**, adds **--vanilla**, and reports
the R installation directory and version. Both fields accept an installed
interpreter and its initial options. Probes do not install interpreters,
environments or packages. A probe exceeding thirty seconds requests managed
cancellation; confirming cancellation can take additional time.

The native environment editor applies explicit variables and the remote
inheritance preference to commands and probes. Use its environment dialog
for multiline values. Inheritance uses the remote host's environment, not the
IDE's PATH. Turning it off starts with **PATH=/usr/bin:/bin** plus explicit
variables. The panel and native scientific run editors retain literal line
breaks when environment values or inheritance settings are applied.

One command or probe runs in the panel at a time. Its native console displays
stdout, stderr, the execution receipt and verified exit status. **Stop** and
project close request cancellation of its owned remote group. Hiding the tool
window keeps the command available in its console. Failed confirmation is
reported as unknown remote state. The host prerequisites, identity checks,
receipt recovery and limits around deliberately detached work are described
under [SSH targets](RUN_CONFIGURATIONS.md#ssh-targets).

## Slurm jobs

The Remote window's **Slurm jobs** tab submits explicit batch commands and
displays saved submissions from both this panel and the native scientific run
configurations. Opening the tab and refreshing its table from workspace history
are local operations. No host is selected automatically and no job status or
log request is sent until an action is chosen.

For a new submission, choose **Saved SSH host**, enter its existing remote
directory and **Command and arguments**, and set the job name, optional partition,
time limit, CPUs per task, optional memory and log directory. The native
environment editor preserves explicit variables and the remote inheritance
preference. **Submit Slurm** starts one batch job and attaches its output to the
panel's console. Quote arguments containing spaces; empty quoted arguments and
shell punctuation remain literal. Host prerequisites, resource syntax, remote
path handling and limits are described under [Slurm targets](RUN_CONFIGURATIONS.md#slurm-targets).

The table shows job ID, original host, job name, last recorded state, exit status
and submission token. It also includes interrupted submissions without an
acknowledged job ID. Selecting a row enables these explicit actions:

- **Refresh selected job** recovers its original server receipt when needed and
  requests scheduler status. It never submits a replacement job.
- **Cancel selected job** verifies the saved scheduler ownership before requesting
  cancellation. A request is shown separately from a confirmed final state;
  refresh again to obtain confirmation if no console monitor is active.
- **Read stdout / stderr** prints the last 200 lines of each recorded log in the
  native console. Each response is capped at 2 MiB with a visible truncation
  warning; the complete remote files remain available.

History actions always use the selected receipt's original host and log paths.
Changing the submission host or editing/removing a shared profile does not
redirect an existing job. Sorting or local table updates preserve selection by
submission token. Workspace history is restored without reconnecting.

**Stop console run** requests cancellation of this panel's active batch. Project
close also requests owned cancellation; hiding the tool window keeps its console
monitor active. Only one console batch runs in this tab at a time, and history
requests are serialized. Unreachable hosts, missing receipts and unverified final
records produce an explicit error or unknown state. Trust the project before
submitting or contacting a saved host.

## Native scientific runs

Choose a shared profile in the **SSH** or **Slurm** target of a native Shell, Nextflow,
Snakemake, R or Jupyter run configuration. Configurations keep the profile
ID and an optional remote directory override. Each launch takes a snapshot
of the profile for execution, status and cancellation; editing the saved
profile affects later launches. Removing a selected profile prevents a new
launch instead of selecting another host automatically.

The runner requires prepared files, noninteractive authentication and
trusted host keys on a Linux destination. Its managed process group and
execution receipts support native output, exit status and cancellation.
See [SSH run targets](RUN_CONFIGURATIONS.md#ssh-targets) for path mapping,
environment handling, host requirements and recovery limits. The [Slurm target](RUN_CONFIGURATIONS.md#slurm-targets) also provides scheduler resources, persisted submission receipts and owned job cancellation.

See [Local remote acceptance runtime](REMOTE_TESTING.md) for the owned Docker fixture and Make commands.
