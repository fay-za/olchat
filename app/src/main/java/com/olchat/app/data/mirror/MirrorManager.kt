package com.olchat.app.data.mirror

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.olchat.app.data.db.AppDatabase
import com.olchat.app.data.db.CharacterEntity
import com.olchat.app.data.db.ChatEntity
import com.olchat.app.data.db.ChatScenarioStateEntity
import com.olchat.app.data.db.MessageEntity
import com.olchat.app.data.db.PersonaEntity
import com.olchat.app.data.db.PinnedMemoryEntity
import com.olchat.app.data.settings.AppSettings
import com.olchat.app.data.settings.SettingsRepository
import com.olchat.app.data.storage.FileStore
import com.olchat.app.di.IoDispatcher
import com.olchat.app.domain.util.AppClock
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream
import javax.inject.Inject
import javax.inject.Singleton

/** Storage Access Framework implementation. No broad storage permissions are used anywhere. */
class SafFolderFs(private val context: Context, uri: Uri) : FolderFs {
    private val root: DocumentFile = DocumentFile.fromTreeUri(context, uri)?.takeIf { it.isDirectory } ?: throw IOException("The chosen folder is no longer available.")
    private val resolver get() = context.contentResolver
    private val dirCache = HashMap<String, DocumentFile?>()

    private fun dir(path: String, create: Boolean): DocumentFile? {
        if (path.isEmpty()) return root
        dirCache[path]?.let { return it }
        val parentPath = path.substringBeforeLast('/', "")
        val name = path.substringAfterLast('/')
        val parent = dir(parentPath, create) ?: return null
        var found = parent.findFile(name)?.takeIf { it.isDirectory }
        if (found == null && create) {
            if (!root.canWrite()) throw IOException("The OLChat folder is read-only.")
            found = parent.createDirectory(name)
        }
        dirCache[path] = found
        return found
    }

    private fun parentAndName(path: String): Pair<String, String> = path.substringBeforeLast('/', "") to path.substringAfterLast('/')

    override fun read(path: String): ByteArray? {
        val (parent, name) = parentAndName(path)
        val file = dir(parent, create = false)?.findFile(name)?.takeIf { it.isFile } ?: return null
        return runCatching { resolver.openInputStream(file.uri)?.use { it.readBytes() } }.getOrNull()
    }

    override fun write(path: String, bytes: ByteArray) {
        val (parent, name) = parentAndName(path)
        val d = dir(parent, create = true) ?: throw IOException("Cannot open folder for $path")
        d.findFile("$name.tmp")?.delete()
        val tmp = d.createFile(mimeFor(name), "$name.tmp") ?: d.createFile("application/octet-stream", "$name.tmp") ?: throw IOException("Cannot create $path")
        resolver.openOutputStream(tmp.uri, "wt")?.use { out: OutputStream -> out.write(bytes); out.flush() } ?: run { tmp.delete(); throw IOException("Cannot write $path") }
        d.findFile(name)?.delete()
        if (!tmp.renameTo(name)) {
            tmp.delete()
            throw IOException("Cannot finalize $path")
        }
    }

    override fun delete(path: String) {
        val (parent, name) = parentAndName(path)
        dir(parent, create = false)?.findFile(name)?.delete()
    }

    override fun list(dir: String): List<String> = dir(dir, create = false)?.listFiles()?.filter { it.isFile }?.mapNotNull { it.name }?.sorted().orEmpty()

    override fun exists(path: String): Boolean {
        val (parent, name) = parentAndName(path)
        return dir(parent, create = false)?.findFile(name)?.exists() == true
    }

    override fun size(path: String): Long {
        val (parent, name) = parentAndName(path)
        return dir(parent, create = false)?.findFile(name)?.length() ?: 0L
    }

    override fun totalSize(): Long = walkSize(root)

    private fun walkSize(d: DocumentFile): Long {
        var total = 0L
        d.listFiles().forEach { f -> total += if (f.isDirectory) walkSize(f) else f.length() }
        return total
    }

    private fun mimeFor(name: String) = when {
        name.endsWith(".json") -> "application/json"
        name.endsWith(".jpg") -> "image/jpeg"
        name.endsWith(".png") -> "image/png"
        else -> "application/octet-stream"
    }
}

enum class FolderState { NOT_CHOSEN, PERMISSION_LOST, READY }
data class RestoreReport(val restored: MirrorScan, val mode: RestoreMode)

