# Nextflow editing

Select the Nextflow language focus or Bioinformatics module in **Tools >
KaryoForge > Presets & Modules** to expose the recommended application settings,
then reopen Settings. Explicit **Set Up Project** remains available to configure
a detected Nextflow project without changing those defaults.

KaryoForge recognizes `.nf` scripts and files named `nextflow.config`. The
editor highlights keywords, numbers, comments, and quoted strings, including
multiline strings. It supports line and block comments and native pairing for
parentheses, braces, and brackets.

## Language server

Install [LSP4IJ 0.21.0](https://plugins.jetbrains.com/plugin/download?pluginId=com.redhat.devtools.lsp4ij&version=0.21.0)
using **Settings > Plugins > Install Plugin from Disk** and restart the IDE.
Download `language-server-all.jar` from the
[Nextflow language server 26.10.0 release](https://github.com/nextflow-io/language-server/releases/tag/v26.10.0)
and choose a local Java 21 runtime.

In **Settings > Tools > KaryoForge > Nextflow**, set **Language server command**.
For example, with Java on the IDE's executable search path:

```text
java -jar "C:/tools/nextflow/language-server-all.jar"
```

You can quote a full path to Java as the first argument. The IDE starts the
executable directly with the project directory as its working directory.
The command is stored in your IDE profile. The plugin starts it for local
Nextflow files in trusted projects. Applying a new command reconnects open
projects that have Nextflow files open. Clearing the field stops the server
and keeps the editor's lexical features available.

The language server supplies diagnostics, Go to Declaration, and the
Structure view. Open [main.nf](../examples/nextflow/main.nf) in the
`examples/nextflow` project and use Go to Declaration on the call to
`label` to open its definition in [labels.nf](../examples/nextflow/labels.nf).
The [configuration example](../examples/nextflow/nextflow.config) can be
edited in the same project. The integration excludes `.git` and `work`
contents from server workspace analysis.

Diagnostics and navigation become available after the server finishes
analyzing the workspace.

## Development checks

`make test-ide` covers script and configuration detection, editor actions,
and multiline highlighting. To also test cross-file definitions, symbols,
live diagnostics, and process shutdown against the official server, run the
Gradle wrapper with the path to the downloaded archive.

```sh
./gradlew test --tests '*Nextflow*Test' -PnextflowServerJar="/absolute/path/language-server-all.jar"
```
