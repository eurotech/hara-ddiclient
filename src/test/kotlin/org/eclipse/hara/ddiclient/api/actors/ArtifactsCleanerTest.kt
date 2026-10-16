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

import org.testng.Assert.assertEquals
import org.testng.Assert.assertFalse
import org.testng.Assert.assertTrue
import org.testng.SkipException
import org.testng.annotations.AfterMethod
import org.testng.annotations.BeforeMethod
import org.testng.annotations.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class ArtifactsCleanerTest {

    private lateinit var dir: File
    private lateinit var outside: File

    @BeforeMethod
    fun createDir() {
        dir = Files.createTempDirectory("hara-artifacts-cleaner").toFile()
        outside = Files.createTempDirectory("hara-artifacts-cleaner-outside").toFile()
    }

    @AfterMethod
    fun deleteDir() {
        dir.deleteRecursively()
        outside.deleteRecursively()
    }

    @Test
    fun keepsTheFilesOfTheCurrentUpdate() {
        files(CURRENT, "$CURRENT.md5", OTHER_CURRENT, "$OTHER_CURRENT.downloading")

        ArtifactsCleaner.clean(dir, setOf(CURRENT, OTHER_CURRENT))

        assertEquals(names(dir), setOf(CURRENT, "$CURRENT.md5", OTHER_CURRENT, "$OTHER_CURRENT.downloading"))
    }

    @Test
    fun removesTheFilesOfOldUpdates() {
        files(CURRENT, "$OLD.downloading")
        downloaded(OLD)

        ArtifactsCleaner.clean(dir, setOf(CURRENT))

        assertEquals(names(dir), setOf(CURRENT))
    }

    @Test
    fun removesEveryClientFileWhenNothingIsNeeded() {
        downloaded(OLD, OTHER_CURRENT)
        files("$CURRENT.downloading")

        ArtifactsCleaner.clean(dir, emptySet())

        assertEquals(names(dir), emptySet<String>())
    }

    @Test
    fun keepsAFileNamedLikeAnArtifactWithoutItsMd5File() {
        files(OLD)

        ArtifactsCleaner.clean(dir, emptySet())

        assertEquals(names(dir), setOf(OLD))
    }

    @Test
    fun keepsAFileNamedLikeAnArtifactWhoseMd5FileHasAnotherContent() {
        files(OLD)
        File(dir, "$OLD.md5").writeText(OTHER_CURRENT)

        ArtifactsCleaner.clean(dir, emptySet())

        assertEquals(names(dir), setOf(OLD, "$OLD.md5"))
    }

    @Test
    fun removesAnMd5FileLeftWithoutItsArtifact() {
        File(dir, "$OLD.md5").writeText(OLD)

        ArtifactsCleaner.clean(dir, emptySet())

        assertEquals(names(dir), emptySet<String>())
    }

    @Test
    fun keepsTheMd5FileOfAnArtifactThatCantBeRemovedUntilTheNextCleanup() {
        downloaded(OLD)

        ArtifactsCleaner.clean(dir, emptySet()) { it.name != OLD && it.delete() }

        assertEquals(names(dir), setOf(OLD, "$OLD.md5"))

        ArtifactsCleaner.clean(dir, emptySet())

        assertEquals(names(dir), emptySet<String>())
    }

    @Test
    fun keepsTheSha256FileOfAnArtifactThatCantBeRemovedUntilTheNextCleanup() {
        downloaded(SHA256)

        ArtifactsCleaner.clean(dir, emptySet()) { it.name != SHA256 && it.delete() }

        assertEquals(names(dir), setOf(SHA256, "$SHA256.sha256"))

        ArtifactsCleaner.clean(dir, emptySet())

        assertEquals(names(dir), emptySet<String>())
    }

    @Test
    fun removesTheFilesOfEveryHashAlgorithm() {
        downloaded(SHA1, SHA256, OLD)
        files("$SHA256.downloading")

        ArtifactsCleaner.clean(dir, emptySet())

        assertEquals(names(dir), emptySet<String>())
    }

    @Test
    fun keepsAFileNamedLikeASha256ArtifactWithoutItsHashFile() {
        files(SHA256, "$SHA256.sha256")

        ArtifactsCleaner.clean(dir, emptySet())

        assertEquals(names(dir), setOf(SHA256, "$SHA256.sha256"))
    }

    @Test
    fun keepsTheFilesOfTheCurrentUpdateNamedAfterTheirSha256() {
        downloaded(SHA256, OLD)

        ArtifactsCleaner.clean(dir, setOf(SHA256))

        assertEquals(names(dir), setOf(SHA256, "$SHA256.sha256"))
    }

    @Test
    fun leavesFilesNotCreatedByTheClientAlone() {
        val foreign = setOf("notes.txt", OLD.dropLast(1), "$OLD.bak", "update.zip", SHA256 + "0", "$SHA256.md4")
        foreign.forEach { File(dir, it).writeText("foreign") }
        File(dir, "$OTHER_CURRENT/inner").apply { parentFile.mkdirs() }.writeText("foreign")
        File(dir, "data/inner").apply { parentFile.mkdirs() }.writeText("foreign")

        ArtifactsCleaner.clean(dir, emptySet())

        assertEquals(names(dir), foreign + OTHER_CURRENT + "data")
        assertTrue(File(dir, "$OTHER_CURRENT/inner").exists())
        assertTrue(File(dir, "data/inner").exists())
    }

    @Test
    fun removesTheLayoutOfRelease200() {
        files("artifacts/12/$OLD", "artifacts/12/$OLD.md5", "artifacts/13/$CURRENT.downloading")

        ArtifactsCleaner.clean(dir, setOf(CURRENT))

        assertFalse(File(dir, "artifacts").exists())
    }

    @Test
    fun keepsFilesNotCreatedByTheClientInTheLayoutOfRelease200() {
        files("artifacts/12/$OLD", "artifacts/12/notes.txt", "artifacts/13/$OLD", "artifacts/backup/$OLD")

        ArtifactsCleaner.clean(dir, emptySet())

        assertEquals(names(File(dir, "artifacts")), setOf("12", "backup"))
        assertEquals(names(File(dir, "artifacts/12")), setOf("notes.txt"))
        assertTrue(File(dir, "artifacts/backup/$OLD").exists())
    }

    @Test
    fun leavesSymbolicLinksAlone() {
        outsideFiles(OLD, "$OLD.md5")
        symlink("$dir/$OLD", "$outside/$OLD")
        symlink("$dir/$OLD.md5", "$outside/$OLD.md5")

        ArtifactsCleaner.clean(dir, emptySet())

        assertEquals(names(dir), setOf(OLD, "$OLD.md5"))
        assertEquals(names(outside), setOf(OLD, "$OLD.md5"))
    }

    @Test
    fun doesNotFollowALinkedRootOfTheLayoutOfRelease200() {
        outsideFiles("12/$OLD")
        symlink("$dir/artifacts", "$outside")

        ArtifactsCleaner.clean(dir, emptySet())

        assertTrue(isSymlink(File(dir, "artifacts")))
        assertTrue(File(outside, "12/$OLD").exists())
    }

    @Test
    fun doesNotFollowLinksInTheLayoutOfRelease200() {
        outsideFiles("12/$OLD", OTHER_CURRENT)
        files("artifacts/13/notes.txt", "artifacts/14/$OLD")
        symlink("$dir/artifacts/12", "$outside/12")
        symlink("$dir/artifacts/13/$OTHER_CURRENT", "$outside/$OTHER_CURRENT")

        ArtifactsCleaner.clean(dir, emptySet())

        assertEquals(names(File(dir, "artifacts")), setOf("12", "13"))
        assertTrue(isSymlink(File(dir, "artifacts/12")))
        assertEquals(names(File(dir, "artifacts/13")), setOf("notes.txt", OTHER_CURRENT))
        assertTrue(File(outside, "12/$OLD").exists())
        assertTrue(File(outside, OTHER_CURRENT).exists())
    }

    @Test
    fun aMissingDirectoryIsNotAnError() {
        ArtifactsCleaner.clean(File(dir, "missing"), emptySet())
    }

    private fun files(vararg paths: String) = paths.forEach {
        File(dir, it).apply { parentFile.mkdirs() }.writeText("content")
    }

    // A completed download, as FileDownloader leaves it: the artifact and <hash>.<algorithm> with its hash
    private fun downloaded(vararg hashes: String) = hashes.forEach {
        val algorithm = when (it.length) {
            32 -> "md5"
            40 -> "sha1"
            else -> "sha256"
        }
        File(dir, it).writeText("content")
        File(dir, "$it.$algorithm").writeText(it)
    }

    private fun outsideFiles(vararg paths: String) = paths.forEach {
        File(outside, it).apply { parentFile.mkdirs() }.writeText("outside")
    }

    private fun symlink(link: String, target: String) {
        File(link).parentFile.mkdirs()
        try {
            Files.createSymbolicLink(File(link).toPath(), File(target).toPath())
        } catch (e: UnsupportedOperationException) {
            throw SkipException("Symbolic links not supported: $e")
        } catch (e: IOException) {
            // Windows without the privilege to create symbolic links
            throw SkipException("Can't create a symbolic link: $e")
        }
    }

    private fun isSymlink(file: File) = Files.isSymbolicLink(file.toPath())

    private fun names(dir: File) = dir.list()!!.toSet()

    companion object {
        private const val CURRENT = "5d41402abc4b2a76b9719d911017c592"
        private const val OTHER_CURRENT = "d41d8cd98f00b204e9800998ecf8427e"
        private const val OLD = "7d793037a0760186574b0282f2f435e7"
        private const val SHA1 = "aaf4c61ddcc5e8a2dabede0f3b482cd9aea9434d"
        private const val SHA256 = "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824"
    }
}
