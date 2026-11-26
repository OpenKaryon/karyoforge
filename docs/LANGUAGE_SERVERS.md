# Language servers

KaryoForge uses the platform editor for syntax highlighting, comments, and
bracket pairing. Install the optional LSP4IJ plugin to connect selected file
types to a language server over standard input and output. The server provides
diagnostics, cross-file navigation, and Structure when it advertises those
features.

## Go

Files ending in `.go` use the Go grammar shipped with the Community TextMate
plugin. Install the Go toolchain and [gopls](https://go.dev/gopls/) separately.
The Go toolchain must be on the IDE's executable search path.

Install [LSP4IJ 0.21.0](https://plugins.jetbrains.com/plugin/download?pluginId=com.redhat.devtools.lsp4ij&version=0.21.0)
from **Settings > Plugins > Install Plugin from Disk**, then restart. Open
**Settings > Tools > KaryoForge > Language Servers** and select **Go**.
Choose the absolute path to your installed `gopls`, enable the server, and
apply the changes. To run `gopls serve`, enter `serve` as an argument.

Enter one literal argument per line. Paths with spaces go on their own
line without shell quotes. Environment overrides accept a JSON object
whose values are strings. Initialization options and server settings
accept JSON objects. The profile is stored in the local IDE configuration
and applies to trusted projects. A changed profile reconnects open,
matching projects. Disabling the profile stops the server.

Open [main.go](../examples/go/main.go) inside the example Go module when
trying **Go to Declaration** on `sample`. It opens the function declared
in [sample.go](../examples/go/sample.go). The language server analyzes the
workspace after a file is opened.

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
