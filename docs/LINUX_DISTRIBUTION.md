# Debian package

KaryoForge provides an amd64 Debian package with the pinned IntelliJ IDEA
Community runtime, PythonCore, Java, Kotlin, Groovy, JUnit, TestNG, Git,
Gradle, Maven and KaryoForge. The package includes JetBrains Runtime 21
without Chromium and installs the application into `/opt/karyoforge`.
The desktop entry and the `karyoforge` command use the same launcher.

The Linux launcher disables ML ranking for Python import quick fixes by
default. The bundled CatBoost library can terminate the IDE with SIGILL
on x86-64 guests without SSSE3. Standard import suggestions and completion
remain available. This default lives in the launcher metadata so upgrades
also cover machines with locally customized JVM options.

## Build and verify

Run these commands from the source checkout with JDK 21, GNU Make, and
Python. Native packaging requires `dpkg-deb` and a Python runtime with
`tarfile.data_filter`, such as Python 3.12 or a patched Debian Python.

```sh
make package-linux
make verify-dist-linux
```

The package and its SHA-256 file appear in `build/distributions` as
`karyoforge_<version>_amd64.deb` and `karyoforge_<version>_amd64.deb.sha256`.
Development builds use Debian's `~snapshot` suffix, which sorts before the
corresponding release. Use the next patch version after a release. For example,
`0.1.0~snapshot < 0.1.0 < 0.1.1~snapshot < 0.1.1`. Rebuilding the same version
does not create a new APT upgrade candidate. Patch builds share the original
`X.Y.0` configuration, cache and plugin directories within their series.

The build checks the Gradle artifact versions against the distribution locks
and checks the SHA-256 of the Linux platform, PythonCore and separate JBR
archives. Verification compares all JAR hashes after extraction, including
the bundled Kotlin compilers. The default Java heap ranges from 64 to 768
MiB. The machine options file can override it for larger projects. The build
uses the Gradle cache when available. Set `KARYOFORGE_LINUX_PLATFORM_ARCHIVE` to
an existing copy of the pinned Linux archive to reuse it across checkouts.

On Windows with Docker configured for Linux containers, the build uses a
pinned Debian-based builder image for file modes and symbolic links.
`make verify-dist-linux` builds a Debian verification image with the display
libraries the packaged runtime needs. Set `KARYOFORGE_LINUX_RUNTIME_IMAGE`
to use an existing Linux amd64 image with those dependencies. APK, RPM, and
arm64 are outside this package's supported targets.

Verification checks the archive checksum and metadata, extracts into a
temporary directory, and runs the packaged launcher with a disposable
profile. The native settings index must include KaryoForge, Java, Kotlin, JUnit,
Git, PythonCore, Gradle and Maven.

After running `./gradlew prepareAcceptanceLibraries`, use
`python3 tools/packaged_acceptance.py --app /opt/karyoforge` against a trusted
local installation or the equivalent directory under an extracted package.
Keep the extracted directory structure so the system options symlink resolves.
The temporary test plugin checks native execution and debugging, JUnit,
navigation, Python analysis, Markdown and icons in a fresh test profile.
The suite also saves and reopens a mixed-content notebook and checks SQL
profile persistence and file bindings without loading a database driver.
It also checks the packaged [Notebook recommendation guard](NOTEBOOKS.md#plugin-recommendations)
against the platform callback and unrelated editors. Verify the visible
result separately by opening, saving and reopening a notebook.

The product manifest includes a source stamp embedded in the plugin and
the digests of the resolved plugin ZIP, branding and Python runtime.
Gradle computes the stamp over relative paths and file content for product
sources and selected build inputs. The packaging tools reject a mismatched
stamp or input archive. Treat these hashes as consistency checks and verify
the build origin separately.

## Install and launch

Install an archive built for your system with APT. For a development build:

```sh
sudo apt install ./build/distributions/karyoforge_0.1.3~snapshot_amd64.deb
karyoforge
```

Linux settings live in `~/.config/KaryoForge/<version>` and caches in
`~/.cache/KaryoForge/<version>`. These paths are independent of IntelliJ IDEA's
stock profiles. The original platform license files and Java notices remain
in the installed application. KaryoForge's license, notice and component
manifest are in `/opt/karyoforge/openkaryon-license`.

## Machine provisioning

| Path | Behavior |
| --- | --- |
| `/etc/karyoforge/defaults/` | Copied into the version's user settings directory when it is first created by the launcher |
| `/etc/karyoforge/managed/` | Copied into the user settings directory at every launch |
| `/etc/karyoforge/karyoforge64.vmoptions` | JVM arguments for the launcher, managed as a dpkg conffile |
| `/etc/karyoforge/idea.properties` | Optional platform properties file, read in place of the bundled file |

The defaults and managed directories mirror the settings directory. For
example, `defaults/options/karyoforge-run-preferences.xml` seeds the run
preferences once for a new profile. The managed directory replaces each
matching user file on launch. Place only administrator-owned settings there.
Keep credentials in the IDE's password storage. If supplying an optional
platform properties file, carry any distribution properties you want to
retain over from `/opt/karyoforge/bin/idea.properties`.
