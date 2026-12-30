package com.dox.ntemodmanager.shell

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** 所有路径参数都是单个文件名，目录由实现固定。 */
internal interface ActiveFiles {
    fun sizes(): Map<String, Long>
    fun read(file: String): InputStream?
    fun write(file: String, input: InputStream): Boolean
    fun move(from: String, to: String): Boolean
    fun remove(file: String): Boolean
}

internal data class ModGroup(val name: String, val enabled: Boolean)
internal typealias Groups = Map<ModGroup, Set<String>>

/** 列表展示信息：分组名、总大小、组内原始文件主名。 */
data class ModListing(val name: String, val size: Long, val originals: List<String>)

internal interface GroupStore {
    fun load(): Groups
    fun save(groups: Groups): Boolean
}

internal fun validLeaf(s: String) = s.isNotBlank() && s != "." && s != ".." &&
    s.none { it == '/' || it == '\\' || it.isISOControl() } && s.toByteArray().size <= 255

private val modExtensions = setOf("pak", "utoc", "ucas")
private fun isMod(file: String) = validLeaf(file) && file.lastIndexOf('.') > 0 &&
    file.substringAfterLast('.').lowercase() in modExtensions

internal fun archiveName(displayName: String?): String? {
    val file = displayName?.substringAfterLast('/')?.substringAfterLast('\\')?.trim() ?: return null
    val name = if (file.endsWith(".zip", true)) file.dropLast(4).trim() else file
    return name.takeIf { validLeaf(it) && validLeaf("$it.zip") }
}

