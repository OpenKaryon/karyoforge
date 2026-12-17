# Databases

Open **KaryoForge Databases** in a project and choose **Add SQLite Source**.
Name the source and select an existing SQLite file and a trusted local Xerial
SQLite JDBC JAR. Saving stores the name and paths in application settings.
**Connect** opens a working session and loads the driver. Use **Test Connection**
to open and close a temporary session for the selected profile. It leaves the
project's active connections and catalogs in place. A JDBC driver runs executable
code in the IDE process. Use a trusted artifact and verify its checksum before
connecting. Supply the driver JAR from your own local files.
Select another profile to connect while existing sessions stay open. Each
connected source keeps its own results, cursor, row drafts, transaction and
Stop control. A query running on one source leaves the other sources available.
The project remembers the last selected profile.

Server profiles can save their password with **Remember password in PasswordSafe**
when connecting. This choice starts unchecked. Leave the field blank to reuse
a remembered password. The entry belongs to the profile and its destination,
including the selected driver, TLS trust file and SSH configuration. Renaming
a profile keeps that entry. Changing the destination or removing the profile
clears its prior entry. Database settings contain no passwords.

When moving a profile, keep the application settings and the project's SQL
file bindings together. Review local paths and enter credentials again on the
new machine. If two saved entries share an ID, neither is available to editors.
The conflicting entries stay in the settings file for recovery. Back up
`karyoforge-databases.xml` with the IDE closed and restore a known good copy,
or create fresh profiles and explicitly rebind the affected SQL files.

SQLite opens an existing file read-only by default and verifies the
connection's query-only setting. Select a table or view and choose **Show
Rows**, or enter a SELECT or WITH query. **Run SQL** and Ctrl+Enter run one
statement, using the selection or the statement at the caret. The connection
also enforces read-only access for WITH statements.

To write to an existing SQLite file, enable **Allow writes** in its source
settings before connecting. Run SQL changes and finish with **Commit** or
**Rollback**. Disconnect rolls back pending writes. The console controls
transaction boundaries and connection settings, so use the buttons for
transaction control and **Refresh Schema** after schema changes.

Use named `:name` or positional `?` parameters in one statement. The SQL
Parameters dialog binds text, integers, decimals, booleans, ISO dates, times,
timestamps, hexadecimal BLOBs and explicit NULL values. Repeated names share
a value. Literal and comment text is left intact. Cancelling the dialog leaves the existing result
and database session untouched.

**Next Result Page** continues the active cursor. **Query Limits** sets
the page size, total rows, detached bytes, cell characters, columns,
catalog size and timeouts for the next connection. Defaults are 200 rows per page,
10,000 total rows, 8 MiB of detached values, 256 columns, 16,384 characters
per cell and 2,000 catalog objects. Large text and BLOB cells show clipped previews.
NULL is distinct from empty text, BLOBs appear as hexadecimal, and SQLite
integers retain their full precision. The catalog groups tables and views by schema. **Filter tables** narrows the loaded catalog. Expand an
object to load its columns, or choose **Inspect** for declared column types,
null constraints, primary-key order and hidden/generated columns in **Structure**.
PostgreSQL, MySQL, MariaDB and ClickHouse show row estimates when their catalogs
already have them. Browsing uses those statistics without counting table rows.
The **DDL** tab shows up to 65,536 characters of that object's stored CREATE
statement. An active query, table operation or page request can be cancelled
with **Stop**, or is cancelled at its configured query deadline, 30 seconds by
default. Network connection and OpenSSH handshake timeouts default to 15 seconds.
ClickHouse also verifies the server budget against the configured query timeout.
The owning session retains its resources while a driver is still cancelling.
Between pages, **Stop** closes the retained cursor while keeping fetched rows
and the current transaction. **Disconnect** releases the cursor, connection
and driver lease. If cleanup is still pending, the project retains the
session owner and offers **Retry Driver Cleanup** for that source. The retry
works on retired connections and temporary connection tests.

## SQL editor

In the editor toolbar, check the selected profile, access mode and destination
before choosing **Run statement** or **Explain**. Both use the selection or
the statement at the caret. Hover over a shortened destination for the full
address or local path. Profiles sharing a name include a short identifier in
the picker. Opening the picker does not make a connection.

