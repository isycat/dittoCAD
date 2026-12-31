package dittocad.ui

import dittocad.revision.BUILD_VERSION
import toolkit.updates.UpdaterConfig

/**
 * Where dittoCAD's new versions come from: its own signed releases (docs/updates.md). Only a release's build has a version
 * ([BUILD_VERSION]); any other, as one built from a branch, is never replaced by a release, nor asked about one. While the
 * repository is private, GitHub shows no releases, and nothing is found or asked.
 */
val DITTOCAD_UPDATES: UpdaterConfig = UpdaterConfig("isycat/dittoCAD", version = BUILD_VERSION)
