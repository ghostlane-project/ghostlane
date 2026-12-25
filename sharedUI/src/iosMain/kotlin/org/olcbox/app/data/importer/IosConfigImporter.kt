package org.olcbox.app.data.importer

import org.olcbox.app.ios.IosPlatformBridge

class IosConfigImporter(
    private val platformBridge: IosPlatformBridge
) : ConfigImporter {
    override fun getFromClipboard(): String? {
        return platformBridge.readClipboard()?.takeIf { it.isNotBlank() }
    }

    override fun copyToClipboard(text: String) {
        platformBridge.writeClipboard(text)
    }

    override suspend fun readTextFromSource(source: Any): String? {
        return source as? String
    }
}
