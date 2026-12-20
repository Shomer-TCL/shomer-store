package com.shomer.store.core

import java.io.File
import java.io.IOException

/** Staging belongs to one attempt through copy, verification and handoff. */
internal fun <T> withStagedApk(dir: File, use: (File) -> T): T {
    if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) {
        throw IOException("Could not prepare install staging directory")
    }
    val owned = File.createTempFile("install-", ".apk", dir)
    try {
        return use(owned)
    } finally {
        owned.delete()
    }
}
