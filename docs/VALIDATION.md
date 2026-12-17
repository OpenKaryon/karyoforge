# Local validation evidence

Updated 2026-12-17 on Windows 11 x64. Current Windows native and GUI tests
use the bundled JBR 21.0.9+1-b1038.78.
The public plugin ID is `org.openkaryon.karyoforge`, version `0.1.4-SNAPSHOT`.

## 0.1.4-SNAPSHOT

The platform filters Markdown and notebook editors by file type before
running their provider checks. Notebook files still use the JSON document
model and require the ipynb extension. Both editor suites passed (12 tests).
The DEB opened Python, Markdown and notebook files on a fresh Linux profile
and again after restart under Xvfb. Both runs checked the visible editor
and the IDE log. The staged application passed all 36 packaged checks,
and 9,215 installer files matched the staging tree and uninstall manifest.
The installer wizard on a clean Windows system remains a separate check.

## 0.1.3-SNAPSHOT

The staged Windows application passed 36 packaged checks. The Git dashboard
now waits for a populated tree before consuming the saved expansion and
selection. A separate two-launch test with 5,000 local branches recovered
the selected main branch, two editor tabs and the SQLite file binding.
The Debian package passed both headless settings profiles. The Linux launcher
disables the native Python import ranking model by default for compatibility
with amd64 processors without SSSE3. All 90 tooling tests passed.

These results cover the staged application and package verification. Clean
Windows installer testing is a separate step. Earlier suite totals below
apply to the builds on which they were recorded.

## Cache recovery regression and packaging acceptance (2026-11-30)

The cache-recovery product build passed 828 default native checks with no
failures, errors or skips. Strict pinned-platform verification remains Compatible
with seven scheduled-removal, two deprecated and six experimental API diagnostics.
The plugin ZIP, standalone Windows portable distribution and Linux amd64 Debian
package were rebuilt from that frozen production source set. Both General editing
and Development passed packaged headless Settings/provider startup checks.

Four GUI methods passed on the separate Windows 11 VM using the rebuilt portable
IDE: native VCF filter/page behavior across plain/gzip inputs, complete sorted
record details, native TSV/VCF export, and export cancellation/source preservation.
The runtime cache tests reproduce abrupt process exit and actual OS lock release;
old live/locked sessions and unrelated inputs stay intact. Recovery occurs on an
explicit variant open after the one-day retention threshold.
Pinned test-driver TextParser clip warnings and upstream Windows/WSL probe
diagnostics remain in the retained logs; vendor artifacts were not modified
to suppress them.

`make check` passed source lint, 76 tool tests and the 103-registration audit.
Optional external-runtime evidence has its separately checked provenance below.
The feature-specific counts and artifact hashes in the following sections record
their individual accepted builds; they are not additive totals or claims that
those historical archives are the current package.

## Earlier foundation acceptance

| Check | Result |
| --- | --- |
| Source lint, tool tests and namespace/inventory audit | Passed; 55 Python tool tests, including Windows process ownership, branding and distribution input boundaries |
| Plugin ZIP build and structure validation | Passed against the pinned SDK |
| Native headless integration tests | 121 tests passed, no failures/errors/skips: 48 platform/Python, 58 notebook and 15 local file preview cases |
| IntelliJ Plugin Verifier 1.410 | Compatible with IC-252.28539.97, offline dependency resolution |
| Archive contents | Correct identity/build bounds/notices; project classes under the public namespace; PythonCore declared as a separate dependency |
| Consent regression | The fresh-JVM probe reproduced the original `consentMap` failure before the fix, then passed with the vendor resource; two branded native tests cover permissions and Python inspections without accepted-consent writes |
| Python project workflows | Three native checks passed: Python wizard registration, explicit SDK/content-root creation and preservation of existing source/dependency/environment files |
| Product branding | Native product/vendor/build metadata, both splash images and 16/32 px SVG rendering checked in a fresh headless JVM |
| Standalone Windows IDE | Bundled Java startup passed with 187 configurables, including KaryoForge and Python Integrated Tools |
| Windows installer | NSIS 3.13 compiled the per-user EXE; adjacent SHA-256 matches the completed executable |
| Settings search index | Generated successfully; includes `org.openkaryon.karyoforge.settings` |

The strict verifier configuration treats incompatible APIs, invalid packaging,
missing dependencies, internal APIs and override-only API usage as failures.
The stock SDK reports missing layout components in its product metadata; those
warnings remain visible and the final plugin verdict is Compatible. The native
test compilation reports deprecated test APIs and the test JVM emits a class
data-sharing warning for the platform classloader; neither is a passing claim
for unexecuted behavior.
Headless settings-index generation also retains stock shared-index, theme/grid
and local recent-projects IPC warnings. It completed successfully without using
the owner's normal IDE profile. These warnings are not hidden by editing SDK JARs.

## Database acceptance

The complete native regression passed 158 tests with zero failures, errors or
skips. It includes 37 database tests and the existing platform, Python, notebook
and preview checks. SQLite and DuckDB use explicitly selected local JDBC
drivers. The networked engines run in separate disposable loopback fixtures.

| Engine | Owned fixture | JDBC and transport checks |
| --- | --- | --- |
| SQLite | Xerial SQLite JDBC 3.53.2.0 | 15 file-backed tests cover typed results, live cancellation and timeout, transactions, filtered paging, and reviewed keyed editing |
| DuckDB | DuckDB JDBC 1.5.6.0 | 3 file-backed tests cover typed access, connection restrictions, transactions and cancellation |
| PostgreSQL | PostgreSQL 17.11 and pgJDBC 42.7.14 | 5 direct JDBC tests plus 1 native OpenSSH test cover certificate and hostname validation, observed Stop, transaction recovery and concurrent keyed edits |
| MySQL | MySQL 8.4.11 and Connector/J 26.7.0 | 3 tests cover the server read-only policy, typed results, plan-only EXPLAIN, Stop and transaction visibility |
| MariaDB | MariaDB 11.8.9 and Connector/J 3.5.10 | 3 tests cover the MariaDB session policy, scoped cancellation and transaction visibility |
| ClickHouse | ClickHouse 26.8.20.9 and JDBC V2 0.10.0-all | 2 tests cover exact typed pages, SELECT-only grants, catalog estimates and independent confirmation of an owned Stop |

The native editor fixture loads and pages a real SQLite table through the
registered editor provider. It exercises independent SQL result views and
cursor ownership. The PasswordSafe fixture checks opt-in key scoping through
the SDK with temporary entries. OS credential-store persistence is a manual
acceptance check.

The standalone Windows ZIP passed its bundled-Java startup probe. The strict
plugin verifier reported Compatible with IC-252.28539.97. The ZIP has SHA-256
`89b8f849a5ed68fd021acd50b7faa91bf088f19e8ed59078b211f00f70d205ca`.
The opt-in Windows VM runner selected **Cancel** on both the OpenJDK and
KaryoForge firewall dialogs on this archive. The test runner logged both
cancellations while the desktop remained available to the GUI tests.
The separate Windows VM passed the writable SQLite scenario on this archive.
The test opened the native table editor, filtered and paged the rows, reviewed
an update, committed it, and verified the resulting value with an independent
SQLite reader. The same archive passed the read-only scenario, which exercised
Test Connection, catalog browsing, result paging and Ctrl+Enter in the native
console. A second source completed its query while the first source was busy.
The test stopped the first query, confirmed the second source retained its
result, and verified the original database bytes. See [Databases](DATABASES.md)
for the supported scopes and commands.

## Notebook acceptance

The notebook suite passed 70 tests with the locked local Windows runtime and an
isolated authenticated Jupyter Server over HTTPS. The local editor exercised
slider, text, dropdown and button updates, callback output, binary metadata,
passive reopening and Stop with a cell queued behind a callback. The server
run recovered an existing kernel's widget state, ran a real callback and
verified the shared kernel's value from another connection. The current wheel
lock contains 31 verified packages, including ipywidgets 8.1.9.

All 58 notebook native tests passed within the complete 121-test regression
suite. The same notebook suite passed through `make test-notebook` against an
environment created by `make notebook-runtime`. Its CPython 3.14.6 runtime uses
jupyter_client 8.10.0, ipykernel 7.4.0 and a complete graph of 28 SHA-256-locked
offline wheels. Creation/reuse passed `pip check` without changing the base
interpreter. Tool tests reject corrupt downloads/manifests, unowned directories,
different lock identities and nested links/Windows junctions. Lock files retain
their exact bytes in both LF and CRLF checkouts.

| Native notebook coverage | Cases |
| --- | ---: |
| Strict lossless document model, exact numbers, metadata, IDs, limits and snapshots | 17 |
| Native open/create, paging, raw JSON, cell edits/history/locks, literal Markdown and bounded previews | 14 |
| Passive per-file workspace selection, module ownership and explicit missing/disabled choices | 4 |
| Stream coalescing, deferred clear, live display updates and independent snapshots | 3 |
| Real dependency probes, kernel execution/lifetimes/queue, input and native result history | 20 |

Real-process checks assert the selected executable and working directory,
retained namespace/counts, streams/results/errors and absence of execution on
opening. Queue tests cover order, non-Code skipping, errors, rejected result
writes and edited/raw JSON invalidation. Responsive Stop preserves variables; deliberate ignored SIGINT
triggers the five-second reset, and Restart/Shutdown retain explicit startup.
Closing a busy kernel stops its observed child identities while an independently
launched process remains alive. A forked real-process regression restricts Java 21
to two carrier threads and verifies virtual-worker startup, both output streams,
execution results, repeated fresh sessions and complete owned-process cleanup.
Dedicated daemon pipe readers prevent blocking process I/O from occupying those
carriers for the lifetime of the kernel. Isolated real Python environments also
delay bridge startup beyond 40 seconds and kernel readiness beyond 30 seconds,
verifying successful cold starts with the 90-second overall and 60-second
readiness bounds. Cancellation during delayed startup releases the waiting
worker, owned process and temporary runtime promptly.

Input/getpass checks cover masked passwords, cleared transient fields, no
automatic echo/persistence, cancelled queued cells and rejected late replies.
Live previews retain source-editor identities and do not modify accepted JSON
until completion. Native Undo/Redo restores one completed result without
executing code. Oversized output becomes an explicit bounded notice; saved/live
HTML and JavaScript stay passive. GUI evidence below covers the same public
notebook interactions on the separate Windows VM.

## Remote runtime acceptance

The public runtime recipe built and started real OpenSSH, Python 3.11.2,
Rscript 4.2.2 Patched and Slurm 22.05.8 in two independently owned loopback
Docker fixtures. Slurm ran without SlurmDBD. Runtime checks verified separate
stdout/stderr logs, decoded command exit status 7, rejection of the wrong pinned SSH key,
and cancellation of one selected job while another remained running.

The disposable runner passed all 34 selected native remote checks with no
failures, errors or skips, then removed its own container. The independently
started persistent fixture remained available. Native coverage includes the
registered scientific SSH runner, shared profile handling, actual Python/R
probes, venv selection, literals, Stop, deadlines and lifecycle cancellation.
Product sources retain the acceptance recorded under Remote tools below.

All 67 development-tool tests passed. Nine fixture boundary checks cover
unrecognized directories, exact container ownership, foreign-container
retention, OS lock lifetime, key hardlinks, ignored key storage, loopback-only
port bindings, public test selection and literal Windows wrapper arguments.
See [Local remote acceptance runtime](REMOTE_TESTING.md) for Make commands
and retained local evidence.

## Native preset onboarding acceptance

All 82 affected native checks pass with no failures, errors or skips, including
11 onboarding/UI transaction checks, the 23 usage-model checks, 30 project-setup
checks and 18 existing IDE-preference checks. Native checks cover three screens,
Back/Cancel/Skip/Finish, application/project scope, stale Settings drafts, inherited
defaults changing during a project draft, read-only unsupported schemas, literal
provider requirements and Welcome/action registration. The wizard is nonmodal.

Two isolated Windows VM scenarios pass. The onboarding scenario exercises actual automatic first-run setup,
discarded choices, combined roles, selected languages/modules, preview and Back,
then Finish without interpreter assignment. It saves an independent General
editing project override through Skip and restarts the same project/profile.
Both scopes persist in native storage, and completed onboarding is not reopened
automatically. Existing GUI scenarios use an explicit accepted common-core profile
instead of encountering unrelated onboarding. Strict plugin/structure verification
and packaged Windows startup pass with the existing API compatibility baseline.
The existing project-setup scenario also repeats cancellation, explicit interpreter
assignment and execution, then restarts with the optional LSP plugin disabled.

## Workspace usage model acceptance

All 41 affected native checks pass without failures, errors or skips, including
23 usage-model checks and 18 existing IDE-preference checks. The decision matrix
covers all 16 role combinations and all 16 module combinations, independent
language focuses, manual overrides, explicit context, active operations, missing
providers and isolated project selections. Unknown IDs grant no capability.

Native application/workspace services verify separate scopes, inheritance reset,
non-roaming/local storage, XML reload and preservation of SDKs, runs and existing
project-setup preferences. State checks cover Finish/Skip/dismissal, stale and
competing drafts, deep copies, unknown extension fields, newer/malformed versions
and explicit unversioned-state migration. Two regression checks first reproduce,
then verify fixes for incomplete XML entries and duplicate known overrides.

