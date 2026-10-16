/*
 * Copyright © 2026  Eurotech S.p.A.
 *
 * This program and the accompanying materials are made
 * available under the terms of the Eclipse Public License 2.0
 * which is available at https://www.eclipse.org/legal/epl-2.0/
 *
 * SPDX-License-Identifier: EPL-2.0
 */

package org.eclipse.hara.ddiclient.api.actors

import org.eclipse.hara.ddiclient.api.HashAlgorithm
import org.eclipse.hara.ddiclient.api.PathResolver
import org.eclipse.hara.ddiclient.api.actors.FileDownloader.Companion.DOWNLOADING_EXTENSION
import org.eclipse.hara.ddiclient.api.actors.FileDownloader.Companion.hashFileExtension
import org.slf4j.LoggerFactory
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/**
 * Removes the artifacts that the current update doesn't need from the artifacts directory.
 *
 * Only the files the client creates are removed: `<hash>`, `<hash>.<algorithm>` (e.g. `<hash>.sha256`)
 * and `<hash>.downloading`, where `<hash>` is an MD5, SHA-1 or SHA-256 hash.
 * Other files and directories are left alone, since the directory may be shared with the
 * integrator (e.g. /data/ota_package on Android). Symbolic links are never followed nor removed,
 * so nothing outside the directory is touched.
 *
 * In the artifacts directory a completed download `<hash>` and its `<hash>.<algorithm>` are removed
 * only when a `<hash>.<algorithm>` contains the hash, as the client writes it after each download:
 * a file that is only named like an artifact is kept. Earlier releases wrote `<md5>.md5`, so their
 * downloads are recognised too. Release 2.0.0 didn't write that file, so in its layout the names
 * are enough. A `<hash>.<algorithm>` is removed only once its `<hash>` is gone, so an artifact
 * that can't be removed is tried again by the next cleanup.
 */
internal object ArtifactsCleaner {

    private val LOG = LoggerFactory.getLogger(ArtifactsCleaner::class.java)

    private val HASH_FILE_EXTENSIONS = HashAlgorithm.values().map(::hashFileExtension)

    private val CLIENT_FILE_NAME = Regex(
        "([0-9a-f]{32}|[0-9a-f]{40}|[0-9a-f]{64})" +
            (HASH_FILE_EXTENSIONS + DOWNLOADING_EXTENSION).joinToString("|", "(?:\\.(", "))?"))

    // Release 2.0.0 stored the artifacts in <dir>/artifacts/<actionId>/
    private val LEGACY_ACTION_DIR_NAME = Regex("[0-9]+")

    // delete is replaced only by the tests
    fun clean(dir: File, hashesToKeep: Set<String>, delete: (File) -> Boolean = File::delete) {
        deleteClientFiles(dir, hashesToKeep, checkHashFiles = true, delete)
        cleanLegacyLayout(File(dir, PathResolver.ROOT), delete)
    }

    private fun deleteClientFiles(
        dir: File,
        hashesToKeep: Set<String>,
        checkHashFiles: Boolean,
        delete: (File) -> Boolean
    ) {
        // Every file is checked before any is removed, and a <hash>.<algorithm> is removed after
        // its <hash>: without the <hash>.<algorithm> the <hash> would look like a file not created
        // by the client, so a <hash> that can't be removed keeps its <hash>.<algorithm> files for
        // the next cleanup
        val (hashFiles, otherFiles) = dir.listFiles()
            .orEmpty()
            .filter { isClientFileToRemove(it, hashesToKeep, checkHashFiles) }
            .partition { it.name.substringAfter('.', "") in HASH_FILE_EXTENSIONS }
        val notRemoved = otherFiles.filterNot { remove(it, delete) }.map { it.name }.toSet()
        hashFiles
            .filter { it.name.substringBefore('.') !in notRemoved }
            .forEach { remove(it, delete) }
    }

    private fun remove(file: File, delete: (File) -> Boolean): Boolean {
        LOG.info("Removing artifact file ${file.absolutePath}")
        return delete(file).also { removed ->
            if (!removed) {
                LOG.warn("Can't remove artifact file ${file.absolutePath}")
            }
        }
    }

    private fun isClientFileToRemove(file: File, hashesToKeep: Set<String>, checkHashFiles: Boolean): Boolean {
        val name = CLIENT_FILE_NAME.matchEntire(file.name) ?: return false
        val hash = name.groupValues[1]
        val extension = name.groupValues[2]
        if (hash in hashesToKeep || !Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)) {
            return false
        }
        return when {
            !checkHashFiles -> true
            extension in HASH_FILE_EXTENSIONS -> isHashFileOf(file, hash)
            extension.isEmpty() -> HASH_FILE_EXTENSIONS.any { isHashFileOf(File(file.parentFile, "$hash.$it"), hash) }
            else -> true // <hash>.downloading
        }
    }

    private fun isHashFileOf(file: File, hash: String): Boolean = try {
        Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) &&
            file.length() == hash.length.toLong() &&
            file.readText() == hash
    } catch (e: IOException) {
        LOG.warn("Can't read ${file.absolutePath}, keeping the artifact", e)
        false
    }

    private fun cleanLegacyLayout(legacyRoot: File, delete: (File) -> Boolean) {
        if (!isRealDirectory(legacyRoot)) {
            return
        }
        legacyRoot.listFiles()
            ?.filter { isRealDirectory(it) && LEGACY_ACTION_DIR_NAME.matches(it.name) }
            ?.forEach { actionDir ->
                deleteClientFiles(actionDir, emptySet(), checkHashFiles = false, delete)
                deleteIfEmpty(actionDir)
            }
        deleteIfEmpty(legacyRoot)
    }

    private fun isRealDirectory(file: File) = Files.isDirectory(file.toPath(), NOFOLLOW_LINKS)

    private fun deleteIfEmpty(dir: File) {
        if (dir.list()?.isEmpty() == true && !dir.delete()) {
            LOG.warn("Can't remove directory ${dir.absolutePath}")
        }
    }
}
