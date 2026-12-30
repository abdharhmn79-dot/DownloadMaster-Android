package com.downloadmaster.feature.filemanager

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.downloadmaster.core.common.DownloadLocations
import com.downloadmaster.core.common.DownloadRepository
import com.downloadmaster.core.common.DownloadStatus
import com.downloadmaster.core.common.FileCategory
import com.downloadmaster.core.files.ArchiveEntry
import com.downloadmaster.core.files.ArchiveException
import com.downloadmaster.core.files.ArchiveProblem
import com.downloadmaster.core.files.Archives
import com.downloadmaster.core.files.Bundle
import com.downloadmaster.core.files.Bundles
import com.downloadmaster.core.files.DeviceProfile
import com.downloadmaster.core.files.FileOps
import com.downloadmaster.core.files.FileSystems
import com.downloadmaster.core.files.LocalFileSystem
import com.downloadmaster.core.files.Node
import com.downloadmaster.core.files.Progress
import com.downloadmaster.core.files.SortKey
import com.downloadmaster.core.storage.RootKind
import com.downloadmaster.core.storage.SafFileSystem
import com.downloadmaster.core.storage.StorageRoot
import com.downloadmaster.core.storage.StorageRoots
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class Crumb(val ref: String, val name: String)

data class Clipboard(val refs: List<String>, val move: Boolean)

data class Busy(val bytes: Long, val name: String)

data class ArchiveView(
    val file: File,
    val name: String,
    val entries: List<ArchiveEntry>,
    /** Folder inside the archive being shown. */
    val path: String = "",
)

data class PackageView(
    val source: String,
    val file: File,
    val name: String,
    /** Details of the APK, or of the base APK inside a package. */
    val details: ApkDetails?,
    val bundle: Bundle?,
    val bundleIcon: Bitmap?,
    /** APKs this device needs from a split package. */
    val splits: List<String>,
)

data class FilesState(
    val roots: List<StorageRoot> = emptyList(),
    val categories: Map<FileCategory, List<Node>> = emptyMap(),
    /** Empty on the start page. */
    val crumbs: List<Crumb> = emptyList(),
    val category: FileCategory? = null,
    val nodes: List<Node> = emptyList(),
    val results: List<Node>? = null,
    val query: String = "",
    val selection: Set<String> = emptySet(),
    val sort: SortKey = SortKey.NAME,
    val ascending: Boolean = true,
    val clipboard: Clipboard? = null,
    val busy: Busy? = null,
    val message: Int? = null,
    val archive: ArchiveView? = null,
    val pkg: PackageView? = null,
    /** A file for another app to open. */
    val openRequest: String? = null,
    val needsInstallPermission: Boolean = false,
) {
    /** What the list currently shows. */
    val visible: List<Node>
        get() = results ?: category?.let { categories[it].orEmpty() } ?: nodes
}

private val archiveExtensions = setOf("zip", "rar")