/** 同一个实例串行操作文件与分组。没有映射的旧文件继续按原来的主文件名聚合。 */
internal class ModLibrary(
    private val files: ActiveFiles,
    private val disabled: File,
    private val store: GroupStore,
) {
    private fun activeGroups(sizes: Map<String, Long>, saved: Groups): Map<String, Set<String>> {
        val result = linkedMapOf<String, Set<String>>()
        val remaining = sizes.keys.filterTo(linkedSetOf(), ::isMod)
        for ((group, members) in saved) {
            if (!group.enabled) continue
            val present = members.filterTo(linkedSetOf()) { remaining.remove(it) }
            if (present.isNotEmpty()) result[group.name] = present
        }
        for ((base, members) in remaining.groupBy { it.substringBeforeLast('.') }) {
            // 散文件与别的压缩包恰好同名时，不能把两者一起删除。
            var name = base
            var n = 1
            while (name in result) name = "$base (${++n})"
            result[name] = members.toSet()
        }
        return result
    }

    private fun originalsOf(members: Set<String>) = members
        .map { it.substringBeforeLast('.') }
        .filter { it.isNotBlank() }
        .distinct()
        .sorted()

    @Synchronized fun listEnabledInfo(): List<ModListing> {
        val sizes = files.sizes()
        return activeGroups(sizes, store.load()).map { (name, members) ->
            ModListing(name, members.sumOf { sizes.getValue(it) }, originalsOf(members))
        }
    }

    @Synchronized fun listEnabled(): List<Pair<String, Long>> =
        listEnabledInfo().map { it.name to it.size }

    private fun archives() = disabled.listFiles().orEmpty().filter {
        it.isFile && it.name.endsWith(".zip", true) && validLeaf(it.nameWithoutExtension)
    }

    @Synchronized fun listDisabled() = listDisabledInfo().map { it.name to it.size }

    @Synchronized fun listDisabledInfo(): List<ModListing> {
        val saved = store.load()
        return archives().map { archive ->
            val name = archive.nameWithoutExtension
            val known = saved[ModGroup(name, false)]
            val members = if (known != null) known else runCatching {
                ZipFile(archive).use { entries(it).keys }
            }.getOrDefault(emptySet())
            ModListing(name, archive.length(), originalsOf(members))
        }
    }

    private fun archive(name: String) = archives().firstOrNull { it.nameWithoutExtension == name }

    // 固定本次操作的成员，防止前一项改变散文件分组名后误删其他组。
    @Synchronized fun batch(names: List<String>, enabled: Boolean, delete: Boolean,
                            progress: (Int) -> Unit): Set<String> {
        val targets = names.distinct()
        val initial = if (enabled) activeGroups(files.sizes(), store.load()) else emptyMap()
        val failed = linkedSetOf<String>()
        targets.forEachIndexed { index, name ->
            progress(index + 1)
            val ok = try {
                when {
                    enabled && (name !in initial || initial[name] != activeGroups(files.sizes(), store.load())[name]) -> false
                    delete -> delete(name, enabled)
                    enabled -> disable(name)
                    else -> {
                        // 批量启用不能覆盖现有文件或本批刚启用的模组。
                        val source = archive(name)
                        val active = files.sizes().keys.mapTo(hashSetOf()) { it.lowercase() }
                        source != null && ZipFile(source).use { zip ->
                            entries(zip).keys.none { it.lowercase() in active }
                        } && enable(name)
                    }
                }
            } catch (_: Exception) { false }
            if (!ok) {
                // 再核对一次真实状态：操作已生效但清理阶段抛异常时，不能误报失败。
                val done = runCatching {
                    when {
                        delete && enabled -> name !in activeGroups(files.sizes(), store.load())
                        delete -> archive(name) == null
                        enabled -> name !in activeGroups(files.sizes(), store.load()) && archive(name) != null
                        else -> {
                            val active = activeGroups(files.sizes(), store.load())
                            active.keys.any { it == name || it.startsWith("$name (") } && archive(name) == null
                        }
                    }
                }.getOrDefault(false)
                if (!done) failed.add(name)
            }
        }
        return failed
    }

    @Synchronized fun disable(name: String): Boolean {
        if (!validLeaf(name) || !validLeaf("$name.zip") || archive(name) != null) return false
        val saved = store.load()
        val sizes = files.sizes()
        val members = activeGroups(sizes, saved)[name] ?: return false
        if (!disabled.isDirectory && !disabled.mkdirs()) return false
        val target = File(disabled, "$name.zip")
        val temp = File.createTempFile("nte-", ".tmp", disabled)
        try {
            ZipOutputStream(temp.outputStream().buffered()).use { zip ->
                zip.setLevel(Deflater.NO_COMPRESSION)
                for (file in members) {
                    zip.putNextEntry(ZipEntry(file))
                    val count = files.read(file)?.use { it.copyTo(zip) }
                    if (count != sizes.getValue(file)) return false
                    zip.closeEntry()
                }
            }
            if (target.exists() || !temp.renameTo(target)) return false
            val next = saved - ModGroup(name, true) + (ModGroup(name, false) to members)
            if (!replace(emptyMap(), members, next, saved)) {
                // 如果恢复原文件也失败，至少保留已打包的完整副本。
                if (files.sizes().keys.containsAll(members)) target.delete()
                return false
            }
            return true
        } finally {
            temp.delete()
        }
    }

    @Synchronized fun delete(name: String, enabled: Boolean): Boolean {
        if (!validLeaf(name)) return false
        val saved = store.load()
        val next = saved - ModGroup(name, enabled)
        if (!enabled) {
            val source = archive(name) ?: return false
            if (store.save(next) && source.delete()) return true
            store.save(saved)
            return false
        }
        val members = activeGroups(files.sizes(), saved)[name] ?: return false
        return replace(emptyMap(), members, next, saved)
    }

    @Synchronized fun enable(name: String): Boolean {
        val source = archive(name) ?: return false
        val installed = runCatching { install(source, name, enabling = true) != null }.getOrDefault(false)
        if (installed) return true
        // 兜底核对真实结果：已提交启用且旧压缩包已移除时，不能把已生效的操作报成失败。
        val active = runCatching { activeGroups(files.sizes(), store.load()) }.getOrNull() ?: return false
        return active.keys.any { it == name || it.startsWith("$name (") } && archive(name) == null
    }

    /**
     * 把已下载校验过的压缩包保存到停用目录作为未启用模组，不写入游戏目录。
     * 命名同时避开现有压缩包和已启用分组，防止之后「停用已启用同名模组」时因压缩包重名失败。
     */
    @Synchronized fun storeArchive(source: File, preferred: String?): String? {
        if (!source.isFile) return null
        val members = runCatching { ZipFile(source).use { entries(it).keys.toSet() } }.getOrNull()
            ?: return null
        if (members.isEmpty()) return null
        val saved = store.load()
        val activeNames = activeGroups(files.sizes(), saved).keys
        val archiveNames = archives().mapTo(mutableSetOf()) { it.nameWithoutExtension }
        val base = preferred?.takeIf { validLeaf(it) } ?: members.first().substringBeforeLast('.')
        var name = base
        var n = 1
        while (name in archiveNames || name in activeNames || !validLeaf("$name.zip")) {
            name = "$base (${++n})"
        }
        if (!disabled.isDirectory && !disabled.mkdirs()) return null
        val target = File(disabled, "$name.zip")
        val temp = File.createTempFile("nte-store-", ".tmp", disabled)
        try {
            source.inputStream().use { input ->
                temp.outputStream().buffered().use { output -> input.copyTo(output) }
            }
            if (temp.length() != source.length() || target.exists()) return null
            if (!temp.renameTo(target)) return null
            val next = saved + (ModGroup(name, false) to members)
            if (!store.save(next)) {
                target.delete()
                store.save(saved)
                return null
            }
            return name
        } finally {
            temp.delete()
        }
    }

    private fun entries(zip: ZipFile): Map<String, ZipEntry> {
        val result = linkedMapOf<String, ZipEntry>()
        val names = mutableSetOf<String>()
        for (entry in zip.entries().asSequence()) {
            if (entry.isDirectory) continue
            val file = entry.name.substringAfterLast('/').substringAfterLast('\\')
            if (file.substringAfterLast('.', "").lowercase() !in modExtensions) continue
            if (!isMod(file)) throw IOException("Invalid mod filename")
            // 游戏目录是扁平的，两个子目录的同名文件不能互相静默覆盖。
            if (!names.add(file.lowercase())) throw IOException("Duplicate mod filename")
            result[file] = entry
        }
        return result
    }

    /**
     * 一个 ZIP 只返回一个名称。空包返回 null；写入失败不能报告为导入成功。
     *
     * 顺序必须是：先读完并关闭源 zip，再把暂存文件切到游戏目录，最后删除源压缩包。
     * 不能在 ZipFile 还没关闭时就删除源压缩包——在 Android 存储（FUSE）上这会
     * 导致提交完成后抛出异常，出现「文件已启用成功，却提示操作失败」。
     */
    @Synchronized fun install(source: File, preferred: String?, enabling: Boolean = false): String? {
        val staged = linkedMapOf<String, String>()
        val parsedEntries: Map<String, ZipEntry> = try {
            ZipFile(source).use { zip ->
                val found = entries(zip)
                if (found.isNotEmpty()) {
                    for ((file, entry) in found) {
                        val temp = tempName()
                        staged[file] = temp
                        CheckedInputStream(zip.getInputStream(entry), CRC32()).use { input ->
                            if (!files.write(temp, input) || input.checksum.value != entry.crc) {
                                throw IOException("Incomplete mod write")
                            }
                        }
                    }
                }
                found
            }
        } catch (t: Throwable) {
            staged.values.forEach { runCatching { files.remove(it) } }
            throw t
        }
        if (parsedEntries.isEmpty()) return null

        var committed = false
        try {
            val members = parsedEntries.keys.toSet()
            val saved = store.load()
            val sizes = files.sizes()
            val current = activeGroups(sizes, saved)
            val base = preferred ?: members.first().substringBeforeLast('.')
            val existing = archives()
            val superseded = existing.filter { old ->
                val label = old.nameWithoutExtension
                if (enabling) return@filter old == source
                val known = saved[ModGroup(label, false)]
                if (label != base && known?.let { members.containsAll(it) } != true &&
                    members.none { it.substringBeforeLast('.') == label }) {
                    return@filter false
                }
                // 同名的已登记模组直接更新。其它旧包只有全部成员被接管时才清理。
                runCatching {
                    ZipFile(old).use { other ->
                        val oldFiles = entries(other)
                        val updating = label == base && known == oldFiles.keys
                        oldFiles.isNotEmpty() && (updating || members.containsAll(oldFiles.keys)) &&
                            other.entries().asSequence().all { it.isDirectory || isMod(it.name.substringAfterLast('/')) }
                    }
                }.getOrDefault(false)
            }
            val reserved = (existing - superseded.toSet()).map { it.nameWithoutExtension }.toSet()
            var name = base
            var suffix = 1
            // 只替换同名的已登记组，不把恰好同名的手动散文件当作旧版删除。
            while (name in reserved || (current[name]?.none { it in members } == true &&
                    (name != base || ModGroup(name, true) !in saved || enabling))) {
                name = "$base (${++suffix})"
            }
            if (!validLeaf(name) || !validLeaf("$name.zip")) throw IOException("Invalid archive name")
            val next = saved.toMutableMap()
            for ((group, active) in saved) {
                if (!group.enabled) continue
                val left = active - members
                if (left.isEmpty()) next.remove(group) else next[group] = left
            }
            val group = ModGroup(name, true)
            val obsolete = saved[group].orEmpty().intersect(current[name].orEmpty()) - members
            next[group] = members
            for (old in superseded) next.remove(ModGroup(old.nameWithoutExtension, false))

            // 写到同一目录的独立临时文件，关闭压缩包后一次性替换，原文件名保持不变。
            val previous = members.intersect(sizes.keys) + obsolete
            if (!replace(staged, previous, next, saved)) throw IOException("Cannot commit mod")
            committed = true
            staged.clear()

            // 提交后清理旧压缩包：任何清理异常都不能把已生效的结果报成失败。
            val retained = superseded.filter { old -> !runCatching { old.delete() }.getOrDefault(false) }
            if (retained.isNotEmpty()) {
                for (old in retained) {
                    val key = ModGroup(old.nameWithoutExtension, false)
                    saved[key]?.let { next[key] = it }
                }
                runCatching { store.save(next) }
            }
            return name
        } finally {
            if (!committed) staged.values.forEach { runCatching { files.remove(it) } }
        }
    }

    private fun tempName() = ".nte-${UUID.randomUUID()}.tmp"

    /** 保留旧文件直到整组切换并且映射已存盘。失败时按相反顺序恢复。 */
    private fun replace(staged: Map<String, String>, previous: Set<String>, next: Groups, saved: Groups): Boolean {
        val backups = linkedMapOf<String, String>()
        val installed = mutableListOf<String>()
        var committed = false
        try {
            for (file in previous) {
                val backup = tempName()
                if (!files.move(file, backup)) return false
                backups[file] = backup
            }
            for ((file, temp) in staged) {
                if (!files.move(temp, file)) return false
                installed.add(file)
            }
            committed = store.save(next)
            if (!committed) store.save(saved)
            return committed
        } finally {
            if (committed) backups.values.forEach { files.remove(it) }
            else {
                installed.forEach { files.remove(it) }
                backups.forEach { (file, backup) -> files.move(backup, file) }
            }
        }
    }
}
