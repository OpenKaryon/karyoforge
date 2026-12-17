# Jupyter notebook files

Open a local `.ipynb` file to see its **Notebook** view. Code, Markdown and Raw
sources use native cell editors with highlighting from their installed language
providers. Saved text, static HTML, SVG and PNG/JPEG output are displayed without starting
Python. **Tools > KaryoForge > New Jupyter Notebook...** creates a UTF-8 notebook
with one empty Code cell in an existing directory. Existing files are refused,
including a file that appears after the save chooser closes.

The native **Text** view edits the same backing JSON Document as the cell editors.
**Ctrl+S**, ordinary IDE **Undo/Redo**, reload and conflict handling operate on
that shared document. Editing JSON and
returning to Notebook refreshes the cell view; malformed input shows an error
while retaining the original source for repair. The effective JSON file type
is provided through a public extension without persisting file associations.
The pinned JSON provider is an explicit dependency already bundled in the IDE.
The native **Text**, **Notebook** and **Split** controls switch the layout. The
platform text-and-preview container owns the complete JSON editor, restored
state and both editor lifetimes, including rapid closure during startup.

Opening, paging and displaying saved outputs do not choose an interpreter,
install packages, start a kernel or execute saved cells. HTML is rebuilt
from a small set of text, list and table elements. Scripts, links, source
styles, forms and external resources are excluded. **Text** switches to the
literal alternative without changing the saved MIME bundle. Stream text containing
markup is displayed literally. Code cells can execute in a local or explicitly connected Jupyter kernel.

## Local interpreter and kernel selection

The toolbar shows the current runtime next to **Run All** and **Stop**.
Open **Kernel settings** to select an interpreter, local kernel or Jupyter
server, check dependencies, restart or shut down the kernel. Hiding these
settings leaves the running session intact. Open **More** on an individual
cell for move, delete and output actions. Expanding or hiding the controls
does not edit the file.

The notebook header can follow the owning module's cached Python SDK, select an
existing local Python SDK, choose a local executable, or explicitly select no
interpreter. Selection is stored per notebook URL in the project's workspace
file. It changes neither module/project SDKs nor portable notebook metadata.
A missing explicit executable is reported without falling back to another SDK.
Remote SDKs are unavailable for notebook execution.

**Exact selected Python** is the default kernel and starts the precise chosen
Python with `ipykernel`. It ignores registered Python kernelspecs. **Discover
local kernels** reads registered metadata using `jupyter_client` in the chosen
helper Python. It lists up to 128 supported entries, with a 64 KiB bound on each
`kernel.json`. Malformed specs and custom provisioners are omitted. Select a
named kernel in **Local kernel** to use its registered command. The choice
belongs to this notebook's local workspace and remains selected if the spec
is later removed, so execution reports the missing name. The editor runs the
registered executable on Run or Restart. Opening, finding and selecting kernels
do not launch them.

Named kernels require `jupyter_client` in the helper Python and their own
installed runtime. They use the standard local provisioner and can execute
non-Python languages. Cell editors use the registered language's supported file
type, with plain text as the fallback. Notebook language metadata stays in
the original document. Review a kernelspec before choosing it because its
command and configured environment are used for execution.

**Check dependencies** explicitly launches the selected executable in isolated
mode to inspect metadata for `jupyter_client` and `ipykernel`. It does not import
or start a kernel, register a kernelspec, install packages or modify an
environment. Install missing packages into that interpreter yourself, then
check again. Reported package presence is not a guarantee that every installed
version will execute successfully. Probe errors remain visible.

The check has a 20-second deadline and separate 64 KiB stdout/stderr bounds.
Switching the selection or closing the editor cancels the owned probe; pending
results cannot update a newer selection or disposed editor. No executable is
probed on open, paging or interpreter selection.

## Local cell execution

