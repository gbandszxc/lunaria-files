package com.github.gbandszxc.lunariafiles.viewmodel

import android.app.Application
import android.content.Intent
import com.github.gbandszxc.lunariafiles.data.ArchivePasswordRequired
import com.github.gbandszxc.lunariafiles.data.FileArchives
import com.github.gbandszxc.lunariafiles.data.FileHandle
import com.github.gbandszxc.lunariafiles.data.FileItem
import com.github.gbandszxc.lunariafiles.data.FileKind
import com.github.gbandszxc.lunariafiles.data.FileOperations
import com.github.gbandszxc.lunariafiles.data.SourceKind
import com.github.gbandszxc.lunariafiles.data.WritableFileSource
import com.github.gbandszxc.lunariafiles.data.installAndroidPackage
import com.github.gbandszxc.lunariafiles.data.isAtOrWithin
import com.github.gbandszxc.lunariafiles.data.persistence.RecycleBinRepository
import com.github.gbandszxc.lunariafiles.data.persistence.RecycleCleanupService
import com.github.gbandszxc.lunariafiles.data.persistence.RecycleSettings
import com.github.gbandszxc.lunariafiles.data.persistence.RecycledFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class ClipboardFile(val item: FileItem, val cut: Boolean)
internal data class ArchivePasswordPrompt(val item: FileItem, val target: Screen.Browser, val incorrect: Boolean)
internal data class FileManagementState(
    val recycleSettings: RecycleSettings = RecycleSettings(),
    val recycleEntries: List<RecycledFile> = emptyList(),
    val recycleLoading: Boolean = true,
    val clipboard: List<ClipboardFile> = emptyList(),
    val busy: String? = null,
    val password: ArchivePasswordPrompt? = null,
)

