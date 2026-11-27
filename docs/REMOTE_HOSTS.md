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

## Native scientific runs

Choose a shared profile in the **SSH** target of a native Shell, Nextflow,
Snakemake, R or Jupyter run configuration. Configurations keep the profile
ID and an optional remote directory override. Each launch takes a snapshot
of the profile for execution, status and cancellation; editing the saved
profile affects later launches. Removing a selected profile prevents a new
launch instead of selecting another host automatically.

The runner requires prepared files, noninteractive authentication and
trusted host keys on a Linux destination. Its managed process group and
execution receipts support native output, exit status and cancellation.
See [SSH run targets](RUN_CONFIGURATIONS.md#ssh-targets) for path mapping,
environment handling, host requirements and recovery limits.