Press **Shift+Enter** inside an editable Code cell to invoke **Run cell**.
The shortcut uses the same queue and availability checks as the button. It
keeps the caret in the current cell. Markdown, Raw and Text keep their editor
shortcuts. The notebook remembers the last focused source on return from
another tab and follows a moved cell across page boundaries.

**Run cell** checks the helper Python's dependencies and starts one owned local
Jupyter kernel in the notebook directory. Subsequent cell runs with the same
interpreter and kernel choice reuse its namespace and execution count. A
notebook that declares a non-Python language needs an explicitly selected named
kernel. Saved code stays passive on open.

On Windows, when the notebook folder is too long for process creation, the
local Python kernel starts in a temporary directory and switches to the
notebook folder before loading IPython. Relative file names in cells still
refer to the notebook folder. A registered kernel needs a short Windows alias
for the same folder. If none exists, choose the local Python kernel for a
Python notebook or shorten the folder path. The temporary directory must
also be short enough for process creation.

The IDE talks to its Python helper over a private, identity-tagged JSON-lines
protocol. The helper uses the standard Jupyter client and local kernel manager.
Connection credentials and helper files belong to a fresh temporary session,
outside the project. Kernel stdout/stderr do not share the helper protocol pipe.
Two dedicated daemon threads drain the helper's process pipes. On Java 21,
blocking reads can otherwise occupy the virtual workers needed to start, execute
and clean up kernels on machines with few CPU cores. Startup retains a 90-second
deadline; the Jupyter readiness check has its own 60-second bound. Closing or
cancelling startup stops only the owned session promptly, without waiting for
those deadlines. Frames are
bounded and the event queue applies backpressure. A cell's accepted output is bounded to 8 MiB/1,000 messages, with a
visible notice when further output is dropped. This is an output transport
bound, not a memory or time sandbox for explicitly executed Python code.

Completed streams, expression results, rich MIME bundles, errors and execution
counts update only the original Code cell if its identity, source, runtime choice
and backing document still match. They use the same native JSON document,
Save and Undo history as cell editing. While a cell runs, bounded previews update without replacing source editors.
The completed result is committed once to the document and native Undo history;
Ctrl+S during execution saves the last accepted document, rather than an
incomplete preview. A transport failure or forced reset discards incomplete
previews and retains the last accepted JSON. Saved/live rendering uses the same
passive preview rules. A rejected excessive
document update retains the last accepted JSON and reports the error.

Closing the editor/project or replacing the raw JSON invalidates pending work
and shuts down its owned helper/kernel. Cleanup tracks observed process
identities, including creation time, and never searches for arbitrary Python
processes by name. Temporary session files are removed only after owned children
have stopped. A later explicit Run can create a fresh session.

## Existing Jupyter Server

Use **Connect Jupyter server...** to enter a server base URL and its
authentication token separately. **Load kernels from server** lists the
registered kernels and active sessions. Choose a kernelspec to start a new
kernel or attach to an existing kernel. A new kernel can start in a directory
relative to the server root. An existing kernel keeps its own directory.

Use HTTPS for a remote server. HTTP is accepted on loopback, including a
user-managed tunnel. TLS checks the certificate and hostname. Supplying a
trusted CA PEM file replaces the JVM trust roots for that connection. The IDE
sends the token in the Authorization header and declines redirects.

The workspace remembers the base URL. Reopening requires explicit
reconnection or a switch through **Use local kernel**. Authentication tokens
stay in memory. The notebook JSON keeps its original metadata. Server
execution does not require a local Python interpreter.

Closing the session deletes a kernel created by the IDE and detaches from an
existing kernel. **Restart kernel** creates a fresh owned kernel or reconnects
to the selected existing kernel. When attached, **Stop** or detaching interrupts
only after the server reports that this notebook's request is running. A
request already queued on a shared server can still run after detaching.
The editor accepts output from the matching request. If the server becomes
unreachable during cleanup, check it for any remaining kernel or execution.

## Input and live output