**Open SQL Console** opens a native editor tab bound to its data source.
Choose a saved **Data Source** above the editor to switch the console without
changing its SQL text. The switch clears the console's previous results and
ends its paging on that source. Other consoles and their sessions stay open.
Use **Connect** in Databases if the new source is disconnected. Completion
and execution use the new source's catalog and connection.
Use **Run SQL Selection / Current Statement** in the console or in a
project's `.sql` file, or press Ctrl+Enter. A console uses its selected source
even when you browse a different source in the tool window.
For a regular SQL file, choose **Data Source** above that file's editor.
The workspace remembers the profile ID for each local file. Choosing another
profile in Databases does not redirect the file. Clearing the choice or
removing the profile prevents Run and Explain until you select a valid source.
The selector does not connect automatically. After editing a connected
profile, disconnect and reconnect before running from the editor.

Run, Stop, parameters and result pages share the selected profile's connection.
Each editor keeps its fetched results. Selecting that editor
restores its results in the Databases window. Only the editor that owns the
current cursor can fetch another page. Running another statement closes the
previous cursor and keeps the previous editor's fetched rows available.
**SQL History** shows the last 20 submitted statements for this result tab,
up to 1 MiB of UTF-8 SQL text in memory. An oversized statement is omitted.
The text includes literals typed into SQL. Values supplied in the parameters
dialog, driver errors and result rows are excluded. **Clear History** also
discards pending entries. A failed query leaves the last fetched rows visible.
Closing the editor or disconnecting releases the history.

Select a cell and use **View Value** to inspect its loaded text, type and
truncation status. This follows the visible sort and filter order. It never
fetches more bytes, changes a draft or advances the cursor.

The editor highlights SQL tokens and completes keywords.
After opening or refreshing a connection's catalog, SQL completion can
suggest its tables and views. **Inspect** or **Open Table** loads column
names that the editor can complete for a simple SELECT, including a
qualified relation or alias. **Go to Declaration** opens a read-only
description of an unambiguous loaded object. Completion and navigation
use that detached catalog and issue no queries. Complex scopes
such as CTEs, subqueries and UNIONs use keyword completion only.
Refresh Schema clears cached column definitions. **Explain SQL** and the
editor's **Explain SQL Selection / Current Statement** request a plan for one
SELECT or read-only WITH. They accept typed bindings and display engine plan
rows. Planning can evaluate expressions in the engine. ClickHouse profiles
have no Explain action. SQLite uses EXPLAIN QUERY PLAN, and the other supported
engines use plain EXPLAIN. The console accepts plan-only EXPLAIN forms.

## Result views and export

Use **Result Options** to add typed filters and sort keys across all
fetched pages. Filters combine with AND. Sorting keeps exact numeric
values and supports explicit NULL placement. These controls use the
local result and issue no SQL. **Clear filters and sort** restores the
current result page.

**Export Results** writes the visible fetched rows as CSV or quoted TSV,
with a selected encoding, an unquoted NULL token and an optional header.
The default spreadsheet policy prefixes formula-like text while retaining
complete signed numbers. A clipped value requires explicit preview export.
Export never fetches another page. Publishing a new file requires a
destination with hard-link support.

## Table editors

Double-click a table or view in the catalog, or choose **Open Table in Editor**
from its context menu. The editor tab shows **Data**, **Structure** and **DDL**,
with server-side WHERE and ORDER BY fields, paging, Stop and an SQL console
shortcut. Open editor tabs retain their fetched rows. Each source holds one
live cursor, and another operation on that source ends the current paging.

Use **Edit in Databases** on an eligible writable source to open a reviewed
editable snapshot in the Databases tool window.

**Browse Rows** opens a separate read-only table editor. Refreshing the same
unfiltered table there starts a bounded query from the first row. **Next Page**
continues that cursor. The original edit grid and pending drafts stay in
**Table Data**. A refresh may show newer data. Review and Apply still checks
the original keys and values, including the original PostgreSQL row version.
A failed apply retains the draft for inspection. Stale drafts cannot be
applied again. Discard a row draft or explicitly confirm reloading the table.

A writable PostgreSQL connection can stage changes even when reading a view
or a table with row policies. A potentially effectful read invalidates the
original edit snapshot. Use Commit or Rollback to decide the transaction.
A failed snapshot read rolls back to its own savepoint. Other SQL, filters
and switching tables still require a decision about pending drafts.

