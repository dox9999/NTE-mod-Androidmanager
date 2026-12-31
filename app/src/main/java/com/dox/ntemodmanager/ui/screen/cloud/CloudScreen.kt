package com.dox.ntemodmanager.ui.screen.cloud

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dox.ntemodmanager.R
import com.dox.ntemodmanager.data.remote.CloudMod
import com.dox.ntemodmanager.data.remote.CloudMods
import com.dox.ntemodmanager.ui.LocalUiMode
import com.dox.ntemodmanager.ui.UiMode
import com.dox.ntemodmanager.ui.navigation3.Navigator
import com.dox.ntemodmanager.ui.theme.LocalEnableBlur
import com.dox.ntemodmanager.ui.theme.isInDarkTheme
import com.dox.ntemodmanager.ui.util.BlurredBar
import com.dox.ntemodmanager.ui.util.rememberBlurBackdrop
import com.dox.ntemodmanager.ui.viewmodel.CloudUiState
import com.dox.ntemodmanager.ui.viewmodel.CloudViewModel
import java.util.Locale
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold as MiuixScaffold
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TopAppBar as MiuixTopAppBar
import top.yukonga.miuix.kmp.basic.TopAppBarDefaults as MiuixTopAppBarDefaults
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun CloudPager(
    navigator: Navigator,
    bottomInnerPadding: Dp,
    isCurrentPage: Boolean,
) {
    val viewModel = viewModel<CloudViewModel>()
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    // true = 下载并启用，false = 存到未启用
    var pending by remember { mutableStateOf<Pair<CloudMod, Boolean>?>(null) }

    LaunchedEffect(isCurrentPage) {
        if (isCurrentPage) viewModel.refresh()
    }

    val body: @Composable (Modifier, PaddingValues) -> Unit = { listModifier, innerPadding ->
        CloudBody(
            state = state,
            bottomInnerPadding = bottomInnerPadding,
            listModifier = listModifier,
            innerPadding = innerPadding,
            onRefresh = { viewModel.refresh(pull = true) },
            onRetry = { viewModel.refresh() },
            onRequestDownload = { mod, enable -> pending = mod to enable },
        )
    }
    when (LocalUiMode.current) {
        UiMode.Miuix -> CloudScaffoldMiuix(body)
        UiMode.Material -> CloudScaffoldMaterial(body)
    }

    pending?.let { (mod, enable) ->
        CloudConfirmDialog(
            mod = mod,
            enableInGame = enable,
            onDismiss = { pending = null },
            onConfirm = {
                pending = null
                viewModel.download(mod, enable)
            },
        )
    }
}

