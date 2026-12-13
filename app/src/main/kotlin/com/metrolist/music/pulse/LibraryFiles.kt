package com.metrolist.music.pulse

import java.io.File

/** Only called before Room opens. A restart can resume either half of a switch. */
internal class LibraryFiles(private val root: File, private val active: List<File>) {
    private val owner = File(root, "owner")
    private val parking = File(root, "parking")
    private val restoring = File(root, "restoring")

    fun replaceOwner(key: String) = write(owner, key)

    fun switch(from: String, to: String) {
        validate(from)
        validate(to)
        write(parking, "$from:$to")
        finishRestore()
    }

    private fun validate(key: String) = require(key.matches(Regex("[a-f0-9]{24}")))

    fun finishRestore() {
        if (parking.exists()) {
            val (from, to) = parking.readText().split(':')
            validate(from)
            validate(to)
            val parked = File(root, from)
            check(parked.isDirectory || parked.mkdirs())
            active.forEach { move(it, File(parked, it.name)) }
            write(restoring, to)
            check(parking.delete())
        }
        if (!restoring.exists()) return
        val key = restoring.readText()
        validate(key)
        val incoming = File(root, key)
        active.forEach { move(File(incoming, it.name), it) }
        replaceOwner(key)
        check(restoring.delete())
        incoming.delete()
    }

    private fun write(target: File, value: String) {
        val temp = File(root, "${target.name}.tmp")
        temp.writeText(value)
        check(temp.renameTo(target))
    }

    private fun move(source: File, target: File) {
        if (!source.exists()) return
        check(!target.exists() && source.renameTo(target)) { "Cannot move ${source.name} safely" }
    }
}
