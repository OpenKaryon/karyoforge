# Gradle and Maven imports

The application **Build Tool Imports** page is recommended for **Software
Development** or a selected **JVM** language focus. Choose these through **Tools >
KaryoForge > Presets & Modules**, then reopen Settings. Hiding the page does not
rewrite existing import preferences or project build files.

**Settings → Tools → KaryoForge → Build Tool Imports** has a **Require explicit
import and reload** preference. It is enabled by default.

When a project opens or you apply the preference, KaryoForge disables automatic
linking of detected builds and automatic reload of linked builds. Use Gradle or
Maven's own **Link**, **Import**, or **Reload** actions to update the build
model. Opening a build explicitly from the IDE's project chooser also counts as
an explicit import. Previously linked builds stay linked.

KaryoForge records the two previous platform settings in the project's local
workspace. Disabling the preference, closing the project normally or exiting
the application restores the original values before the final save. Manual
changes made later take precedence. On the next open, the IDE applies the
current profile preference again.

An intermediate save can include the temporary auto-link setting in
`.idea/misc.xml`. Close the project normally before sharing these settings
or opening it in another IDE. After an interrupted exit, reopen it in
KaryoForge with its local workspace intact and close it normally.

On the pinned IntelliJ platform, the policy runs before the automatic linking
activities. Maven's legacy workspace preferences are loaded first so the
platform can migrate the previous reload value before KaryoForge records it.
Gradle version catalogs continue to belong to their linked Gradle build.

The Windows distribution includes the pinned platform's Gradle and Maven
plugins. The KaryoForge plugin also runs in platform installations where the
build plugins are disabled.