`input()` and `getpass.getpass()` use a nonmodal field below the notebook.
Password requests mask characters. **Submit input** sends the response only to
the active kernel stdin request; **Cancel input** stops that cell and its queue.
Input fields are cleared on submission, cancellation, interpreter changes and
closure. Responses have a 65,536-character bound, are not echoed or saved by the
IDE/helper, and cannot satisfy a stale request after Stop or session replacement.
Python code that explicitly prints a response creates ordinary cell output.

Live streams coalesce adjacent fragments. `clear_output(wait=False)` clears the
current preview immediately; `wait=True` retains it until the next output.
Display-ID updates replace matching MIME bundles within the currently executing
cell. Live display IDs are session routing data and are omitted from saved JSON;
finished cells keep their saved results. Cross-cell/background display routing
and interactive widgets are outside the current execution model.

Text, local PNG/JPEG and rich MIME preservation share the preview bounds below.
Static HTML preparation runs on a background worker. The visible page admits
up to 50 previews and 2,000,000 input characters, with at most 200,000 source
characters per HTML output and 200,000 rebuilt HTML characters across the page.
Tables have at most 200 rows and 50 source cells per row. Unsupported or
oversized outputs retain their text alternative. JavaScript stays in the
original MIME bundle. No browser is started.

Saved plots use the same background queue. Static SVG supports local glyphs,
gradients, clipping, a bounded subset of styles, and inline PNG/JPEG data
decoded and rewritten before rendering. External references, scripting and
custom entities are disabled. The standard Matplotlib SVG 1.1 declaration
is stripped locally. A complete raster alternative takes precedence over a
simplified SVG. Each SVG has a 1,000,000-character input limit and at most
1,000,000 rendered pixels, with 2,000,000 SVG pixels shared across the page.
The markup source limit covers HTML and SVG together.

Protocol frames have a 16 MiB/128-level nesting bound. Each execution
accepts at most 10,000 events and 10 MiB of protocol data in addition to the
helper's stricter output-payload bound. Live snapshots are refreshed at most
five times per second and do not add streaming fragments to the document's Undo
history.

## Interactive widgets

With `ipywidgets` installed in the executing Python kernel, notebooks render
standard widgets in the native editor. Supported controls include buttons,
integer sliders, numeric fields and spinners for float sliders, checkboxes,
toggles, text fields, and selection controls. The editor renders labels and
horizontal and vertical boxes. Tabs and accordions display their children in
vertical boxes. Output widgets display callback results, including bounded
PNG and JPEG previews, after the defining cell has finished.

Control changes use the kernel's Jupyter comm channel. The editor holds this
tab's queued cells until its callback finishes. **Stop** interrupts the
running callback and clears pending cells and widget actions. An existing
server kernel accepts interruption only while this tab's callback is running.

**Save** stores reachable widget state, callback output and buffers in nbformat
widget metadata. Reopening displays that state with interaction disabled.
Connecting to an existing server kernel requests its current widget state.
HTML and HTMLMath widgets display literal text. Custom modules, browser
JavaScript, CSS layouts and nested live widget views inside Output are outside
the native frontend. Their stored data is retained.

## Kernel controls

**Run All** captures Code cells in notebook order, skips Markdown/Raw/unknown
cells and submits only one execution at a time. An error or rejected result
write stops the remaining queue. Editing the notebook or replacing raw JSON invalidates running and queued
work, so captured old code cannot overwrite a newer document. Changing the
selected interpreter or kernel closes the previous session. Module and project SDKs keep their existing values.

**Stop** cancels queued cells and interrupts the active request. A responsive
kernel keeps its namespace. Native blocking calls and code that ignores
interrupts may not return promptly; after five seconds the owned kernel is
forcibly reset with an explicit status message. The next explicit Run starts a fresh owned kernel or reconnects to the chosen
existing kernel. In particular, Windows Python may defer a signal during a long
blocking `time.sleep()`; this uses the same bounded-reset behavior.

