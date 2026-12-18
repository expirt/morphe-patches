package org.ungoogled.patches.shared.misc

import app.morphe.patcher.patch.resourcePatch
import org.w3c.dom.Element
import java.util.Base64

private const val DEFAULT_LSPATCH_CONFIG_JSON =
    """{"useManager":true,"debuggable":false,"sigBypassLevel":2,"injectDex":false,"lspConfig":{"VERSION_CODE":510,"VERSION_NAME":"1.2"}}"""

@Suppress("unused")
val lspExtensionPatch = resourcePatch(
    name = "LSP Extension",
    description = "Adds LSPatch's default Level 2 signature bypass manifest marker so the patched app appears in LSPatch Manager without modifying app code.",
    default = false,
) {
    execute {
        val encodedConfig = Base64.getEncoder()
            .encodeToString(DEFAULT_LSPATCH_CONFIG_JSON.toByteArray(Charsets.UTF_8))

        document("AndroidManifest.xml").use { manifest ->
            val appElement = manifest.getElementsByTagName("application").item(0) as? Element
                ?: return@use

            val existing = appElement.getElementsByTagName("meta-data").let { list ->
                (0 until list.length)
                    .map { list.item(it) as Element }
                    .firstOrNull { it.getAttribute("android:name") == "lspatch" }
            }

            if (existing != null) {
                existing.setAttribute("android:value", encodedConfig)
            } else {
                val meta = manifest.createElement("meta-data")
                meta.setAttribute("android:name", "lspatch")
                meta.setAttribute("android:value", encodedConfig)
                appElement.appendChild(meta)
            }
        }
    }
}
