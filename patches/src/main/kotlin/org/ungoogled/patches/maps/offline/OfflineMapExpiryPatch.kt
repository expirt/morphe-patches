package org.ungoogled.patches.maps.offline

import app.morphe.patcher.patch.bytecodePatch
import org.ungoogled.patches.maps.ui.activityContextHookPatch
import org.ungoogled.patches.maps.ui.markPatched
import org.ungoogled.patches.maps.ui.sharedExtensionPatch
import org.ungoogled.patches.shared.Constants.COMPATIBILITY_MAPS

@Suppress("unused")
val offlineMapExpiryPatch = bytecodePatch(
    name = "Extend offline maps expiration",
    description = "Extends downloaded offline map expiration timestamps in OfflineManifest SQLite " +
        "databases to 10 years and refreshes local offline cache timestamps. Can be turned off on " +
        "the Customization screen.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_MAPS)
    dependsOn(sharedExtensionPatch, activityContextHookPatch)

    execute {
        markPatched("offlineExpiryPatched")
    }
}
