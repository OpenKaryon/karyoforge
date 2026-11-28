# Remote hosts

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
Opening the panel, choosing a profile and reloading the saved list are local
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