@HiltViewModel
class FilesViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val storageRoots: StorageRoots,
    saf: SafFileSystem,
    repository: DownloadRepository,
    private val locations: DownloadLocations,
    private val inspector: ApkInspector,
) : ViewModel() {
    private val systems = FileSystems(listOf(LocalFileSystem(), saf))
    private val ops = FileOps(systems)
    private val archives = Archives(systems)
    private val mutableState = MutableStateFlow(FilesState())
    val state = mutableState.asStateFlow()

    private val revision = MutableStateFlow(0)
    private var work: Job? = null
    private var listing: Job? = null
    private var searching: Job? = null

    private val cache get() = File(context.cacheDir, "files")

    init {
        viewModelScope.launch(Dispatchers.IO) { cache.deleteRecursively() }
        // Finished downloads appear in their category as soon as they complete.
        val completed = repository.observeDownloads().map { list ->
            list.filter { it.status == DownloadStatus.COMPLETED }.mapNotNull { it.finalPath }
        }.distinctUntilChanged()
        viewModelScope.launch {
            @OptIn(ExperimentalCoroutinesApi::class)
            combine(completed, revision) { paths, _ -> paths }.collectLatest { paths ->
                val groups = withContext(Dispatchers.IO) {
                    val own = storageRoots.list().filter { it.kind != RootKind.PICKED }.map { it.ref }
                    ops.byCategory(own, paths) { ensureActive() }
                }
                mutableState.update { it.copy(categories = groups) }
            }
        }
        refresh()
    }

    fun refresh() {
        revision.update { it + 1 }
        listing?.cancel()
        listing = viewModelScope.launch {
            val current = state.value
            val roots = withContext(Dispatchers.IO) { storageRoots.list() }
            val folder = current.crumbs.lastOrNull()?.ref
            val nodes = if (folder == null) {
                emptyList()
            } else {
                try {
                    withContext(Dispatchers.IO) { ops.list(folder, current.sort, current.ascending) }
                } catch (_: IOException) {
                    mutableState.update { it.copy(message = R.string.files_cannot_open) }
                    emptyList()
                }
            }
            mutableState.update { it.copy(roots = roots, nodes = nodes) }
        }
    }

    private fun show(crumbs: List<Crumb>, category: FileCategory? = null) {
        searching?.cancel()
        mutableState.update {
            it.copy(
                crumbs = crumbs, category = category, nodes = emptyList(),
                selection = emptySet(), query = "", results = null,
            )
        }
        refresh()
    }

    fun openRoot(root: StorageRoot, label: String) = show(listOf(Crumb(root.ref, label)))

    fun openCategory(category: FileCategory) = show(emptyList(), category)

    fun up() = show(state.value.crumbs.dropLast(1))

    fun open(node: Node) {
        if (node.isDirectory) {
            val crumbs = state.value.crumbs.ifEmpty { listOf(Crumb(node.ref, node.name)) }
            show(if (crumbs.last().ref == node.ref) crumbs else crumbs + Crumb(node.ref, node.name))
        } else {
            openFile(node.ref, node.name)
        }
    }

    fun openFile(ref: String, knownName: String? = null) {
        viewModelScope.launch {
            val name = knownName ?: withContext(Dispatchers.IO) { runCatching { ops.node(ref)?.name }.getOrNull() }
            if (name == null) {
                mutableState.update { it.copy(message = R.string.files_missing) }
                return@launch
            }
            when (val extension = name.substringAfterLast('.', "").lowercase()) {
                in archiveExtensions -> openArchive(ref, name)
                "apk", in Bundles.extensions -> openPackage(ref, name, extension)
                else -> mutableState.update { it.copy(openRequest = ref) }
            }
        }
    }

    fun openRequestHandled(opened: Boolean) {
        mutableState.update { it.copy(openRequest = null, message = if (opened) it.message else R.string.files_no_app) }
    }

    /** Readers that need a real file get a private copy of documents. */
    private fun asFile(ref: String, name: String, progress: Progress): File {
        if (ref.startsWith("/")) return File(ref)
        val directory = File(cache, "${ref.hashCode()}").apply { mkdirs() }
        val copy = File(directory, name)
        systems.of(ref).input(ref).use { input ->
            copy.outputStream().use { FileOps.pipe(input, it, name, progress) }
        }
        return copy
    }

    private fun openArchive(ref: String, name: String) = operate(done = null) { progress ->
        val file = asFile(ref, name, progress)
        val entries = archives.list(file)
        mutableState.update { it.copy(archive = ArchiveView(file, name, entries)) }
    }

    fun browseArchive(path: String) {
        mutableState.update { it.copy(archive = it.archive?.copy(path = path)) }
    }

    fun closeArchive() {
        mutableState.update { it.copy(archive = null) }
    }

    /** Extracts into a new folder next to where the user is, so nothing gets mixed up. */
    fun extract(within: String) {
        val archive = state.value.archive ?: return
        val target = currentFolder() ?: state.value.roots.firstOrNull()?.ref ?: return
        closeArchive()
        operate(done = R.string.files_extracted) { progress ->
            val name = FileOps.unusedName(
                ops.list(target).mapTo(HashSet()) { it.name },
                archive.name.substringBeforeLast('.').ifBlank { "archive" },
                isDirectory = true,
            )
            val folder = ops.createFolder(target, name)
            val free = if (folder.ref.startsWith("/")) File(folder.ref).usableSpace else Long.MAX_VALUE
            archives.extract(archive.file, folder.ref, within, progress, free)
        }
    }

    private fun currentFolder(): String? = state.value.crumbs.lastOrNull()?.ref

    private fun openPackage(ref: String, name: String, extension: String) = operate(done = null) { progress ->
        val file = asFile(ref, name, progress)
        val view = if (extension == "apk") {
            PackageView(ref, file, name, inspector.inspect(file), null, null, emptyList())
        } else {
            val bundle = Bundles.read(file)
            val splits = Bundles.select(bundle.apks, deviceProfile())
            var details: ApkDetails? = null
            var icon: Bitmap? = null
            ZipFile(file).use { zip ->
                val base = splits.firstOrNull { it.substringAfterLast('/') in setOf("base.apk", "base-master.apk") }
                    ?: bundle.packageName?.let { id -> splits.firstOrNull { it == "$id.apk" } }
                base?.let { entry ->
                    val temporary = File(cache, "base.apk").apply { parentFile?.mkdirs() }
                    zip.getInputStream(zip.getEntry(entry)).use { input ->
                        temporary.outputStream().use { input.copyTo(it) }
                    }
                    details = inspector.inspect(temporary)
                }
                bundle.iconEntry?.let { entry ->
                    icon = zip.getInputStream(zip.getEntry(entry)).use { BitmapFactory.decodeStream(it) }
                }
            }
            PackageView(ref, file, name, details, bundle, icon, splits)
        }
        mutableState.update { it.copy(pkg = view) }
    }

    private fun deviceProfile(): DeviceProfile {
        val locales = context.resources.configuration.locales
        return DeviceProfile(
            Build.SUPPORTED_ABIS.toList(),
            context.resources.displayMetrics.densityDpi,
            (0 until locales.size()).map { locales[it].language },
        )
    }

    fun closePackage() {
        mutableState.update { it.copy(pkg = null) }
    }

    fun install() {
        val view = state.value.pkg ?: return
        if (!Installer.allowed(context)) {
            mutableState.update { it.copy(needsInstallPermission = true) }
            return
        }
        closePackage()
        operate(done = null) {
            if (view.bundle == null) {
                Installer.installApk(context, uriFor(view.source))
            } else {
                Installer.installSplits(context, view.file, view.splits)
            }
        }
    }

    fun installPermissionHandled() {
        mutableState.update { it.copy(needsInstallPermission = false) }
    }

    fun uriFor(ref: String): Uri = if (ref.startsWith("content://")) {
        Uri.parse(ref)
    } else {
        FileProvider.getUriForFile(context, "${context.packageName}.files", File(ref))
    }

    /** Null when a folder is selected, which other apps cannot receive. */
    fun shareIntent(refs: List<String>): Intent? {
        val nodes = refs.mapNotNull { runCatching { ops.node(it) }.getOrNull() }
        if (nodes.isEmpty() || nodes.any { it.isDirectory }) {
            mutableState.update { it.copy(message = R.string.files_share_folders) }
            return null
        }
        return try {
            val uris = ArrayList(nodes.map { uriFor(it.ref) })
            val send = if (uris.size == 1) {
                Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.first())
            } else {
                Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            }
            val extensions = nodes.map { it.name.substringAfterLast('.', "").lowercase() }
            send.type = if (extensions.all { it == "apk" }) "application/vnd.android.package-archive" else "*/*"
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            Intent.createChooser(send, null)
        } catch (_: IllegalArgumentException) {
            mutableState.update { it.copy(message = R.string.files_failed) }
            null
        }
    }

    fun toggle(ref: String) {
        mutableState.update {
            it.copy(selection = if (ref in it.selection) it.selection - ref else it.selection + ref)
        }
    }

    fun selectAll() {
        mutableState.update { state -> state.copy(selection = state.visible.mapTo(HashSet()) { it.ref }) }
    }

    fun clearSelection() {
        mutableState.update { it.copy(selection = emptySet()) }
    }

    fun sortBy(key: SortKey) {
        mutableState.update {
            it.copy(sort = key, ascending = if (it.sort == key) !it.ascending else true)
        }
        refresh()
    }

    fun search(query: String) {
        mutableState.update { it.copy(query = query, selection = emptySet()) }
        searching?.cancel()
        if (query.isBlank()) {
            mutableState.update { it.copy(results = null) }
            return
        }
        searching = viewModelScope.launch {
            val current = state.value
            val found = withContext(Dispatchers.IO) {
                val roots = current.crumbs.lastOrNull()?.let { listOf(it.ref) }
                    ?: current.roots.map { it.ref }
                ops.search(roots, query) { ensureActive() }
            }
            mutableState.update { it.copy(results = FileOps.sorted(found, it.sort, it.ascending)) }
        }
    }

    fun addRoot(tree: Uri) {
        runCatching { storageRoots.add(tree) }
        refresh()
    }

    fun removeRoot(root: StorageRoot) {
        storageRoots.remove(root.ref)
        refresh()
    }

    fun copySelection(move: Boolean) {
        mutableState.update { it.copy(clipboard = Clipboard(it.selection.toList(), move), selection = emptySet()) }
    }

    fun clearClipboard() {
        mutableState.update { it.copy(clipboard = null) }
    }

    fun paste() {
        val clipboard = state.value.clipboard ?: return
        val target = currentFolder() ?: return
        operate(done = R.string.files_done) { progress ->
            if (clipboard.move) {
                ops.move(clipboard.refs, target, progress).forEach { locations.relocate(it.from, it.to) }
            } else {
                ops.copy(clipboard.refs, target, progress)
            }
            mutableState.update { it.copy(clipboard = null) }
        }
    }

    fun createFolder(name: String) {
        val folder = currentFolder() ?: return
        operate(done = null) { ops.createFolder(folder, name) }
    }

    fun rename(ref: String, name: String) {
        clearSelection()
        operate(done = null) {
            val moved = ops.rename(ref, name)
            locations.relocate(moved.from, moved.to)
        }
    }

    fun delete(refs: List<String>) {
        clearSelection()
        operate(done = R.string.files_deleted) { progress ->
            refs.forEach {
                ops.delete(listOf(it), progress)
                locations.relocate(it, null)
            }
        }
    }

    fun zip(refs: List<String>, name: String) {
        val folder = currentFolder() ?: state.value.roots.firstOrNull()?.ref ?: return
        clearSelection()
        operate(done = R.string.files_done) { progress -> archives.createZip(refs, folder, name, progress) }
    }

    fun cancelWork() {
        work?.cancel()
    }

    fun dismissMessage() {
        mutableState.update { it.copy(message = null) }
    }

    /** Runs one file operation at a time on a background thread, cancellable and with progress. */
    private fun operate(done: Int?, block: suspend (Progress) -> Unit) {
        if (work?.isActive == true) {
            mutableState.update { it.copy(message = R.string.files_busy) }
            return
        }
        work = viewModelScope.launch {
            mutableState.update { it.copy(busy = Busy(0, "")) }
            val message = try {
                withContext(Dispatchers.IO) {
                    var shownAt = 0L
                    block(
                        Progress { bytes, name ->
                            ensureActive()
                            val now = System.nanoTime()
                            if (now - shownAt > 200_000_000) {
                                shownAt = now
                                mutableState.update { it.copy(busy = Busy(bytes, name)) }
                            }
                        },
                    )
                }
                done
            } catch (cancelled: CancellationException) {
                mutableState.update { it.copy(busy = null) }
                refresh()
                throw cancelled
            } catch (error: ArchiveException) {
                when (error.problem) {
                    ArchiveProblem.PASSWORD -> R.string.files_password
                    ArchiveProblem.RAR5 -> R.string.files_rar5
                    ArchiveProblem.DAMAGED -> R.string.files_damaged
                    ArchiveProblem.TOO_BIG -> R.string.files_no_space
                }
            } catch (_: IOException) {
                R.string.files_failed
            } catch (_: SecurityException) {
                R.string.files_failed
            } catch (_: IllegalArgumentException) {
                R.string.files_failed
            }
            mutableState.update { it.copy(busy = null, message = message) }
            refresh()
        }
    }
}
