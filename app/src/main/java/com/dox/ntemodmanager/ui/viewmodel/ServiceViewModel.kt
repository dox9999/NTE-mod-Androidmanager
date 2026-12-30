package com.dox.ntemodmanager.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.dox.ntemodmanager.shell.ModRepository
import com.dox.ntemodmanager.shell.ModListing
import com.dox.ntemodmanager.shell.ShellExecutor
import android.content.Context
import com.dox.ntemodmanager.R
import com.dox.ntemodmanager.ui.util.AppToast
import com.dox.ntemodmanager.templateApp
import rikka.shizuku.Shizuku

/** 一条模组记录：分组名、全部成员的合计大小、用户备注。 */
data class ModEntry(
    val name: String,
    val size: Long = 0L,
    val note: String = "",
    val original: String = "",
) {
    val title: String get() = note.ifBlank { name }
}

data class ServiceUiState(
    val rootGranted: Boolean = false,
    val shizukuInstalled: Boolean = false,
    val shizukuGranted: Boolean = false,
    val loading: Boolean = false,
    val enabledMods: List<ModEntry> = emptyList(),
    val disabledMods: List<ModEntry> = emptyList(),
    val busy: Boolean = false,
    val batchProgress: String? = null,
    /** 首次检测是否已经跑过，未跑过时界面不显示「未授权」。 */
    val checked: Boolean = false,
) {
    /** 有任意一种提权就可以读写模组目录。 */
    val serviceRunning: Boolean get() = rootGranted || shizukuGranted
}

class ServiceViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(ServiceUiState())
    val uiState: StateFlow<ServiceUiState> = _uiState.asStateFlow()

    private var refreshJob: Job? = null

    private fun publish(state: ServiceUiState) {
        // readState() 读的是真实结果，走到这里说明首轮检测已完成
        _uiState.value = state.copy(checked = true)
    }

    private val permissionListener =
        Shizuku.OnRequestPermissionResultListener { _, _ -> refresh() }

    init {
        runCatching { Shizuku.addRequestPermissionResultListener(permissionListener) }
        // 进入应用就先算一次，避免首页短暂显示「服务未启动」
        ShellExecutor.warmUp()
        refresh()
    }

    override fun onCleared() {
        runCatching { Shizuku.removeRequestPermissionResultListener(permissionListener) }
        super.onCleared()
    }

    /**
     * [showLoading] 只有手动下拉刷新才置 true，这样从别的页面切回来不会闪刷新动画。
     * [onDone] 在刷新动画收起之后再回调，界面据此出「刷新成功」提示。
     */
    fun refresh(
        showLoading: Boolean = false,
        onDone: (() -> Unit)? = null,
    ) {
        if (_uiState.value.busy) return
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            if (showLoading) {
                _uiState.value = _uiState.value.copy(loading = true)
            }
            val state = withContext(Dispatchers.IO) { readState() }
            publish(state.copy(loading = false, checked = true))
            if (onDone != null) {
                // 等下拉刷新的收录动画走完再提示
                delay(450)
                onDone()
            }
        }
    }

    /** 向 Shizuku 申请授权；Shizuku 没运行时会自行弹提示。 */
    fun requestShizukuPermission() {
        runCatching {
            if (!Shizuku.pingBinder()) return@runCatching
            if (Shizuku.checkSelfPermission() == 0) {
                refresh()
            } else {
                Shizuku.requestPermission(REQUEST_CODE)
            }
        }.onFailure { refresh() }
    }

    /** root 授权由系统 su 弹窗完成，这里只是重新检测。 */
    fun checkRoot() = refresh()

    /**
     * 等提权就绪：启动瞬间 Shizuku 的 binder 可能还没连上，
     * 直接读状态会误判成「没授权」，所以这里轮询几秒。
     */
    suspend fun awaitAuthorization(timeoutMs: Long = 2000): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val ok = withContext(Dispatchers.IO) {
                ShellExecutor.hasRoot() || ShellExecutor.shizukuGranted()
            }
            if (ok) {
                refresh()
                return true
            }
            // Shizuku 已运行但本应用还没被授权时，顺手发起申请
            runCatching {
                if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() != 0) {
                    Shizuku.requestPermission(REQUEST_CODE)
                }
            }
            delay(150)
        }
        refresh()
        return false
    }

    fun disableMod(name: String) = mutate({ ModRepository.disable(name) }, "已停用「$name」")

    fun enableMod(name: String) = mutate({ ModRepository.enable(name) }, "已启用「$name」")

    fun deleteMod(name: String, enabled: Boolean) =
        mutate({ ModRepository.delete(name, enabled) }, "已删除「$name」")

    fun batch(names: List<String>, enabled: Boolean, delete: Boolean, onDone: (Set<String>) -> Unit) {
        if (names.isEmpty() || _uiState.value.busy) return
        refreshJob?.cancel()
        val action = if (delete) "删除" else if (enabled) "停用" else "启用"
        val before = _uiState.value.copy(loading = false)
        _uiState.value = before.copy(busy = true, batchProgress = "正在${action}…")
        viewModelScope.launch {
            try {
                val failed = withContext(Dispatchers.IO) {
                    ModRepository.batch(names, enabled, delete) { index ->
                        _uiState.update { it.copy(batchProgress = "正在$action $index/${names.size}…") }
                    }
                }
                publish(withContext(Dispatchers.IO) { readState() })
                onDone(failed)
                AppToast.show(if (failed.isEmpty()) "已$action ${names.size} 个模组"
                    else "成功 ${names.size - failed.size} 个，失败 ${failed.size} 个")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                _uiState.value = before
                AppToast.show("操作异常，请刷新列表核对结果")
                refresh()
            } finally {
                _uiState.update { it.copy(busy = false, batchProgress = null) }
            }
        }
    }

    fun importMod(uri: Uri, onDone: (ModRepository.ImportResult) -> Unit = {}) {
        if (_uiState.value.busy) {
            AppToast.show("模组处理中，请稍后重新导入")
            return
        }
        refreshJob?.cancel()
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(busy = true)
            val result = withContext(Dispatchers.IO) { ModRepository.importZip(uri) }
            result.name?.let { name ->
                if (!notes.contains(name)) notes.edit().putString(name, name).apply()
            }
            publish(withContext(Dispatchers.IO) { readState() })
            // 这里只同步状态，不通知模组页刷新：
            // 刷新要等备注弹窗关掉（保存或取消）之后再做，
            // 由 handleImportResult 在弹窗关闭回调里触发。
            onDone(result)
        }
    }

    private fun mutate(block: () -> Boolean, successMessage: String) {
        if (_uiState.value.busy) return
        refreshJob?.cancel()
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(busy = true)
            val success = withContext(Dispatchers.IO) { block() }
            publish(withContext(Dispatchers.IO) { readState() })
            AppToast.show(
                if (success) successMessage
                else templateApp.getString(R.string.mod_action_failed)
            )
        }
    }

    fun setNote(name: String, note: String) {
        notes.edit().putString(name, note).apply()
        refresh()
    }

    fun noteOf(name: String): String = notes.getString(name, "").orEmpty()

    private val notes by lazy {
        templateApp.getSharedPreferences("mod_notes", Context.MODE_PRIVATE)
    }

    /** 有备注的排在前面，其余按名字排。 */
    private fun entries(list: List<ModListing>): List<ModEntry> =
        list.map {
            ModEntry(
                name = it.name,
                size = it.size,
                note = noteOf(it.name),
                original = it.originals.joinToString(" / "),
            )
        }
            .sortedWith(
                compareByDescending<ModEntry> { it.note.isNotBlank() }
                    .thenBy { it.name.lowercase() }
            )

    private fun readState(): ServiceUiState {
        val root = ShellExecutor.hasRoot()
        val alive = ShellExecutor.shizukuAlive()
        val granted = ShellExecutor.shizukuGranted()
        val authorized = root || granted
        return ServiceUiState(
            rootGranted = root,
            shizukuInstalled = installed(ShizukuManagerPackage) || alive,
            shizukuGranted = granted,
            enabledMods = if (authorized) entries(ModRepository.listEnabledInfo()) else emptyList(),
            disabledMods = if (authorized) entries(ModRepository.listDisabledInfo()) else emptyList(),
        )
    }

    private fun installed(pkg: String): Boolean = runCatching {
        templateApp.packageManager.getPackageInfo(pkg, 0)
        true
    }.getOrDefault(false)

    private companion object {
        const val REQUEST_CODE = 1001
        const val ShizukuManagerPackage = "moe.shizuku.manager"
    }
}
