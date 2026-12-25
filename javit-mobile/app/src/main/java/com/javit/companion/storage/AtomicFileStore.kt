package com.javit.companion.storage

import java.io.File
import java.io.FileOutputStream

/**
 * Atomic file persistence mirroring esp32s31's MemoryStore (.tmp -> .bak -> primary)
 * with automatic recovery if the primary file is missing or corrupted.
 */
class AtomicFileStore(private val file: File) {
    private val lock = Any()
    private val tmpFile = File("${file.path}.tmp")
    private val bakFile = File("${file.path}.bak")

    fun writeText(content: String): Boolean = synchronized(lock) {
        try {
            file.parentFile?.mkdirs()
            val bytes = content.toByteArray(Charsets.UTF_8)
            FileOutputStream(tmpFile).use { fos ->
                fos.write(bytes)
                fos.flush()
                runCatching { fos.fd.sync() }
            }

            if (file.exists()) {
                if (bakFile.exists()) bakFile.delete()
                if (!moveFile(file, bakFile)) {
                    // Preserve backup best-effort via copy if rename failed
                    runCatching { file.copyTo(bakFile, overwrite = true) }
                }
            }

            if (!moveFile(tmpFile, file)) {
                // Restore backup on rename failure
                if (bakFile.exists() && !file.exists()) {
                    moveFile(bakFile, file)
                }
                return false
            }
            true
        } catch (_: Exception) {
            if (bakFile.exists() && !file.exists()) {
                runCatching { moveFile(bakFile, file) }
            }
            false
        }
    }

    /**
     * Reads primary file; if missing or rejected by [validator], recovers from .tmp then .bak
     * and promotes the recovered valid content back to the primary file.
     */
    fun readText(validator: (String) -> Boolean = { true }): String? = synchronized(lock) {
        tryRead(file, validator)?.let { return it }
        tryRead(tmpFile, validator)?.let { recovered ->
            writeText(recovered)
            return recovered
        }
        tryRead(bakFile, validator)?.let { recovered ->
            writeText(recovered)
            return recovered
        }
        null
    }

    fun deleteAll(): Boolean = synchronized(lock) {
        val a = !file.exists() || file.delete()
        val b = !tmpFile.exists() || tmpFile.delete()
        val c = !bakFile.exists() || bakFile.delete()
        a && b && c
    }

    private fun tryRead(target: File, validator: (String) -> Boolean): String? {
        if (!target.exists()) return null
        return try {
            val text = target.readText(Charsets.UTF_8)
            if (validator(text)) text else null
        } catch (_: Exception) {
            null
        }
    }

    private fun moveFile(src: File, dst: File): Boolean {
        if (src.renameTo(dst)) return true
        if (dst.exists() && dst.delete() && src.renameTo(dst)) return true
        return try {
            src.copyTo(dst, overwrite = true)
            src.delete()
            true
        } catch (_: Exception) {
            false
        }
    }
}
