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
