package com.dox.ntemodmanager.shell

import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModGroupTest {
    @get:Rule val tmp = TemporaryFolder()
    private val active by lazy { tmp.newFolder("active") }
    private var groups: Groups = emptyMap()
    private var reject = false
    private val store = object : GroupStore {
        override fun load() = groups
        override fun save(groups: Groups): Boolean {
            if (reject) return false
            this@ModGroupTest.groups = groups.toMap()
            return true
        }
    }
    private val files = object : ActiveFiles {
        override fun sizes() = active.listFiles()!!.associate { it.name to it.length() }
        override fun read(file: String) = active.resolve(file).inputStream()
        override fun write(file: String, input: InputStream): Boolean {
            active.resolve(file).outputStream().use { input.copyTo(it) }
            return true
        }
        override fun move(from: String, to: String) = active.resolve(from).renameTo(active.resolve(to))
        override fun remove(file: String) = active.resolve(file).delete()
    }
    private val lib by lazy { ModLibrary(files, tmp.newFolder("off"), store) }
    private fun pack(vararg names: String) = tmp.newFile().also { out ->
        ZipOutputStream(out.outputStream()).use { z ->
            for (name in names) {
                z.putNextEntry(ZipEntry(name))
                z.write(name.toByteArray())
                z.closeEntry()
            }
        }
    }

    @Test fun roundTrip() {
        val sample = System.getenv("NTE_TEST_ZIP")?.let { File(it) }
        val zip = sample ?: pack("a/one.pak", "b/two.ucas", "readme.txt")
        val label = archiveName(sample?.name ?: "双形态.ZIP")!!
        val expected = if (sample != null) 245401763L else 19L
        check(lib.install(zip, label) == label)
        check(lib.listEnabled() == listOf(label to expected))
        val members = files.sizes().keys
        check(members.size == if (sample != null) 6 else 2)
        check(groups == mapOf(ModGroup(label, true) to members))
        check(lib.disable(label) && files.sizes().isEmpty())
        check(groups == mapOf(ModGroup(label, false) to members))
        check(lib.listDisabled().single().first == label)
        active.resolve(members.first()).writeText("manual")
        check(lib.listEnabled().single().first == members.first().substringBeforeLast('.'))
        check(lib.enable(label) && lib.listDisabled().isEmpty())
        check(lib.listEnabled() == listOf(label to expected))
        ZipFile(zip).use { z ->
            for (entry in z.entries().asSequence()) {
                val file = entry.name.substringAfterLast('/')
                if (file !in members) continue
                z.getInputStream(entry).use { original -> files.read(file).use { restored ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        val count = original.read(buffer)
                        if (count < 0) break
                        check(restored.readNBytes(count).contentEquals(buffer.copyOf(count)))
                    }
                    check(restored.read() == -1)
                } }
            }
        }
        println("$label: ${members.size} files, $expected bytes, roundtrip verified")
        check(lib.delete(label, true) && groups.isEmpty() && files.sizes().isEmpty())
    }

    @Test fun ownershipAndRollback() {
        lib.install(pack("a.pak", "b.ucas"), "A")
        lib.install(pack("a.pak", "sub/c.UTOC", "info.txt"), "B")
        check(groups[ModGroup("A", true)] == setOf("b.ucas"))
        check(lib.delete("A", true) && files.sizes().keys == setOf("a.pak", "c.UTOC"))
        val before = files.sizes()
        reject = true
        check(runCatching { lib.install(pack("new.pak"), "B") }.isFailure)
        check(files.sizes() == before)
        reject = false
        check(lib.disable("B"))
        reject = true
        check(runCatching { lib.install(pack("new.pak"), "B") }.isFailure)
        check(lib.listDisabled().size == 1 && files.sizes().isEmpty())
        reject = false
        lib.install(pack("new.pak"), "B")
        check(lib.listDisabled().isEmpty() && files.sizes().keys == setOf("new.pak"))
        check(lib.disable("B") && lib.delete("B", false) && groups.isEmpty())
    }

    @Test fun batchRoundTripAndDelete() {
        lib.install(pack("a.pak", "a.utoc"), "A")
        lib.install(pack("b.pak"), "B")
        lib.install(pack("untouched.pak"), "C")
        val progress = mutableListOf<Int>()
        check(lib.batch(listOf("A", "missing", "B", "B"), true, false) { progress.add(it) } == setOf("missing"))
        check(progress == listOf(1, 2, 3))
        check(files.sizes().keys == setOf("untouched.pak"))
        val both = listOf("A", "B")
        check(lib.batch(both, false, false) {}.isEmpty())
        check(files.sizes().keys == setOf("a.pak", "a.utoc", "b.pak", "untouched.pak"))
        check(lib.batch(listOf("A"), true, false) {}.isEmpty())
        check(lib.batch(listOf("A"), false, true) {}.isEmpty())
        check(lib.batch(listOf("B"), true, true) {}.isEmpty())
        check(lib.listDisabled().isEmpty() && files.sizes().keys == setOf("untouched.pak"))
    }

    @Test fun batchSkipsConflictsAndBrokenZip() {
        lib.install(pack("a.pak"), "A")
        check(lib.disable("A"))
        active.resolve("a.pak").writeText("keep")
        tmp.root.resolve("off/bad.zip").writeText("broken")
        lib.install(pack("b.pak"), "B")
        check(lib.disable("B"))
        check(lib.batch(listOf("bad", "A", "B"), false, false) {} == setOf("bad", "A"))
        check(active.resolve("a.pak").readText() == "keep" && active.resolve("b.pak").exists())
        check(lib.listDisabled().map { it.first }.toSet() == setOf("bad", "A"))
    }

    @Test fun legacyAndDuplicates() {
        active.resolve("old one.pak").writeText("ab")
        active.resolve("old one.utoc").writeText("x")
        check(lib.listEnabled() == listOf("old one" to 3L))
        check(runCatching { lib.install(pack("a/x.pak", "b/x.pak"), "dup") }.isFailure)
        check(lib.install(pack("info.txt"), "empty") == null)
        check(lib.disable("old one") && lib.enable("old one"))
        check(lib.listEnabled() == listOf("old one" to 3L))
    }
}
