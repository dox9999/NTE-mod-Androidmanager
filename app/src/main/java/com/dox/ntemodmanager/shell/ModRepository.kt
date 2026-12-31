package com.dox.ntemodmanager.shell

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.dox.ntemodmanager.templateApp
import java.io.File
import java.io.InputStream
import java.util.zip.ZipException
import org.json.JSONArray
import org.json.JSONObject

/** 分组映射保存在 NTE mod/mod_groups.json，首次从旧的私有记录迁移。 */
private object FileGroups : GroupStore {
    private val legacy by lazy { templateApp.getSharedPreferences("mod_groups", Context.MODE_PRIVATE) }

    override fun load(): Groups {
        ModMetaFiles.read(GROUPS_FILE_NAME)?.let { return parseGroups(it) }
        val old = loadLegacy()
        if (old.isNotEmpty() && save(old)) {
            legacy.edit().clear().commit()
        }
        return old
    }

    // 在 IO 线程同步提交：写入失败时上层还可以恢复原文件。
    override fun save(groups: Groups): Boolean {
        val array = JSONArray()
        groups.entries
            .sortedWith(compareBy({ it.key.name }, { it.key.enabled }))
            .forEach { (group, members) ->
                array.put(
                    JSONObject()
                        .put("name", group.name)
                        .put("enabled", group.enabled)
                        .put("members", JSONArray(members.sorted()))
                )
            }
        return ModMetaFiles.write(GROUPS_FILE_NAME, JSONObject().put("groups", array).toString())
    }

    private fun parseGroups(text: String): Groups = runCatching {
        val array = JSONObject(text).optJSONArray("groups") ?: JSONArray()
        buildMap {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val name = item.optString("name")
                if (!validLeaf(name)) continue
                val raw = item.optJSONArray("members") ?: continue
                val members = buildSet {
                    for (j in 0 until raw.length()) {
                        val member = raw.optString(j)
                        if (validLeaf(member)) add(member)
                    }
                }
                put(ModGroup(name, item.optBoolean("enabled", false)), members)
            }
        }
    }.getOrDefault(emptyMap())

    private fun loadLegacy(): Groups = buildMap {
        for ((key, value) in legacy.all) {
            if (value !is Set<*> || !(key.startsWith("on:") || key.startsWith("off:"))) continue
            val name = key.substringAfter(':')
            if (!validLeaf(name)) continue
            put(ModGroup(name, key.startsWith("on:")), value.filterIsInstance<String>().toSet())
        }
    }
}

private object GameFiles : ActiveFiles {
    private const val DIR = ModRepository.MODS_DIR
    private fun path(file: String): String {
        require(validLeaf(file))
        return "$DIR/$file"
    }

    override fun sizes(): Map<String, Long> {
        val command = """
            mkdir -p ${shellQuote(DIR)} && cd ${shellQuote(DIR)} || exit 1
            for f in * .[!.]* ..?*; do
                [ -f "${'$'}f" ] && [ ! -L "${'$'}f" ] || continue
                stat -c '%s %n' "./${'$'}f" || exit 1
            done
            exit 0
        """.trimIndent()
        val result = ShellExecutor.exec(command)
        check(result.ok) { "Cannot list game files" }
        return buildMap {
            result.output.lineSequence().forEach { line ->
                val size = line.substringBefore(' ').toLongOrNull() ?: return@forEach
                val name = line.substringAfter(" ./", "")
                if (validLeaf(name)) put(name, size)
            }
        }
    }

    override fun read(file: String) = ShellExecutor.openRead(path(file))
    override fun write(file: String, input: InputStream) = ShellExecutor.writeFile(path(file), input)
    override fun move(from: String, to: String): Boolean {
        val dest = shellQuote(path(to))
        return ShellExecutor.exec("[ ! -e $dest ] && [ ! -L $dest ] && mv ${shellQuote(path(from))} $dest").ok
    }
    override fun remove(file: String) = ShellExecutor.exec("rm -f ${shellQuote(path(file))}").ok
}

object ModRepository {
    const val MODS_DIR =
        "/storage/emulated/0/Android/data/com.hottagames.yh.laohu/files/HT/Content/PatchPaks/~mods"
    const val DISABLED_DIR = "/storage/emulated/0/NTE mod"
    private val library = ModLibrary(GameFiles, File(DISABLED_DIR), FileGroups)

    fun listEnabled() = runCatching { library.listEnabled() }.getOrDefault(emptyList())
    fun listDisabled() = runCatching { library.listDisabled() }.getOrDefault(emptyList())
    fun listEnabledInfo() = runCatching { library.listEnabledInfo() }.getOrDefault(emptyList())
    fun listDisabledInfo() = runCatching { library.listDisabledInfo() }.getOrDefault(emptyList())
    fun disable(name: String) = runCatching { library.disable(name) }.getOrDefault(false)
    fun enable(name: String) = runCatching { library.enable(name) }.getOrDefault(false)
    fun delete(name: String, enabled: Boolean) = runCatching { library.delete(name, enabled) }.getOrDefault(false)
    fun batch(names: List<String>, enabled: Boolean, delete: Boolean, progress: (Int) -> Unit) =
        library.batch(names, enabled, delete, progress)

    data class ImportResult(val name: String? = null, val failed: Boolean = false, val broken: Boolean = false)

    private fun displayName(uri: Uri): String? {
        val column = OpenableColumns.DISPLAY_NAME
        val display = runCatching {
            templateApp.contentResolver.query(uri, arrayOf(column), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(cursor.getColumnIndexOrThrow(column)) else null
            }
        }.getOrNull()
        return archiveName(display) ?: archiveName(uri.lastPathSegment?.takeIf { it.endsWith(".zip", true) })
    }

    fun importZip(uri: Uri): ImportResult = runCatching {
        val name = displayName(uri)
        val cache = File.createTempFile("mod_import_", ".zip", templateApp.cacheDir)
        try {
            requireNotNull(templateApp.contentResolver.openInputStream(uri)).use { input ->
                cache.outputStream().use { output -> input.copyTo(output) }
            }
            ImportResult(name = library.install(cache, name))
        } finally {
            cache.delete()
        }
    }.getOrElse { ImportResult(failed = true, broken = it is ZipException) }

    /** 云端下载完成并已校验过的本地 zip：直接安装到游戏目录并启用，名称取云端显示名。 */
    fun installDownloadedZip(file: File, name: String?): ImportResult = runCatching {
        ImportResult(name = library.install(file, archiveName(name) ?: file.nameWithoutExtension))
    }.getOrElse { ImportResult(failed = true, broken = it is ZipException) }

    /** 云端下载完成并已校验过的本地 zip：只保存到未启用目录，不自动启用。 */
    fun storeDownloadedZip(file: File, name: String?): String? =
        runCatching { library.storeArchive(file, archiveName(name)) }.getOrNull()
}
