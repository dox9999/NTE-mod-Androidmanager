package com.dox.ntemodmanager.ui.screen.modules

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dox.ntemodmanager.R
import com.dox.ntemodmanager.ui.LocalUiMode
import com.dox.ntemodmanager.ui.UiMode
import com.dox.ntemodmanager.ui.navigation3.Navigator
import com.dox.ntemodmanager.ui.theme.LocalEnableBlur
import com.dox.ntemodmanager.ui.theme.isInDarkTheme
import com.dox.ntemodmanager.ui.util.AppToast
import com.dox.ntemodmanager.ui.util.BlurredBar
import com.dox.ntemodmanager.ui.util.handleImportResult
import com.dox.ntemodmanager.ui.util.rememberBlurBackdrop
import com.dox.ntemodmanager.ui.viewmodel.ModEntry
import com.dox.ntemodmanager.ui.viewmodel.ServiceUiState
import com.dox.ntemodmanager.ui.viewmodel.ModListRefresh
import com.dox.ntemodmanager.ui.viewmodel.ServiceViewModel
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold as MiuixScaffold
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TopAppBar as MiuixTopAppBar
import top.yukonga.miuix.kmp.basic.TopAppBarDefaults as MiuixTopAppBarDefaults
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val ModRowHeight = 88.dp

/** 弹窗要显示哪一层。 */
private data class ModDialogState(
    val name: String,
    val enabled: Boolean,
    val noteOnly: Boolean,
)

/** 删除 / 停用前的二次确认。[delete] 为 false 时表示停用。 */
private data class ModConfirmState(
    val name: String,
    val title: String,
    val enabled: Boolean,
    val delete: Boolean,
    val batch: List<String> = emptyList(),
)

@Composable
fun ModulesPager(
    navigator: Navigator,
    bottomInnerPadding: Dp,
    isCurrentPage: Boolean,
) {
    val viewModel = viewModel<ServiceViewModel>()
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // 0 = 已启用，1 = 未启用
    var category by rememberSaveable { mutableIntStateOf(0) }
    var dialog by remember { mutableStateOf<ModDialogState?>(null) }
    // 删除、停用前的二次确认；为空表示没有确认框
    var pendingConfirm by remember { mutableStateOf<ModConfirmState?>(null) }

    LifecycleResumeEffect(viewModel) {
        viewModel.refresh()
        onPauseOrDispose { }
    }

    // 导入成功（无论内部还是外部分享进来）都让模组页刷新一次
    val refreshVersion by ModListRefresh.version.collectAsStateWithLifecycle()
    LaunchedEffect(refreshVersion) {
        if (refreshVersion > 0) viewModel.refresh(showLoading = true)
    }

    val importLauncher = rememberLauncherForActivityResultCompat { uri ->
        if (uri != null) {
            AppToast.show(context.getString(R.string.mod_import_running))
            viewModel.importMod(uri) { result ->
                if (result.name != null) category = 0
                handleImportResult(context, result)
            }
        }
    }
    val onImport = { importLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "*/*")) }

    val list = if (category == 0) state.enabledMods else state.disabledMods
    var selection by remember(category) { mutableStateOf<Set<String>?>(null) }
    val names = remember(list) { list.mapTo(linkedSetOf()) { it.name } }
    LaunchedEffect(names, isCurrentPage, state.busy) {
        if (!state.busy) {
            selection = if (isCurrentPage && names.isNotEmpty()) selection?.intersect(names) else null
            if (pendingConfirm?.batch?.any { it !in names || !isCurrentPage } == true) pendingConfirm = null
        }
    }
    BackHandler(isCurrentPage && selection != null && pendingConfirm == null) {
        if (!state.busy) selection = null
    }
    fun toggle(name: String) {
        val current = selection.orEmpty()
        selection = if (name in current) current - name else current + name
    }
    val onRefresh = {
        // 只有手动下拉才显示刷新动画；等动画收录完再提示
        viewModel.refresh(showLoading = true) {
            AppToast.show(context.getString(R.string.modules_refresh_done))
        }
    }

    val body: @Composable (Modifier, PaddingValues) -> Unit = { listModifier, innerPadding ->
        ModulesBody(state, category, list,
            onSelectCategory = { if (!state.busy) category = it },
            onRefresh = onRefresh, onImport = onImport,
            onItemClick = { mod ->
                if (selection != null) toggle(mod.name)
                else dialog = ModDialogState(mod.name, category == 0, noteOnly = false)
            },
            selection = selection,
            onLongClick = { toggle(it.name) },
            onSelectAll = { selection = if (selection == names) emptySet() else names },
            onCancel = { selection = null },
            onBatch = { delete ->
                val targets = list.filter { it.name in selection.orEmpty() }
                if (targets.isNotEmpty()) pendingConfirm = ModConfirmState(
                    targets.first().name, targets.first().title, category == 0, delete, targets.map { it.name })
            },
            bottomInnerPadding = bottomInnerPadding,
            listModifier = listModifier,
            innerPadding = innerPadding)
    }
    when (LocalUiMode.current) {
        UiMode.Miuix -> ModulesScaffoldMiuix(body)
        UiMode.Material -> ModulesScaffoldMaterial(body)
    }

    dialog?.let { current ->
        ModDialogBox(
            state = current,
            initialNote = viewModel.noteOf(current.name),
            onDismiss = { dialog = null },
            onSaveNote = { note ->
                dialog = null
                viewModel.setNote(current.name, note)
            },
            onToggle = {
                if (current.enabled) {
                    // 停用前二次确认；启用不需要
                    pendingConfirm = ModConfirmState(
                        current.name,
                        title = viewModel.noteOf(current.name).ifBlank { current.name },
                        enabled = true,
                        delete = false,
                    )
                } else {
                    dialog = null
                    viewModel.enableMod(current.name)
                }
            },
            onDelete = {
                pendingConfirm = ModConfirmState(
                    current.name,
                    title = viewModel.noteOf(current.name).ifBlank { current.name },
                    enabled = current.enabled,
                    delete = true,
                )
            },
        )
    }

    pendingConfirm?.let { confirm ->
        ModConfirmDialog(
            state = confirm,
            onDismiss = { pendingConfirm = null },
            onConfirm = {
                pendingConfirm = null
                dialog = null
                if (confirm.batch.isNotEmpty()) {
                    if (names.containsAll(confirm.batch) && confirm.enabled == (category == 0)) {
                        viewModel.batch(confirm.batch, confirm.enabled, confirm.delete) { failed ->
                            selection = failed.takeIf { it.isNotEmpty() }
                        }
                    }
                } else if (confirm.delete) {
                    viewModel.deleteMod(confirm.name, confirm.enabled)
                } else {
                    viewModel.disableMod(confirm.name)
                }
            },
        )
    }
}

