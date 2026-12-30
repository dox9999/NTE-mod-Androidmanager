package com.dox.ntemodmanager.ui.viewmodel

import android.os.Environment
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dox.ntemodmanager.data.remote.CloudDownload
import com.dox.ntemodmanager.data.remote.CloudMod
import com.dox.ntemodmanager.data.remote.CloudMods
import com.dox.ntemodmanager.shell.ModRepository
import com.dox.ntemodmanager.shell.ShellExecutor
import com.dox.ntemodmanager.templateApp
import com.dox.ntemodmanager.ui.util.AppToast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class CloudUiState(
    val mods: List<CloudMod> = emptyList(),
    val loading: Boolean = false,
    val pullRefreshing: Boolean = false,
    val loadedOnce: Boolean = false,
    val error: String? = null,
    /** 正在下载/安装的模组 id；非空时其他条目按钮禁用，避免并发写游戏目录。 */
    val activeModId: String? = null,
    val progress: Float = 0f,
    val statusText: String = "",
    /** id -> 上次成功下载时记录的 versionKey，用于「已下载 / 有更新」角标。 */
    val downloadedKeys: Map<String, String> = emptyMap(),
)

class CloudViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(CloudUiState())
    val uiState: StateFlow<CloudUiState> = _uiState.asStateFlow()

    private var refreshJob: Job? = null
    private var downloadJob: Job? = null

    init {
        val cached = CloudMods.cachedCatalog()
        if (cached.isNotEmpty()) {
            _uiState.value = _uiState.value.copy(
                mods = cached,
                downloadedKeys = CloudMods.downloadedShaMap(cached),
            )
        }
    }

    fun refresh(pull: Boolean = false) {
        refreshJob?.cancel()
        _uiState.update {
            it.copy(
                loading = it.mods.isEmpty() && !pull,
                pullRefreshing = pull,
                error = if (pull) null else it.error,
            )
        }
        refreshJob = viewModelScope.launch {
            val list = CloudMods.refreshCatalog()
            if (list != null) {
                _uiState.update {
                    it.copy(
                        mods = list,
                        loading = false,
                        pullRefreshing = false,
                        loadedOnce = true,
                        error = null,
                        downloadedKeys = CloudMods.downloadedShaMap(list),
                    )
                }
            } else {
                val hasCache = _uiState.value.mods.isNotEmpty()
                _uiState.update {
                    it.copy(
                        loading = false,
                        pullRefreshing = false,
                        loadedOnce = true,
                        error = if (hasCache) it.error else "获取云端列表失败，请检查网络后点击重试",
                    )
                }
                if (hasCache || pull) {
                    AppToast.show(if (hasCache) "刷新失败，当前显示已缓存的列表" else "获取云端列表失败，请检查网络")
                }
            }
        }
    }

    fun download(item: CloudMod, enableInGame: Boolean) {
        val state = _uiState.value
        if (state.activeModId != null) {
            AppToast.show("已有模组正在下载，请稍候")
            return
        }
        downloadJob?.cancel()

        downloadJob = viewModelScope.launch {
            // 先检查写入目标所需的权限，避免用户白下载几百 MB 才提示没权限
            if (enableInGame) {
                val authorized = withContext(Dispatchers.IO) {
                    ShellExecutor.hasRoot() || ShellExecutor.shizukuGranted()
                }
                if (!authorized) {
                    AppToast.show("请先授予 Root 或 Shizuku 权限（也可选「存到未启用」）")
                    return@launch
                }
            } else if (!Environment.isExternalStorageManager()) {
                AppToast.show("请先授予「所有文件访问」存储权限")
                return@launch
            }

            val destDir = File(templateApp.cacheDir, "cloud_mods")
            var downloaded: File? = null
            try {
                _uiState.update {
                    it.copy(activeModId = item.id, progress = 0f, statusText = "正在连接下载源…")
                }
                downloaded = withContext(Dispatchers.IO) {
                    CloudDownload.downloadZip(
                        baseClient = templateApp.okhttpClient,
                        item = CloudMods.specOf(item),
                        canonicalUrl = CloudMods.canonicalUrlOf(item),
                        destDir = destDir,
                        onStatus = { s ->
                            if (s != "下载中") {
                                _uiState.update { st -> st.copy(statusText = s) }
                            }
                        },
                        onProgress = { read, total ->
                            if (total > 0) {
                                val p = (read.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                                _uiState.update { st ->
                                    st.copy(progress = p, statusText = "下载中 ${(p * 100).toInt()}%")
                                }
                            } else {
                                _uiState.update { st ->
                                    st.copy(progress = -1f, statusText = "下载中 ${read / 1024} KB")
                                }
                            }
                        },
                    )
                }

                val file = downloaded
                if (file == null) {
                    AppToast.show("下载失败，各下载线路均未成功，请检查网络后重试")
                    return@launch
                }

                if (enableInGame) {
                    _uiState.update { it.copy(statusText = "正在安装并启用…", progress = 1f) }
                    val result = withContext(Dispatchers.IO) {
                        ModRepository.installDownloadedZip(file, item.name)
                    }
                    if (result.name != null) {
                        CloudMods.markDownloaded(item)
                        ModListRefresh.notifyChanged()
                        AppToast.show("已下载并启用「${result.name}」")
                    } else {
                        AppToast.show(
                            when {
                                result.broken -> "压缩包已损坏，无法启用"
                                result.failed -> "写入游戏目录失败，请检查 Root/Shizuku 权限"
                                else -> "压缩包内没有可用的模组文件"
                            }
                        )
                    }
                } else {
                    _uiState.update { it.copy(statusText = "正在保存到未启用…", progress = 1f) }
                    val storedName = withContext(Dispatchers.IO) {
                        ModRepository.storeDownloadedZip(file, item.name)
                    }
                    if (storedName != null) {
                        CloudMods.markDownloaded(item)
                        ModListRefresh.notifyChanged()
                        AppToast.show("已下载到未启用「$storedName」")
                    } else {
                        AppToast.show("保存到未启用失败，请检查存储权限")
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                AppToast.show("处理异常，请稍后重试")
            } finally {
                downloaded?.delete()
                _uiState.update {
                    it.copy(
                        activeModId = null,
                        progress = 0f,
                        statusText = "",
                        downloadedKeys = CloudMods.downloadedShaMap(it.mods),
                    )
                }
            }
        }
    }
}
