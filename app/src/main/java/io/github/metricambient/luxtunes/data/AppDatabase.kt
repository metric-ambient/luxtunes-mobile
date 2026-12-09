package io.github.metricambient.luxtunes.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

/** A playlist folder: LuxTunes' (or made on the phone). `parentId`: the folder it is in (null: the top level). */
data class PlaylistFolder(val id: String, val name: String, val parentId: String?, val onPhone: Boolean = false, val changed: Boolean = false)

/** A folder made, renamed, moved, or deleted on the phone, waiting to go to LuxTunes ("create", "update", "delete"). */
data class FolderEdit(
    val id: String,
    val action: String,
    val name: String = "",
    val parent: String? = null,
    val created: Long = System.currentTimeMillis(),
    val state: Int = PlaylistEdit.NEW,
)

/** A playlist change made on the phone, waiting to go to LuxTunes (changes.json v2). */
data class PlaylistEdit(
    val id: String,
    val action: String,                 // "create", "update" or "delete"
    val name: String = "",
    val isSmart: Boolean = false,
    val items: List<String> = emptyList(),
    val smartInfo: ByteArray? = null,
    val smartCriteria: ByteArray? = null,
    val created: Long = System.currentTimeMillis(),
    val folder: String? = null,         // the folder it goes in (null: the top level)…
    val moved: Boolean = false,         // …sent only when it moved (or was made in a folder)
    val state: Int = NEW,
) {
    companion object {
        const val NEW = 0           // changed since changes.json was last written
        const val WRITTEN = 1       // in changes.json, waiting for LuxTunes
        const val DELIVERED = 2     // LuxTunes took it; dropped when its new library.db arrives
    }
}

/**
 * The app's own database (in its private storage). It holds a copy of the
 * library LuxTunes synced, plus what happened on the phone and hasn't reached
 * LuxTunes yet: plays, skips, and ratings (`pending`) and playlist changes
 * (`playlist_edits`). The copy is replaced whenever LuxTunes writes a new
 * library.db; the other two only shrink once LuxTunes has taken the changes.
 */
class AppDatabase(context: Context) : SQLiteOpenHelper(context, "app.db", null, 13) {

    override fun onCreate(db: SQLiteDatabase) {
        createLibraryTables(db)
        db.execSQL(
            """CREATE TABLE pending (
                id TEXT PRIMARY KEY, plays INTEGER, last_played INTEGER, skips INTEGER,
                last_skipped INTEGER, rating INTEGER, sent_plays INTEGER, sent_skips INTEGER,
                sent_rating INTEGER)"""
        )
        db.execSQL("CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT)")
        createEditTable(db)
        createPhoneTrackTable(db)
        createTagEditTable(db)
        createPodcastTables(db)
        createPositionTable(db)
        createFolderTables(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 3) {
            // The library copy gets every column (smart rules test them): rebuild it
            // and take library.db in again at the next refresh.
            db.execSQL("DROP TABLE IF EXISTS tracks")
            db.execSQL("DROP TABLE IF EXISTS playlists")
            db.execSQL("DROP TABLE IF EXISTS playlist_items")
            createLibraryTables(db)
            db.delete("meta", "key = ?", arrayOf("imported_stamp"))
            createEditTable(db)
            if (oldVersion == 2) movePhonePlaylists(db)
        } else if (oldVersion < 4) {
            // LuxTunes 0.7.0: a song's own equalizer preset. Take library.db in again.
            db.execSQL("ALTER TABLE tracks ADD COLUMN equalizer")
            db.delete("meta", "key = ?", arrayOf("imported_stamp"))
        }
        if (oldVersion < 5) createPhoneTrackTable(db)
        if (oldVersion < 6) createTagEditTable(db)
        if (oldVersion < 7) {
            // LuxTunes 0.8.5: timed lyrics. Take library.db in again.
            addColumn(db, "tracks", "synced_lyrics")
            addColumn(db, "phone_tracks", "synced_lyrics")
            db.delete("meta", "key = ?", arrayOf("imported_stamp"))
        }
        if (oldVersion < 8) {
            // LuxTunes' Featured Artist. Take library.db in again.
            addColumn(db, "tracks", "featured_artist")
            addColumn(db, "phone_tracks", "featured_artist")
            db.delete("meta", "key = ?", arrayOf("imported_stamp"))
        }
        if (oldVersion < 9) {
            // LuxTunes 0.9.2: a song's Artists ("Lümen; Grayfield"). Take library.db in again.
            addColumn(db, "tracks", "artists")
            addColumn(db, "phone_tracks", "artists")
            db.delete("meta", "key = ?", arrayOf("imported_stamp"))
        }
        if (oldVersion < 10) {
            // Podcasts on the phone. Take library.db in again (its podcast_feeds).
            createPodcastTables(db)
            db.delete("meta", "key = ?", arrayOf("imported_stamp"))
        }
        if (oldVersion < 11) {
            // LuxTunes 0.9.9: where you stopped, and each episode's plays and place. Take library.db in again.
            createPositionTable(db)
            for (c in listOf("plays", "position", "removed")) addColumn(db, "podcast_episodes", c)
            db.delete("meta", "key = ?", arrayOf("imported_stamp"))
        }
        if (oldVersion < 12) {
            // LuxTunes 0.9.9: playlist folders. Take library.db in again.
            createFolderTables(db)
            db.delete("meta", "key = ?", arrayOf("imported_stamp"))
        }
        if (oldVersion < 13) {
            // "Part of a gapless album" (no crossfade between its songs). Take library.db in again.
            addColumn(db, "tracks", "part_of_gapless_album")
            addColumn(db, "phone_tracks", "part_of_gapless_album")
            db.delete("meta", "key = ?", arrayOf("imported_stamp"))
        }
    }