@Composable
private fun rememberLauncherForActivityResultCompat(
    onResult: (android.net.Uri?) -> Unit,
): androidx.activity.compose.ManagedActivityResultLauncher<Array<String>, android.net.Uri?> {
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri -> onResult(uri) }
    return launcher
}

@Composable
private fun ModulesScaffoldMiuix(content: @Composable (Modifier, PaddingValues) -> Unit) {
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)
    val barColor = if (backdrop != null) Color.Transparent else MiuixTheme.colorScheme.surface
    val titleText = stringResource(R.string.modules)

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

@Composable
private fun ModulesScaffoldMaterial(content: @Composable (Modifier, PaddingValues) -> Unit) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    Scaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.modules)) },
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
private fun ModulesBody(
    state: ServiceUiState,
    category: Int,
    list: List<ModEntry>,
    onSelectCategory: (Int) -> Unit,
    onRefresh: () -> Unit,
    onImport: () -> Unit,
    onItemClick: (ModEntry) -> Unit,
    selection: Set<String>?,
    onLongClick: (ModEntry) -> Unit,
    onSelectAll: () -> Unit,
    onCancel: () -> Unit,
    onBatch: (Boolean) -> Unit,
    bottomInnerPadding: Dp,
    listModifier: Modifier,
    innerPadding: PaddingValues,
) {
    val dark = isInDarkTheme()
    val accent = if (dark) Color(0xFF9FB4FF) else Color(0xFF315CCE)
    val listState = rememberLazyListState()
    val pullState = rememberPullToRefreshState()
    LaunchedEffect(category) {
        if (listState.firstVisibleItemIndex > 0) listState.scrollToItem(0)
    }
    LaunchedEffect(selection != null) {
        if (selection != null) listState.scrollToItem(0)
    }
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
        isRefreshing = state.loading,
        onRefresh = { onRefresh() },
        state = pullState,
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = pullState,
                isRefreshing = state.loading,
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
            state = listState,
            modifier = Modifier.fillMaxSize().then(listModifier),
            contentPadding = contentPadding,
        ) {
            // 标签与导入/批量工具条跟随列表一起滚走，收起后只留小标题
            item(key = "header") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CategoryChip(
                            text = "${stringResource(R.string.mods_enabled)} ${state.enabledMods.size}",
                            selected = category == 0,
                            dark = dark,
                            onClick = { onSelectCategory(0) },
                        )
                        Spacer(Modifier.size(8.dp))
                        CategoryChip(
                            text = "${stringResource(R.string.mods_disabled)} ${state.disabledMods.size}",
                            selected = category == 1,
                            dark = dark,
                            onClick = { onSelectCategory(1) },
                        )
                    }

                    if (state.busy) {
                        Text(state.batchProgress ?: "正在处理…", Modifier.padding(20.dp), color = accent)
                    } else if (selection != null) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text("已选 ${selection.size} 个", Modifier.weight(1f), color = accent, fontSize = 14.sp)
                            Text(if (selection.size == list.size) "取消全选" else "全选",
                                Modifier.clickable(onClick = onSelectAll).padding(12.dp), color = accent)
                            Text("取消", Modifier.clickable(onClick = onCancel).padding(12.dp), color = accent)
                        }
                        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            val ready = selection.isNotEmpty()
                            for (delete in listOf(false, true)) {
                                val color = if (!ready) Color.Gray else if (!delete) accent
                                    else if (dark) Color(0xFFFF9C93) else Color(0xFFD93025)
                                Box(Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                                    .background(color.copy(alpha = 0.12f))
                                    .clickable(enabled = ready) { onBatch(delete) }.padding(vertical = 12.dp),
                                    contentAlignment = Alignment.Center) {
                                    Text(if (delete) "删除" else if (category == 0) "停用" else "启用", color = color)
                                }
                            }
                        }
                    } else Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onImport)
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FileDownload,
                            contentDescription = null,
                            tint = if (dark) Color(0xFF9FB4FF) else Color(0xFF3B6FF5),
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.size(8.dp))
                        Text(
                            text = stringResource(R.string.mod_import),
                            color = if (dark) Color(0xFF9FB4FF) else Color(0xFF3B6FF5),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
            if (list.isEmpty()) {
                item(key = "empty") {
                    EmptyHint(
                        text = stringResource(
                            when {
                                !state.serviceRunning -> R.string.modules_empty_unauthorized
                                category == 0 -> R.string.modules_empty
                                else -> R.string.mods_disabled_empty
                            }
                        ),
                        dark = dark,
                    )
                }
            } else {
                items(list, key = { it.name }) { mod ->
                    ModRow(mod, category == 0, dark, selection?.contains(mod.name), !state.busy,
                        onClick = { onItemClick(mod) }, onLongClick = { onLongClick(mod) })
                }
            }
        }
    }
}

