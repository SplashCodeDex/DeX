package com.dexstudios.dex.core.network.services

import co.touchlab.kermit.Logger
import com.dexstudios.dex.core.network.server.ReceiveStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Strictly non-destructive desktop [PhotoBackupFileWriter] storing Auto Photo Backup
 * assets under `<BackupRoot>/YYYY/MM/<sanitizedName>`.
 *
 * Security & data-safety invariants:
 * - Rejects null bytes, absolute POSIX/Windows paths (`/etc/passwd`, `\foo`, `C:\bar`),
 *   and `.` / `..` traversal segments; verifies canonical confinement inside the backup root.
 * - Writes atomically via a `.dexpart` sibling and commits under `synchronized(ReceiveStorage)`
 *   through a strictly non-overwriting destination claim so concurrent commits NEVER overwrite
 *   or delete an existing backup file on POSIX or Windows.
 */
class DesktopPhotoBackupFileWriter(private val backupRootProvider: () -> File = { defaultBackupRoot() }) : PhotoBackupFileWriter {

    override suspend fun writeNonDestructive(relativePath: String, bytes: ByteArray): String? = withContext(Dispatchers.IO) {
        if (relativePath.isBlank() || relativePath.contains('\u0000')) return@withContext null
        // Strictly reject absolute POSIX paths, UNC/backslash roots, and Windows drive prefixes.
        if (relativePath.startsWith("/") || relativePath.startsWith("\\") || hasDrivePrefix(relativePath)) {
            Logger.w("[PhotoBackupWriter] Rejected absolute path: $relativePath")
            return@withContext null
        }

        val normalizedRel = relativePath.replace('\\', '/')
        val rawSegments = normalizedRel.split('/').filter { it.isNotEmpty() }
        if (rawSegments.isEmpty() || rawSegments.any { it == "." || it == ".." || hasDrivePrefix(it) }) {
            Logger.w("[PhotoBackupWriter] Rejected unsafe relative path: $relativePath")
            return@withContext null
        }

        val root = backupRootProvider().apply { mkdirs() }
        val canonicalRoot = runCatching { root.canonicalFile.toPath().normalize() }.getOrNull() ?: return@withContext null

        val safeSegments = rawSegments.map { ReceiveStorage.sanitizeFileName(it) }
        val targetPath = safeSegments.fold(canonicalRoot) { acc, seg -> acc.resolve(seg) }.normalize()
        if (!targetPath.startsWith(canonicalRoot) || targetPath == canonicalRoot) {
            Logger.w("[PhotoBackupWriter] Path escaped backup root: $relativePath")
            return@withContext null
        }

        val parentDir = targetPath.parent?.toFile() ?: return@withContext null
        parentDir.mkdirs()

        val tempFile = File(parentDir, ".${targetPath.fileName}.${java.util.UUID.randomUUID()}.dexpart")
        try {
            tempFile.writeBytes(bytes)
            // Synchronized non-overwriting claim + commit: eliminates POSIX rename(2) TOCTOU
            // overwrite races between concurrent backups targeting the same relative path.
            val committed: File = synchronized(ReceiveStorage) {
                val freeDest = ReceiveStorage.firstFreeDestination(targetPath.toFile())
                if (freeDest.exists()) {
                    Logger.w("[PhotoBackupWriter] Exhausted collision suffixes for ${targetPath.fileName}")
                    runCatching { tempFile.delete() }
                    return@withContext null
                }
                val finalCanonical = runCatching { freeDest.canonicalFile.toPath().normalize() }.getOrNull()
                if (finalCanonical == null || !finalCanonical.startsWith(canonicalRoot)) {
                    Logger.w("[PhotoBackupWriter] Final destination escaped backup root")
                    runCatching { tempFile.delete() }
                    return@withContext null
                }
                ReceiveStorage.safeCommit(tempFile, freeDest)
            } ?: run {
                runCatching { tempFile.delete() }
                return@withContext null
            }

            canonicalRoot.relativize(committed.canonicalFile.toPath().normalize())
                .toString()
                .replace('\\', '/')
        } catch (e: Exception) {
            Logger.w("[PhotoBackupWriter] Failed writing backup asset: ${e.message}")
            runCatching { tempFile.delete() }
            null
        }
    }

    private fun hasDrivePrefix(path: String): Boolean = path.length >= 2 && path[0].isLetter() && path[1] == ':'

    companion object {
        fun defaultBackupRoot(): File = File(ReceiveStorage.downloadsDir(), "Photo Backup").apply { mkdirs() }
    }
}