    /**
     * Playlist folders: LuxTunes' (a copy from library.db, with each playlist's folder_id),
     * and folders made, renamed, moved, or deleted on the phone, waiting to go to LuxTunes.
     */
    private fun createFolderTables(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS playlist_folders (id TEXT PRIMARY KEY, name TEXT, parent_id TEXT, position INTEGER)")
        db.execSQL("CREATE TABLE IF NOT EXISTS folder_edits (id TEXT PRIMARY KEY, action TEXT, name TEXT, parent_id TEXT, " +
            "created INTEGER, state INTEGER)")
        addColumn(db, "playlists", "folder_id")
        addColumn(db, "playlist_edits", "folder_id")
        addColumn(db, "playlist_edits", "moved")
    }

    /**
     * Where you stopped in a podcast or audiobook on the phone (ms, from the file's start),
     * with its state for LuxTunes (as playlist edits: new, in changes.json, taken).
     */
    private fun createPositionTable(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS positions (id TEXT PRIMARY KEY, position INTEGER, state INTEGER)")
    }

    /** Add a column unless the table already has it. */
    private fun addColumn(db: SQLiteDatabase, table: String, column: String) {
        val have = db.rawQuery("PRAGMA table_info($table)", null).use { c ->
            buildSet { while (c.moveToNext()) add(c.getString(1)) }
        }
        if (column !in have) db.execSQL("ALTER TABLE $table ADD COLUMN $column")
    }

    /** Song details changed on the phone (TagEdit), as JSON, with their state. */
    private fun createTagEditTable(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS tag_edits (id TEXT PRIMARY KEY, fields TEXT, state INTEGER, created INTEGER)")
    }

    private fun createLibraryTables(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE tracks (id TEXT PRIMARY KEY, path TEXT NOT NULL, artwork TEXT, " +
            TRACK_COLUMNS.joinToString(", ") + ")")
        db.execSQL("CREATE TABLE playlists (id TEXT PRIMARY KEY, name TEXT, is_smart INTEGER, position INTEGER, " +
            "smart_info BLOB, smart_criteria BLOB)")
        db.execSQL("CREATE TABLE playlist_items (playlist_id TEXT, position INTEGER, track_id TEXT)")
        db.execSQL("CREATE TABLE reference_playlists (id TEXT PRIMARY KEY, name TEXT, is_smart INTEGER, is_folder INTEGER)")
        db.execSQL("CREATE TABLE reference_items (playlist_id TEXT, track_id TEXT)")
    }

    /**
     * Songs added on the phone (Add Folder to Library), waiting to go to LuxTunes:
     * the same columns as `tracks`, plus their state (as playlist edits: new, in
     * changes.json, taken by LuxTunes) and when they were added.
     */
    private fun createPhoneTrackTable(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS phone_tracks (id TEXT PRIMARY KEY, path TEXT NOT NULL, artwork TEXT, " +
            TRACK_COLUMNS.joinToString(", ") + ", state INTEGER, created INTEGER)")
    }

    /**
     * Podcasts: LuxTunes' subscriptions and the episodes their feeds list (a copy from
     * library.db, replaced at each sync); what the phone read itself (phone_podcast_*);
     * subscribe and unsubscribe made on the phone, waiting to go to LuxTunes; and, for an
     * episode downloaded on the phone, its feed, its guid, its date, and its description.
     */
    private fun createPodcastTables(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS podcast_feeds (url TEXT PRIMARY KEY, title TEXT, author TEXT, " +
            "description TEXT, image_url TEXT, added TEXT)")
        db.execSQL("CREATE TABLE IF NOT EXISTS podcast_episodes (feed_url TEXT, guid TEXT, title TEXT, description TEXT, " +
            "url TEXT, published TEXT, size INTEGER, duration INTEGER, track_id TEXT, plays INTEGER, position INTEGER, " +
            "removed TEXT, PRIMARY KEY (feed_url, guid))")
        db.execSQL("CREATE TABLE IF NOT EXISTS phone_podcast_feeds (url TEXT PRIMARY KEY, title TEXT, author TEXT, " +
            "description TEXT, image_url TEXT, last_checked TEXT, last_error TEXT)")
        db.execSQL("CREATE TABLE IF NOT EXISTS phone_podcast_episodes (feed_url TEXT, guid TEXT, title TEXT, description TEXT, " +
            "url TEXT, published TEXT, size INTEGER, duration INTEGER, kind TEXT, track_id TEXT, PRIMARY KEY (feed_url, guid))")
        db.execSQL("CREATE TABLE IF NOT EXISTS podcast_subscriptions (url TEXT PRIMARY KEY, action TEXT, title TEXT, created INTEGER)")
        for (c in PHONE_PODCAST_COLUMNS) addColumn(db, "phone_tracks", c)
    }

