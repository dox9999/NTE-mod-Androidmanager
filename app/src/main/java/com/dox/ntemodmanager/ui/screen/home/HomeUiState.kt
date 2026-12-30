package com.dox.ntemodmanager.ui.screen.home

import androidx.compose.runtime.Immutable
import com.dox.ntemodmanager.ui.util.LatestVersionInfo
import com.dox.ntemodmanager.ui.util.isNewerVersion

@Immutable
data class HomeUiState(
    val checkUpdateEnabled: Boolean,
    val latestVersionInfo: LatestVersionInfo,
    val currentAppVersionCode: Long,
    val currentAppVersionName: String,
    val systemInfo: SystemInfo,
) {
    val hasUpdate: Boolean
        get() = when {
            // 走 API 时用版本代码比较，最准
            latestVersionInfo.versionCode > 0 -> latestVersionInfo.versionCode > currentAppVersionCode
            // 走 atom 兜底时只有版本名
            latestVersionInfo.versionName.isNotBlank() ->
                isNewerVersion(latestVersionInfo.versionName, currentAppVersionName)
            else -> false
        }
}

@Immutable
data class HomeActions(
    val onPermissionsClick: () -> Unit,
    val onOpenUrl: (String) -> Unit,
)