## Table editing

On a writable source, **Open Table** loads a bounded first page. In **Table
Data**, enter a WHERE condition or ORDER BY expression and choose **Reload
Table** to filter or sort on the server. **Next Table Page** continues those
read-only results. Clear both fields and reload to restore an editable
snapshot where the engine and table support it.

Select a row in that snapshot to stage changes with **Edit Row** or
**Delete Row**.
**Review & Apply** lists the whole batch and applies it to the current
transaction. **Commit** saves the database changes and **Rollback** discards
them. Cancelling the review keeps local drafts.

Editing requires a declared primary key and complete original values. Key
fields, hidden and generated columns, unsupported values, views and virtual
tables are protected. The batch checks the saved key and original row content
before each mutation. A conflict or failed change rolls back the entire
batch while keeping earlier pending SQL changes.

## PostgreSQL

Choose **Add Server Source → PostgreSQL** and an explicitly selected pgJDBC JAR.
Connections without TLS are limited to loopback. For verified TLS, enable
**Verify server TLS certificate and host name** and select the server's CA
certificate. The connection requires that CA and that the certificate match
the configured host name or IP. The profile stores the endpoint, database,
user name and CA path. **Connect** prompts for the session password.
The default access mode is an engine-enforced read-only transaction.
A PostgreSQL profile configured for writes uses manual **Commit** and
**Rollback**. A failed or stopped statement rolls back to its own
savepoint, preserving earlier pending work.

The schema list shows visible PostgreSQL tables and views. **Inspect** shows
declared column and key metadata. PostgreSQL **DDL** is a description assembled
from catalog definitions. Use **Show Rows** or run typed SQL. For a PostgreSQL
JSON operator written as a bare question mark, use pgJDBC's `??` escape.

**Open Table** supports reviewed updates and deletes on writable ordinary
PostgreSQL tables with a complete declared key and supported column types.
The batch matches the original key, row values and PostgreSQL's `xmin`.
Views, foreign tables, partitioned or inherited tables and identity or
generated fields are protected.

For an SSH connection, choose **Configure SSH** in the PostgreSQL source.
Set the jump host and user, an absolute local OpenSSH executable, an identity
file, a known-hosts file and the target as seen by the jump host. You can also
select a saved host and choose **Copy Host Settings**. This copies the endpoint
and local file paths into the tunnel form and retains the database target.
Provide any required fields the saved host leaves empty, including an absolute
OpenSSH path when the saved host uses the command from PATH. Later edits to
a saved host take effect in a database profile after you copy and save them again.
See [Remote hosts](REMOTE_HOSTS.md) for the shared settings.

KaryoForge opens
an owned loopback listener and checks the SSH host key against the selected
file. A non-loopback target requires verified PostgreSQL TLS. TLS validates
the database profile's host, including when the socket travels inside SSH.
This transport uses the verified pgJDBC artifact below.

The owned acceptance fixture uses PostgreSQL 17.11 and pgJDBC 42.7.14
(SHA-256 `73914527305a40cce504b0d3d90b23caf565136912d607ae8ae7c5895512332c`).
Run the test with an available Docker engine and the explicit driver.
Add `OPENSSH_EXECUTABLE` to include the SSH fixture, with a short-lived
SSH server and generated keys.

```sh
make test-postgresql POSTGRES_DRIVER="/path/to/postgresql-42.7.14.jar"
make test-postgresql POSTGRES_DRIVER="/path/to/postgresql-42.7.14.jar" OPENSSH_EXECUTABLE="/path/to/ssh"
```

## MySQL

Choose **Add Server Source → MySQL** and a verified MySQL Connector/J 26.7.0
JAR. For a remote server, enable **Verify server TLS certificate and host name**
and select the issuing CA certificate or CA bundle (X.509, up to 1 MiB).
Enter the host name covered by the server certificate. The driver uses
`VERIFY_IDENTITY` with a temporary trust store containing only the selected CAs.
Missing or invalid certificates stop the connection. The saved profile contains
the CA path. Select the file again if that path changes on another computer.
Changing the CA path requires entering the password again.

Existing local profiles keep their loopback-only mode without TLS. The MySQL
dialog also accepts verified TLS on loopback. SSH forwarding in this version
is available for PostgreSQL.