    private fun createEditTable(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE playlist_edits (
                id TEXT PRIMARY KEY, action TEXT, name TEXT, is_smart INTEGER, items TEXT,
                smart_info BLOB, smart_criteria BLOB, created INTEGER, state INTEGER)"""
        )
    }

    /** Milestone 2's phone playlists become "create" edits, so they go to LuxTunes too. */
    private fun movePhonePlaylists(db: SQLiteDatabase) {
        val items = mutableMapOf<String, MutableList<String>>()
        db.rawQuery("SELECT playlist_id, track_id FROM phone_playlist_items ORDER BY playlist_id, position", null).use { c ->
            while (c.moveToNext()) items.getOrPut(c.getString(0)) { mutableListOf() } += c.getString(1)
        }
        db.rawQuery("SELECT id, name, created FROM phone_playlists", null).use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                writeEdit(db, PlaylistEdit(id, "create", c.getString(1) ?: "Playlist", false,
                    items[id].orEmpty(), created = c.getLong(2)))
            }
        }
        db.execSQL("DROP TABLE IF EXISTS phone_playlists")
        db.execSQL("DROP TABLE IF EXISTS phone_playlist_items")
    }

    // ---- Small settings and markers ----------------------------------------------

    fun meta(key: String): String? =
        readableDatabase.rawQuery("SELECT value FROM meta WHERE key = ?", arrayOf(key)).use {
            if (it.moveToFirst()) it.getString(0) else null
        }

    fun setMeta(key: String, value: String?) {
        if (value == null) writableDatabase.delete("meta", "key = ?", arrayOf(key))
        else writableDatabase.insertWithOnConflict(
            "meta", null,
            ContentValues().apply { put("key", key); put("value", value) },
            SQLiteDatabase.CONFLICT_REPLACE,
        )
    }

    // ---- The library copy ------------------------------------------------------------

    private fun copyRows(src: SQLiteDatabase, db: SQLiteDatabase, table: String, columns: List<String>) {
        val have = src.rawQuery("PRAGMA table_info($table)", null).use { c ->
            buildSet { while (c.moveToNext()) add(c.getString(1)) }
        }
        val wanted = columns.filter { it in have }
        if (wanted.isEmpty()) return
        src.rawQuery("SELECT ${wanted.joinToString(", ")} FROM $table", null).use { c ->
            while (c.moveToNext()) {
                val values = ContentValues()
                wanted.forEachIndexed { i, name ->
                    when (c.getType(i)) {
                        Cursor.FIELD_TYPE_INTEGER -> values.put(name, c.getLong(i))
                        Cursor.FIELD_TYPE_FLOAT -> values.put(name, c.getDouble(i))
                        Cursor.FIELD_TYPE_NULL -> values.putNull(name)
                        Cursor.FIELD_TYPE_BLOB -> values.put(name, c.getBlob(i))
                        else -> values.put(name, c.getString(i))
                    }
                }
                db.insertWithOnConflict(table, null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }
        }
    }

    /**
     * Replace the library copy with a library.db from LuxTunes (already copied to
     * private storage). Returns its info table. Columns or tables it doesn't have
     * (an older LuxTunes) are left empty.
     */
    fun importLibrary(source: File): Map<String, String> {
        val src = SQLiteDatabase.openDatabase(source.path, null, SQLiteDatabase.OPEN_READONLY)
        try {
            val info = mutableMapOf<String, String>()
            src.rawQuery("SELECT key, value FROM info", null).use { c ->
                while (c.moveToNext()) info[c.getString(0)] = c.getString(1) ?: ""
            }
            val tables = src.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table'", null).use { c ->
                buildSet { while (c.moveToNext()) add(c.getString(0)) }
            }
            val db = writableDatabase
            db.beginTransaction()
            try {
                for (t in listOf("tracks", "playlists", "playlist_items", "reference_playlists", "reference_items", "playlist_folders")) {
                    db.delete(t, null, null)
                }
                copyRows(src, db, "tracks", listOf("id", "path", "artwork") + TRACK_COLUMNS)
                copyRows(src, db, "playlists", listOf("id", "name", "is_smart", "position", "smart_info", "smart_criteria", "folder_id"))
                if ("playlist_folders" in tables) copyRows(src, db, "playlist_folders", listOf("id", "name", "parent_id", "position"))
                copyRows(src, db, "playlist_items", listOf("playlist_id", "position", "track_id"))
                if ("reference_playlists" in tables) {
                    copyRows(src, db, "reference_playlists", listOf("id", "name", "is_smart", "is_folder"))
                    copyRows(src, db, "reference_items", listOf("playlist_id", "track_id"))
                }
                // LuxTunes' podcast subscriptions (info.podcast_feeds = "1").
                db.delete("podcast_feeds", null, null)
                db.delete("podcast_episodes", null, null)
                if ("podcast_feeds" in tables) {
                    copyRows(src, db, "podcast_feeds", listOf("url", "title", "author", "description", "image_url", "added"))
                }
                if ("podcast_episodes" in tables) {
                    copyRows(src, db, "podcast_episodes", listOf("feed_url", "guid", "title", "description", "url",
                        "published", "size", "duration", "track_id", "plays", "position", "removed"))
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            return info
        } finally {
            src.close()
        }
    }

    /**
     * The equalizer LuxTunes sent (0.7.0 and later), or null for an older library.db:
     * on/off and the chosen preset from `info`, the presets and the Manual values
     * from `equalizer_presets`.
     */
    fun readEqualizer(source: File, info: Map<String, String>): EqSettings? {
        val src = SQLiteDatabase.openDatabase(source.path, null, SQLiteDatabase.OPEN_READONLY)
        try {
            val has = src.rawQuery("SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'equalizer_presets'", null)
                .use { it.moveToFirst() }
            if (!has) return null
            val presets = ArrayList<EqPreset>()
            var manual = EqPreset(Eq.MANUAL, 0.0, List(10) { 0.0 })
            val cols = listOf("band_32", "band_64", "band_125", "band_250", "band_500",
                "band_1k", "band_2k", "band_4k", "band_8k", "band_16k")
            src.rawQuery("SELECT * FROM equalizer_presets ORDER BY position IS NULL, position", null).use { c ->
                fun num(col: String): Double = c.getColumnIndex(col).let { if (it < 0 || c.isNull(it)) 0.0 else c.getDouble(it) }
                while (c.moveToNext()) {
                    val name = c.getString(c.getColumnIndexOrThrow("name")) ?: continue
                    val p = EqPreset.of(name, num("preamp"), cols.map { num(it) })
                    val pos = c.getColumnIndex("position")
                    if (pos < 0 || c.isNull(pos)) manual = p.renamed(Eq.MANUAL) else presets += p
                }
            }
            return EqSettings(
                on = info["equalizer_on"] == "1",
                chosen = info["equalizer_preset"]?.ifBlank { null } ?: Eq.MANUAL,
                manual = manual,
                presets = presets,
            )
        } finally {
            src.close()
        }
    }

    /** Every song (music, podcasts, audiobooks…), with LuxTunes' values (pending changes not applied). */
    fun loadTracks(table: String = "tracks", id: String? = null): List<Track> {
        val out = ArrayList<Track>()
        val query = if (id == null) "SELECT * FROM $table" else "SELECT * FROM $table WHERE id = ?"
        readableDatabase.rawQuery(query, id?.let { arrayOf(it) }).use { c ->
            val names = c.columnNames
            while (c.moveToNext()) {
                val raw = HashMap<String, Any?>(names.size)
                names.forEachIndexed { i, n ->
                    raw[n] = when (c.getType(i)) {
                        Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                        Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                        Cursor.FIELD_TYPE_STRING -> c.getString(i)
                        else -> null
                    }
                }
                trackOf(raw)?.let { out += it }
            }
        }
        return out
    }

    /** One song (from LuxTunes or added on the phone), without loading the whole library. */
    fun loadTrack(id: String): Track? =
        loadTracks("tracks", id).firstOrNull() ?: loadTracks("phone_tracks", id).firstOrNull()

    /** LuxTunes' playlists, in its order (smart ones with their rules). */
    fun loadPlaylists(): List<Playlist> {
        val items = mutableMapOf<String, MutableList<String>>()
        readableDatabase.rawQuery(
            "SELECT playlist_id, track_id FROM playlist_items ORDER BY playlist_id, position", null
        ).use { c ->
            while (c.moveToNext()) items.getOrPut(c.getString(0)) { mutableListOf() } += c.getString(1)
        }
        val out = ArrayList<Playlist>()
        readableDatabase.rawQuery(
            "SELECT id, name, is_smart, smart_info, smart_criteria, folder_id FROM playlists ORDER BY position", null
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                out += Playlist(
                    id = id, name = c.getString(1) ?: "Playlist", isSmart = c.getInt(2) != 0,
                    trackIds = items[id].orEmpty(),
                    smartInfo = if (c.isNull(3)) null else c.getBlob(3),
                    smartCriteria = if (c.isNull(4)) null else c.getBlob(4),
                    folderId = c.getString(5)?.ifBlank { null },
                )
            }
        }
        return out
    }

    /** Playlists that smart rules point to but that aren't synced: id -> (name, song IDs). */
    fun loadReferences(): Map<String, Pair<String, Set<String>>> {
        val items = mutableMapOf<String, MutableSet<String>>()
        readableDatabase.rawQuery("SELECT playlist_id, track_id FROM reference_items", null).use { c ->
            while (c.moveToNext()) items.getOrPut(c.getString(0).uppercase()) { mutableSetOf() } += c.getString(1)
        }
        val out = mutableMapOf<String, Pair<String, Set<String>>>()
        readableDatabase.rawQuery("SELECT id, name FROM reference_playlists", null).use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0).uppercase()
                out[id] = (c.getString(1) ?: id) to items[id].orEmpty()
            }
        }
        return out
    }

    /** Songs deleted on the phone: gone from the copy until the next sync brings them back. */
    // ---- Songs added on the phone --------------------------------------------------------

    fun addPhoneTracks(rows: List<Map<String, Any?>>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (row in rows) {
                val v = ContentValues()
                for ((k, value) in row) when (value) {
                    null -> v.putNull(k)
                    is Int -> v.put(k, value)
                    is Long -> v.put(k, value)
                    is Double -> v.put(k, value)
                    is Boolean -> v.put(k, if (value) 1 else 0)
                    else -> v.put(k, value.toString())
                }
                v.put("state", PlaylistEdit.NEW)
                v.put("created", System.currentTimeMillis())
                db.insertWithOnConflict("phone_tracks", null, v, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Each song added on the phone: its columns (for changes.json) and its state. */
    fun loadPhoneTrackRows(): List<Pair<Map<String, Any?>, Int>> {
        val out = ArrayList<Pair<Map<String, Any?>, Int>>()
        readableDatabase.rawQuery("SELECT * FROM phone_tracks ORDER BY created", null).use { c ->
            while (c.moveToNext()) {
                val row = HashMap<String, Any?>()
                var state = PlaylistEdit.NEW
                c.columnNames.forEachIndexed { i, n ->
                    val value: Any? = when (c.getType(i)) {
                        Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                        Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                        Cursor.FIELD_TYPE_STRING -> c.getString(i)
                        else -> null
                    }
                    when (n) {
                        "state" -> state = (value as? Long)?.toInt() ?: PlaylistEdit.NEW
                        "created", "artwork" -> {}
                        else -> if (value != null) row[n] = value
                    }
                }
                out += row to state
            }
        }
        return out
    }

    fun setPhoneTrackStates(ids: Collection<String>, state: Int) = inOneGo { db ->
        for (id in ids) db.update("phone_tracks", ContentValues().apply { put("state", state) }, "id = ?", arrayOf(id))
    }

    fun deletePhoneTracks(ids: Collection<String>) = inOneGo { db ->
        for (id in ids) db.delete("phone_tracks", "id = ?", arrayOf(id))
    }

    fun deleteTracks(ids: Collection<String>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (id in ids) {
                db.delete("tracks", "id = ?", arrayOf(id))
                db.delete("phone_tracks", "id = ?", arrayOf(id))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ---- Playlist changes made on the phone ---------------------------------------------

    fun loadEdits(): List<PlaylistEdit> {
        val out = ArrayList<PlaylistEdit>()
        readableDatabase.rawQuery(
            "SELECT id, action, name, is_smart, items, smart_info, smart_criteria, created, state, folder_id, moved " +
                "FROM playlist_edits ORDER BY created", null
        ).use { c ->
            while (c.moveToNext()) {
                out += PlaylistEdit(
                    id = c.getString(0),
                    action = c.getString(1) ?: "update",
                    name = c.getString(2).orEmpty(),
                    isSmart = c.getInt(3) != 0,
                    items = c.getString(4)?.split(',')?.filter { it.isNotBlank() }.orEmpty(),
                    smartInfo = if (c.isNull(5)) null else c.getBlob(5),
                    smartCriteria = if (c.isNull(6)) null else c.getBlob(6),
                    created = c.getLong(7),
                    state = c.getInt(8),
                    folder = c.getString(9)?.ifBlank { null },
                    moved = !c.isNull(10) && c.getInt(10) != 0,
                )
            }
        }
        return out
    }

    fun saveEdit(edit: PlaylistEdit) = writeEdit(writableDatabase, edit)

    private fun writeEdit(db: SQLiteDatabase, e: PlaylistEdit) {
        db.insertWithOnConflict("playlist_edits", null, ContentValues().apply {
            put("id", e.id); put("action", e.action); put("name", e.name)
            put("is_smart", if (e.isSmart) 1 else 0); put("items", e.items.joinToString(","))
            if (e.smartInfo == null) putNull("smart_info") else put("smart_info", e.smartInfo)
            if (e.smartCriteria == null) putNull("smart_criteria") else put("smart_criteria", e.smartCriteria)
            put("created", e.created); put("state", e.state)
            put("folder_id", e.folder); put("moved", if (e.moved) 1 else 0)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    // ---- Playlist folders ---------------------------------------------------------------

    /** LuxTunes' folders, A-Z (its order). */
    fun loadFolders(): List<PlaylistFolder> {
        val out = ArrayList<PlaylistFolder>()
        readableDatabase.rawQuery("SELECT id, name, parent_id FROM playlist_folders ORDER BY position", null).use { c ->
            while (c.moveToNext()) out += PlaylistFolder(c.getString(0), c.getString(1) ?: "Folder", c.getString(2)?.ifBlank { null })
        }
        return out
    }

    fun loadFolderEdits(): List<FolderEdit> {
        val out = ArrayList<FolderEdit>()
        readableDatabase.rawQuery("SELECT id, action, name, parent_id, created, state FROM folder_edits ORDER BY created", null).use { c ->
            while (c.moveToNext()) out += FolderEdit(c.getString(0), c.getString(1) ?: "update", c.getString(2).orEmpty(),
                c.getString(3)?.ifBlank { null }, c.getLong(4), c.getInt(5))
        }
        return out
    }

    fun saveFolderEdit(e: FolderEdit) {
        writableDatabase.insertWithOnConflict("folder_edits", null, ContentValues().apply {
            put("id", e.id); put("action", e.action); put("name", e.name); put("parent_id", e.parent)
            put("created", e.created); put("state", e.state)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteFolderEdits(ids: Collection<String>) = inOneGo { db ->
        for (id in ids) db.delete("folder_edits", "id = ?", arrayOf(id))
    }

    fun setFolderEditStates(ids: Collection<String>, state: Int) = inOneGo { db ->
        for (id in ids) db.update("folder_edits", ContentValues().apply { put("state", state) }, "id = ?", arrayOf(id))
    }

    fun deleteEdit(id: String) {
        writableDatabase.delete("playlist_edits", "id = ?", arrayOf(id))
    }

    fun setEditStates(ids: Collection<String>, state: Int) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (id in ids) db.update("playlist_edits", ContentValues().apply { put("state", state) }, "id = ?", arrayOf(id))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** A new library.db reflects everything LuxTunes took: those edits aren't needed any more. */
    fun dropDeliveredEdits() {
        writableDatabase.delete("playlist_edits", "state = ?", arrayOf(PlaylistEdit.DELIVERED.toString()))
    }

    // ---- Plays, skips, and ratings not yet sent to LuxTunes ------------------------------------

    fun loadPending(): Map<String, PendingEntry> {
        val out = mutableMapOf<String, PendingEntry>()
        readableDatabase.rawQuery("SELECT * FROM pending", null).use { c ->
            fun num(col: String): Long = c.getColumnIndexOrThrow(col).let { if (c.isNull(it)) 0L else c.getLong(it) }
            fun opt(col: String): Int? = c.getColumnIndexOrThrow(col).let { if (c.isNull(it)) null else c.getInt(it) }
            while (c.moveToNext()) {
                val id = c.getString(c.getColumnIndexOrThrow("id"))
                out[id] = PendingEntry(
                    id = id,
                    plays = num("plays").toInt(), lastPlayed = num("last_played"),
                    skips = num("skips").toInt(), lastSkipped = num("last_skipped"),
                    rating = opt("rating"),
                    sentPlays = num("sent_plays").toInt(), sentSkips = num("sent_skips").toInt(),
                    sentRating = opt("sent_rating"),
                )
            }
        }
        return out
    }

    /** Save the given entries (removing ones with nothing left), in one transaction. */
    fun savePending(entries: Collection<PendingEntry>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (e in entries) {
                if (e.isEmpty && e.sentPlays == 0 && e.sentSkips == 0 && e.sentRating == null) {
                    db.delete("pending", "id = ?", arrayOf(e.id))
                    continue
                }
                db.insertWithOnConflict("pending", null, ContentValues().apply {
                    put("id", e.id)
                    put("plays", e.plays); put("last_played", e.lastPlayed)
                    put("skips", e.skips); put("last_skipped", e.lastSkipped)
                    if (e.rating == null) putNull("rating") else put("rating", e.rating)
                    put("sent_plays", e.sentPlays); put("sent_skips", e.sentSkips)
                    if (e.sentRating == null) putNull("sent_rating") else put("sent_rating", e.sentRating)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun clearPending() {
        writableDatabase.delete("pending", null, null)
    }

    fun clearEdits() {
        writableDatabase.delete("playlist_edits", null, null)
        writableDatabase.delete("folder_edits", null, null)
        writableDatabase.delete("tag_edits", null, null)
    }

    // ---- Song details changed on the phone -------------------------------------------------

    fun loadTagEdits(): List<TagEdit> {
        val out = ArrayList<TagEdit>()
        readableDatabase.rawQuery("SELECT id, fields, state FROM tag_edits ORDER BY created", null).use { c ->
            while (c.moveToNext()) out += TagEdit(c.getString(0), TagFields.fromJson(c.getString(1)), c.getInt(2))
        }
        return out
    }

    fun saveTagEdits(edits: Collection<TagEdit>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (e in edits) db.insertWithOnConflict("tag_edits", null, ContentValues().apply {
                put("id", e.id); put("fields", TagFields.toJson(e.fields)); put("state", e.state)
                put("created", System.currentTimeMillis())
            }, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun setTagEditStates(ids: Collection<String>, state: Int) = inOneGo { db ->
        for (id in ids) db.update("tag_edits", ContentValues().apply { put("state", state) }, "id = ?", arrayOf(id))
    }

    fun deleteTagEdits(ids: Collection<String>) = inOneGo { db ->
        for (id in ids) db.delete("tag_edits", "id = ?", arrayOf(id))
    }

    /** Several changes as one write to storage (one transaction), not one write each. */
    private fun inOneGo(work: (SQLiteDatabase) -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            work(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    // ---- Where you stopped -------------------------------------------------------------

    fun loadPositions(): Map<String, Pair<Long, Int>> {
        val out = HashMap<String, Pair<Long, Int>>()
        readableDatabase.rawQuery("SELECT id, position, state FROM positions", null).use { c ->
            while (c.moveToNext()) out[c.getString(0)] = c.getLong(1) to c.getInt(2)
        }
        return out
    }

    fun savePosition(id: String, position: Long, state: Int) {
        writableDatabase.insertWithOnConflict("positions", null, ContentValues().apply {
            put("id", id); put("position", position); put("state", state)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deletePositions(ids: Collection<String>) = inOneGo { db ->
        for (id in ids) db.delete("positions", "id = ?", arrayOf(id))
    }

    // ---- Podcasts -----------------------------------------------------------------------

    /** Every row of a table, column name to value (for the podcast tables, which are small). */
    private fun rows(sql: String, args: Array<String>? = null): List<Map<String, Any?>> {
        val out = ArrayList<Map<String, Any?>>()
        readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                val row = HashMap<String, Any?>()
                c.columnNames.forEachIndexed { i, n ->
                    row[n] = when (c.getType(i)) {
                        Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                        Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                        Cursor.FIELD_TYPE_STRING -> c.getString(i)
                        else -> null
                    }
                }
                out += row
            }
        }
        return out
    }

    /** LuxTunes' subscriptions (from the last library.db). */
    fun libraryFeeds(): List<Map<String, Any?>> = rows("SELECT * FROM podcast_feeds")

    /** What the phone read from each feed itself. */
    fun phoneFeeds(): List<Map<String, Any?>> = rows("SELECT * FROM phone_podcast_feeds")

    /** Subscribe and unsubscribe made on the phone: url to (action, title). */
    fun podcastSubscriptions(): Map<String, Pair<String, String?>> =
        rows("SELECT url, action, title FROM podcast_subscriptions ORDER BY created").associate {
            (it["url"] as String) to ((it["action"] as? String ?: "subscribe") to (it["title"] as? String))
        }

    fun setPodcastSubscription(url: String, action: String, title: String?) {
        writableDatabase.insertWithOnConflict("podcast_subscriptions", null, ContentValues().apply {
            put("url", url); put("action", action); put("title", title); put("created", System.currentTimeMillis())
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deletePodcastSubscriptions(urls: Collection<String>) = inOneGo { db ->
        for (u in urls) db.delete("podcast_subscriptions", "url = ?", arrayOf(u))
    }

    /** A feed the phone just read (or tried to: `error`). */
    fun savePhoneFeed(url: String, title: String?, author: String?, description: String?, imageUrl: String?,
                      checked: String, error: String?) {
        val v = ContentValues().apply { put("url", url); put("last_checked", checked); put("last_error", error) }
        val db = writableDatabase
        if (title == null) {
            // Only the outcome changed (it could not be read): keep what was read before.
            if (db.update("phone_podcast_feeds", v, "url = ?", arrayOf(url)) == 0) {
                db.insert("phone_podcast_feeds", null, v)
            }
            return
        }
        v.put("title", title); v.put("author", author); v.put("description", description); v.put("image_url", imageUrl)
        db.insertWithOnConflict("phone_podcast_feeds", null, v, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Forget a feed the phone read, and the episodes it listed (downloaded episodes stay in the library). */
    fun deletePhoneFeed(url: String) = inOneGo { db ->
        db.delete("phone_podcast_feeds", "url = ?", arrayOf(url))
        db.delete("phone_podcast_episodes", "feed_url = ?", arrayOf(url))
    }

    /** A feed's episodes: LuxTunes' list with what the phone read laid over it. */
    fun podcastEpisodes(url: String): List<Map<String, Any?>> {
        val merged = LinkedHashMap<String, Map<String, Any?>>()
        for (r in rows("SELECT * FROM podcast_episodes WHERE feed_url = ?", arrayOf(url))) merged[r["guid"].toString()] = r
        for (r in rows("SELECT * FROM phone_podcast_episodes WHERE feed_url = ?", arrayOf(url))) {
            val guid = r["guid"].toString()
            val old = merged[guid]
            // What the phone read wins; LuxTunes' download, plays, and place stay where the phone has none.
            merged[guid] = if (old != null) old + r.filterValues { it != null } + ("lib_track_id" to old["track_id"]) else r
        }
        return merged.values.toList()
    }

    /** The guids of every episode a feed has listed so far (on the computer or here). */
    fun knownGuids(url: String): Set<String> =
        (rows("SELECT guid FROM podcast_episodes WHERE feed_url = ?", arrayOf(url)) +
            rows("SELECT guid FROM phone_podcast_episodes WHERE feed_url = ?", arrayOf(url)))
            .mapNotNull { it["guid"] as? String }.toSet()

    /** The episodes a feed lists now (new ones added, known ones updated; downloads kept). */
    fun savePhoneEpisodes(url: String, episodes: List<PodcastFeed.Episode>) = inOneGo { db ->
        for (e in episodes) {
            val v = ContentValues().apply {
                put("title", e.title); put("description", e.description); put("url", e.url)
                put("published", e.published); put("size", e.size); put("duration", e.duration); put("kind", e.kind)
            }
            if (db.update("phone_podcast_episodes", v, "feed_url = ? AND guid = ?", arrayOf(url, e.guid)) == 0) {
                v.put("feed_url", url); v.put("guid", e.guid)
                db.insert("phone_podcast_episodes", null, v)
            }
        }
    }

    fun setEpisodeTrack(url: String, guid: String, trackId: String) {
        writableDatabase.update("phone_podcast_episodes", ContentValues().apply { put("track_id", trackId) },
            "feed_url = ? AND guid = ?", arrayOf(url, guid))
    }

    /**
     * The ID of LuxTunes' own copy of this episode when that copy is on the phone (its
     * podcast_episodes.track_id is in `tracks`), else null.
     */
    fun computerCopy(feedUrl: String, guid: String): String? =
        readableDatabase.rawQuery(
            "SELECT e.track_id FROM podcast_episodes e JOIN tracks t ON t.id = e.track_id " +
                "WHERE e.feed_url = ? AND e.guid = ? AND e.track_id IS NOT NULL AND e.track_id != ''",
            arrayOf(feedUrl, guid),
        ).use { if (it.moveToFirst()) it.getString(0) else null }

    /** When each downloaded episode came out: song ID (upper case) to its ISO date. */
    fun episodeDates(): Map<String, String> {
        val out = HashMap<String, String>()
        for (t in listOf("podcast_episodes", "phone_podcast_episodes")) {
            for (r in rows("SELECT track_id, published FROM $t WHERE track_id IS NOT NULL AND published IS NOT NULL")) {
                val id = r["track_id"] as? String ?: continue
                out[id.uppercase()] = r["published"] as? String ?: continue
            }
        }
        return out
    }

    /** Which feed each downloaded episode came from: song ID to feed address. */
    fun episodeFeeds(): Map<String, String> {
        val out = HashMap<String, String>()
        for (t in listOf("podcast_episodes", "phone_podcast_episodes")) {
            for (r in rows("SELECT track_id, feed_url FROM $t WHERE track_id IS NOT NULL")) {
                val id = r["track_id"] as? String ?: continue
                out[id.uppercase()] = r["feed_url"] as? String ?: continue
            }
        }
        return out
    }

    companion object {
        /** An episode downloaded on the phone: these go to LuxTunes too (changes.json). */
        val PHONE_PODCAST_COLUMNS = listOf("podcast_feed", "podcast_guid", "description", "release_date")

        /** The library.db song columns the app keeps (format v2: everything a smart rule can test). */
        val TRACK_COLUMNS = listOf(
            "media_kind", "name", "artist", "album_artist", "album", "genre", "composer", "grouping",
            "year", "track_number", "track_count", "disc_number", "disc_count", "total_time", "bit_rate",
            "sample_rate", "size", "rating", "rating_computed", "album_rating", "play_count", "play_date",
            "skip_count", "skip_date", "date_added", "date_modified", "compilation", "comments", "lyrics",
            "bookmarkable", "bookmark_time", "skip_when_shuffling", "start_time", "stop_time",
            "volume_adjustment", "show", "season", "episode_number", "sort_name", "sort_artist",
            "sort_album", "sort_album_artist", "sort_composer", "enabled", "bpm", "kind", "purchased",
            "equalizer", "synced_lyrics", "featured_artist", "artists", "part_of_gapless_album",
        )
    }
}
