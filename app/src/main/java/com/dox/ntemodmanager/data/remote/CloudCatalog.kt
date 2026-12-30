package com.dox.ntemodmanager.data.remote

import org.json.JSONArray
import org.json.JSONObject

/** 云端模组条目（来自 NTE-mods 仓库根目录的 mods.json）。 */
data class CloudMod(
    val id: String,
    val name: String,
    val file: String,
    val versionText: String,
    val size: Long,
    val sha256: String,
    val desc: String,
    val author: String,
    val date: String,
    val url: String,
)

internal fun isSafeZipLeaf(file: String): Boolean {
    if (file.isBlank() || file == "." || file == "..") return false
    if (file.endsWith(".zip", ignoreCase = true).not()) return false
    if (file.contains('/') || file.contains('\\') || file.any { it.isISOControl() }) return false
    return file.toByteArray().size <= 255
}

/**
 * 解析云端目录 JSON。支持 {"mods":[...]} 或直接 [...] 两种根格式；
 * 整体不是合法 JSON 时返回 null（让上层换下一个线路），单条字段不合法只跳过该条。
 */
internal fun parseCloudCatalog(text: String, repo: String, tag: String): List<CloudMod>? {
    val trimmed = text.trim()
    val arr: JSONArray = when {
        trimmed.startsWith("[") -> JSONArray(trimmed)
        trimmed.startsWith("{") -> JSONObject(trimmed).optJSONArray("mods") ?: return null
        else -> return null
    }
    val result = ArrayList<CloudMod>(minOf(arr.length(), 500))
    val seenIds = mutableSetOf<String>()
    val limit = minOf(arr.length(), 500)
    for (i in 0 until limit) {
        val obj = arr.optJSONObject(i) ?: continue
        val file = obj.optString("file", "").trim()
        if (!isSafeZipLeaf(file)) continue
        var id = obj.optString("id", "").trim().ifBlank { file.dropLast(4) }
        if (id in seenIds) {
            id = "$id-$i"
        }
        seenIds.add(id)
        val name = obj.optString("name", "").trim().ifBlank { file.dropLast(4) }
        val size = obj.optLong("size", 0L).let { if (it < 0) 0L else it }
        val rawSha = obj.optString("sha256", "").trim().lowercase()
        // 手动在网页编辑时如果哈希少写了位数，忽略该哈希而不是让下载永远校验失败
        val sha = if (Regex("^[0-9a-f]{64}$").matches(rawSha)) rawSha else ""
        val explicitUrl = obj.optString("url", "").trim()
        val url = if (explicitUrl.startsWith("https://")) explicitUrl
            else CloudDownload.canonicalZipUrl(repo, tag, file)
        result.add(
            CloudMod(
                id = id,
                name = name,
                file = file,
                versionText = obj.optString("versionText", "").trim(),
                size = size,
                sha256 = sha,
                desc = obj.optString("desc", "").trim(),
                author = obj.optString("author", "").trim(),
                date = obj.optString("date", "").trim(),
                url = url,
            )
        )
    }
    return result
}
