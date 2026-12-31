package com.dox.ntemodmanager.shell

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal const val GROUPS_FILE_NAME = "mod_groups.json"
internal const val NOTES_FILE_NAME = "mod_notes.json"

/** 分组映射与备注等元数据放在 NTE mod 目录，卸载重装后仍然保留。 */
internal object ModMetaFiles {
    private val dir: File get() = File(ModRepository.DISABLED_DIR)

    fun read(name: String): String? = runCatching {
        val file = File(dir, name)
        if (file.isFile) file.readText(Charsets.UTF_8) else null
    }.getOrNull()

    fun write(name: String, text: String): Boolean = runCatching {
        val directory = dir
        if (!directory.isDirectory && !directory.mkdirs()) return@runCatching false
        val target = File(directory, name)
        val temp = File.createTempFile("nte-meta-", ".tmp", directory)
        try {
            temp.writeText(text, Charsets.UTF_8)
            try {
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            temp.delete()
        }
        true
    }.getOrDefault(false)
}