The connection verifies the server's transaction
access mode and SQL quoting mode. By default it opens read-only. A writable
profile supports transaction-safe SQL with explicit **Commit** or
**Rollback**. The table grid remains a read-only view. A read-only connection
uses the server's transaction isolation; reconnect to start a fresh snapshot.

The catalog shows tables and views in the selected database. **Inspect**
uses declared keys, columns and the server's SHOW CREATE definition.
Use EXPLAIN SELECT or EXPLAIN WITH for a query plan. The SQL console accepts
one statement and refuses session changes, executable comments and
implicit-commit commands.

The owned test fixture runs MySQL 8.4.11 with Connector/J 26.7.0
(SHA-256 `69084713593a4aa8d07c383619b9639276f08bccf8faf1c562178147d389b1e1`).

```sh
make test-mysql MYSQL_DRIVER="/path/to/mysql-connector-j-26.7.0.jar"
```

## MariaDB

Choose **Add Server Source → MariaDB** for a loopback MariaDB connection.
Select MariaDB Connector/J 3.5.10 and keep `slf4j-api-2.0.17.jar` and
`slf4j-nop-2.0.17.jar` beside it. The IDE verifies all three files before
loading the driver.

The MariaDB catalog, typed SQL pages, plan-only EXPLAIN and transaction
controls follow the MySQL behavior above. MariaDB uses its own server-side
read-only setting. The owned fixture runs MariaDB 11.8.9 and exercises
read-only access, cancellation and transaction visibility.

```sh
make test-mariadb MARIADB_DRIVER="/path/to/mariadb-java-client-3.5.10.jar"
```

## DuckDB

Choose **Add DuckDB Source** and select the verified DuckDB JDBC 1.5.6.0 JAR
and a local database file. Read-only sources require an existing database.
A writable source can create a file in an existing folder and uses manual
**Commit** and **Rollback**. After a failed statement that aborts the
transaction, use **Rollback** before running more SQL.

The connection verifies that external file and network access and automatic
extension installation and loading are disabled. The catalog shows local
tables and views with column definitions and stored CREATE statements.
SQL results are bounded after the driver reads a cell, and the table grid
is view-only. Restart the IDE to select a different DuckDB driver file.

The owned test uses DuckDB JDBC 1.5.6.0 (SHA-256
`04ae3375d7c40dc88dc9bf0014b82ba5e66715564584af4e3abea39c7ba144d3`).

```sh
make test-duckdb DUCKDB_DRIVER="/path/to/duckdb_jdbc-1.5.6.0.jar"
```

## ClickHouse

Choose **Add Server Source → ClickHouse** and supply the loopback HTTP port.
Use ClickHouse JDBC V2 0.10.0-all with `slf4j-api-2.0.7.jar` and
`slf4j-nop-2.0.7.jar` beside it. KaryoForge verifies the bundle and requires
a server account with direct SELECT grants. The connection checks
`readonly=1` and the server's finite request budget before running SQL.

Browse the selected database, inspect columns and server-produced CREATE
definitions, and read bounded typed pages. This profile supports read-only
queries. **Stop** retires the active request's UUID and independently checks
that the operation has stopped on the server. The transport limits request
and response bytes and time on its configured loopback authority.

The owned fixture uses ClickHouse 26.8.20.9 with the verified JDBC bundle.

```sh
make test-clickhouse CLICKHOUSE_DRIVER="/path/to/clickhouse-jdbc-0.10.0-all.jar"
```

## Checks

The SQLite tests use an owned database and an explicit local JDBC JAR. The
validated fixture is Xerial SQLite JDBC 3.53.2.0 (SHA-256
`dc320e4102884c135ccc30c3c6fc3fb190b750e1586a100e3aba3be783cf33a9`).

```sh
make test-database SQLITE_DRIVER="/path/to/sqlite-jdbc-3.53.2.0.jar"
make gui-bundle SQLITE_DRIVER="/path/to/sqlite-jdbc-3.53.2.0.jar"
```

The optional JAR travels with the VM test bundle, separately from the IDE
distribution. The VM tests seed their own SQLite files and exercise schema
browsing, paging, native SQL execution, independent connections, cancellation
and reviewed editing with explicit Commit. See the [GUI suite runner](../uitest/README.md).
