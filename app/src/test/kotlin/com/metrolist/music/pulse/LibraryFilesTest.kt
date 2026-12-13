package com.metrolist.music.pulse

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LibraryFilesTest {
    @get:Rule val folder = TemporaryFolder()
    private val a = "a".repeat(24)
    private val b = "b".repeat(24)

    @Test fun switchRoundTripKeepsSidecarsAndQueueSeparate() {
        val files = listOf("db", "db-wal", "queue").map { folder.newFile(it).apply { writeText("A") } }
        val root = folder.newFolder("accounts")
        val library = LibraryFiles(root, files)
        library.switch(a, b)
        files.forEach { assertFalse(it.exists()) }
        files.first().writeText("B")
        library.switch(b, a)
        files.forEach { assertEquals("A", it.readText()) }
        assertEquals("B", root.resolve("$b/db").readText())
    }

    @Test fun failedRestoreNeverOverwritesAndResumes() {
        val root = folder.newFolder("accounts")
        val db = folder.newFile("db").apply { writeText("keep") }
        val incoming = root.resolve(b).apply { mkdir() }.resolve("db").apply { writeText("B") }
        root.resolve("restoring").writeText(b)
        val library = LibraryFiles(root, listOf(db))
        assertThrows(IllegalStateException::class.java) { library.finishRestore() }
        assertEquals("keep", db.readText())
        assertEquals("B", incoming.readText())
        db.renameTo(folder.root.resolve("saved"))
        library.finishRestore()
        assertEquals("B", db.readText())
        assertEquals(b, root.resolve("owner").readText())
    }
}
