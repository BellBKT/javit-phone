package com.javit.companion.storage

import java.io.File
import java.io.FileOutputStream

/**
 * Atomic file persistence mirroring esp32s31's MemoryStore (.tmp -> .bak -> primary)
 * with safe automatic recovery that never overwrites a valid .bak with corrupt primary bytes.
 */
class AtomicFileStore(private val file: File) {
    private val lock = Any()
    private val tmpFile = File("${file.path}.tmp")
    private val bakFile = File("${file.path}.bak")

    fun writeText(content: String): Boolean = synchronized(lock) {
        try {
            if (!writeTempFile(content)) return false

            if (file.exists()) {
                val backupTmp = File("${file.path}.bak.new")
                if (moveFile(file, backupTmp)) {
                    if (bakFile.exists()) bakFile.delete()
                    moveFile(backupTmp, bakFile)
                } else {
                    runCatching { file.copyTo(bakFile, overwrite = true) }
                }
            }

            if (!moveFile(tmpFile, file)) {
                if (bakFile.exists() && !file.exists()) {
                    runCatching { moveFile(bakFile, file) }
                }
                return false
            }
            true
        } catch (_: Exception) {
            runCatching { if (tmpFile.exists()) tmpFile.delete() }
            if (bakFile.exists() && !file.exists()) {
                runCatching { moveFile(bakFile, file) }
            }
            false
        }
    }

    /**
     * Reads primary file; if missing or rejected by [validator], recovers from .tmp then .bak
     * and promotes recovered content into primary WITHOUT rotating corrupt primary into .bak.
     */
    fun readText(validator: (String) -> Boolean = { true }): String? = synchronized(lock) {
        tryRead(file, validator)?.let { valid ->
            // Clean up any stale .tmp left from an interrupted prior write
            if (tmpFile.exists()) runCatching { tmpFile.delete() }
            return valid
        }
        tryRead(tmpFile, validator)?.let { recovered ->
            promoteRecovered(recovered, keepBackup = true)
            return recovered
        }
        tryRead(bakFile, validator)?.let { recovered ->
            promoteRecovered(recovered, keepBackup = true)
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

    private fun promoteRecovered(content: String, keepBackup: Boolean) {
        try {
            if (!writeTempFile(content)) return
            if (file.exists()) file.delete()
            if (!moveFile(tmpFile, file) && keepBackup && bakFile.exists()) {
                runCatching { bakFile.copyTo(file, overwrite = true) }
            }
        } catch (_: Exception) {
            runCatching { if (tmpFile.exists()) tmpFile.delete() }
        }
    }

    private fun writeTempFile(content: String): Boolean {
        return try {
            file.parentFile?.mkdirs()
            val bytes = content.toByteArray(Charsets.UTF_8)
            FileOutputStream(tmpFile).use { fos ->
                fos.write(bytes)
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            true
        } catch (_: Exception) {
            runCatching { if (tmpFile.exists()) tmpFile.delete() }
            false
        }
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
            FileOutputStream(dst).use { fos ->
                fos.write(src.readBytes())
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            src.delete()
            true
        } catch (_: Exception) {
            false
        }
    }
}