/**
 * Coordinates the folder mirror: atomic per-file backup (debounced), folder status, restore (merge or replace)
 * and "Delete saved data". The folder is a durable user-visible mirror; Room stays the working database.
 */
@Singleton
class MirrorManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: AppDatabase,
    private val settingsRepo: SettingsRepository,
    private val files: FileStore,
    private val clock: AppClock,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    private val scope = CoroutineScope(SupervisorJob() + io)
    private val triggers = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val writerLock = Any()

    init {
        @OptIn(FlowPreview::class)
        scope.launch { triggers.debounce(1500).collect { request -> autoBackup() } }
    }

    /** Call after data changes; backup is debounced (1.5 s) and runs off the main thread. */
    fun requestBackup() {
        triggers.tryEmit(Unit)
    }

    private suspend fun autoBackup() {
        val s = settingsRepo.current()
        if (!s.folderAutoSave) return
        if (folderState(s) != FolderState.READY) return
        runCatching { backupNow() }
    }

    fun folderState(settings: AppSettings): FolderState {
        val uri = settings.mirrorFolderUri ?: return FolderState.NOT_CHOSEN
        val ok = context.contentResolver.persistedUriPermissions.any { it.uri.toString() == uri && it.isReadPermission && it.isWritePermission }
        return if (ok) FolderState.READY else FolderState.PERMISSION_LOST
    }

    private suspend fun fs(uriString: String? = null): FolderFs? {
        val uri = uriString ?: settingsRepo.current().mirrorFolderUri ?: return null
        return withContext(io) { runCatching { SafFolderFs(context, Uri.parse(uri)) }.getOrNull() }
    }

    suspend fun folderSizeBytes(): Long = fs()?.let { withContext(io) { runCatching { it.totalSize() }.getOrNull() } } ?: 0L

    suspend fun buildSnapshot(): MirrorSnapshot {
        val now = clock.now()
        val chars = db.characters().getAll()
        val characterFiles = ArrayList<CharacterFile>()
        val characterAvatars = HashMap<String, ByteArray>()
        for (c in chars) {
            val bytes = if (c.deleted) null else files.readBytes(c.avatarPath)
            val avatarPath = if (bytes != null) "characters/${c.id}.jpg" else null
            if (bytes != null && avatarPath != null) characterAvatars[avatarPath] = bytes
            characterFiles.add(c.toMirrorFile(avatarPath))
        }
        val messages = db.messages().getAll().groupBy { it.chatId }
        val pinned = db.pinnedMemories().getAll().groupBy { it.chatId }
        val states = db.chatScenarioStates().getAll().associateBy { it.chatId }
        val chats = db.chats().getAll().map { chat ->
            ChatFile(chat = chat, messages = messages[chat.id].orEmpty(), pinned = pinned[chat.id].orEmpty(), scenarioState = states[chat.id])
        }
        val personaFiles = ArrayList<PersonaFile>()
        val personaAvatars = HashMap<String, ByteArray>()
        for (p in db.personas().getAll()) {
            val bytes = if (p.deleted) null else files.readBytes(p.avatarPath)
            val avatarPath = if (bytes != null) "personas/${p.id}.jpg" else null
            if (bytes != null && avatarPath != null) personaAvatars[avatarPath] = bytes
            personaFiles.add(PersonaFile(persona = p, avatarFile = avatarPath))
        }
        return MirrorSnapshot(
            characters = characterFiles, characterAvatars = characterAvatars, chats = chats, personas = personaFiles, personaAvatars = personaAvatars,
            scenarios = db.scenarios().getAll(), themes = db.themes().getAll(), providers = db.providerConfigs().getAll(),
            settings = settingsRepo.current(), exportedAt = now,
        )
    }

    suspend fun backupNow(uriString: String? = null): BackupReport? = withContext(io) {
        val folder = fs(uriString) ?: return@withContext null
        val snapshot = buildSnapshot()
        synchronized(writerLock) { MirrorWriter(folder).backup(snapshot) }
    }

    suspend fun scan(uriString: String? = null): MirrorScan? = withContext(io) {
        val folder = fs(uriString) ?: return@withContext null
        runCatching { MirrorWriter(folder).scan() }.getOrNull()
    }

    suspend fun databaseHasData(): Boolean = db.characters().count() > 0 || db.chats().count() > 0

    /** Launch/folder-pick check: does the chosen folder contain OLChat data, and what should be offered? */
    suspend fun restoreOffer(uriString: String? = null): Pair<RestoreOffer, MirrorScan?> {
        val scan = scan(uriString) ?: return RestoreOffer.NONE to null
        return RestorePlanner.decide(databaseHasData(), scan.hasData) to scan
    }

    /** Applies a scanned folder to Room. [RestoreMode.REPLACE] wipes local tables first; [RestoreMode.MERGE] is last-write-wins per id. */
    suspend fun restore(scan: MirrorScan, mode: RestoreMode): RestoreReport = withContext(io) {
        if (mode == RestoreMode.REPLACE) db.clearAllTables()

        // characters (cards + avatars)
        val remoteChars = scan.characters.map { f ->
            val bytes = f.meta.avatarFile?.let { scan.characterAvatars[it] }
            val avatarPath = if (bytes != null && !f.deleted) files.saveAvatarBytes(bytes) else null
            f.toEntity(avatarPath)
        }
        val chars = if (mode == RestoreMode.REPLACE) remoteChars else {
            val local = db.characters().getAll()
            val localById = local.associateBy { it.id }
            MirrorMerger.merge(local, remoteChars, { it.id }, { it.updatedAt }).map { merged ->
                val l = localById[merged.id]
                // keep the local avatar file if the local row won and it still exists
                if (l != null && merged === l && l.avatarPath != null && files.readBytes(l.avatarPath) != null) l else merged
            }
        }
        db.characters().upsertAll(chars)

        val remotePersonas = scan.personas.map { f ->
            val bytes = f.avatarFile?.let { scan.personaAvatars[it] }
            f.persona.copy(avatarPath = if (bytes != null && !f.persona.deleted) files.saveAvatarBytes(bytes) else null)
        }
        val personas = if (mode == RestoreMode.REPLACE) remotePersonas else MirrorMerger.merge(db.personas().getAll(), remotePersonas, { it.id }, { it.updatedAt })
        db.personas().upsertAll(personas)

        val remoteChats = scan.chats.map { it.chat }
        val chats = if (mode == RestoreMode.REPLACE) remoteChats else MirrorMerger.merge(db.chats().getAll(), remoteChats, { it.id }, { it.updatedAt })
        db.chats().upsertAll(chats)

        val remoteMessages = scan.chats.flatMap { it.messages }
        val messages = if (mode == RestoreMode.REPLACE) remoteMessages else MirrorMerger.merge(db.messages().getAll(), remoteMessages, { it.id }, { it.updatedAt })
        db.messages().upsertAll(messages)

        val remotePinned = scan.chats.flatMap { it.pinned }
        val pinned = if (mode == RestoreMode.REPLACE) remotePinned else MirrorMerger.merge(db.pinnedMemories().getAll(), remotePinned, { it.id }, { it.updatedAt })
        db.pinnedMemories().upsertAll(pinned)

        val remoteStates = scan.chats.mapNotNull { it.scenarioState }
        val states = if (mode == RestoreMode.REPLACE) remoteStates else MirrorMerger.merge(db.chatScenarioStates().getAll(), remoteStates, { it.id }, { it.updatedAt })
        db.chatScenarioStates().upsertAll(states)

        val scenarios = if (mode == RestoreMode.REPLACE) scan.scenarios else MirrorMerger.merge(db.scenarios().getAll(), scan.scenarios, { it.id }, { it.updatedAt })
        db.scenarios().upsertAll(scenarios)

        val themes = if (mode == RestoreMode.REPLACE) scan.themes else MirrorMerger.merge(db.themes().getAll(), scan.themes, { it.id }, { it.updatedAt })
        db.themes().upsertAll(themes)

        val providers = if (mode == RestoreMode.REPLACE) scan.providers else MirrorMerger.merge(db.providerConfigs().getAll(), scan.providers, { it.id }, { it.updatedAt })
        db.providerConfigs().upsertAll(providers)

        scan.settings?.let { remote ->
            val current = settingsRepo.current()
            // The folder binding itself is per-device and never overwritten by a restore.
            settingsRepo.restoreSettings(remote.copy(mirrorFolderUri = current.mirrorFolderUri, folderPromptDismissed = current.folderPromptDismissed, folderAutoSave = current.folderAutoSave))
        }
        RestoreReport(scan, mode)
    }

    suspend fun deleteSavedData(onlyChats: Boolean) = withContext(io) {
        val folder = fs() ?: return@withContext
        synchronized(writerLock) { MirrorWriter(folder).deleteSavedData(onlyChats) }
    }

    /** Writes the manifest counts after a partial delete so the folder stays consistent. */
    suspend fun refreshManifest() {
        runCatching { backupNow() }
    }
}