**Restart kernel** cancels pending work and creates a fresh ready kernel without
executing cells. **Shutdown kernel** closes the session; another kernel starts
only on an explicit Run or Restart. Restart waits for retired owned processes
before starting its replacement. Closing, selection changes, Stop and pending
callbacks are scoped by execution generation, preventing an old worker from
closing or updating a newer session. These controls do not manage unrelated
kernel processes.

The local process watcher checks descendants about once per second while
idle. It wakes for cell execution, input, widget callbacks and interruption,
and scans again before asking the bridge to exit. It retains observed process
identities after their parents exit. A process launched and detached entirely
between observations may escape discovery. Remote sessions use their server's
lifecycle and do not start a local watcher.

## Python completion

Each Python cell has a temporary Python syntax tree tied to the notebook.
Editing it uses the shared JSON document. No Python file or module is added.
**Follow module SDK** uses the local SDK of the owning module. Choosing an
executable registered as a Python SDK uses its cached roots for imports and
builtins. A missing or unregistered interpreter, a registered Jupyter kernel
or a server connection does not authorize library suggestions from the local
helper interpreter. Opening a cell does not install packages or run Python.

The standalone builds and platform tests use a checked PythonCore copy.
The transformation in `installer/compatibility/PatchRuntime.java`
restricts per-cell SDK, builtin and quoted annotation handling to notebook
source contexts. It rejects changed input and output class hashes. The plugin
ZIP alone does not include that runtime fix. Keep the compatibility tests
when updating the pinned platform and remove the transform once upstream
supports the same behavior.

## Plugin recommendations

On the pinned platform the JSON association of an open notebook triggers a
recommendation to install another editor, including after saving. Standalone
packages skip this one notification for the exact NotebookFileEditor class.
Other editors, including a JSON editor on the same file, keep their original
recommendations. No association, notification preference or SDK is changed.

The packaging transform checks the input archive, notification provider
bytecode, callback signature and output hashes. Distribution verification
checks the installed archive and unique class owner. The development SDK
and plugin ZIP stay unchanged by this transform. Recheck the open, save
and reopen sequence when changing platform versions. Remove the guard
when upstream can recognize the active editor.

## Cell editing

**Add Code**, **Add Markdown** and **Add Raw** append cells. Each cell offers type
selection, movement and deletion; Code cells also offer **Clear outputs**.
Conversion refuses to discard saved results or attachments. Source/type editing
and deletion respect cell metadata locks; read-only files remain read-only.
Unknown cell types are retained with disabled editing controls.

Each edit uses an independent model snapshot and writes only the changed JSON
range in a native command. Cell source projections share the backing document's
Undo identity and do not create a second history. An invalid or excessive edit
is rejected before writing the JSON document. A stale cell view cannot overwrite
an external/raw-JSON change; it reloads the authoritative content and reports
that the view changed. Untouched cells retain their source representation and
metadata. Native cell documents normalize their displayed line endings without
rewriting an untouched notebook.

Markdown cells include a literal styled-text preview for headings, quotes and
fenced code. It has a 20,000-character/500-line bound, does not interpret HTML,
load URLs or execute scripts, and keeps the complete source in the cell/JSON.

## View boundaries

The native view accepts files up to 32 MiB and displays 20 cells per page. Source
previews are limited to 200,000 characters per cell; cells above this source
preview bound remain read-only in the Notebook view, with full source in Text. Each cell shows at most 50 outputs and 200,000 text characters. A page
reserves at most four image previews, including SVG. PNG/JPEG images allow up to 4 MiB encoded data,
16,777,216 source pixels and 2,097,152 decoded preview pixels. Images are decoded
from local saved MIME bytes with bounded subsampling. Invalid or excessive
images produce a notice and retain their original data. Other saved output
types remain in JSON with an explicit unsupported-preview notice.

