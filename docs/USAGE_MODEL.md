# Workspace usage decisions and local preferences

The `usage` package defines a workflow vocabulary independently of technology
detection in `setup`. Its decision and persistence APIs do not install plugins,
probe interpreters, connect to services or modify provider settings. They have
a native three-screen setup through Welcome and a project-open fallback, plus
explicit application/project actions and Settings pages. Onboarding edits
preferences; it performs no concrete interpreter or server configuration.

## Roles, modules and languages

Stable role IDs are `everyday`, `development`, `science-data` and `ml-ai`.
An empty choice becomes General editing. Role combinations contribute the union
of their workflow recommendations: Development promotes build/run/test workflows;
Science & data and ML & AI promote notebook workflows. No role implicitly selects
a language, interpreter, scientific specialization or optional module.

The independent module IDs are `bioinformatics`, `databases`, `remote-hpc` and
`containers`. Bioinformatics recommends study scaffolds and scientific pipeline
setup. The other modules expose their corresponding workflow category. A module
selection is a preference, not proof of an installed runtime or provider.

Language focuses cover Python, JVM, web/frontend, R, Nextflow, Snakemake and all
existing language packs. Each carries a provider-boundary explanation. Web/frontend
does not promise bundled native frontend tooling. Optional R, SnakeCharm and
LSP4IJ providers remain distinct from existing explicit execution support.

## Decision order

`CapabilityResolver` consumes immutable application choices, an optional complete
local project override, explicit file/action context, active operations and
known unavailable providers. It does not discover that context by launching tools.

1. Common files, file-local execution/genomic controls, preset settings and
   explicit project setup remain available independently of workflow choices.
2. Active-operation management and explicit context retain their controls,
   including when a corresponding permanent workflow was manually hidden.
3. A local project selection replaces application defaults for that project.
   Application settings pass no project and cannot follow editor focus.
4. Manual capability overrides take precedence over module/language selections
   and role recommendations. Modules and language focuses precede role defaults.
5. Otherwise the surface is not recommended. Missing providers are reported
   separately from visibility; a selected role cannot make them available.

Context and activity are transient inputs and never persist module selections.
Opening CSV/TSV, Markdown, notebooks, sequences or variants therefore cannot
choose a profession or enable Bioinformatics. Unknown IDs grant no capabilities.
Supported compressed record previews, large streamed sequence records and explicit
queries through existing genomic indexes retain that same common-file ownership.
Opening or querying those sources does not persist a module or language choice.

## Native state ownership

`ApplicationUsagePreferences` uses non-roaming application storage in
`karyoforge-usage.xml`. `ProjectUsagePreferences` uses the native local workspace
file. Its override is a complete selection snapshot; clearing the override
restores inheritance while retaining that project's saved choice for review.
SDKs, credentials, runs, remote hosts and database profiles stay in their existing
stores and are not copied into usage preferences.

Schema version 1 stores roles/modules/languages, manual overrides, onboarding
completion or dismissal, and explicit migration review. Finish accepts a complete
draft; Skip is Finish with General editing. Dismissing pending onboarding preserves
all choices. Cancellation of a completed setup cannot turn completion into another
automatic prompt. Changes carry a service-local revision token: a competing edit
or native reload invalidates the older draft before it can overwrite newer state.

Known-schema edits retain unknown IDs, attributes and extension elements. Loaded
state is deeply copied in both directions. Unversioned usage state is read without
rewriting it on load and gains the current version only after an explicit edit.
Unsupported newer or malformed schema versions are preserved unchanged and reject
edits, with a safe common-core decision fallback. No saved SDK, connection or
run configuration is interpreted as permission to start it.

## First run and later changes

The nonmodal first-run wizard waits for a usable Welcome or project UI. One
application-wide lifetime guard prevents overlapping Welcome/project offers.
The four roles can be combined, with language focuses and optional modules on
the second screen. The final screen previews recommendations and identifies
optional editor plugins and separately required runtimes. It does not execute
tools to discover or install them.

Back retains the draft without writing state. Finish applies the whole captured
transaction. Skip saves General editing with no optional modules or languages.
Cancel discards the draft and dismisses pending automatic onboarding while
preserving existing choices. Completed/dismissed onboarding is not repeatedly
offered. Unsupported schema versions remain read-only, and competing preference
changes require closing/reopening the wizard or resetting the Settings page.

Use **Tools > KaryoForge > Presets & Modules** for application defaults or the
matching Welcome action. **Project Presets & Modules** edits only the current
project and supports restoring application inheritance. The same pages appear
under **Settings > Tools > KaryoForge**; application defaults have a fixed scope
independent of project focus. Cancelling a project draft cannot dismiss pending
application onboarding.

Automatic project-tool suggestions wait until onboarding is resolved and honor
the selected language focuses and Bioinformatics specialization, together with
existing global/project Don't Ask preferences. Detection never chooses a role.
Explicit **Set Up Project** remains available to inspect all detected supported
technologies and configure tools separately.

## Contextual actions and retained work

The workflow palette and Python setup actions use the same resolver as the
native database/remote window entries and Nextflow, Snakemake and R configuration
factories. File context is based on already available file identities; checking
visibility does not launch an interpreter, connect to a host or execute a query.
Existing run configurations and file editors remain registered when a workflow
is hidden. Opening a supported file retains its explicit editor controls.

General editing starts without the permanent database and remote entries.
Selecting the corresponding module exposes them. An explicitly visible window
stays open after a preference change; once hidden, its entry follows the current
preferences, relevant open files and retained work. A database connection, query,
result page or pending edit retains database management. Remote execution retains
its console and cancellation controls, and saved Slurm receipts retain job
management. Changing preferences never disconnects a session, stops a kernel,
cancels a process, discards results or erases job history. Explicit management
commands keep their existing cleanup behavior.

Application Settings exposes Remote Hosts, Build Tool Imports and optional
language-server pages according to application defaults. Reopen Settings after
changing those defaults to refresh its tree. Project overrides affect the current
project's workflows, while these application pages keep a fixed application
scope. Explicit project setup opens the corresponding native configuration dialog
without requiring a global page to be visible. Its language-pack dialog offers
all supported packs; the recommended application page offers the selected
focuses and Bioinformatics workflow packs while preserving other saved profiles.

Passive project assessment filters out unselected technology categories before
interpreter or provider discovery. Explicit Set Up Project continues to inspect
all supported categories on request. Neither path changes usage selections.