internal class FileManagement(
    private val scope: CoroutineScope,
    private val app: Application,
    private val source: (String) -> WritableFileSource?,
    private val filesChanged: (String?) -> Unit,
    private val showMessage: (String) -> Unit,
) {
    private val recycling = RecycleBinRepository(app)
    private val operations = FileOperations()
    private val archives = FileArchives(app.cacheDir, operations)
    private val _state = MutableStateFlow(FileManagementState())
    val state = _state.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) { RecycleCleanupService.schedule(app) }
        scope.launch {
            recycling.settings.collect { settings -> _state.update { it.copy(recycleSettings = settings) } }
        }
    }

    fun canSelect(item: FileItem): Boolean =
        !item.isReparsePoint && source(item.handle.sourceKey)?.canModify(item.handle.path) == true
    fun canPaste(target: Screen.Browser): Boolean = source(target.sourceKey)?.location(target.path) != null
    fun canCreateDirectory(target: Screen.Browser): Boolean = canPaste(target)

    fun createDirectory(target: Screen.Browser, rawName: String) {
        val destination = source(target.sourceKey)?.takeIf { canCreateDirectory(target) } ?: return
        val trimmed = rawName.trim()
        runOperation("正在创建文件夹…") {
            val createdPath = operations.createDirectory(destination, target.path, trimmed)
            showMessage("已创建文件夹「$trimmed」")
            createdPath
        }
    }

    suspend fun installPackage(item: FileItem, onDownloadProgress: (Int) -> Unit, confirm: (Intent) -> Unit): Int =
        installAndroidPackage(app, requireSource(item), item, onDownloadProgress, confirm)

    fun addToClipboard(items: List<FileItem>, cut: Boolean) {
        val added = topLevelItems(items.filter(::canSelect)).map { ClipboardFile(it, cut) }
        if (added.isEmpty() || _state.value.busy != null) return
        _state.update { current ->
            val merged = (current.clipboard + added).associateBy { it.item.handle }.values.toList()
            current.copy(clipboard = merged)
        }
        showMessage(if (cut) "已剪切 ${added.size} 项" else "已复制 ${added.size} 项")
    }

    fun removeMissingSources() {
        _state.update { current -> current.copy(clipboard = current.clipboard.filter { source(it.item.handle.sourceKey) != null }) }
    }

    fun paste(target: Screen.Browser, handles: Set<FileHandle>) {
        val destination = source(target.sourceKey) ?: return
        if (!canPaste(target)) return
        val entries = _state.value.clipboard.filter { it.item.handle in handles }
        if (entries.isEmpty()) return
        runOperation("正在粘贴…") {
            val result = forEachFile(entries) { entry ->
                val item = entry.item
                val warning = operations.paste(requireSource(item), item, destination, target.path, entry.cut)
                _state.update { current -> current.copy(clipboard = current.clipboard.filterNot { it.item.handle == item.handle }) }
                warning
            }
            showMessage(result.message("已粘贴"))
            null
        }
    }

    fun delete(items: List<FileItem>, recycleLocal: Boolean) = runOperation("正在删除…") {
        val result = forEachFile(topLevelItems(items)) { item ->
            val from = requireSource(item)
            if (recycleLocal && from.kind == SourceKind.Local) recycling.recycle(item) else operations.delete(from, item)
            _state.update { current ->
                current.copy(clipboard = current.clipboard.filterNot {
                    val handle = it.item.handle
                    handle.sourceKey == item.handle.sourceKey && handle.path.isAtOrWithin(item.handle.path)
                })
            }
            null
        }
        showMessage(result.message("已删除"))
        null
    }

    fun compress(target: Screen.Browser, items: List<FileItem>, name: String) {
        val destination = source(target.sourceKey)?.takeIf { canPaste(target) } ?: return
        runOperation("正在压缩…") {
            val entries = topLevelItems(items).map { requireSource(it) to it }
            val output = archives.compress(entries, destination, target.path, name)
            showMessage("已压缩为 $output")
            null
        }
    }

    fun extract(target: Screen.Browser, item: FileItem, password: String? = null) {
        val destination = source(target.sourceKey)?.takeIf { canPaste(target) } ?: return
        runOperation("正在解压…") {
            try {
                val count = archives.extract(requireSource(item), item, destination, target.path, password)
                showMessage("已解压 $count 项")
            } catch (error: ArchivePasswordRequired) {
                _state.update { it.copy(password = ArchivePasswordPrompt(item, target, error.incorrect)) }
            }
            null
        }
    }

    fun answerPassword(password: String) {
        val prompt = _state.value.password ?: return
        dismissPassword()
        extract(prompt.target, prompt.item, password)
    }

    fun dismissPassword() {
        _state.update { it.copy(password = null) }
    }

    fun refreshRecycleBin() {
        _state.update { it.copy(recycleLoading = true) }
        scope.launch { loadRecycleBin() }
    }

    fun restore(entry: RecycledFile) = runOperation("正在还原…") {
        val target = recycling.restore(entry.id)
        showMessage("已还原到本机 / $target")
        loadRecycleBin()
        null
    }

    fun deleteRecycled(entry: RecycledFile) = runOperation("正在永久删除…") {
        recycling.delete(entry.id)
        showMessage("已永久删除「${entry.name}」")
        loadRecycleBin()
        null
    }

    private suspend fun loadRecycleBin() {
        try {
            val entries = recycling.entries()
            _state.update { it.copy(recycleEntries = entries, recycleLoading = false) }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            _state.update { it.copy(recycleLoading = false) }
            showMessage("无法读取回收站，请重试")
        }
    }

    private fun runOperation(label: String, action: suspend () -> String?) {
        if (_state.value.busy != null) return
        _state.update { it.copy(busy = label) }
        scope.launch {
            var focusAnchor: String? = null
            try {
                focusAnchor = action()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                showMessage(error.message?.takeIf(String::isNotBlank) ?: "操作失败，请重试")
            } finally {
                filesChanged(focusAnchor)
                _state.update { it.copy(busy = null) }
            }
        }
    }

    private fun requireSource(item: FileItem): WritableFileSource =
        checkNotNull(source(item.handle.sourceKey)) { "「${item.name}」的文件源已断开" }
}

internal fun topLevelItems(items: List<FileItem>): List<FileItem> {
    val directories = items.filter { it.kind == FileKind.Directory }.mapTo(hashSetOf()) { it.handle }
    return items.distinctBy { it.handle }.filter { item ->
        var parent = item.handle.path.substringBeforeLast('/', "")
        while (parent.isNotEmpty()) {
            if (item.handle.copy(path = parent) in directories) return@filter false
            parent = parent.substringBeforeLast('/', "")
        }
        true
    }
}

private data class FileBatchResult(val completed: Int, val failed: Int, val detail: String?) {
    fun message(verb: String): String =
        if (failed > 0) "$verb $completed 项，$failed 项未完成。$detail"
        else detail?.let { "$verb $completed 项。$it" } ?: "$verb $completed 项"
}

private suspend fun <T> forEachFile(items: List<T>, action: suspend (T) -> String?): FileBatchResult {
    var completed = 0
    var detail: String? = null
    for (item in items) {
        try {
            val warning = action(item)
            completed++
            if (detail == null && warning != null) detail = warning
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (detail == null) detail = error.message ?: "请检查文件权限或连接"
        }
    }
    return FileBatchResult(completed, items.size - completed, detail)
}
