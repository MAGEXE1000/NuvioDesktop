package com.nuvio.app.core.storage

import com.nuvio.app.features.home.HomeCatalogDiskCache

internal actual object PlatformLocalAccountDataCleaner {
    actual fun wipe() {
        HomeCatalogDiskCache.clearAll()
        DesktopStorage.wipe()
    }
}
