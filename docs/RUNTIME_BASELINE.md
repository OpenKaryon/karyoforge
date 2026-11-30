# IDE startup and resource observations

Recorded: 2026-11-30. These are instrumented observations of the public Windows
portable distribution in an isolated Windows 11 VM. They complement the native,
runtime, GUI and packaging checks in [local validation](VALIDATION.md).

## Artifacts and environment

| Input | Value |
| --- | --- |
| Platform | IDEA Community 252.28539.97 |
| Current portable archive SHA-256 | `7b70d0c10f3877538a4b17a21a74dd777637af822768e5b9674a0e41a3e38f78` |
| Earlier public archive SHA-256 | `6de70165c4bb1c2cc9725d4416333069f0f05662bc07316ebc1105c9f96d7f45` |
| Bundled runtime in both artifacts | JBR 21.0.9+1-b1038.78 with JCEF |
| Bundled `java.exe` SHA-256 | `08245b6a694121feca9838105078456f6a3168aa53690cdca8a0f8a5592d9066` |
| VM resources | 4 GiB RAM, 2 logical processors |
| Heap limits | IDE 768 MiB; isolated GUI runner 512 MiB |
| Workspace | Synthetic text-only project; General editing; no selected optional modules or languages |
| Instrumentation | Pinned test-only Driver bridge, JFR and native PID resource snapshots |

The earlier artifact predates contextual workflow visibility; the current
artifact contains that behavior. The product bytes are unchanged by the
observation test itself. The earlier extracted archive was independently checked
against all 9011 manifest entries, with no additional product files. Each pair
checks the launcher, runtime and product plugin hashes for its selected artifact.
Both artifacts retain the same bundled PythonCore provider; choosing General
editing does not unload a mandatory provider or turn visibility into plugin
availability.

## Method

`StartupObservationUiTest` launches a fresh owned configuration/system profile
and then restarts the same project with the same native directories. A marker
asserts that the warm launch retains the system directory. First-run usage
preferences are seeded explicitly, so this measures normal startup separately
from the [onboarding scenarios](../uitest/README.md).

The ready point requires an initialized project, indexing quiet for one second,
and a native project frame brought to the foreground. Timing starts at the
identified operating-system process creation time; JFR independently records
the actual JVM PID and start time. Readiness is an observation criterion, not
a guarantee that every background platform task has finished.

Two native resource snapshots bracket a bounded post-ready interval without test interaction. CPU is the
change in that process's cumulative CPU time divided by elapsed snapshot time
and logical processor count. The table reports percentage of total available
CPU, working set and private bytes. Actual snapshot intervals are retained;
these values describe the identified IDE process, not a sum of its descendants.
PowerShell startup and instrumentation add overhead beyond the ten-second wait.
JFR supplies additional CPU samples, Java process-start stacks and socket events.
Background work remains visible in these short intervals. CPU is variable and
these observations do not establish a settled idle cost or identify its cause.

There are three independent cold/warm pairs per artifact. Every pair starts with
at least 2 GiB free on the guest volume. An instrumentation calibration and an
entire preliminary series collected with low free disk space are retained as
diagnostics and excluded from this comparison. No measurement is selected or
discarded because of its timing value.

Cold means fresh owned IDE configuration/system directories. The OS filesystem
cache was neither flushed nor controlled, and no host-reboot claim is made.
The shared host's load is not a controlled laboratory variable. The small sample
size does not establish statistical significance or a universal performance
threshold.

The three current-artifact pairs ran first, followed by the three earlier-artifact
pairs. The sample order was not randomized.

## Observations

Values are median with the observed minimum–maximum range. Memory is MiB.

| Artifact / startup | Ready, seconds | Post-ready working set, MiB | Post-ready private bytes, MiB | Post-ready CPU, % total |
| --- | --- | --- | --- | --- |
| Current / cold | 35.7 (35.4–39.6) | 1432 (1072–1437) | 1249 (893–1255) | 4.2 (4.1–51.8) |
| Current / warm | 29.9 (27.8–35.8) | 1125 (1100–1375) | 1053 (965–1214) | 34.0 (29.4–59.6) |
| Baseline / cold | 43.5 (39.6–80.4) | 1406 (1334–1417) | 1262 (1259–1267) | 17.9 (11.3–62.9) |
| Baseline / warm | 48.4 (29.6–48.8) | 1122 (1097–1150) | 1048 (993–1050) | 33.5 (31.7–33.5) |

The JFR observations recorded the following Java launch evidence. Stack attribution
uses the public plugin package; it does not attribute unrelated platform launches
to the plugin merely because they share an IDE process.

| Artifact / startup | Java process starts with plugin code on the recorded stack | Observed Java-launched executable names |
| --- | --- | --- |
| Current / cold | 0 | `fsnotifier.exe`, `python.exe`, `reg`, `wsl.exe` |
| Current / warm | 0 | `fsnotifier.exe`, `python.exe`, `reg`, `wsl.exe` |
| Baseline / cold | 0 | `fsnotifier.exe`, `python.exe`, `reg`, `wsl.exe` |
| Baseline / warm | 0 | `fsnotifier.exe`, `python.exe`, `reg`, `wsl.exe` |

These numbers describe this workload and instrumentation. They do not establish
a universal startup improvement or exhaustive absence of native external activity.

Python executable validation (`print(1)` and `--version`) was observed through
PythonCore in the current artifact, alongside registry queries, file watching and
the platform WSL probe. These observations do not mean that a notebook kernel
was started. The recorded stacks contain no public-plugin frame, which alone
does not establish the origin of every asynchronous operation.

## Reproduction and evidence limits

Build with `make gui-bundle` and `make zip-windows`. Run
`org.openkaryon.karyoforge.uitest.StartupObservationUiTest` through the separate
Windows VM runner described in [GUI acceptance](../uitest/README.md). Repeat with
fresh owned run roots for independent samples, retaining the exact product
archive, test payload and runtime identities. Keep comparison inputs equivalent
and state the artifact order and cache policy.

Each successful pair keeps JUnit, environment metadata, `cold.properties`,
`warm.properties`, resource JSON and both raw JFR files under ignored
`build/ui-test-results/<id>/observations/startup`. The bundled `jfr` command can
export `jdk.JVMInformation`, `jdk.CPULoad`, `jdk.ProcessStart`, `jdk.SocketRead`
and `jdk.SocketWrite` events for independent inspection. Inspect recorded stacks
beyond the printer's default frame limit, or use the JDK `RecordingFile` API to
select only relevant fields; recursive type metadata can expand a small recording
into a large JSON export. A captured stack does not retain complete asynchronous
causality. Raw commands and paths
remain local; only aggregate evidence is documented here.

Java process/network events cover the observed IDE JVM and its Java launch/I/O
paths. They are not exhaustive native system tracing: native JCEF activity and
native launch paths may lie outside that evidence. This empty-workspace check
does not establish resource behavior while opening large files, running kernels,
connecting to databases or executing remote jobs. Those workflows have separate
acceptance and explicit runtime prerequisites.