@Composable
private fun CloudScaffoldMiuix(content: @Composable (Modifier, PaddingValues) -> Unit) {
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)
    val barColor = if (backdrop != null) Color.Transparent else MiuixTheme.colorScheme.surface
    val titleText = stringResource(R.string.cloud_download)

    MiuixScaffold(
        topBar = {
            BlurredBar(backdrop) {
                Box {
                    MiuixTopAppBar(
                        title = "",
                        largeTitle = titleText,
                        color = barColor,
                        scrollBehavior = scrollBehavior,
                    )
                    // 默认小标题居中，这里对齐图三放在左上角，与大标题保持同一左缘
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .graphicsLayer {
                                val frac = scrollBehavior.state.collapsedFraction
                                val a = ((frac - 0.25f) / 0.55f).coerceIn(0f, 1f)
                                alpha = a
                                translationY = (1f - a) * 12.dp.toPx()
                            }
                            .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Top))
                            .height(MiuixTopAppBarDefaults.CollapsedHeight)
                            .padding(start = MiuixTopAppBarDefaults.TitlePadding),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        MiuixText(
                            text = titleText,
                            color = MiuixTheme.colorScheme.onSurface,
                            fontSize = MiuixTheme.textStyles.title3.fontSize,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
        popupHost = { },
        contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal),
    ) { innerPadding ->
        // 顶栏悬浮在列表上方；列表挂上 nestedScroll 并留出动态顶部间距，内容可从顶栏底下滚过。
        Box(
            modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier,
        ) {
            content(Modifier.nestedScroll(scrollBehavior.nestedScrollConnection), innerPadding)
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun CloudScaffoldMaterial(content: @Composable (Modifier, PaddingValues) -> Unit) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.cloud_download)) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surface,
                ),
                windowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                scrollBehavior = scrollBehavior,
            )
        },
    ) { paddingValues ->
        content(Modifier.nestedScroll(scrollBehavior.nestedScrollConnection), paddingValues)
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun CloudBody(
    state: CloudUiState,
    bottomInnerPadding: Dp,
    listModifier: Modifier,
    innerPadding: PaddingValues,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onRequestDownload: (CloudMod, Boolean) -> Unit,
) {
    val dark = isInDarkTheme()
    val secondaryColor = if (dark) Color(0xFF9A9AA2) else Color(0xFF6B6B70)
    val accent = if (dark) Color(0xFF9FB4FF) else Color(0xFF5B5BD6)
    val pullState = rememberPullToRefreshState()
    val contentPadding = remember(innerPadding, bottomInnerPadding) {
        object : PaddingValues {
            override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp =
                innerPadding.calculateLeftPadding(layoutDirection)

            override fun calculateTopPadding(): Dp = innerPadding.calculateTopPadding()

            override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp =
                innerPadding.calculateRightPadding(layoutDirection)

            override fun calculateBottomPadding(): Dp = bottomInnerPadding
        }
    }

    PullToRefreshBox(
        isRefreshing = state.pullRefreshing,
        onRefresh = onRefresh,
        state = pullState,
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = pullState,
                isRefreshing = state.pullRefreshing,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .offset {
                        IntOffset(0, innerPadding.calculateTopPadding().roundToPx())
                    }
            )
        },
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().then(listModifier),
            contentPadding = contentPadding,
        ) {
            // 说明行跟随列表一起滚走，收起后只留小标题
            item(key = "header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "多线路自动切换 · 完整性校验 · 共 ${state.mods.size} 个模组",
                        color = secondaryColor,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (state.activeModId != null) {
                        Spacer(Modifier.size(8.dp))
                        Text(
                            text = state.statusText,
                            color = accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            when {
                state.mods.isNotEmpty() -> {
                    items(state.mods, key = { it.id }) { mod ->
                        val isActive = state.activeModId == mod.id
                        val downloadedKey = state.downloadedKeys[mod.id]
                        val currentKey = CloudMods.versionKey(mod)
                        CloudModCard(
                            mod = mod,
                            isActive = isActive,
                            busy = state.activeModId != null,
                            progress = state.progress,
                            statusText = state.statusText,
                            downloaded = downloadedKey != null,
                            hasUpdate = downloadedKey != null && downloadedKey != currentKey,
                            dark = dark,
                            onRequestDownload = { enable -> onRequestDownload(mod, enable) },
                        )
                    }
                }
                state.loading -> {
                    item(key = "loading") {
                        CloudEmptyState(
                            text = "正在加载云端模组列表…",
                            buttonText = null,
                            onClick = null,
                        )
                    }
                }
                state.error != null -> {
                    item(key = "error") {
                        CloudEmptyState(
                            text = state.error,
                            buttonText = "重试",
                            onClick = onRetry,
                        )
                    }
                }
                else -> {
                    item(key = "empty") {
                        CloudEmptyState(
                            text = if (state.loadedOnce) "云端暂时没有模组" else "正在准备加载…",
                            buttonText = if (state.loadedOnce) "刷新" else null,
                            onClick = if (state.loadedOnce) onRetry else null,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CloudModCard(
    mod: CloudMod,
    isActive: Boolean,
    busy: Boolean,
    progress: Float,
    statusText: String,
    downloaded: Boolean,
    hasUpdate: Boolean,
    dark: Boolean,
    onRequestDownload: (Boolean) -> Unit,
) {
    val titleColor = if (dark) Color(0xFFEDEDF0) else Color(0xFF1B1B1B)
    val secondaryColor = if (dark) Color(0xFF9A9AA2) else Color(0xFF6B6B70)
    val successColor = if (dark) Color(0xFF7BD88F) else Color(0xFF1B7F3B)
    val accent = if (dark) Color(0xFF9FB4FF) else Color(0xFF5B5BD6)
    val onAccent = Color.White

    val content = @Composable {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(
                    imageVector = Icons.Rounded.Extension,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.padding(top = 2.dp),
                )
                Spacer(Modifier.size(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = mod.name,
                            color = titleColor,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (hasUpdate || downloaded) {
                            Spacer(Modifier.size(8.dp))
                            val badgeColor = if (hasUpdate) accent else successColor
                            Text(
                                text = if (hasUpdate) "有更新" else "已下载",
                                color = badgeColor,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .background(badgeColor.copy(alpha = 0.14f), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }

                    if (mod.desc.isNotBlank()) {
                        Spacer(Modifier.height(5.dp))
                        Text(
                            text = mod.desc,
                            color = secondaryColor,
                            fontSize = 13.sp,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Spacer(Modifier.height(7.dp))
                    val meta = buildList {
                        if (mod.versionText.isNotBlank()) {
                            val v = mod.versionText
                            add(if (v.startsWith("v", ignoreCase = true)) v else "v$v")
                        }
                        if (mod.size > 0L) add(formatCloudSize(mod.size))
                        if (mod.date.isNotBlank()) add(mod.date)
                    }.joinToString(" · ")
                    if (meta.isNotEmpty()) {
                        Text(text = meta, color = secondaryColor, fontSize = 12.sp)
                    }

                    if (isActive) {
                        Spacer(Modifier.height(12.dp))
                        val fraction = progress.coerceIn(0f, 1f)
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(accent.copy(alpha = 0.16f)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(fraction = if (fraction > 0f) fraction else 0.05f)
                                    .height(6.dp)
                                    .background(accent, RoundedCornerShape(3.dp)),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = statusText.ifBlank { "准备中…" },
                            color = accent,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            val enabled = !busy
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (enabled) accent else accent.copy(alpha = 0.4f))
                                    .clickable(enabled = enabled) { onRequestDownload(true) }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "下载启用",
                                    color = onAccent,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(accent.copy(alpha = if (enabled) 0.13f else 0.07f))
                                    .clickable(enabled = enabled) { onRequestDownload(false) }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "存到未启用",
                                    color = accent.copy(alpha = if (enabled) 1f else 0.5f),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (com.dox.ntemodmanager.ui.LocalUiMode.current == UiMode.Miuix) {
        MiuixCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 5.dp),
        ) { content() }
    } else {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 5.dp),
        ) { content() }
    }
}

@Composable
private fun CloudEmptyState(text: String, buttonText: String?, onClick: (() -> Unit)?) {
    val dark = isInDarkTheme()
    val secondaryColor = if (dark) Color(0xFF9A9AA2) else Color(0xFF6B6B70)
    val accent = if (dark) Color(0xFF9FB4FF) else Color(0xFF5B5BD6)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = text,
            color = secondaryColor,
            fontSize = 14.sp,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
        )
        if (buttonText != null && onClick != null) {
            Spacer(Modifier.height(16.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(accent)
                    .clickable(onClick = onClick)
                    .padding(horizontal = 28.dp, vertical = 10.dp),
            ) {
                Text(text = buttonText, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun CloudConfirmDialog(
    mod: CloudMod,
    enableInGame: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val dark = isInDarkTheme()
    val surface = if (dark) Color(0xFF1E1E22) else Color.White
    val onSurface = if (dark) Color(0xFFEDEDF0) else Color(0xFF1B1B1B)
    val hint = if (dark) Color(0xFF9A9AA2) else Color(0xFF6B6B70)
    val accent = if (dark) Color(0xFF9FB4FF) else Color(0xFF5B5BD6)

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(surface, RoundedCornerShape(24.dp))
                .padding(20.dp),
        ) {
            Text(
                text = if (enableInGame) "下载并启用「${mod.name}」？" else "下载到未启用「${mod.name}」？",
                color = onSurface,
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(20.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(accent, RoundedCornerShape(14.dp))
                    .clickable(onClick = onConfirm)
                    .padding(vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = "确认下载", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            }
            Spacer(Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onDismiss)
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = stringResource(R.string.mod_cancel), color = hint, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

private fun formatCloudSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L ->
        String.format(Locale.getDefault(), "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1024L * 1024L ->
        String.format(Locale.getDefault(), "%.1f MB", bytes / (1024.0 * 1024.0))
    else -> String.format(Locale.getDefault(), "%.0f KB", bytes / 1024.0)
}
