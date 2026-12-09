package com.hexreviewer.hexeditor.bookmarks

import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList

@Service(Service.Level.PROJECT)
@State(
    name = "ModernHexBookmarks",
    storages = [Storage("modernHexEditorBookmarks.xml")]
)
class HexBookmarkService(
    private val project: Project
) : PersistentStateComponent<HexBookmarkService.State> {

    data class FileBookmarks(
        var fileKey: String = "",
        var items: MutableList<HexBookmark> = ArrayList()
    )

    data class State(
        var files: MutableList<FileBookmarks> = ArrayList()
    )

    fun interface Listener {
        fun onBookmarksChanged(fileKey: String)
    }

    private var myState = State()
    private val listeners = CopyOnWriteArrayList<Listener>()

    override fun getState(): State = myState

    override fun loadState(state: State) {
        myState = state
    }

    fun resolveKey(file: VirtualFile): String {
        val path = file.path
        val base = project.basePath
        if (base != null) {
            runCatching {
                val basePath = Path.of(base).normalize()
                val targetPath = Path.of(path).normalize()
                if (targetPath.startsWith(basePath)) {
                    return basePath.relativize(targetPath).toString().replace('\\', '/')
                }
            }
        }
        return path.replace('\\', '/')
    }

    fun getBookmarks(fileKey: String): List<HexBookmark> {
        val entry = myState.files.firstOrNull { it.fileKey == fileKey } ?: return emptyList()
        return entry.items.sortedBy { it.offset }.map { it.copy() }
    }

    fun addOrUpdate(fileKey: String, bookmark: HexBookmark) {
        val entry = myState.files.firstOrNull { it.fileKey == fileKey }
            ?: FileBookmarks(fileKey).also { myState.files.add(it) }
        val idx = entry.items.indexOfFirst { it.id == bookmark.id }
        if (idx >= 0) {
            entry.items[idx] = bookmark.copy()
        } else {
            entry.items.add(bookmark.copy())
        }
        entry.items.sortBy { it.offset }
        notifyListeners(fileKey)
    }

    fun remove(fileKey: String, bookmarkId: String) {
        val entry = myState.files.firstOrNull { it.fileKey == fileKey } ?: return
        if (entry.items.removeIf { it.id == bookmarkId }) {
            if (entry.items.isEmpty()) {
                myState.files.remove(entry)
            }
            notifyListeners(fileKey)
        }
    }

    fun addListener(listener: Listener) {
        listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    private fun notifyListeners(fileKey: String) {
        for (l in listeners) {
            l.onBookmarksChanged(fileKey)
        }
    }

    companion object {
        @JvmStatic
        fun getInstance(project: Project): HexBookmarkService =
            project.getService(HexBookmarkService::class.java)
    }
}
