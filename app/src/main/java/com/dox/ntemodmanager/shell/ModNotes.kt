package com.dox.ntemodmanager.shell

import android.content.Context
import com.dox.ntemodmanager.templateApp
import org.json.JSONObject

/** 模组备注保存在 NTE mod/mod_notes.json，卸载重装不会丢失。 */
object ModNotes {
    private val legacy by lazy {
        templateApp.getSharedPreferences("mod_notes", Context.MODE_PRIVATE)
    }
    private val notes = linkedMapOf<String, String>()
    private var loaded = false

    @Synchronized
    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val text = ModMetaFiles.read(NOTES_FILE_NAME)
        if (text != null) {
            runCatching {
                val json = JSONObject(text)
                for (key in json.keys()) {
                    if (key.isNotBlank()) notes[key] = json.optString(key)
                }
            }
            return
        }
        // 首次升级：把旧版存在私有目录的备注迁移到 NTE mod。
        for ((key, value) in legacy.all) {
            if (value is String && key.isNotBlank()) notes[key] = value
        }
        if (notes.isNotEmpty() && writeLocked()) {
            legacy.edit().clear().commit()
        }
    }

    @Synchronized
    fun noteOf(name: String): String {
        ensureLoaded()
        return notes[name].orEmpty()
    }

    @Synchronized
    fun contains(name: String): Boolean {
        ensureLoaded()
        return name in notes
    }

    @Synchronized
    fun set(name: String, note: String) {
        ensureLoaded()
        notes[name] = note
        writeLocked()
    }

    private fun writeLocked(): Boolean {
        val json = JSONObject()
        for ((key, value) in notes) json.put(key, value)
        return ModMetaFiles.write(NOTES_FILE_NAME, json.toString())
    }
}
