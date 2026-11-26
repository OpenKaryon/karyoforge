# R editing

KaryoForge uses the native [R Language plugin](https://plugins.jetbrains.com/plugin/6632-r-language)
by JetBrains for R script editing on IntelliJ IDEA Community. The development
sandbox resolves R Language 252.28539.97 against Community build 252.28539.97.
The standalone Windows and Debian distributions provide its Markdown and
IntelliLang platform dependencies.

In a standalone installation, download the
[pinned R Language archive](https://plugins.jetbrains.com/plugin/download?pluginId=R4Intellij&version=252.28539.97)
and choose **Settings → Plugins → Install Plugin from Disk**. Select the ZIP
and restart the IDE. R Language is installed into the active IDE profile.

Open the `examples/r-editor` directory as a project. In
[main.R](../examples/r-editor/main.R), use **Go to Declaration** on
`sample_label` to open its definition in [labels.R](../examples/r-editor/labels.R).
Structure View lists the declaration. The R editor provides syntax highlighting,
line comments, brace matching and parser diagnostics. Editing and navigation
in these scripts work with the editor plugin alone.

`make test-ide` includes native tests for highlighting, structure, local and
cross-file references and editor diagnostics. See [NOTICE](../NOTICE) for the
editor provider and distribution boundary.