Strict plugin/structure verification retains the existing compatibility baseline.
The model has no startup registration and changes no menu, editor, runtime or
tool-window registration. Its acceptance covers decision and persistence APIs;
it does not claim a user-visible preset wizard or GUI visibility acceptance.

## Native project setup acceptance

There are 92 distinct passing affected native checks with no failures, errors or
skips, including 30 new setup checks. The 90-check suite covers existing editing,
Python module/SDK ownership, environment reuse, settings, run storage and actual
Go/Nextflow language-server integrations. All 30 final setup checks pass after
the bounded-probe listener and loaded-plugin API refinements. An additional
wording-only change makes explicit interpreter probing clear in the dialog; its
final plugin and Windows package are verified separately.

The new checks cover all 17 technologies from invalid-UTF-8 file names alone,
entry/depth/time limits, cancellation, bounded examples, a large sparse input and
directory links/cycles. Tool checks retain quoted/case-insensitive Windows PATH
handling, Store-alias exclusion, project-environment/Conda markers, launcher
paths and root-marker/tool-dependent run suggestions. Selected disabled servers
retain their own executable and arguments before discovered defaults.

Native checks verify explicit Python/module selection, unchanged project/other
module SDKs, changed SDK/inheritance drafts, selected versus unselected server
profiles, advanced settings, Nextflow paths, whole-batch validation and native
run configuration storage/defaults without replacing names. Literal evidence,
dialog cancellation, offer/dismissal state and optional-adapter absence are
covered. Real owned Python probes verify SDK initialization/reuse, cancellation,
the eight-second deadline and raw-output/ANSI limits with child termination.

One isolated Windows VM scenario verifies passive opening, cancellation before
selected-runtime execution, explicit native SDK assignment and an actual Python
run using that interpreter. Application offers persist only with Apply; unchanged
Nextflow settings remain unconfigured. A second launch of the same project
actually disables LSP4IJ and verifies core setup and the saved module SDK remain
available. Strict plugin/structure verification, packaged Windows startup, all
76 Make checks, lint and public audit pass.

## Native study scaffold acceptance

All 142 targeted native study, notebook-model and existing biological/tabular/log
preview checks pass without failures, errors or skips. Seventeen new checks cover
all three exact file sets, unexecuted two-cell notebooks, metadata round trips,
native action registration and chooser validation, background creation and README
opening without run-configuration changes. Existing targets, concurrent root/file
creation, root/child replacement, directory redirection, cancellation and retained
partial results have explicit filesystem checks. Temporary ownership markers are
absent after successful creation.

Actual generated Python scripts count three FASTA records and two VCF records;
the three notebook examples execute against those same demonstration inputs.
Generated inputs also pass the existing biological readers. Production scaffolds
generated under a 32 MiB heap execute with Nextflow 26.10.0, Snakemake 9.27.2 and an
existing R runtime. Pipeline outputs are 3 and 2; the R summary writes totals 22,
12 and 2. Reversed sample order and nonnumeric counts fail before replacing the
completed R result. Nextflow/Snakemake use owned offline container environments;
the original generated study inputs remain unchanged.

One isolated Windows VM GUI scenario creates all three templates through the
native chooser, checks its cancellation before creation, rejects an existing
study without changing its README and verifies all three notebooks remain
unexecuted. The frozen Windows distribution passes packaged startup verification;
strict plugin/structure verification, all 76 Make checks, lint and public audit
also pass. Creation itself installs no software or environments and runs no
notebooks, scripts or workflows.

## Owned complete variant details acceptance

There are 499 distinct passing native biology, preview, owned-process and editor
checks. The complete 496-check suite covers the detail models, protocol and
workers. All 38 affected editor checks pass with completed-detail retention and
post-operation row selection, including additional failed-filter, irregular
previous-range and selection-during-export cases.
Backend/protocol/worker sources remain identical between the full suite and the
editor recheck. GUI-test-only updates retain the same verified plugin and Windows
distribution. No native checks fail, error or skip.

Twenty-four new detail checks cover hidden non-null fields and transcript notes,
empty field ranges, exact schema cursors, duplicate/range/text limits, strict
flags, truncation and trailing bytes, source/session ownership, cancellation,
deadlines and real plain/gzip/BGZF children. A source record over 4 MiB retains all
64 long Unicode annotation fields across text-bounded pages; explicit 64 KiB
prefixes keep whole code points. All 311 production backend checks pass with a
32 MiB parent heap; large record parsing remains in the bounded owned child.

Native editor checks verify original source-row identity in a sorted view,
hidden annotation/sample fields, transcript-note ordering, rapid selection and
reload replacement, Stop, unsaved or changed sources, disposal and late replies.
Completed details survive real TSV export and a failed filter; failed or cancelled
field reads retain the accepted field page. A row selected during export reads its details
after current main work completes without another selection gesture; Stop,
replacement and changed-source guards remain authoritative. Previous navigation restores stored
cursors rather than assuming a constant field stride.

Five source comparisons match 978 populated fields and notes from 14 actual
reference records: packed annotation/sample VCF, ordinary gzip, BGZF, a wide
300-field Unicode/multiline source and an empty source. The public comparison
uses actual owned children with a 32 MiB parent; the reference uses a 256 MiB heap.

Two isolated Windows VM GUI scenarios pass against the frozen verified
distribution. Sorted rows expose hidden fields and selected transcript notes;
rapid row changes retain the latest original source identity and replacing the
table clears old details. A 307-column source reaches its last field and exact
previous range with explicit long-value clipping and literal text. The existing
80-column wide-table scenario retains six-row byte-limited pages, exact source
and sorted Previous/First navigation, 4 KiB table prefixes and complete
6,000-character row-detail values. The GUI bundle includes the same annotated VCF fixture used by native/reference
checks. Original source hashes/bytes are preserved.
Strict plugin/structure and Windows startup verification, all 76 Make checks,
lint and public audit pass.

## Native annotation column defaults acceptance

All 35 targeted native variant column, editor, sorting and export checks pass
without failures, errors or skips. Nine new checks cover fixed-name selection,
ordered populated alias fallback, case-insensitive annotation lookup, exact
sample suffixes and schema order, empty sources, the maximum 4,096-column schema,
defensive selections, empty/derived chooser labels and presence first observed
after the 20,000-row inference window. Actual owned-worker editor acceptance
checks the packed annotation/sample fixture, manual hidden fields and reload.
Eight selector/store checks also pass on production classes with a 32 MiB heap.

Six source comparisons match the reference's actual preferred groups and default
method on packed annotations, populated alias priorities, an empty VCF, ordinary
gzip and BGZF. The public implementation additionally bounds automatic selection
at 256 fields, reports omitted defaults and keeps every supported hidden field
available in the native chooser.

Two isolated Windows VM GUI scenarios pass against the frozen verified Windows
distribution. Native controls show the expected populated alias/sample defaults,
retain them while paging, expose empty/derived labels and let users select hidden
ID/FILTER fields. Filtering and whole-result sorting on a hidden POS field work;
reload restores automatic columns and an empty gzip retains the four fixed
fields. The existing complete filtering, annotation preset, sorted/source-order
navigation, regex-failure retention and Text/Preview scenario also passes. Source
bytes remain unchanged. Strict plugin/structure and Windows distribution
verification, all 76 Make checks, lint and public audit pass. Complete detail inspection has independent native and VM coverage.

## Owned native variant export acceptance

All 466 focused native biology, preview, process and editor checks passed without
failures, errors or skips. Twenty-two new checks cover strict export requests and
results, complete TSV column sets, malformed flags, truncation, trailing data,
exact selection/order/column bindings, budget/row mismatches, unknown or released
handles and exact cache-artifact ownership. All 290 backend checks also passed
with a 32 MiB parent heap. Actual children export plain, ordinary gzip and BGZF
sources; source-order VCF/BGZF and complete table-order TSV values remain intact.

Real-process checks cover active cancellation, worker deadlines, session close,
post-worker publication cancellation and a deadline reached in parent publication.
Corrupted artifacts, changed sources/targets, invalid columns, source aliases and
owned-cache destinations cannot replace the target. Native editor checks verify
the accepted filter instead of its draft, sorted/dragged column snapshots,
unsaved Text before and during export, Stop, disposal and failure retention.
After the complete run, a chooser-only update replaces the deprecated
multi-extension descriptor constructor with its supported equivalent and explicit
extension filter. All backend sources and tests remain unchanged. The seven
editor checks and GUI compilation pass again; strict verification and the frozen
Windows GUI acceptance below use the updated chooser.

Sixty exact API comparisons and sixty additional exports through actual owned
children, reply validation, parent copying and final atomic publication match
independent reference output bytes after decompression. The complete worker
comparison uses a 32 MiB parent heap and awaits every source-session disposal.

Four GUI scenarios pass in a separate Windows VM against the same frozen verified
Windows distribution. The filtering and wide-page scenarios pass in the complete
run; the two export scenarios pass after a test-only tab selector update that
confirms the actual native panel is selected before continuing. Production
code is identical across these runs. Existing presets, sort directions, source order,
Text/Preview and byte-limited page navigation remain usable. Native save dialogs
replace an existing TSV with every one of 205 matching rows, complete long decoded
values and the dragged column order. An accepted subset exports source-order
plain VCF and BGZF while an unapplied condition remains only a draft. Chooser
cancellation and Stop during a real large-source worker export retain the previous
target and completed table, reclaim owned staging and preserve original hashes.
Strict plugin/structure and Windows distribution verification, all 76 Make checks,
lint and public audit pass.

## Complete variant export API acceptance

All 444 focused native biology, preview, process and editor checks passed without
failures, errors or skips. Sixteen export checks cover complete raw VCF/header
preservation, filter-metadata escaping, ordinary gzip and BGZF inputs, valid BGZF
output, complete decoded TSV values, selected column/table order, empty results,
byte budgets, cancellation, changed sources and retained cursor checksums.

Target checks verify preservation of a previous file after late cancellation,
rejection of edits and newly appeared targets, equal-length staging corruption,
safe handling of a replaced temporary, source/cache destination refusal and
cleanup restricted to the operation's own files. The Windows temporary-file
ownership check uses a hard-link witness rather than creation time alone.

Sixty independent comparisons match the reference's exact decompressed VCF and
complete TSV bytes across five plain/gzip/BGZF/annotation/empty fixtures, four
complete/subset/empty/escaped multiline selections and three output formats.
The comparison runs against current production classes. All 275 backend checks
also pass with a 32 MiB heap. A source exceeding 100 MiB exports its complete
selection as BGZF and TSV without retaining a whole-result array; each output
row and its order are independently checked. Strict plugin/structure verification,
all 76 Make tool checks, lint and public audit pass. This acceptance covers the
data export API; native editor GUI acceptance is recorded with editor features.

## Native whole-result sorting acceptance

All 428 focused native biology, preview, process and editor checks passed without
failures, errors or skips. Eighteen new checks cover strict sort/ordered-page
requests, exact before-page ranges, nonmonotonic distinct row IDs, malformed and
truncated messages, parent selection/request identity, column and direction.
All 259 backend checks also passed against current production classes with a
32 MiB heap, including the complete three-million-match ordering case.

Actual Java children sort plain, ordinary gzip and BGZF sources. Checks verify
numeric and text ordering, ordered and source-before pages, foreign/forged and
released handles, dependency-safe release, source-change rejection and
source-independent cleanup. A heavy complete-key sort reaches its owned deadline;
active cancellation and session close stop its child and reclaim scratch data.
Cancellation after completed order files but before adoption removes only that
new order and retains the old selection and order.

Native editor tests verify complete-source sorting, preservation of the active
order when applying a filter, source-order switching, header-column mapping after
dragging, direction toggles, exact previous pages when page sizes vary, unsaved
Text rejection, retained accepted views on failure and disposal of late results.
The source table keeps its own file context and literal text rendering.

Two isolated Windows VM GUI scenarios exercise the packaged distribution through
its native controls. A 205-record source is sorted across page boundaries in both
directions, filtered while preserving the active order and restored to source
order; existing preset, regex-error, gzip and Preview/Text workflows remain
usable. A wide 20-record source selects 80 long-value columns, produces six-row
pages under the 2 MiB text budget and verifies exact Previous/First navigation in
source and sorted views. Its owned selected-row details prove the expected
source record numbers and complete long values beside bounded table prefixes. Original source bytes/hashes remain
unchanged. Strict plugin/structure and Windows distribution verification, all
76 Make tool checks, lint and public audit passed.

## Disk-backed variant order acceptance

All 410 focused native checks passed without failures, errors or skips. Thirteen
new order checks cover ascending/descending numeric and text keys, missing-last
behavior, stable source ties, dictionary and high-cardinality fallback, Unicode
case pairs, full long keys, merge levels and bounded cross-block pages.

All 248 backend checks passed against current production classes with a 32 MiB
heap. A source exceeding 100 MiB with three million matches is imported, sorted
and streamed in exact reverse source order without complete number/order arrays.
Both endpoint pages are checked; the original source-ordered selection remains
unchanged, and scratch files are absent after completion. Long-prefix text checks
compare values beyond the display clipping limit and across disk key blocks.