The view releases owned source editors on page changes, document reload and
closure. Pending reloads check editor/project lifetime and document generation.
The parser and serializer have their own limits described below; the native Text
editor remains available for files outside the notebook view's bounds.

## Document model

`notebook.model` provides an IDE-independent nbformat 4 model. Operations are in
memory; `notebook.editor` owns the view and the platform owns the backing Document.

## Reading and preservation

`NotebookDocument.parse` accepts a JSON object containing `nbformat: 4`, a
nonnegative minor version, object metadata and an array of cells. Code,
Markdown and Raw cells expose their sources; unknown cell types remain opaque
and read-only. Unknown notebook, cell, output and MIME fields remain in the
underlying JSON tree. This is a bounded editing model, not a complete JSON
schema validator for every vendor metadata extension.

An untouched document returns its exact original text, including whitespace,
line endings and source string/line-array representation. A real edit writes
complete JSON, retaining unrelated source representations, attachments,
metadata, outputs and exact numeric values. Accessors return owned snapshots;
modifying returned JSON or incoming mutable numbers cannot alter the model.
Unpaired Unicode surrogates remain escaped when serializing, preserving their
values through UTF-8 file writes as well as supplementary Unicode characters.

Input must be strict JSON. Duplicate object keys, malformed known fields,
duplicate/invalid cell IDs, unsupported major versions and exceeded limits
produce `NotebookFormatException` with the original text available for a raw
editor. The parser never repairs an invalid input or replaces it with an empty
notebook.

## Explicit mutations

The API supports inserting, moving and removing cells; changing source and
cell type; updating notebook metadata; and replacing, appending or clearing
Code outputs and execution counts. Stable in-memory IDs are assigned to cells
that lack them. The first real mutation persists those IDs and advances older
documents to minor version 5; it never downgrades a newer minor version.
No-op edits do not rewrite or upgrade the document. Transaction snapshots retain
unpersisted in-memory cell IDs. Unchanged nested JSON is shared immutably;
mutations replace owned containers so snapshots remain independent without
copying large saved MIME payloads on each keystroke.

Cell `editable` and `deletable` metadata control source/type edits and deletion.
Conversion refuses to discard existing outputs, attachments or unrecognized
execution fields. Execution output updates do not rewrite cell source or
silently remove unrelated metadata. Unknown MIME bundles and output types are
retained without interpreting, fetching or executing their contents.

## Resource boundaries

Input and serialized output are limited to 33,554,432 UTF-16 code units. The
model accepts at most 10,000 cells, 128 levels of JSON nesting and 2,000,000 JSON
values. Numeric literals have a 1,024-character bound and retain their spelling,
precision and signed zero; exponents must be supported by Java BigDecimal.
Known execution counts and format minor versions are nonnegative 32-bit integers.
Cyclic incoming JSON is rejected before copying it into the
model. Output serialization uses a bounded writer: an oversized edit fails
explicitly rather than returning truncated JSON; the caller must retain the
last accepted IDE Document until serialization succeeds.

The format contract follows the [official notebook format description](https://nbformat.readthedocs.io/en/latest/format_description.html)
and [nbformat 4.5 schema](https://github.com/jupyter/nbformat/blob/main/nbformat/v4/nbformat.v4.5.schema.json).

## Reproducible acceptance

`make test-ide` covers passive model/editor checks without a Python process.
`make notebook-runtime` prepares an owned, hash-locked Windows test environment
from an explicit base Python; `make test-notebook` exercises real probe, kernel,
queue, interruption, input, native widgets, preview and document-history behavior.
The VM-only GUI suite covers native file creation, passive opening/repair,
cell editing/history, scoped Python/dependencies, ordered execution/controls,
masked input and passive rich output. Compilation is separate from executed
GUI evidence. See [development commands](DEVELOPMENT.md) and
[executed validation](VALIDATION.md) for requirements and results.
