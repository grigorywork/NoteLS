package com.notessync.app.data.backup

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

internal object BackupStaging {
    private val name = Regex("(?:snapshot|restore)-[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")

    fun removeAbandoned(cache: File) {
        cache.listFiles { entry -> name.matches(entry.name) }?.forEach { entry ->
            val path = entry.toPath()
            if (Files.isDirectory(path, NOFOLLOW_LINKS)) {
                try {
                    Files.walkFileTree(path, DeleteTree)
                } catch (_: IOException) {
                    // Another startup can retry an unavailable cache entry.
                }
            }
        }
    }

    private object DeleteTree : SimpleFileVisitor<Path>() {
        override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
            Files.deleteIfExists(file)
            return FileVisitResult.CONTINUE
        }

        override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
            if (exc != null) throw exc
            Files.deleteIfExists(dir)
            return FileVisitResult.CONTINUE
        }
    }
}
