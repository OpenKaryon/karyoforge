# Language servers

Select the corresponding language focus in **Tools > KaryoForge > Presets &
Modules** to expose the recommended Language Servers page, then reopen Settings.
Explicit **Set Up Project** can also open the full supported language-pack dialog
without changing application defaults. The application page follows application
choices, independently of a local project override.

KaryoForge uses the platform editor for syntax highlighting, comments, and
bracket pairing. An external language server can supply diagnostics, cross-file
navigation, and Structure over standard input and output.

Install [LSP4IJ 0.21.0](https://plugins.jetbrains.com/plugin/download?pluginId=com.redhat.devtools.lsp4ij&version=0.21.0)
from **Settings > Plugins > Install Plugin from Disk**, then restart.

In **Settings > Tools > KaryoForge > Language Servers**, choose a language
and select the absolute path to its installed server executable. Enable
the profile and apply the changes.

Enter one literal argument per line. Paths with spaces go on their own
line without shell quotes. Environment overrides accept a JSON object
whose values are strings. Initialization options and server settings
accept JSON objects. The profile is stored in the local IDE configuration
and applies to trusted projects. A changed profile reconnects open,
matching projects. Disabling the profile stops the server.

## Go

Files ending in `.go` use the Go grammar shipped with the Community TextMate
plugin. Install the Go toolchain and [gopls](https://go.dev/gopls/) separately.
The Go toolchain must be on the IDE's executable search path.

To run `gopls serve`, enter `serve` in **Arguments**.

Open [main.go](../examples/go/main.go) inside the example Go module when
trying **Go to Declaration** on `sample`. It opens the function declared
in [sample.go](../examples/go/sample.go). The language server analyzes the
workspace after a file is opened.

## Rust

Files ending in `.rs` use the Rust grammar shipped with the Community TextMate
plugin. In **Settings > Tools > KaryoForge > Language Servers**, select **Rust**
and choose the absolute path to an installed [rust-analyzer binary](https://rust-analyzer.github.io/book/rust_analyzer_binary.html).
Leave the arguments empty to start its standard I/O server. The Rust toolchain
and Cargo must be available to that process. Install the matching `rust-src`
component for navigation into the standard library.

Open the [example Cargo project](../examples/rust/Cargo.toml). In
[main.rs](../examples/rust/src/main.rs), **Go to Declaration** on `value` opens
the definition in [sample.rs](../examples/rust/src/sample.rs). Structure and
diagnostics become available as rust-analyzer loads the Cargo workspace. The
Rust and Go profiles store their settings independently.

## C and C++

C and C++ share the **C / C++** profile. Select an installed
[clangd executable](https://clangd.llvm.org/installation) and configure the
project's [compilation commands](https://clangd.llvm.org/design/compile-commands)
so the server knows its language standards, include directories, and compiler
flags.

The editor keeps the Community file associations for common C and C++
sources. The shared server receives C mode for `.c` and `.i`, and C++ mode
for C++ source, header, and module suffixes such as `.cpp`, `.hpp`, `.h`,
`.cppm`, and `.ixx`. Opening files from both languages in a project uses the
same clangd process. The server supplies diagnostics, declaration navigation,
and Structure using the project's compilation commands.

## C#

Select **C#** for `.cs`, `.csx`, and `.cake` files. The Community editor
provides lexical highlighting and editing actions. Use an installed
[csharp-ls](https://www.nuget.org/packages/csharp-ls/0.28.0) executable and
an SDK compatible with the server and project. The verified server requires
.NET 10. Choose the executable in the C# profile and leave its arguments
empty for standard I/O. In an SDK-style project, the server loads the project
model and supplies Structure, cross-file navigation, and diagnostics.

## PHP

The Community TextMate grammar provides PHP highlighting and editing actions.
The **PHP** server profile covers `.php`, `.php4`, `.php5`, `.phtml`, and `.ctp`.
With [Phpactor](https://phpactor.readthedocs.io/en/master/usage/standalone.html)
installed, select the PHP executable. Enter the absolute path to
`phpactor.phar` on the first **Arguments** line and `language-server` on the
second. Phpactor uses the project's source and Composer metadata for
declaration navigation, diagnostics, and Structure.

### Server workspace root

If a launcher exposes the project to a language server at a different path,
enter that absolute POSIX path in **Server workspace root**, such as
`/workspace`. The launcher must open the same project files at that path.
KaryoForge translates the project root, document URIs, returned locations,
and workspace edit paths within the configured roots. File paths outside
those roots use their original URIs. Leave the field empty for a server
that uses the same paths as the IDE.

## Makefile

The Community TextMate grammar provides highlighting, comments, and bracket
pairing for Makefiles. Select **Makefile** to connect an installed
[make-ls](https://github.com/owenrumney/make-ls) executable over standard I/O.
The profile covers `Makefile`, `makefile`, `GNUmakefile`, `OCamlMakefile`,
`.mk`, and `.mak` files.

The server provides Structure, target diagnostics, and declaration navigation
across a Makefile and its included fragments in the project. Opening a
Makefile starts language analysis. Run recipes separately with your make tool.

## Motorola 68k

Files ending in `.m68k`, `.68k`, or `.asm68k` use the bundled TextMate
grammar for Motorola 68k labels, registers, instructions, directives, strings,
and comments. The editor supports semicolon line comments and bracket
pairing. Restart the IDE after enabling or disabling the KaryoForge plugin
so the platform can load or unload the grammar provider.

The **Motorola 68k** profile can run the installed
[m68k-lsp-server](https://github.com/grahambates/m68k-tools/tree/main/packages/m68k-lsp-server).
Choose the absolute path to the Node executable. Enter the absolute path to
`node_modules/m68k-lsp-server/cli.js` on the first **Arguments** line and
`--stdio` on the second. The server provides symbol navigation across included
files, Structure, and processor diagnostics. A project can set include paths
and processor options in `.m68krc.json`.

## Fortran

The bundled TextMate grammars select free form for `.f90`, `.f95`, `.f03`,
`.f08`, `.f18`, `.fpp`, `.pf`, and `.fypp`, and fixed form for `.f`, `.f77`,
and `.for`. The uppercase extensions use the matching grammar. The editor
highlights code and supports line comments and bracket pairing.

Select the installed `fortls` executable in the **Fortran** profile to use
cross-file declaration navigation, Structure, and server diagnostics.
Add `--disable_autoupdate` to **Arguments** to keep the installed server
version. Configure `incl_suffixes` in the project `.fortlsrc` when fortls
needs to index additional source extensions such as `.f18`, `.pf`, or `.fypp`.
[fortls configuration options](https://fortls.fortran-lang.org/options.html)

## Haskell

The bundled Haskell TextMate grammar covers `.hs`, `.hsig`, and `.hs-boot`
files. It supplies syntax highlighting and native comment actions. The IDE
uses this grammar in place of the platform's Haskell keyword highlighter.
File type preferences are left as stored.

In the optional **Haskell** profile, select an installed
`haskell-language-server-wrapper` and enter `--lsp` in **Arguments**.
Ensure the server process can find the project's compatible GHC on its
`PATH`. Haskell Language Server uses the project's Cabal, Stack, or
`hie.yaml` cradle to determine the compiler and options. A working server
supplies navigation, symbols, and diagnostics. Install the external server
and matching toolchain using [the HLS installation guide][hls-install].

[hls-install]: https://haskell-language-server.readthedocs.io/en/stable/installation.html

## Julia

Files ending in `.jl` use the bundled Julia TextMate grammar. The editor
provides syntax highlighting, bracket matching, and line comments.

The optional **Julia** profile runs an installed Julia executable with
[LanguageServer.jl](https://github.com/julia-vscode/LanguageServer.jl#installation-and-usage).
Select the executable and enter these four arguments on separate lines.

```text
--startup-file=no
--history-file=no
-e
using LanguageServer; runserver()
```

Insert `--project=/absolute/path/to/server-environment` before `-e` when
LanguageServer.jl is installed in a separate Julia environment. Use the
profile's environment setting to select `JULIA_DEPOT_PATH` when the server
packages are installed in a dedicated depot. Open a Julia source file in
a trusted project to use the server's document outline in Structure.

## WDL

Files ending in `.wdl` use the bundled TextMate grammar for workflows,
tasks, embedded shell commands, and placeholders in WDL strings and unquoted
command text. The editor supports line comments and bracket pairing.

Select the installed Sprocket executable in the **WDL** profile. Enter
`analyzer` and `--stdio` on separate **Arguments** lines. Sprocket supplies
navigation to imported task declarations, workflow symbols in Structure,
and diagnostics that the editor requests after edits. KaryoForge sends
requests in sequence and analyzes opened or changed text before parser-only
features such as folding and Structure, preserving import resolution.
[Sprocket releases](https://github.com/stjude-rust-labs/sprocket/releases)

## CWL

The bundled YAML editor opens Common Workflow Language files ending in
`.cwl`. It provides syntax highlighting, indentation, and line comments.

The optional **CWL** profile connects to the installed `benten-ls` executable
over standard input and output. Leave **Arguments** empty to use its default
standard I/O mode. To use a Python environment directly, select its Python
executable and enter `-m`, `benten`, `--mode`, and `stdio` on separate
lines. Structure uses Benten document symbols with the server active and
shows the YAML tree when the profile is disabled.
Benten 2021.1.5 can leave unsupported requests, such as code actions, unanswered.
[Benten installation instructions](https://github.com/rabix/benten#server-installation)

## Verification

The native editor suite checks the stock Go grammar and local profile
persistence. To also check navigation, symbols, live diagnostics, and
server shutdown with your installed toolchain, use:

```sh
./gradlew test --tests '*Go*Test' -PgoplsExecutable="/absolute/path/to/gopls"
```

The integration test uses a temporary, dependency-free module and
isolated caches. Its Go toolchain uses local modules with network module
downloads disabled.

Run the Rust editor and server tests with a matching Rust toolchain, Cargo and
rust-analyzer on the test environment's executable search path:

```sh
./gradlew test --tests '*Rust*Test' -PrustAnalyzerExecutable="/absolute/path/to/rust-analyzer"
```

The Rust test uses a temporary Cargo project, an isolated Cargo home and target
directory, and offline Cargo mode. Its fixture uses regular Rust modules and
disables build scripts and procedural macros.

Run the C and C++ checks with installed clangd and clang from the same
toolchain:

```sh
./gradlew test --tests '*CCppEditorTest' --tests '*ClangdIntegrationTest' \
  -PclangdExecutable="/absolute/path/to/clangd" -PclangExecutable="/absolute/path/to/clang"
```

The real-server tests generate a compilation database for their temporary
C17 and C++20 sources. They also check that both languages bind to the
same server process.

To run the C# editor and real-server tests, provide the installed server
and make the .NET 10 SDK available on the test environment's executable
search path.

```sh
./gradlew test --tests '*CSharp*Test' -PcsharpLsExecutable="/absolute/path/to/csharp-ls"
```

The fixture restores an SDK-only project with NuGet sources disabled and
uses owned .NET and NuGet caches. Set `-PdotnetExecutable` when the restore
command needs an explicit executable path.

Run the Makefile editor and real-server tests with an installed make-ls
executable. Its test fixture resolves an included target and checks that
diagnostics update when a missing prerequisite is fixed.

```sh
./gradlew test --tests '*Makefile*Test' -PmakeLsExecutable="/absolute/path/to/make-ls"
```

Run the Motorola 68k grammar and server tests with an installed npm package
and Node executable. The fixture checks 68000 processor diagnostics with
vasm diagnostics disabled in project settings.

```sh
./gradlew test --tests '*M68k*Test' \
  -Pm68kNodeExecutable="/absolute/path/to/node" \
  -Pm68kServerEntryPoint="/absolute/path/to/node_modules/m68k-lsp-server/cli.js"
```

Run the PHP editor, path mapping and real-server tests with a local Linux
Docker engine, a prepared PHP CLI image, and an installed Phpactor PHAR.
The test runs the server without network access and mounts its fixture
workspace under `/workspace`.

```sh
./gradlew test --tests '*Php*Test' --tests '*WorkspaceUriTransportTest' \
  -PphpactorDockerExecutable="/absolute/path/to/docker" \
  -PphpactorPhar="/absolute/path/to/phpactor.phar" \
  -PphpactorDockerImage="php:8.4-cli"
```

Run the Fortran editor and real-server tests with an installed fortls
executable. The fixture resolves a fixed-form module from free-form code,
reads Structure symbols, and verifies diagnostic updates.

```sh
./gradlew test --tests '*FortranEditorTest' --tests '*FortlsIntegrationTest' \
  -PfortlsExecutable="/absolute/path/to/fortls"
```

Run the WDL editor and real-server tests with an installed Sprocket
executable. The fixture verifies an imported declaration and checks that
a fresh diagnostic result removes an unknown-name error after an edit.

```sh
./gradlew test --tests '*WdlEditorTest' --tests '*SprocketIntegrationTest' \
  -PsprocketExecutable="/absolute/path/to/sprocket"
```

Run the CWL editor and real-server tests with a Python runtime that has
Benten installed. The fixture verifies YAML parsing, settings, the
`baseCommand` symbol from Benten, and server shutdown.

```sh
./gradlew test --tests '*CwlEditorTest' --tests '*BentenIntegrationTest' \
  -PbentenPythonExecutable="/absolute/path/to/python"
```

Run the Haskell editor and real-server tests with an installed HLS wrapper
and compatible GHC. The test requests the document outline and checks that
repairing an unresolved identifier clears the diagnostic.

```sh
./gradlew test --tests '*HaskellEditorTest' --tests '*HaskellLanguageServerIntegrationTest' \
  -PhlsExecutable="/absolute/path/to/haskell-language-server-wrapper" \
  -PhaskellGhcDirectory="/absolute/path/to/ghc"
```

Run the Julia editor and real-server tests with an installed Julia
executable, an environment that contains LanguageServer.jl, and its depot.
The fixture opens a Julia module, requests its function symbol, and
checks server shutdown.

```sh
./gradlew test --tests '*JuliaEditorTest' --tests '*JuliaLanguageServerIntegrationTest' \
  -PjuliaExecutable="/absolute/path/to/julia" \
  -PjuliaServerProject="/absolute/path/to/server-environment" \
  -PjuliaDepot="/absolute/path/to/depot"
```