@Composable
private fun CategoryChip(text: String, selected: Boolean, dark: Boolean, onClick: () -> Unit) {
    val bg = when {
        selected -> if (dark) Color(0xFF33518F) else Color(0xFF3B6FF5)
        else -> if (dark) Color(0xFF26262A) else Color(0xFFEFEFF4)
    }
    val fg = when {
        selected -> Color.White
        else -> if (dark) Color(0xFFC9C9CF) else Color(0xFF4A4A4F)
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(text = text, color = fg, fontSize = 14.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
    }
}

@Composable
private fun EmptyHint(text: String, dark: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 72.dp, start = 24.dp, end = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = Icons.Rounded.Extension,
            contentDescription = null,
            modifier = Modifier.size(44.dp),
            tint = if (dark) Color(0xFF6E6E76) else Color(0x66000000),
        )
        Text(
            text = text,
            modifier = Modifier.padding(top = 10.dp),
            color = if (dark) Color(0xFF9A9AA2) else Color(0x99000000),
            fontSize = 14.sp,
        )
    }
}

@Composable
private fun ModRow(mod: ModEntry, active: Boolean, dark: Boolean, selected: Boolean?,
                   enabled: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val titleColor = if (dark) Color(0xFFEDEDF0) else Color(0xFF1B1B1B)
    val secondaryColor = if (dark) Color(0xFF9A9AA2) else Color(0xFF6B6B70)
    val successColor = if (dark) Color(0xFF7BD88F) else Color(0xFF1B7F3B)
    val accent = if (dark) Color(0xFF9FB4FF) else Color(0xFF5B5BD6)

    val content = @Composable {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(ModRowHeight)
                .combinedClickable(enabled = enabled, onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Extension,
                contentDescription = null,
                tint = accent,
            )
            Spacer(Modifier.size(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = mod.title,
                    color = titleColor,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val secondary = mod.original.ifBlank {
                    if (mod.note != mod.name) mod.name else ""
                }
                if (secondary.isNotBlank() && secondary != mod.title) {
                    Text(
                        text = secondary,
                        color = secondaryColor,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(text = formatSize(mod.size), color = secondaryColor, fontSize = 12.sp)
            }
            Spacer(Modifier.size(8.dp))
            if (selected != null) {
                Icon(if (selected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                    if (selected) "已选中" else "未选中", tint = if (selected) accent else secondaryColor)
            } else Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(if (active) R.string.mod_active else R.string.mods_disabled),
                    color = if (active) successColor else secondaryColor,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.size(4.dp))
                Icon(
                    imageVector = if (active) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = if (active) successColor else secondaryColor.copy(alpha = 0.7f),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }

    if (LocalUiMode.current == UiMode.Miuix) {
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

private fun formatSize(bytes: Long): String {
    if (bytes <= 0L) return "0 M"
    val mib = bytes / 1024.0 / 1024.0
    return if (mib >= 1024) String.format("%.2f G", mib / 1024) else String.format("%.1f M", mib)
}

/**
 * 刚导入完的备注弹窗。放在 Activity 层级渲染，
 * 这样不管当前停在哪一页、模块页有没有组合过，都能弹出来。
 */
@Composable
fun PendingNoteDialog(
    name: String?,
    noteOf: (String) -> String,
    onSaveNote: (String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    if (name == null) return
    ModDialogBox(
        state = ModDialogState(name, enabled = true, noteOnly = true),
        initialNote = noteOf(name).ifBlank { name },
        onDismiss = onDismiss,
        onSaveNote = { note -> onSaveNote(name, note) },
        onToggle = { },
        onDelete = { },
    )
}


@Composable
private fun ModDialogBox(
    state: ModDialogState,
    initialNote: String,
    onDismiss: () -> Unit,
    onSaveNote: (String) -> Unit,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
) {
    var note by remember(state.name) { mutableStateOf(initialNote) }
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
                text = stringResource(R.string.mod_dialog_title),
                color = accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = state.name,
                modifier = Modifier.padding(top = 10.dp),
                color = onSurface,
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(if (state.enabled) R.string.mod_active else R.string.mods_disabled),
                modifier = Modifier.padding(top = 6.dp),
                color = hint,
                fontSize = 13.sp,
            )

            Spacer(Modifier.height(16.dp))

            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(stringResource(R.string.mod_note_hint)) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = onSurface,
                    unfocusedTextColor = onSurface,
                    focusedBorderColor = accent,
                    unfocusedBorderColor = hint.copy(alpha = 0.5f),
                    cursorColor = accent,
                ),
            )

            Spacer(Modifier.height(10.dp))
            DialogButton(
                text = stringResource(R.string.mod_note_save),
                background = if (dark) Color(0xFF2A2A38) else Color(0xFFEDEAFF),
                contentColor = accent,
                onClick = { onSaveNote(note.trim()) },
            )

            if (!state.noteOnly) {
                Spacer(Modifier.height(14.dp))
                DialogButton(
                    text = stringResource(if (state.enabled) R.string.mod_disable else R.string.mod_enable),
                    background = accent,
                    contentColor = Color.White,
                    onClick = onToggle,
                )
                Spacer(Modifier.height(10.dp))
                DialogButton(
                    text = stringResource(R.string.mod_delete),
                    background = if (dark) Color(0xFF3A2225) else Color(0xFFFFE8E6),
                    contentColor = if (dark) Color(0xFFFF9C93) else Color(0xFFD93025),
                    onClick = onDelete,
                )
            }

            Spacer(Modifier.height(10.dp))
            DialogButton(
                text = stringResource(R.string.mod_cancel),
                background = Color.Transparent,
                contentColor = hint,
                onClick = onDismiss,
            )
        }
    }
}

@Composable
private fun DialogButton(
    text: String,
    background: Color,
    contentColor: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(background, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, color = contentColor, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun ModConfirmDialog(
    state: ModConfirmState,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val dark = isInDarkTheme()
    val surface = if (dark) Color(0xFF1E1E22) else Color.White
    val onSurface = if (dark) Color(0xFFEDEDF0) else Color(0xFF1B1B1B)
    val hint = if (dark) Color(0xFF9A9AA2) else Color(0xFF6B6B70)
    val danger = if (dark) Color(0xFFFF9C93) else Color(0xFFD93025)
    val accent = if (dark) Color(0xFF9FB4FF) else Color(0xFF5B5BD6)

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(surface, RoundedCornerShape(24.dp))
                .padding(20.dp),
        ) {
            val action = if (state.delete) "删除" else if (state.enabled) "停用" else "启用"
            Text(
                text = if (state.batch.size > 1) "是否${action}所选 ${state.batch.size} 个模组？"
                    else "是否${action}「${state.title}」？",
                color = onSurface,
                fontSize = 19.sp,
                fontWeight = FontWeight.SemiBold,
            )

            Spacer(Modifier.height(20.dp))
            DialogButton(
                text = "确认$action",
                background = if (state.delete) {
                    danger.copy(alpha = if (dark) 0.25f else 1f)
                } else {
                    accent
                },
                contentColor = if (state.delete && !dark) Color.White else if (state.delete) danger else Color.White,
                onClick = onConfirm,
            )
            Spacer(Modifier.height(10.dp))
            DialogButton(
                text = stringResource(R.string.mod_cancel),
                background = Color.Transparent,
                contentColor = hint,
                onClick = onDismiss,
            )
        }
    }
}