Independent execution of the reference sorting method and current public classes
compares 56 orders over annotated, numeric/missing and case-variant sources.
Fifty-three match exactly. Three equal-case text orders intentionally use stable
source ties, consistently for dictionaries and fallback, rather than distinct
dictionary-entry ranks. The delivered Unicode comparison rule is also checked
against Java's case-insensitive comparator in both directions.

Checks cover empty/singleton detach/reopen, parent release, source deletion,
foreign handles, reused identities, bounded budgets and cancellation at several
phases. They reject corrupted scratch data even when size/time are retained,
detect a damaged middle row block, and preserve previously retained results.
Exact request cleanup leaves other request namespaces and unknown neighbors
untouched. Native plugin/structure verification, 76 Make checks, lint and public
audit passed. See [Annotated variants](ANNOTATED_VARIANTS.md#disk-backed-selection-orders)
for the API and resource bounds.

## Native variant filter acceptance

All 397 focused native checks passed without failures, errors or skips. Twelve
editor checks cover passive construction, background-only import, single lazy
activation, registered VCF editor coexistence, actual worker filtering and regex
diagnostics, gzip source retention and no forced compressed-file document.
They verify unsaved Text rejection, bounded pages and column choice, literal
names/cells, clipped details and preserved header order across page changes.

Controlled late imports and filters verify cancellation, abandoned-candidate
disposal, exact selection release, source-change rejection and unchanged prior
pages. Reload updates column labels even when numeric column indices match the
previous schema. Native preset controls save/remove combined conditions; the
multiline alternative dialog preserves independent expressions and Unicode.

The packaged Windows IDE passed an isolated VM GUI scenario through the actual
visible controls. It imports 205 records, navigates to a second page, filters the
complete source, combines a caller preset with a free condition, and retains the
accepted two-row result after an invalid regex. It switches through Preview/Text,
opens ordinary gzip and applies a real REVEL annotation predicate. Both original
sources remain byte-identical, and no index is created. The test uses the owned
VM runtime and test-only Driver bridge; no host desktop automation is needed.
Strict plugin/structure verification, Windows distribution verification, all
76 Make tool checks, lint and public audit also passed.

## Variant preset catalog acceptance

All 385 focused native biology, preview, icon, process and preset checks passed
without failures, errors or skips. Nineteen new checks cover immutable catalogs,
field availability, composition and native settings. All 235 backend checks
also passed against current public classes with a 32 MiB heap. Preset availability
uses only bounded syntax and column metadata; an invalid regex remains available
when its fields exist and is diagnosed by the owned worker when applied.

Independent reference compilation confirms all 19 ordered alternatives of the
nine built-ins, 27 availability resolutions and 17 exact row selections across
annotated, alternate-field and empty-primary-field sources. Checks retain the
first available field even when its values are missing, preserve INFO aliases
and Unicode case-insensitive field matching, and keep AND/OR grouping intact.
Free-condition errors are reported first; combined conditions retain global
size/nesting limits.

The registered application service writes its public component through the
actual IDE component store inside the isolated test checkout. A fresh settings
instance reloads that native options XML, preserving default/custom definitions,
quotes, multiline expressions and supplementary Unicode. Unicode-bearing entries
use bounded strict UTF-8 storage encoding; ordinary entries remain readable XML.
Malformed encoded text cannot silently become replacement characters.

Tests cover exact-name replacement, stable identities, removal and empty-catalog
reload, reset, stale-draft rejection and defensive snapshots. Oversized catalogs,
alternatives and combined text remain bounded; malformed entries preserve valid
neighbors and no-valid-entry input retains the current catalog. Loading inspects
bounded prefixes even when given an Integer.MAX_VALUE-sized list view and caps
its diagnostics. Strict plugin/structure verification, 76 tool checks, lint and
audit passed. See [Annotated variants](ANNOTATED_VARIANTS.md) for the API and
[Linux distribution](LINUX_DISTRIBUTION.md#machine-provisioning) for options-file
provisioning.

## Owned variant filter commands acceptance

All 366 focused native biology, preview, icon and process checks passed without
failures, errors or skips. Fifteen new checks cover filter requests, selected
pages, diagnostics and adopted selection ownership. All 227 backend checks
also passed against current public classes with a 32 MiB heap; owned workers
retain their separate 192 MiB heap cap and shared two-process limit.

Actual Java children filter plain VCF, ordinary gzip and BGZF. Sparse pages
preserve selected source indexes, match ordinals, requested column order and
original source bytes. A 256-column Unicode page reaches its combined text
budget, reports clipping and continues at the correct match ordinal. Protocol
checks reject every truncation of both request/result forms, trailing bytes,
foreign contexts, altered selections, wrong views and invalid diagnostics.
Typed syntax errors preserve their exact expression offsets.

A real polynomial-backtracking regex over a 10,000-character text cell reaches
its two-second owned deadline after creating a mask. Active cancellation and
session close terminate the actual regex worker and reclaim abandoned masks.
Another test cancels after committed result metadata exists but before the IDE
adopts its reply; the exact new result disappears and the previous selection
remains readable. All cases finish with zero active child processes.

Failed syntax, disk-write limits and page errors retain earlier selections.
Foreign, forged and released handles cannot launch another worker. The session's
64-selection limit rejects before launch and permits explicit release/reuse.
Release also works after the original source is deleted. Request cleanup retains
unrelated selections, unknown cache neighbors and the original source. Strict
plugin/structure verification, 76 tool checks, lint and audit passed. See
[Annotated variants](ANNOTATED_VARIANTS.md) for the owned session API.

## Variant filter engine acceptance

All 351 focused native biology, preview, icon and process checks passed without
failures, errors or skips. Eighteen new checks cover typed boolean filters and
retained ranked selections. All 212 backend checks also passed against current
public classes with a 32 MiB heap. A 300,000-row source over 12 MiB exercises
streaming numeric predicates and indexed narrowing before high-cardinality
source-row regex fallback. A separate 32 MiB Java process reopens the explicitly
selected cache and retained selection without import-time objects.

The independently compiled private filter and current public classes give
identical selected source-row indexes and syntax positions/messages for 130
expressions over the same annotated fixture. Cases include precedence,
negation, INFO aliases, text/list normalization, numeric comparisons, missing
values, regex and early unknown-field/type errors. The reference uses its own
HTSJDK 5.0.2 dependency; the public runtime remains on HTSJDK 6.0.0.

Pages cover dense, sparse, empty and partial blocks and preserve source row
order. Checks reject corrupted metadata, ranks and padding, changed inputs and
cancelled reads. They distinguish bounded touched-block validation from a
complete scan, including corruption with preserved timestamps. Failed/cancelled
filters and disk-write limits preserve existing selections and remove temporary
files. A 64-selection limit permits explicit release and prevents unbounded
retention. All 1,000 production-class create/read/close cycles and final cache
cleanup passed with a 32 MiB heap.

Cleanup retains persistent foreign files. A controlled foreign writer verifies
that transient entries disappear under their own ownership before any cache
files are deleted. Strict plugin/structure verification, 76 tool checks, lint
and audit passed. This acceptance covers the synchronous backend APIs in
[Annotated variants](ANNOTATED_VARIANTS.md).

## Owned variant runtime acceptance

All 333 focused native biology, preview, icon and process checks passed without
failures, errors or skips. Eighteen new checks cover bounded protocol parsing,
owned variant sessions and the shared Java process controller. All 194 backend
checks also passed against current public classes with a 32 MiB test heap;
spawned production workers retain their separate 192 MiB heap cap.

Actual child processes import, refresh and page plain VCF, ordinary gzip and
BGZF sources. Checks cover literal paths/arguments/stdin, requested column order,
nullable/clipped Unicode values, malformed/truncated/trailing protocol data,
source changes, failed/cancelled imports and cache cleanup during an active
operation. Both worker profiles share two slots. A blocked stdin writer cannot
prevent its deadline; final response waiting remains cancellable after child
exit. Ambient Java option variables and CLASSPATH are removed in a real nested
launch. Invalid page requests retain a healthy source cache.

Windows VM run `c8892b86a838` passed all three native BAM, CRAM and BCF GUI scenarios
with no failures, errors or skips after the shared-controller refactor. The
portable ZIP SHA-256 is `6f33c40ef1d729bedc6036b7e81fdc266016ad92b7eaad8146944bf897380bd4`; GUI payload SHA-256 is
`47aff54755249b05c63c128ecab6cbc86d9b9cedd81e5afd7e3a83751f1f9dcf`. Owned genomic launches record the packaged
HTSJDK 6.0.0 classpath. Strict plugin/structure verification, standalone Windows
headless startup, 76 tool checks, lint and audit passed. See
[Annotated variants](ANNOTATED_VARIANTS.md) for the session API and bounds.

## Variant column cache acceptance

All 315 focused native biology, preview and icon checks passed without failures,
errors or skips. Nineteen new checks cover the column cache, source cursors,
validated inference-state persistence and cache ownership. All 44 annotation
model/store checks also passed against current public classes with a 32 MiB Java
heap. A source larger than 70 MiB containing 100,000 distinct rows was imported,
its last source-backed ID was read by its retained cursor, and all numeric
values were scanned without allocating a whole-column array.

Plain VCF, ordinary gzip and small-member BGZF give identical complete source
rows and annotation values. Separate 32 MiB Java processes reopened every source
kind from persisted counters/metadata. Native IDE tests use the existing guarded
local-resource classpath resolver, including its null-CodeSource path. Other
processes cannot acquire an active cache operation lock. Stale cleanup removes
an old marked cache whose actual creator exited and retains live creators,
unmarked neighbors and unexpected children.

Checks cover global dictionary fallback, empty-first-20,000-row type resolution,
missing/invalid headers, UTF-8, BGZF CRC, disk-write limits, cancelled imports,
source changes during import and semantic parsing, source rebinding and cache
length/checksum failures. Numeric columns and retained row cursors detect
corruption even when timestamps are preserved. Failed imports remove only owned
partial files; failed reopen retains its cache. Strict plugin/structure checks,
76 tool checks, lint and public audit passed. This acceptance covers the cache
APIs in [Annotated variants](ANNOTATED_VARIANTS.md).

## Annotated variant model acceptance

All 296 focused native biology, preview and icon checks passed without failures,
errors or skips. Twenty-five model checks cover immutable VCF declarations,
packed VEP/SnpEff/generic header names, transcript priority, secondary-gene
selection, INFO/annotation/sample collisions, numeric inference, derived values,
UTF-8 percent escapes, partial/mixed-ploidy calls and cancelled-row ownership.
The same 25 checks passed against current public production classes with a
32 MiB Java heap. Streaming inference processed 20,000 distinct approximately
6 KiB rows without retaining them; limits reject oversized metadata, rows,
compound annotation expansion and multiplied secondary-prefix column names.

The synthetic four-row VCF produced the same 46 column names, kinds, order and
every nullable cell as separately compiled read-only reference model classes.
Independent assertions check expected transcript and derived values. Additional
cases verify VCF Inf/NaN spellings, invalid UTF-8 percent runs, exact FORMAT-key
case, sample-origin ownership and defensive row arrays. Strict plugin/structure
verification, 76 tool checks, lint and public audit passed. This acceptance covers
the Java data-model APIs described in [Annotated variants](ANNOTATED_VARIANTS.md).

## Indexed BCF acceptance

All 271 focused native biology, preview and icon checks passed without failures,
errors or skips. Twenty-five new checks cover binary CSI, bounded BCF headers
and frames, actual owned BCF queries and three native editor scenarios. All
132 backend checks also passed with a 32 MiB test heap; spawned decoders retain
their 192 MiB heap cap and 30-second deadline.

Independent bcftools 1.16 BCF 2.2 sources and CSI indexes cover signed/missing
numeric values, mixed ploidy, phase, partial AD/PL, shared metadata names,
alias collisions and sparse contig IDX values. Public production-class queries
matched independent VCF output after normalizing numeric spelling and field
order only. A distant locus read 51,066 physical bytes from a 2,753,085-byte
source containing 40,000 preceding records. Long INFO/FORMAT fixtures verify
4,096-value allocation bounds and UTF-8 prefixes; a 40-sample cohort retains
its first 32 columns. Missing/stale/oversized/corrupt indexes, BGZF CRC/size
errors, malformed frames, 128 MiB decode expansion, exact/additional record
caps, cancellation and changed inputs fail without publishing partial results.

Native editor checks verify passive binary opening, source Document/Undo
isolation, no reference selector, real packaged-code classpaths and completed
track ownership after stale, malformed and deleted CSI failures. Strict plugin
and structure verification, 76 tool checks, lint, audit and standalone Windows
headless startup passed.

Windows VM run `02e9008b85ac` used portable ZIP SHA-256
`3231c3a7bf0740b5d7d74022fab8803e3f5f7b8eaaf7ff940371ae1a0516e6d6` and GUI payload
`47aff54755249b05c63c128ecab6cbc86d9b9cedd81e5afd7e3a83751f1f9dcf`. The native GUI queried four real BCF/CSI pairs,
including an alternate CSI name, displayed nullable genotypes and cohort phase,
preserved real metadata names and source/index bytes, queried contig IDX 29,
and retained the completed track after index deletion. Four helper launches
recorded the actual HTSJDK 6.0.0 runtime. See
[Local indexed genome view](GENOME_VIEW.md).

## Owned HTSJDK 6.0.0 runtime acceptance

All 246 focused native biology, preview and icon checks passed without failures,
errors or skips after the runtime update. A further 110 backend checks passed
with a 32 MiB test heap, using the final public classes and the unmodified
HTSJDK 6.0.0 JAR. Spawned workers retain their 192 MiB cap and 30-second deadline.
The native scenarios cover BAM BAI/CSI and alternate indexes, CRAM 2.1/3.0/3.1,
plain and BGZF references, existing indexed text/FASTA/VCF access, cancellation,
malformed inputs, file ownership and passive editors.

The original runtime, source JAR and POM were verified against their Maven
Central SHA-512 values. The complete source archive is pinned to verified
upstream commit `0d106fb9b3eb0ad3ddd689619922d60cdc056f35`, with SHA-256
`1f2864604904271d6055544ce50164ccb0e2cd7865be5e1e315af24c1918322f`.
Packaged runtime bytes, the full source outside the runtime classpath, original
source notices and LGPL text were checked. The earlier runtime JAR and source
archive are absent from the new plugin. Existing pure Java codec dependencies
now appear explicitly in both BAM and CRAM worker classpaths.

Strict plugin and structure verification, 76 tool checks, lint, audit and
standalone Windows headless startup passed. Windows VM runs `23c991f31adf` and `1624c40aae5f` used
portable ZIP SHA-256 `c40263451c9dbdf4e19b193e9a7b2525506c60665e1dbd60757462fe032fdebc` and GUI payload
`1167700991a03cc0ec4744830bee84e05a46a6b0f5237d7a95e8ed538a6a7a62`. Both BAM and CRAM GUI scenarios passed on this
artifact, including read/CIGAR details, plain/BGZF references, MD5/index failure
handling, last-result ownership and unchanged source/index bytes. Actual helper
logs confirmed the pinned HTSJDK and codec JARs in both scenarios. See
[Local indexed genome view](GENOME_VIEW.md).

## Binary biological file identity acceptance

All 246 focused native biology, preview and icon checks passed without
failures, errors or skips. Three additional checks cover actual binary VFS
file types and glyph tooltips, registered passive filename recognition with
source reads forbidden, and explicit user associations, folders, remote
virtual files and unrelated names. The original three icon painting/provider
checks also passed. Existing BAM/CRAM, plain VCF and TBI/CSI editor and decoder
regressions remained green.

Actual BAM, CRAM and BCF fixtures receive their format glyphs through native
binary file types without allocating source Documents. The H5AD identity
probe uses an eight-byte HDF5 signature and makes no matrix-decoding claim.
An explicit plain-text association takes precedence and is restored after
the native check. Source bytes and the existing filename association policy
remain unchanged by icon resolution.

Strict plugin and structure verification, 76 tool checks, lint, audit and
standalone Windows headless startup passed. Windows VM run `2d9e99b640a6` used
portable ZIP SHA-256 `28bead8c7be2055ef722b423dd59b29f54c2d03799f6a3fe396d4dbf48fe1473` and GUI payload
`1167700991a03cc0ec4744830bee84e05a46a6b0f5237d7a95e8ed538a6a7a62`. Its native project-tree renderer verified each
filename's tooltip across real BAM/CRAM/BCF, the HDF5 signature, plain and BGZF
FASTA, FASTQ, VCF, GFF and BED. Every source retained its original bytes and
no genomic indexes were created. See [Biological file icons](FILE_ICONS.md).

## Plain VCF IDX acceptance

All 243 focused biology, preview and icon checks passed without failures,
errors or skips. Nineteen new checks cover bounded Tribble metadata, actual
owned plain VCF queries and three native editor scenarios. Thirty-six IDX
and TBI/CSI checks also passed with a 32 MiB test heap; spawned decoders keep
their existing 192 MiB cap.

HTSJDK 5.0.2 generated real linear and interval version 3 indexes; separate
VCFFileReader queries verified the overlapping variant IDs before portable
source metadata was substituted. Structural fixtures check legacy versions
1 and 2. Checks cover REF spans and INFO/END, literal annotations and samples,
missing/stale/oversized preferred indexes, malformed counts/offsets, duplicate
chunks, row boundaries and UTF-8 limits. An 8 GiB sparse source was queried
directly without reading its prefix. Empty selections read no source bytes;
source/index changes and cancellation prevent publishing obsolete results.

Native editor checks retained Text, Preview, source Document/Undo isolation,
the passive opening behavior and the last completed track after unsaved Text
or stale-index failures. Strict plugin and structure verification, 76 tool
checks, lint, audit and standalone Windows headless startup passed.

Windows VM run `61dde9e1e2e1` used portable ZIP SHA-256
`2eb0d4dadaa9e9d5afb02639eefa8a9a69da09aededf558b942ba59420b7614d` and GUI payload
`16d8a8f00d96907d1affe2c6cb087f2925df25512328f713024f7c5ca1ec59e1`. The native GUI queried both real layouts,
including an alternate-name index, displayed literal variant details, retained
Text and Preview, and preserved completed variants after index deletion.
Source and remaining index bytes stayed unchanged. See
[Local indexed genome view](GENOME_VIEW.md).

## Indexed CRAM acceptance

All 224 focused native biology, preview and icon checks passed without
failures, errors or skips. The 24 new checks cover explicit local reference
windows and actual owned CRAM decoding, plus five native editor scenarios.
After the status visibility refinement, all 15 affected existing/new editor
checks passed again. Nineteen reference and owned-process checks also passed
with a 32 MiB test heap; spawned decoders retain their existing 192 MiB cap.

Actual CRAM 2.1, 3.0 and 3.1 data decoded through existing CRAI and plain/BGZF
FASTA references. Fixtures exercise GZIP, BZIP2, LZMA and NAME_TOKENISER blocks,
alternate CRAI names and the 2,000-record cap. Independent samtools 1.16.1
queries verified their records. Complete reference windows beyond preview
prefix limits, wrapped line endings, bounded FAI/GZI access, wrong MD5,
missing/stale/oversized indexes, cancellation and source/reference/index
identity changes were checked. Native editor scenarios verified source
Document/Undo isolation, unsaved reference rejection and stale-result
prevention when the selected reference changes during a pending read.

The additional Apache runtime JARs and POMs were verified with OpenPGP
signatures against the official Apache Commons keys. XZ for Java's published
SHA-512 and its separately signed source release were verified. Packaged JAR
bytes and original notices were checked in the plugin archive, including
XZ's original 0BSD COPYING. Strict plugin and structure verification, 76 tool
checks, lint, audit and standalone Windows headless startup passed.

Windows VM run `94fdd493f241` used portable ZIP SHA-256
`758e06901d8c49f4001ea23a731e1f4344a1b867920e0d64376eda17af4324ba` and GUI payload
`28495b202462d2a9404f8bf8ab149010557aefa6d7cf36f22331d2a3e8e584ef`. Its native scenario selected plain and BGZF
references, displayed actual alignment/CIGAR details, rejected an incorrect
reference by MD5 and preserved the completed track after CRAI deletion.
The status retained correct last-reference ownership; source and remaining
index bytes stayed unchanged. See [Local indexed genome view](GENOME_VIEW.md).

An earlier VM attempt reached the unchanged 30-second decoder deadline.
Its cause remains unconfirmed. The same product and payload subsequently
passed once with a diagnostic observer and again without instrumentation;
acceptance uses the latter run.

## Indexed BAM acceptance

All 200 focused native biology, preview and icon checks passed without
failures, errors or skips. The 16 new checks cover real BAM with BAI and CSI,
complete and alternate index names, overlap spans, strand and CIGAR details,
empty loci and dictionary bounds, the 2,000-read display cap, cancellation,
changed inputs and missing/stale/oversized indexes. Fourteen transport and
actual owned-Java-process checks also passed with a 32 MiB test heap. Native
editor checks verified no implicit helper on open, source Document or Undo,
unchanged source bytes and preservation of the last completed track after
index deletion. Independent samtools 1.16.1 output verified the two-read and
2,001-read datasets.

Malformed index and source CRC checks ran through the owned helper. In
particular, a corrupted header member was rejected before vendor inflation;
physical-read budgets remain cumulative across seeks. Sparse source checks
performed direct reads without scanning their preceding data.

The pinned HTSJDK runtime was checked against Maven Central's published
SHA-512. Its full immutable release source archive, including build scripts,
was checksum checked and retained alongside original source license notices.
BAM uses JDK inflation without optional native HTS codecs. Strict plugin
verification, structure validation, 76 tool checks, lint, audit and standalone
Windows headless startup passed. The process suite separately verified the
configured HotSpot heap cap and the usable heap reported by the selected
garbage collector. Original dependency source and license files remain outside
the decoder runtime classpath.

Windows VM run `88adb34d22c0` used portable ZIP SHA-256 `6dca9aa9e8097b34b2805b396af5d90f985195297be8f69a1840db5878ee94ae`. Its GUI scenario
opened BAI and alternate-name CSI BAM sources, queried real read tracks,
inspected selected CIGAR details and retained the last result after deletion
of the selected CSI. Source bytes were unchanged and no replacement index
was created. The interactive test task used normal scheduling priority and
the existing limited user account. See [Local indexed genome view](GENOME_VIEW.md).

## Indexed genomic text acceptance

All 184 focused native biology, preview and icon checks passed without
failures, errors or skips. The 22 new checks exercise TBI/CSI geometry and
bounded metadata decoding, direct BGZF chunk seeks, complete literal UTF-8
records, VCF spans and INFO END, BED coordinate conversion, GFF/GTF strand,
record limits, cancellation and changed/missing/stale indexes. Both complete
source names and alternate index names with the last extension removed are
covered, including refusal to bypass a stale preferred index. Twenty parser
and real owned-Java-process checks also passed with a 32 MiB test heap.

Eight VCF/BED/GFF/GTF datasets and their TBI/CSI indexes were generated by
HTSlib 1.16. Their overlapping records exactly matched independent `tabix`
output in both standalone decoder and native editor checks. A ninth standalone
case rechecked BGZF FASTA against `samtools faidx`. Opening the additional
Genome editor performs no query or index generation; existing Preview and
Text support remains available according to each source format.

Strict plugin verification, plugin structure validation, 68 tool checks,
lint, audit and standalone Windows headless startup passed. Windows VM run
`f2242d789aca` used portable ZIP SHA-256 `8f205d82e78352b771026fe43b63ea61736161be440d9b71a98bb06041e4c8af`. Its GUI scenario queried real
BED/TBI, VCF/CSI, GFF/TBI and GTF/CSI tracks, inspected literal selected rows,
retained Preview, verified unchanged source bytes and preserved the last
track after deletion of an alternate-name CSI index. No replacement index
was created. See [Local indexed genome view](GENOME_VIEW.md).

## Native biological file icon acceptance

All 162 focused native biology and preview checks passed without failures,
errors or skips. Three new checks verify the registered icon provider with
case-insensitive compressed text formats and terminal binary-format suffixes,
without source reads or Documents. They preserve language-owned icons,
directories and unrelated files, and verify that eight distinct format glyphs
remain visible and inside their bounds on light/dark backgrounds at 1x/2x UI
scales. The native contact sheet was visually inspected. The previous 159
reader, editor and action-context checks also passed.

The glyphs use newly drawn native vector geometry, system fonts, text color
and UI scaling. Icon recognition does not add readers or indexed-query support
for additional formats; those capabilities are documented separately.

Strict plugin verification, plugin structure validation, 68 tool checks, lint,
audit and standalone Windows headless startup passed. Windows VM run `9ef5926d618a`
used portable ZIP SHA-256 `e03bc12158147278f1ce9c98b53772344f3cecdefaed183d237dd814c1918c42`. Its GUI scenario inspected the actual
project-tree renderer and confirmed format icon tooltips for FASTA, FASTQ,
VCF/BCF, GFF/GTF, BED, BAM, CRAM and H5AD. Source bytes remained unchanged and
no genomic indexes were created. See [Biological file icons](FILE_ICONS.md).

## Native viewer file context acceptance

All 159 focused native viewer, genome and preview checks passed without
failures, errors or skips. Four new checks use the platform's action-context
snapshot path to verify explicit project, virtual file, file array and file
editor ownership across Preview and Genome roots. They cover tables, details,
controls, detached viewers with distinct sources and disposed roots. No Text
editor, source Document, Undo operation, query or index creation is introduced
by the context provider. The existing 155 reader/editor checks also passed.

Production code uses the public UiDataProvider contract. Snapshot implementation
APIs used to inspect actual action contexts are confined to native and GUI tests.
The legacy component DataContext accessor is not used as evidence for these
modern action snapshots.

Strict plugin verification, plugin structure validation, 68 tool checks, lint,
audit and standalone Windows headless startup passed. Windows VM run `6a8e64c38a77`
used portable ZIP SHA-256 `a9142e27b82a7b6a39764c9837b9a3f1c6ddf0fab7d0ba6cfe0b3d8c348b42fa`. Its GUI scenario inspected native
action snapshots from Preview tables, details and controls, Genome locus,
canvas, status and controls, then revisited the first source. Each snapshot
returned the correct file, project and owning viewer without a Text editor;
the source files remained unchanged.

## Indexed BGZF FASTA acceptance

All 155 focused native genome and preview checks passed without failures,
errors or skips. Sixteen new reader/index checks cover streamed GZI counts,
little-endian offsets, ordering, bounds, stale/changed indexes, buffer crossings,
missing mappings, direct seeks past a sparse invalid prefix, BGZF cross-block
loci and LF/CRLF/CR geometry. They also cover sequence clipping, damaged members,
raw-byte budgets, cancellation, rejection of ordinary gzip and actual execution
in the owned Java worker. The 45 independent parser/process/canvas checks
passed with a 32 MiB test heap.

Two additional native editor checks verify registered BGZF Genome/Preview
coexistence, no source Document or Undo context, compressed index-set queries,
retained completed tracks after index deletion, and visible ordinary-gzip
rejection without sequential fallback or implicit index creation. The existing
137 genome and preview checks passed with the shared decoder changes.

Strict plugin verification, plugin structure validation, 68 tool checks, lint,
audit and standalone Windows headless startup passed. Windows VM run `ca9c3c324acb`
used portable ZIP SHA-256 `dc725b0eb7bfbf1623c5c7360eca45b74a97a3cf5a1ea56d46e8e2f68fe3bb97`. Both plain and BGZF FASTA GUI scenarios
verified explicit indexed queries, selected sequence details and both zoom
directions. The BGZF case crossed blocks, rejected stale GZI while retaining
the last track, preserved the separate record preview and left source/index
bytes unchanged. See [Indexed FASTA genome view](GENOME_VIEW.md).

## Indexed FASTA genome acceptance

All 137 focused native genome and preview checks passed without failures,
errors or skips. The 33 new checks cover direct FAI seeks, LF/CRLF/CR wrapping,
malformed/stale/changed indexes, sparse-source offsets, 1,000,000-base queries,
bounded wire decoding, explicit classpath resolution, actual Java heap/options,
ambient-option removal, worker limits, queue cancellation, deadlines and owned
process cleanup. After qualifying two test-only Java properties with the full
public plugin namespace, the eight process checks passed again. The 29
independent parser/process/canvas checks also passed
with a 32 MiB test heap. The retained FASTA sequence detail is limited to 4 KiB.

Four native editor checks verify Genome alongside Preview/Text, no helper or
Document on open, explicit actual-runtime queries, missing/stale indexes,
unsaved Text guards, retained completed tracks and blocked late publication
after replacement, Stop and disposal. Existing preview checks also passed.

Strict plugin verification, plugin structure validation, 68 tool checks, lint,
audit and standalone Windows headless startup passed. Windows VM run `a3d3efebdea7`
used portable ZIP SHA-256 `3a296f62671058652251f9588df790a2e2cfd7ee94d0fd7bfba98c6866e60d77`. Its GUI scenario verified the native
FASTA ruler/track, selected sequence details, explicit queries, both zoom
directions, stale-index rejection with retained tracks, available Preview/Text
and unchanged source/index bytes. See [Indexed FASTA genome view](GENOME_VIEW.md).

## Literal table and VCF preview acceptance

All 104 focused native preview checks passed without failures, errors or skips.
Fifteen new parser checks cover long UTF-8 fields, wide rows and sample headings,
exact following offsets, literal questionable quotes, quoted empty values,
header-warning snapshots, missing/ragged VCF declarations and rows, original
POS/INFO/sample strings, strict validation beyond retained prefixes and cancellation.

Three new native editor checks verify visible clipped-field/quote warnings,
header warnings across Next/Previous, and inspectable malformed VCF values
without source Documents or Undo contexts. Existing sequence, annotation, log
and compressed-reader/editor checks also pass. Complete source values are
consumed with bounded prefixes; warnings distinguish retained text from source.

Strict plugin verification, plugin structure validation, 68 tool checks, lint,
audit and standalone Windows headless startup passed. Windows VM run `c6462ae47e5c`
used portable ZIP SHA-256 `34675a756b227dce265112f4e5778430f5029c3e4c23ab7939a7e3052682f3e0`. The two GUI scenarios verified CSV/TSV
paging and native Text, long fields and literal quote warnings, VCF sample
strings and headers, missing-heading/invalid-row warnings and unchanged sources.
See [Local data previews](DATA_PREVIEWS.md) and [VCF variants](DATA_PREVIEWS.md#vcf-variants).

## Complete sequence preview acceptance

All 86 focused native preview checks passed without failures, errors or skips.
Twelve new sequence checks and two new native editor checks cover complete
length/GC calculations, clipped definitions and payloads, empty and nonstandard
records, repeated FASTQ definitions, literal quality, structural length errors,
strict UTF-8/NUL validation, cancellation, source offsets and native warnings.
Existing table, annotation, log and compressed preview checks also pass.

The twelve standalone sequence checks additionally passed with a 32 MiB maximum
Java heap. They stream FASTA records larger than 64 MiB in plain, gzip and BGZF
forms and FASTQ input larger than 64 MiB, retaining bounded prefixes while
checking full counts, page-budget boundaries and the exact following cursor.
This heap check does not claim to bound total process RSS or aggregate I/O.

Strict plugin verification, plugin structure validation, 68 tool checks, lint,
audit and standalone Windows headless startup passed. Windows VM run `a8bb37dc43b7`
used portable ZIP SHA-256 `c364e8afeeedbe75215d2965bdfe35850b03e9eefeda9b16118f2fde20595163`. The two GUI scenarios verified full
FASTA length and GC with bounded text and Next/Previous, raw wrapped FASTQ
quality, visible nonstandard-record warnings, structural length errors and
unchanged source files. See [FASTA sequences](DATA_PREVIEWS.md#fasta-sequences)
and [FASTQ reads](DATA_PREVIEWS.md#fastq-reads).

## Compressed preview acceptance

All 72 focused native preview checks passed without failures, errors or skips.
Twenty-four new checks cover gzip replay, BGZF virtual cursors, additional extra
subfields, empty members, CRC, truncation, bounded declared/actual expansion,
invalid cursors, cancellation and owned stream release. BOM lookahead and UTF-8
characters are checked across single-byte BGZF blocks. A selected virtual cursor
reads its own block despite an unrelated corrupt prefix in an owned fixture.

Checks exercise compressed CSV multiline records, TSV, logs and every existing
biological record format, retaining original strings, annotation coordinates,
GFF FASTA boundaries and exact decoded offsets. Native editor checks verify
registrations, binary compressed types, preserved associations, absence of source
Documents/Undo contexts, paging, Reload, Stop and disposal. Existing plain-file
preview checks also pass. The preceding annotation acceptance retains the broader
configured native regression.

Strict plugin verification, plugin structure validation, 68 tool checks, lint,
audit and standalone Windows headless startup passed. Windows VM run `9984af9753cc`
used portable ZIP SHA-256 `78b7adf1aa1d2b51ef27bec59f67d1d5e3e7b9d84d8a95e099167cc950de571b`. It paged gzip CSV multiline records and
BGZF BED forward and back, checked transport labels and original coordinates,
opened compressed log records and verified saved compressed source bytes unchanged.
See [Compressed text records](DATA_PREVIEWS.md#compressed-text-records).

## Log preview acceptance

All 48 focused native preview checks passed without failures, errors or skips.
Fourteen new log-reader checks cover line numbers and exact offsets, Unicode,
blank lines and endings, clipped lines, BOM and empty files, raw Tail alignment
across CRLF and UTF-8 boundaries, a 128 MiB prefix outside the selected window,
changed snapshots, cancellation and strict validation of selected text.

Four new native editor checks verify LOG/OUT/ERR registrations alongside Text,
Tail-only controls, history reset, relative tail numbers, Reload, unsaved edits,
new saved snapshots, Stop and disposal without late publication, source bytes,
absence of source Documents and Undo contexts. The existing annotation, table,
sequence and VCF reader/editor checks also pass. The immediately preceding
annotation acceptance retains the configured 338-test broader regression.

Strict plugin verification, plugin structure validation, 68 tool checks, lint,
audit and standalone Windows headless startup passed. Windows VM run `a1e1a0de1bf9`
used portable ZIP SHA-256 `56026ac493725f947973125bf67eaba0037603794b70ca7d7c0df36cafca7413`. It verified ordinary log paging,
explicit bounded Tail snapshots with relative numbers and metadata, Reload
to byte zero, native Text and OUT/ERR previews, with source bytes unchanged.
See [Logs and explicit tail snapshots](DATA_PREVIEWS.md#logs-and-explicit-tail-snapshots).

## Annotation preview acceptance

The configured 338-test native regression passed without failures, errors or skips.
Thirty focused preview checks include thirteen new annotation-reader checks and
two new native editor-manager checks. They cover literal GFF/GTF attributes,
unchanged 1-based GFF/GTF and 0-based BED coordinates, exact byte cursors,
interleaved comments/directives, optional BED columns and the GFF FASTA boundary.

Checks verified per-page header snapshots across Next/Previous, clipped UTF-8
fields, bounded metadata and columns, visible page-budget warnings with exact
continuation, malformed-row warnings, strict validation beyond retained text,
source changes, cancellation and concurrent reads without shared page state.
The registered editors coexist with native Text, retain original file bytes,
and show row/page warnings without loading a source Document or supplying an
Undo context. An owned loopback listener confirms that HTML-looking metadata
does not fetch a resource. Existing CSV/TSV, FASTA/FASTQ and VCF checks also pass.

Strict plugin verification, plugin structure validation, 68 tool checks, lint,
audit and standalone Windows headless startup passed. Windows VM run `52e1baa02c02`
used portable ZIP SHA-256 `507758b3303406e4a3f14dd21fafaeecb6342432b7e63775968b5a0a93a80e04`. It opened all three annotation formats,
paged GFF to its embedded FASTA boundary and back, checked literal metadata and
GTF attributes, inspected BED coordinates/optional fields and an invalid-row
warning, switched to native Text and verified all source files unchanged.
See [Genomic feature annotations](DATA_PREVIEWS.md#genomic-feature-annotations).

## Slurm jobs acceptance

The full 323-test native regression passed without failures, errors or skips.
Eight new checks cover local-only workspace history restoration, explicit host
selection, directory override retention, removed profiles, project trust and
native decoding of the same saved-workspace fixture used by graphical acceptance.
An unused loopback listener verifies that opening, editing and the history timer
make no SSH connection.

The panel submitted actual jobs through pinned-key OpenSSH to the owned Slurm
22.05.8 fixture. Checks verified literal empty/quoted arguments, multiline
environment values, remote-only PATH, resource selection, separate logs, output
files and exit status 7. Saved history refreshed and read logs through the
original host after shared profiles were removed. Sorted-row cancellation left
an independent job running; explicit recovery restored the original job without
repeating its command. Stop and panel disposal confirmed remote cancellation.

Strict plugin verification, plugin structure validation, 68 tool checks, lint,
audit and standalone Windows headless startup passed. Windows VM run `d4f140cb6607`
used portable ZIP SHA-256 `e4188ff64e73ca890deaa8c200d0e02661449c5e1631a1a8b3e37a87267b32a5`. It opened the registered Slurm jobs tab,
restored a saved receipt, selected its history row, checked the action states,
edited all submission fields and retained an explicit directory across profile
reload without submitting or requesting remote status. The real operations are
covered by the native checks above. See [Slurm jobs](REMOTE_HOSTS.md#slurm-jobs).

## Slurm run acceptance

The full 315-test native regression passed without failures, errors or skips.
Twenty Slurm checks cover resource validation, detached workspace persistence,
shared-host snapshots, all five native scientific configuration types, literal
batch arguments and multiline variables, log paths containing percent and pipe
characters, bounded UTF-8 decoding, result files and actual command exit status 7.

The owned runtime used pinned-key OpenSSH and Slurm 22.05.8 with a real
single-node controller and worker. Tests verified lost-acknowledgement recovery
without duplicate submission, replay rejection, Stop, console detach, project
lifetime disposal and cancellation during the actual sbatch call. Foreign IDs,
ownership text in job names and malformed multiline server receipts could not
redirect cancellation. An independent job remained running. A deliberately
unreachable destination retained an unknown, recoverable workspace receipt.

Native Shell execution used the registered program runner, and a separate
actual batch selected an existing remote Python venv. Final status used the
controller's retained wait status because this owned fixture has no SlurmDBD;
accounting parsing, ambiguous records and missing final records also have
deterministic coverage. The fixture client used only its isolated identity,
with the test process detached from the user's SSH agent.

Strict plugin verification, plugin structure validation, 68 tool checks,
lint, audit and standalone Windows headless startup passed. Windows VM run
`4ac0dd39ac19` used portable ZIP SHA-256 `acc0af4da3bcb3c59811247c9ffc5289727b9d000d73e51adebf46e4f5876ab9`. It saved the shared host,
remote directory and explicit scheduler resources through the native run
editor, then verified their persisted values without submitting GUI work.
Actual batch execution is covered by the native checks above.
See [Slurm targets](RUN_CONFIGURATIONS.md#slurm-targets).

## Remote tools acceptance

The full 295-test native regression passed with no failures, errors or skips.
Twelve new checks cover the native panel's explicit profile selection,
directory override retention, removed-profile handling, project trust and
workflow action registration, plus actual remote commands and interpreter
probes. Opening, editing and reloading the panel make no network requests;
an unused loopback listener verifies that boundary.

The Remote console buttons ran through actual pinned-key OpenSSH to the
owned Linux fixture. Command checks verified empty and literal arguments,
multiline environment values, separate stdout/stderr, remote-only PATH,
result files and exit status 7. Python reported its remote installation;
R reported the independently checked Rscript 4.6.2 installation. Stop and
console disposal confirmed owned remote cancellation. A deliberately
hanging interpreter probe was cancelled after its thirty-second allowance.

Two native environment-editor checks preserve LF and CRLF values across
inheritance changes and retain normal inline editing. This covers the
shared editor used by the panel and native scientific configurations.

Strict plugin verification, plugin structure validation and standalone
Windows headless startup passed. Windows VM run `711e93744165` used portable ZIP
SHA-256 `e796cadd66e37095a229d50d04a756dbb716cd31270b7c45e3123f14a55a1630`. It opened the registered Remote tool window,
selected a shared host, checked the Python/R defaults and action states,
and retained an explicit directory while reloading profiles. It did not
contact the placeholder host; real execution is covered by the native
checks above. See [Remote tools](REMOTE_HOSTS.md#remote-tools).

## SSH run acceptance

The full 283-test native regression passed with no failures, errors or skips.
Twenty SSH checks cover all five native configuration types, saved profile
and directory options, immutable launch snapshots, path mapping, remote venv
and renv selection, bounded control requests, and session lifecycle behavior.
Actual OpenSSH connects to an explicitly owned loopback Linux fixture with
its own identity and pinned host key; user SSH keys and trust files are kept.

The registered native runner verified remote input/output, literal arguments,
explicit variables, clean remote PATH, a prepared venv and exit status 7.
Protocol checks also cover a legitimate exit 255, pre-launch cancellation,
TERM-resistant descendants, refusal to signal a foreign process identity,
an independent execution continuing after Stop, project lifetime disposal,
console detach, and unknown remote state on an unreachable destination.
Shell job diagnostics cannot print the control script or its literal
environment values into the command console. Control-request checks bound
both output streams, close input and confirm owned local process-tree exit
after timeout while an independent process remains alive.
Enable actual SSH checks with the **sshFixtureProfile** Gradle property and
an explicitly prepared loopback fixture profile.

Strict plugin verification, plugin structure validation and standalone
Windows headless startup passed. Windows VM run `ce404ab25069` used portable ZIP
SHA-256 `2b38242ad2afb08c6da2f75b35c97cf7a0d0e8abd3b6b8101d6ceffecf47263d`. Its native run editor selected a shared SSH profile,
saved an explicit remote working directory and verified the persisted
configuration without connecting to its placeholder host. Real SSH
execution is covered by the native cases above. See
[SSH targets](RUN_CONFIGURATIONS.md#ssh-targets) for host prerequisites,
receipt recovery and the boundary around deliberately detached work.

## Local SIF run acceptance

A 263-test native regression passed with no failures, errors or skips.
Nine additional checks on the final SIF environment encoding also passed:
seven plan, path, persistence and Jupyter network checks, plus actual
Apptainer 1.5.5 and SingularityCE 4.6.0 executions. The other scientific
runner sources remained unchanged during that final refinement.

Apptainer ran through an explicit WSL launcher; SingularityCE ran in a
separate owned Ubuntu fixture. Both used the same existing local SIF
and checked mounted input/output, empty and literal arguments, separate
stdout/stderr, and exit status 7. Both ran a value containing commas,
equals signs, quotes and a newline, and a single value ending in a quote
through the runtime's no-evaluation CSV environment option. The fixtures
install runtimes separately; the product does not install or download them.
Enable these checks with sifHostDirectory and the sifApptainer/sifSingularity
Command, Image and LinuxDirectory Gradle properties.

Strict plugin verification and standalone Windows headless startup passed.
Windows VM run `6ab1dc046761` used portable ZIP SHA-256 `80091f7919465f19dca9f07fa06b4364f5a607fb6196d974f240cb2c08d4d643`. Its native
editor selected Apptainer, entered an explicit Linux mapping and local SIF,
and delivered the literal command to an owned Python runtime probe.
Actual SIF engines were exercised by the native cases above. Custom bridge
processes outside the launcher's process tree are outside this target's
cancellation guarantee.

## Container run acceptance

The Community suite passed 254 native tests. Actual Docker 29.9.3 and
Podman 6.2.1 checks covered mounted project files, literal and empty arguments,
explicit variables, output streams, nonzero exit status, Stop, immediate
cancellation, removal of the owned container, and preservation of another
container. Both engines executed an installed Linux venv and replaced an
image's deliberately different ENTRYPOINT.

An installed JupyterLab 4.6.6 image served an authenticated API request
through the configured loopback port and became unavailable after Stop.
Controlled native process tests covered bounded output, OS exit barriers,
failed and transient cleanup, ownership refusal, redacted diagnostics,
and hanging cleanup commands while preserving an unrelated process.
Saved target fields were checked across all five native configuration types.
Enable owned-runtime checks with the containerDockerCommand,
containerDockerImage, containerPodmanCommand, containerPodmanImage, and
containerJupyterImage Gradle properties. Strict plugin verification and
Windows headless startup passed.

Windows VM run `a4b0a6197b7a` used portable ZIP SHA-256 `4d16d7a0ba20182655d23d67c6b0ff1f1efff8025711219a2cee8f966cfe5afe`. The GUI selected
Docker in the native editor, entered an existing image and an owned Python
engine probe, and verified literal OCI arguments and completion of all owned
cleanup inspections. This GUI case checks editor and command integration;
the native cases above exercise the actual container engines.

## Existing environment discovery acceptance

The Community suite passed 231 native tests. Twelve discovery checks covered
project markers, traversal limits, Windows junctions, manager selection,
literal query arguments, explicit variables, duplicate and uninstalled
prefixes, partial failures, timeout and cancellation, editor disposal,
unchanged selection, and R-specific renv results. The installed Conda,
Mamba, and Micromamba runtimes listed an owned installed prefix before
executing it. Strict plugin verification and Windows headless startup passed.

Windows VM run `bac3f3c062cb` used portable ZIP SHA-256 `a258071dde1a2bb2e28d2bd48216194eac6d5e85d74c18b7515ea20dcc27c362`. The native
editor discovered an owned Python venv, retained Local mode and the empty
prefix while the results were dismissed, and applied the prefix only after
explicit selection. The selected environment then ran its actual Python
and verified its process environment, PATH, and literal arguments.

## Python venv run acceptance

The Community suite passed 219 native tests. The venv checks covered saved
selection, missing pyvenv.cfg or executable directories, missing Python,
and missing named Jupyter launchers. An installed Python venv confirmed
interpreter selection, sys.prefix, VIRTUAL_ENV, PATH ordering, explicit
Path values on Windows, disabled parent-environment inheritance, quoted
and empty arguments, output streams, and a nonzero exit status. Enable
the runtime test with -PrunVenvPrefix. Strict plugin verification and
Windows headless startup passed.

Windows VM run `466f10aa799b` used portable ZIP SHA-256 `34f5b088eb7020f2901ad3c03621ebc23277fc679e63e6a6313b3a29137d9d71`. The scenario
created an owned venv without pip, selected it through the native run
editor, and launched its actual Python interpreter. The script verified
its environment, PATH, and literal arguments before writing its result
in the project directory.

## R renv run acceptance

The Community suite passed 215 native tests. The renv checks covered saved
project selection, missing lockfiles, rejection in non-R configurations,
and escaped paths containing spaces and apostrophes. Rscript 4.6.2 with
renv 1.3.1 loaded the selected project and its library, preserved the
configured working directory, bypassed the workspace startup profile,
and received quoted and empty arguments. Enable the runtime test with
-PrScriptCommand and -PrenvLibrary pointing to an installed Rscript
launcher and a library containing renv. Strict plugin verification and
Windows headless startup passed.

Windows VM run `397842f65148` used portable ZIP SHA-256 `b68ab5727ef56ae5bd8c217a6b2bfd1308dbf975110471ef55d6a214cbacfeb9`. The native
R configuration editor selected the renv project and disabled the manager
command field. A test executable checked the generated R expression,
escaped project and script paths, and literal script arguments.

## Conda environment run acceptance

The native checks covered 211 tests. The environment tests covered settings persistence,
legacy configurations defaulting to Local, invalid prefixes and managers,
and structured arguments for Conda, Mamba, and Micromamba. Runtime tests used
Conda 26.9.4, Mamba 2.9.0, and Micromamba 2.10.0 with an explicitly created
empty environment. Each manager provided the selected CONDA_PREFIX, preserved
a quoted and an empty argument, displayed both output streams, and reported
the child process exit code. Enable the tests with -PcondaRunPrefix and the
-PcondaManagerCommand, -PmambaManagerCommand, and -PmicromambaManagerCommand
launcher commands. Strict plugin verification and Windows headless startup
passed. The full run encountered an asynchronous Docker container cleanup
race in the existing PHP fixture. Its isolated rerun passed.

Windows VM runs `8ecae3530345` and `2b1d9c0d4170` used portable ZIP SHA-256
`f91e2a1b9338725628decb077564d7ccc185a7b4eb36b9dc3ceedd8ce55bc8a0`. The environment scenario selected Conda in the native editor
and ran through a test manager that checked the prefix and forwarded
arguments. The Jupyter scenario checked its port field and native launch
after the shared editor gained environment settings.

## Jupyter server run acceptance

The Community suite passed 205 native tests. Jupyter checks covered saved
settings, port validation, optional notebook paths, and server arguments.
The runtime tests used JupyterLab 4.6.6 on Windows. They verified authenticated
file access within the selected root, rejection of an unauthenticated
request, stopping through Run Manager, and failure on an occupied port
without fallback. Set `-PjupyterRunCommand` to an installed Jupyter launcher to
enable these tests. Strict plugin verification and Windows headless startup
passed.

Windows VM run `cc130ac6c7b0` used portable ZIP SHA-256 `a9fd42f0c5fec22b863d7e7548ac701d10ad69b0ff852c2ba9cbc2854910b936`. The scenario
created a Jupyter configuration in the standard editor, selected a port,
and launched a test executable in the native Run console. The executable
checked the selected port, loopback binding, root directory, no-browser
option, and disabled port retries.

## R script run acceptance

The Community suite passed 201 native tests. R checks covered launcher
defaults, saved settings, required script paths, and argument handling.
The runtime test used Rscript 4.6.2 on Windows and verified a path with
spaces, literal and empty arguments, an explicit environment value,
a result file in the selected directory, both output streams, and a
nonzero exit status. Set `-PrScriptCommand` to the installed launcher command
to enable this test. Strict plugin verification and Windows headless
startup passed.

Windows VM run `4ee2c2be6202` used portable ZIP SHA-256 `4fba839dca7eab8b3af2289f43a921ea93252ce3579b8ab1169c892b3c3aeb89`. The native
configuration editor launched the actual Windows Rscript 4.6.2 runtime
from an isolated fixture. The script checked literal and empty arguments
and wrote its result in the project directory. The runtime is supplied
explicitly with -PrScriptGuiRuntimeDirectory when building GUI fixtures.

## Snakemake workflow run acceptance

The Community suite passed 198 native tests. Snakemake checks covered the
launcher defaults, saved settings, required workflow paths, and quoted
arguments passed through the registered runner. The runtime test executed
an owned workflow with Snakemake 9.27.2 in a Linux container without network
access and checked its output file. Set `-PsnakemakeRunCommand` to the installed
launcher command to enable this test. Strict plugin verification and
Windows headless startup passed.

Windows VM run `d3ad60948c75` used portable ZIP SHA-256 `ad1efe0e93420ecf90158711b6bd10a87e60054d2d555451c43f7e7af5ffa725`. The scenario
created a Snakemake configuration in the native editor and launched it in
the Run console. A test launcher checked the resolved Snakefile path,
one-core option, and the configuration argument containing a space.

## Nextflow workflow run acceptance

The Community suite passed 195 native tests. It checked Nextflow defaults,
saved settings, required workflow paths, the workflow path with spaces,
and quoted argument handling through the registered runner. The same
runner executed an owned workflow with Nextflow 26.10.0 in a Linux
container with networking disabled. To use an installed runtime in this
test, set `-PnextflowRunCommand` to the launcher command. Strict plugin verification
and Windows headless startup passed.

Windows VM run `dfcf59ff584b` used portable ZIP SHA-256 `c04dda58c2ed666ffad2665433abcb17542a9fd720d758ece9be5c4fd53e5ebf`. Both Nextflow
and Shell opened the standard configuration editor and ran in the native
Run console. The Nextflow scenario used a test launcher to confirm the
run subcommand, the resolved workflow path, and the quoted argument.

## Shell pipeline acceptance

The Community suite passed 192 native tests. The Shell tests covered native
settings serialization, independent configuration copies, and validation of
the executable, script, and working directory. The registered runner
preserved quoted and empty arguments, used the selected directory and
environment, displayed both output streams, and reported the exit code.
Stop terminated the owned parent process and its child on Windows. Strict
plugin verification and Windows headless startup passed.

Windows VM run `299250bab29a` used portable ZIP SHA-256 `b928db7a7915bf102c3085cb668dbc0cc33f56fe8f4dd278a258676fc5c81675`. The native
Run/Debug Configurations dialog created the Shell configuration, launched an
owned script from a path containing spaces, and opened its Run console.
The script received the configured literal arguments and wrote its result
in the project directory.

## Haskell editor acceptance

The Community suite passed 188 native tests with the optional language servers
enabled. The Haskell tests covered the TextMate grammar, native line comments,
and language recognition for `.hs`, `.hsig`, and `.hs-boot`. Haskell Language
Server 2.15.0.0 and GHC 9.6.7 provided document symbols, reported an unresolved
identifier, cleared the diagnostic after an edit, and shut down after the
fixture closed. Strict plugin verification and Windows headless startup passed.

Windows VM run `05e076fa1fb3` used portable ZIP SHA-256
`b93ff95350fa918e59fb8a7ac1d9a2db63d07f179a0ebdfa30fc9bdacd47e386`. The Haskell editor displayed the unresolved
identifier, cleared the diagnostic after a saved repair, and opened the
imported declaration with Go to Declaration.

## Julia editor acceptance

The Community suite passed 185 native tests with the optional language servers
enabled. The Julia editor tests checked the TextMate grammar, the native line
comment action, and the LSP language ID. Julia 1.13.4 with LanguageServer.jl 6.0.1
returned the exported module function through the registered profile and shut down
after the fixture closed. Strict plugin verification and Windows headless startup
passed.

Windows VM run `88905b5b96d6` used portable ZIP SHA-256
`4a088adcbb24c403ef3ac671c8a470044b981bae52ce8e657efad1393b8c55af`. File Structure received the `area` symbol from
LanguageServer.jl. The native line-comment action prefixed the Julia module
declaration with `#`. The run used a 768 MiB IDE heap and a dedicated
writable Julia depot.

## CWL editor acceptance

The Community suite passed 182 native tests with the optional language
servers enabled. The CWL fixtures checked YAML parsing and commenting,
file matching and the server language ID. Benten 2021.1.5 supplied the
`baseCommand` document symbol through the registered profile and shut down
after the fixture closed. Strict plugin checks and Windows headless startup
passed. A Linux container also returned the symbol through standard I/O.

Windows VM run `119cb907fc17` used portable ZIP SHA-256
`b245618f868776577d8c202708e49c1165a6964f0c175814f647f1e7949ef1aa`.
Opening File Structure requested document symbols from Benten in the
ordinary editor. The editor then applied a YAML line comment to the CWL file.

## WDL editor acceptance

The Community suite passed 179 native tests with the optional language
servers enabled. The WDL tests checked the TextMate association, shell
command and placeholder scopes, line comments, and bracket pairing.
The real Sprocket 0.34.1 process found an imported task declaration,
supplied workflow symbols for Structure, reported an unknown name, and
removed the diagnostic after an edit. The fixture checked server shutdown. Request queue tests confirmed that each
reply advances the queue and that document updates, server callbacks, and
cancellation continue to flow. Tests also cover analysis before folding or
Structure when a document changes while a request is pending.
Strict plugin verification and Windows headless startup passed.

Windows VM run `f63698770bf3` used portable ZIP SHA-256
`e008ea347f81f5932cde8771a14f91d42d555ab4fb6e70264ac27cbabffec5d6`. The two-processor VM reproduced a stalled Sprocket session with concurrent
requests. With the WDL request queue enabled, the ordinary editor jumped to the imported task, replaced the first diagnostic with a
different result after saving, and cleared the second diagnostic after a
repair and save.

## Fortran editor acceptance

The Community suite passed 173 native tests with the optional language
servers enabled. Its Fortran tests checked the bundled free-form and
fixed-form TextMate grammars, comments, bracket pairing, and a shared
fortls 3.2.2 process. The real-server fixture resolved a fixed-form module
from free-form code, retrieved Structure symbols, reported a missing module,
and cleared the diagnostic after a save. The test verified server shutdown.
Strict plugin verification and Windows headless startup passed.

Windows VM run `ffca172b3cda` used portable ZIP SHA-256
`359196b2b4c66c64323d1514a8330890da39c1653c4fe9b2f7a6b2c55d59311e`. It checked the
cross-form declaration jump, the saved diagnostic repair, and the native
line-comment action.

## PHP editor acceptance

The Community suite passed 170 native tests with the optional language
servers enabled. The PHP editor used the bundled TextMate grammar and
native comment and bracket actions. The settings test changed the mapped
root, switched profiles, applied the change and checked the persisted value
and validation behavior. Transport tests covered Unicode, path containment,
workspace edits, and fragmented or malformed protocol frames.

On Windows, Phpactor 2026.06.23.0 ran under PHP 8.4.28 in a Linux Docker
container with network access disabled. The workspace had a Windows path
in the IDE and `/workspace` in the server. The integration test resolved a
sibling declaration, retrieved Structure symbols, detected and cleared a
syntax error after an edit, and verified that the owned container exited.
Strict Community plugin compatibility and structure verification passed.

## Motorola 68k editor acceptance

The Community suite passed 161 native tests with the optional language
servers enabled. The Motorola 68k tests checked the dedicated file
associations, TextMate editor actions, and repair of a damaged grammar
cache. The installed m68k-lsp-server 0.15.0 process supplied symbols,
resolved a label in an included file, reported an unsupported 68000
instruction, updated diagnostics after an edit, and exited cleanly.
Strict compatibility, plugin structure and headless Windows startup
verification passed.

Windows VM run `1c9499d9983f` used portable ZIP SHA-256
`11fdeff475355277c53b6948b9e6f8081221676b4bd2cbe9f6868dbf539fe452`. The ordinary editor
showed the processor diagnostic, navigated to the included label, cleared
the diagnostic after a save, and inserted a line comment with TextMate.

## Makefile editor acceptance

The Community suite passed 158 native tests with the optional language
servers enabled. The Makefile tests exercised the stock TextMate grammar,
native comment and bracket actions, and the file patterns recognized by the
server profile. With make-ls 0.1.25, the integration test checked Structure,
navigation to an included target, a missing prerequisite diagnostic, its
removal after an edit, and shutdown of the owned server process. The fixture
does not run recipes. Strict Community plugin compatibility and structure
verification passed.

## C# editor acceptance

The Community suite passed 155 native tests. The C# editor retained the
Community lexical association and matched `.cs`, `.csx`, and `.cake` to
the same profile. With csharp-ls 0.28.0 and .NET SDK 10.0.301, a dependency-free
project restored offline, resolved a declaration in a sibling file, exposed
the nested method in Structure, cleared a compiler diagnostic after the save,
and shut down the held server process. The native test uses LSP4IJ's public
synchronizer after the actual edit to order the diagnostic pull in unit mode.
Strict plugin verification and `make check` passed.

Windows VM run `06af7a248501` used portable ZIP SHA-256
`5bc1f2519821d80223ddc6441ee3b86ec92012e86f672142dd0c6380398ca4b4`.
The ordinary editor reported the first compiler diagnostic, navigated to the
sibling declaration, and replaced the first diagnostic with a new one after
saving the edited file. Saving the repair cleared the second diagnostic.
The GUI test waited for the editor`s automatic language-server updates.
The distribution also passed the headless startup check.

## C and C++ editor acceptance

The Community suite passed 152 native tests. C and C++ kept the platform
file associations, highlighting, comments, and bracket pairing. With clangd
22.1.8, real C17 and C++20 cases used their own compilation commands and
resolved functions declared in headers. Both reported and cleared
undefined-name diagnostics, supplied Structure symbols, and shut down the
server. A project with both C and C++ files used the same clangd process
with separate language IDs. Strict plugin verification and `make check` passed.
The staged Windows distribution also passed the headless startup check.

## Rust editor acceptance

The Community suite passed 148 native tests, including the Go, Nextflow and
Rust language servers. Rust editing exercised the platform TextMate grammar,
comments, brackets, and separate Go and Rust settings drafts. The real case
used rust-analyzer, Cargo, and rustc 1.97.0 on an offline Cargo project. It
resolved a definition in another module, exposed the main symbol in Structure,
reported and cleared a type-mismatch diagnostic after editing, and shut down
its server process. The example crate passed `cargo check --offline` in a
separate work directory. Strict plugin verification and `make check` passed.

## Go editor acceptance

The Community regression suite passed 144 native tests, including Go editing
with the stock TextMate grammar and profile persistence and validation. The
installed gopls 0.23.0 and Go 1.26.4 resolved a declaration in a sibling file,
returned a document symbol, reported and cleared a compiler diagnostic
after editing, and shut down the tracked server process. The test used a
temporary dependency-free module and disabled Go module downloads.

The portable Windows distribution passed headless startup with its stock
plugins. The isolated Windows 11 VM run `9b0bef408eef` loaded LSP4IJ from its
test profile and used the same Go and gopls versions. Its native editor
showed an undefined-function diagnostic, cleared it after the edit, and
used Go to Declaration to open the sibling source file. The tested
portable archive SHA-256 is
`bcf3ef5d1639d11a4f035aa180ce83004ba189bc937e80015b20b52108c946bf`.

## Nextflow editor acceptance

The native Community suite passed 139 tests with LSP4IJ 0.21.0. Nextflow
editor tests checked script and configuration detection, multiline strings,
comment actions, and brace pairing. The official language server 26.10.0
resolved a definition in an included script, returned the named workflow for
Structure, reported and cleared a missing-function diagnostic after editing,
and exited during teardown.

The portable Windows distribution passed standalone startup without LSP4IJ.
Plugin structure checks and strict IntelliJ Plugin Verifier checks passed
against Community build 252.28539.97.

The Windows 11 VM acceptance run `6dcb87fc7f5a` installed LSP4IJ into an
isolated profile of the portable distribution. The native editor displayed
an unresolved-function diagnostic, removed it after the edit, and opened
the definition in the included file through Go to Declaration. The test used
the portable archive with SHA-256
`1144a1f957b545b3042373641808cc78c73fc464d9d2b691d075e24733a7058a`.

## R editor acceptance

The Community regression suite passed 136 tests with R Language 252.28539.97
loaded. The four R editor tests exercised native highlighting, comments, brace
matching, Structure View, local declarations, cross-file resolution through
source calls and syntax diagnostics without an R interpreter.

The packaged Debian launcher loaded the separately installed R provider in an
isolated profile and indexed its R project settings and editor preferences.
The package supplied the provider's Markdown and IntelliLang dependencies.

The Windows 11 VM installed R Language into an isolated profile of the
standalone Windows ZIP. The GUI test opened the caller and used Go to
Declaration on its function call. The editor opened the definition in the
sibling script loaded with source.

## Verified build inputs

- Gradle 9.1.0 wrapper JAR SHA-256:
  `76805e32c009c0cf0dd5d206bddc9fb22ea42e84db904b764f3047de095493f3`.
- Gradle 9.1.0 binary distribution SHA-256:
  `a17ddd85a26b6a7f5ddb71ff8b05fc5104c0202c6e64782429790c933686c806`.
- PythonCore 252.28539.97 official Marketplace archive SHA-256:
  `7001e8fd19b93e732b6c9ec3af7f24950f419e0e6c0d9dea621086cc4b2a092c`.
- IntelliJ Community 2025.2.6.3 Windows archive SHA-256:
  `ee3bb2bf315298da0758f5d72ee97a9c5e017f22d129c12db80b69a392f4673e`.

Official checksums were obtained from Gradle/JetBrains and matched the downloaded
inputs. The platform archive is 1,349,276,875 bytes. Downloading/extracting it and
initial dependency resolution accounted for most of the first successful build,
which took 13 minutes 30 seconds on this network/host. This is not a benchmark
of compiling a populated KaryoForge implementation or of normal IDE startup.
A subsequent `make build` of the unchanged minimal plugin took 12.3 seconds
including Make/Gradle startup, with most tasks up-to-date. The cached native
platform test command completed in 12 seconds. These are individual observations,
not performance guarantees for larger feature sets or clean compilation.
Those foundation measurements refer to the source tree preserved at revision `3edea48`. With editing
preferences present, an observed plugin/structure/index build took 35 seconds,
the native test command 26 seconds including compilation, and verification
50 seconds. These are separate single-run observations on the cached SDK.

Python runtime acceptance used an explicitly selected disposable Python 3.14.6
virtual environment with pytest 9.0.2. Script and module execution preserved an
explicit environment value. Native unittest/pytest gutter contexts each ran
exactly one selected test; a failing neighbour was not executed. The debugger
paused at the requested line, evaluated `value` as `42`, resumed and exited
successfully. All owned children terminated. Editor tests checked PSI/tokens,
cross-file resolution, completion, formatting and interpreter notification scope.
A heavy multi-module fixture checked preservation of project/other-module Java
SDKs, cancellation and non-Python rejection. Strict verification resolved the
pinned PythonCore locally and downloaded zero dependency bytes during the check.

The Windows distribution was assembled from the pinned SDK/PythonCore archives
with an explicit bundled-plugin allowlist. Its packaged Java started the native
headless settings-index command in a disposable profile, reported KaryoForge
IC-252.28539.97 and loaded both PythonCore and the public plugin. The generated
indices contain their actual settings IDs. The per-user installer compiled with
NSIS 3.13 using zlib compression and is 627,578,267 bytes. Native launcher resource
metadata reports KaryoForge/OpenKaryon; the local executable is unsigned.
Setup and uninstall were not run on the owner's Windows installation.

Existing-environment acceptance additionally created a disposable real virtual
environment, initialized it through PythonCore's native SDK setup, reused the
same SDK on repeated selection and ran a native Python configuration whose
`sys.executable` matched that environment. Bounded-discovery tests exercised
missing markers/executables, dotenv exclusion, nested-directory exclusion,
normalized path identity and preservation of module/project SDK state. The
strict verifier reported Compatible. Package refresh retains a deprecated
public provider bridge; internal APIs remain rejected.

Reports are written to `build/reports/tests/test` and
`build/reports/pluginVerifier`; native XML results are in `build/test-results`.
The default native test task now runs with the branding overlay and isolated
AppData directories. Eighty-six native tests are available without runtime
opt-in. The complete explicit-runtime invocation passed 121 cases, including fifteen Python runtime
cases and twenty real notebook probe/kernel/editor cases. The remaining checks
cover passive models, native editing, scope, settings and provider integration.

Real-process console lifecycle regressions check that completed and failed output
can be disposed while post-processing remains active, without late cancellation.
Disposing active output still cancels and terminates its owned process. These
cases preserve the selected module interpreter and verify the actual failure
output for a nonzero exit.

Creation acceptance created a real environment, ran its bundled pip and assigned
its native SDK only when the original module selection was still current. A
cancellable owned Python process exited after cancellation. Console resources
were disposed explicitly by their owner; native test teardown found no leaked
editors. Validation rejects pre-existing directories and missing parents before
starting a process. Interrupted directories are preserved for manual inspection.

The project workflow checks use PythonCore's registered new-project step and
native Python module builder. They create module roots with spaces, preserve the
existing project SDK and confirm that source/dependency/environment files survive
setup. These native checks do not simulate clicking through the wizard or the
platform trust/window-selection dialogs; the separate GUI suite covers those
project workflows.

Dependency acceptance installed an owned wheel through a requirements file with
spaces using `--no-index`, imported its value with the selected real interpreter,
removed it and verified both native package state and import removal. A missing
wheel produced a real pip failure without changing the module SDK. Base-Python
and missing-file guards passed. The final package boundary passed targeted tests
and strict verification after replacing internal provider calls with its public
compatibility bridge; deprecation diagnostics remain visible.

Standard project acceptance used real offline pip with a dependency-free owned
PEP 517/660 backend. Both editable and ordinary installations included a declared
extra and a `src` module. A source edit was visible immediately in editable mode;
after an ordinary install, another source edit did not change the installed copy.
Native metadata tests covered tables, inline/dotted keys, quoted extra names,
unterminated strings and rejection of tool-only configuration. Strict verification
accepted the explicit TOML dependency without internal API usage.

Session acceptance launched two real native Python Consoles with different
interpreters, executed input in both, changed the module SDK and verified that
the first console kept its original runtime. A native terminal customizer
activated each chosen virtual environment; real `cmd` children reported the
expected `sys.executable`. Saved console preferences were preserved. Native
project save/dispose/reload restored the module SDK and source files. Terminal
widget interaction and PowerShell activation also passed in the separate VM
GUI scenarios described below.
Forced console cleanup can leave native RPC/socket shutdown warnings in test
logs; all owned processes terminated and the native suite passed.

The latest installer includes the vendor consent resource and disabled usage
collection/sending properties. Its SHA-256 is
`f54a3222ece9d59ba17cdef451fee37ee6bad4ccc6c379b1ddd6d7cbd2812727`.
The packaged-Java smoke run used isolated AppData directories as well as native
config/cache/log paths and exposed both public and Python settings successfully.

Raw local diagnostics and cache paths are not committed as product evidence.

## Local file preview acceptance

Fifteen parser and native editor checks cover CSV/TSV, FASTA, FASTQ and VCF.
Tests include byte-aligned pagination, complete sequence lengths, raw quality
and sample fields, metadata bounds, malformed UTF-8 or records, source changes,
cancellation and disposal. The native editor manager opened the preview beside
Text, and the preview alone did not create a source document or change file bytes.

The Windows portable ZIP SHA-256 is
`eec758168c3b4829279dc638d79884952775ac7abaa91fe8e4c7e437eda8ce6a`.
The archive contains the four readers and both native editor registrations. It
passed structure checks and headless startup with bundled Java and PythonCore.
Six GUI scenarios passed on a separate Windows 11 VMware guest using this
archive. The scenarios covered CSV/TSV pagination and the native Text tab,
long FASTA records, raw FASTQ quality and length errors, VCF metadata and
sample values, distribution startup and passive notebook opening. The four
preview scenarios verified that browsing left their source files unchanged.
JUnit reports for runs `058530451606`, `2b5ef94ee676` and `5be53407b240` are
stored in ignored build output.

## Notebook distribution GUI acceptance

All 24 unique GUI methods passed in completed per-method JUnit reports from the
same public portable IDE archive on a separate Windows 11 VMware guest. The
guest had 4 GiB RAM and reported two logical processors. The sequential run
configuration requested 512 MiB for JUnit and 768 MiB for each IDE. Its base Python was
3.14.6; notebook cases used a fresh owned environment installed from the
transferred locked offline wheelhouse. No graphical IDE ran on the development
desktop.

| GUI coverage | Passed methods |
| --- | ---: |
| Distribution startup, About and consent | 1 |
| Native Python project wizard and module isolation | 2 |
| Environment creation/selection/cancellation/reopen and editor intelligence | 2 |
| Requirements/package operations, diagnostics and owned cancellation | 3 |
| Project installation, extras and invalid metadata | 2 |
| unittest/pytest scopes and debugger breakpoint/evaluation/resume | 3 |
| Native Python consoles and cmd/PowerShell sessions | 2 |
| Notebook creation/cancellation, passive paging and raw JSON repair | 3 |
| Notebook source/structure editing, locks and keyboard Save/Undo/Redo | 2 |
| Notebook workspace Python/dependencies/reopen and queue/kernel controls | 2 |
| Notebook input/getpass, rich PNG/text/passive HTML, result history and input cancellation | 2 |

Only completed leaf-test successes count; interrupted, skipped and failed
attempts do not. The recorded methods assert real notebook bytes, interpreter
identity and result models as well as visible controls. A real execution counter
proves notebook result Undo/Redo does not execute code again. Ordinary/password
input is synthetic, masked where requested and absent from saved notebook data.
Input cancellation prevents the later queued marker, including after reopening.

The notebook distribution archive tested here has SHA-256 `8f7ff2e0cf91cc2ba2b7bcb098ec1c4dfcd3db0a7919da90dca3c9d7a705af0a`.
Completed evidence is recorded under ignored `build/ui-test-results/<run-id>`;
accepted run IDs are `29df737be56b`, `8c7d3301d43a`, `ab18904c5eee`, `d45d836ddd84`, `df3b61200b1e`. Each environment report identifies the same
SHA-256-owned IDE cache, the selected payload, memory limits and runtime inputs.
The controller uses hidden PowerShell transports and identity-checked cleanup.
VM login, desktop unlocking and system/firewall prompts remain external desktop
prerequisites; a run blocked by such a prompt is not acceptance.

Native regression, strict compatibility and plugin structure also passed.
The verifier retains its existing scheduled-removal/deprecation diagnostics
with a final Compatible verdict. The portable ZIP is the accepted artifact;
the separately recorded installer was not rebuilt or accepted through its
wizard by this GUI run. Raw guest credentials, machine-specific diagnostics,
screenshots and IDE logs are not product source files. See
[VM GUI acceptance](../uitest/README.md) for reproducible commands and isolation.

## Evidence boundaries

Foundation, editing, Python and local-notebook checks establish their named
workflows. Remote kernels/widgets, genomic viewers, execution targets and
packaging have separate feature-specific evidence recorded in this document and
the corresponding guides. See the [capability map](SUPPORTED_FEATURES.md) for the
current supported set and user-owned environment acceptance. Installer wizard
interaction, graphical Linux sessions and pixel-level visual fidelity require
their separately identified checks. Historical reference reports remain separate
from executed public-product acceptance.

## Contextual workflow visibility acceptance

The default native regression passed all 826 checks. The contextual UI change
also passed 155 distinct affected native/runtime checks,
including ten real owned SSH/Slurm fixture checks and twelve new visibility,
settings and database-ownership checks. Strict plugin verification remains
Compatible with the existing seven scheduled-removal, two deprecated and six
experimental API diagnostics. Both General editing and Software Development
portable Windows startup profiles passed the Settings registration checks.

Three GUI methods passed in completed leaf-test reports on the separate Windows
11 VM using the same frozen
portable IDE and isolated versioned test payloads. They covered common CSV, Markdown, FASTA and VCF
views and repeated explicit notebook execution across all four roles; live
Settings tree changes; database connection/result/control retention after
module-off; and restored Slurm history with every optional module off. These
checks verify this UI change and do not replace whole-product or Linux runtime
acceptance. Test-only SQLite JDBC remains an explicit GUI payload input.

The current Linux amd64 package was rebuilt and installed in an owned Linux
container. Both General editing and Software Development passed headless
Settings/provider startup verification. This does not establish a graphical
Linux desktop acceptance result.

## Simultaneous project scope acceptance

Two completed GUI methods passed on the separate Windows 11 VM with the same
frozen portable IDE and test payload: simultaneous-project scope and the
existing first-run onboarding/restart scenario. The project check exercised
independent palette/window choices in two actual frames, fixed-scope application
Settings, explicit inheritance/default changes, and saving a frontend file.
The shared Swing text reader uses a single EDT operation. These are GUI-harness
changes; production sources, plugin and portable IDE bytes are unchanged from
the preceding contextual-visibility acceptance. The default native regression
and strict verifier results recorded for that artifact remain its product
evidence. The source-tool checks and publication hooks passed for this commit.

## Instrumented Windows startup acceptance

Six completed GUI invocations recorded twelve actual IDE launches: three fresh/warm
pairs for each of two public portable artifacts with the same bundled runtime.
Each pair passed the native frame/indexing criterion, JVM PID check, owned PID
resource snapshots and completed bounded JFR recordings. A same-system-directory
marker verifies warm reuse. Every final pair started with at least 2 GiB free.
The earlier extracted distribution was fully verified against its 9011-file
manifest before and after the comparison. Calibration and all preliminary
low-disk observations remain separate from the final series.

The product archive/plugin bytes are unchanged by this test-only feature.
Source-tool checks and publication hooks passed. The [runtime observations](RUNTIME_BASELINE.md)
report individual-series limits and aggregate ranges; neither a GUI pass nor
this small instrumented comparison establishes a universal performance threshold.

## Large and compressed viewer role acceptance

One completed Windows VM GUI invocation checked all four usage roles using the
unchanged portable product artifact. It exercised exact gzip CSV Next/Previous
pages, a 67,109,888-base FASTA record in both plain and gzip files, and a real
BGZF BED/TBI query with two overlapping results. Editors were recreated between
source visits. Displayed sequence details stayed bounded, input SHA-256 values
remained unchanged and no replacement indexes were created. The native usage
wizard confirmed that file use did not select optional modules or language
focuses. The first harness attempt rejected Close All Tabs before any editor
existed; the corrected test guards that initial state. No product change is
claimed for that harness correction.

The GUI JUnit report has one successful method and no failures, errors or skips.
This supplements the existing four-role common-file/notebook and individual
indexed-format scenarios; it is not a count of distinct runtime-engine tests.
Source-tool checks and publication hooks passed for the feature.

## Runtime gate and current-source reconciliation

The audit enumerates all 50 external-runtime-gated classes, including the
dynamically named Docker, Podman, Apptainer and Singularity suites. Their accepted
reports contain 137 successful methods. They remain separate from the recorded
828-method default native task. The earlier 826-method evidence is reconstructed
from its exact 163 recorded classes; an older diagnostic report for an excluded
test is not counted as part of that run. The current default task adds the two
real-process cache recovery regressions.

All 363 current production source/resource files match the rebuilt native,
strict-verifier and packaged artifact inputs. The only production difference from the earlier
whole-product source set is the explicit-open cache sweep. Earlier runtime reports are used
with unchanged test/launch bodies and current coverage of the changed native
applicability/settings surfaces. The shared language-profile difference changes
only access to its validation/copy methods; the three scientific run factories
add applicability guards without changing stored state or launch behavior.
Changed/new runtime cases use their explicit successful current reports.

A fresh owned PostgreSQL 17.11 fixture passed five JDBC methods and one method
covering verified TLS through an authenticated OpenSSH listener, rejection of a
wrong certificate hostname or SSH host key, and successful retry. The fixture
used fresh certificate/key material and was stopped after execution. Shared-host
copy/persistence and explicit SQL result ownership retain their separate native
and Windows GUI evidence.

The reference's 103-registration, ten-persistent-component inventory matches its
current original-byte fingerprints. Static reference drift checking is not a
substitute for these public-product reports. The [supported capability map](SUPPORTED_FEATURES.md)
records provider limits and acceptance that requires the user's actual account,
cluster, deployment or graphical environment.
