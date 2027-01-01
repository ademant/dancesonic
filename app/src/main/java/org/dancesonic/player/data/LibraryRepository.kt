package org.dancesonic.player.data

import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.dancesonic.player.dance.DanceChapter
import org.dancesonic.player.dance.DanceMetadataSource
import org.dancesonic.player.data.db.AlbumEntity
import org.dancesonic.player.data.db.AlbumSongTotals
import org.dancesonic.player.data.db.ArtistEntity
import org.dancesonic.player.data.db.ChapterEntity
import org.dancesonic.player.data.db.DanceLookupEntity
import org.dancesonic.player.data.db.DanceSonicDatabase
import org.dancesonic.player.data.db.TEMPO_RANGE
import org.dancesonic.player.data.db.TrackEntity
import org.dancesonic.player.data.db.TrackWithTempo
import org.dancesonic.player.data.db.recordingKey
import org.dancesonic.player.data.db.userBarShape
import org.dancesonic.player.data.db.withUserBarShape
import org.dancesonic.player.subsonic.AlbumDto
import org.dancesonic.player.subsonic.DeletedDto
import org.dancesonic.player.subsonic.LibraryChangesDto
import org.dancesonic.player.subsonic.MAX_USER_BPM_DEVIATION
import org.dancesonic.player.subsonic.SubsonicClient
import org.dancesonic.player.subsonic.SubsonicException
import org.dancesonic.player.subsonic.supports
import java.time.Instant

/** How a sync obtained its data. */
enum class SyncMode {
    /** Every artist, album and song was listed and compared with the stored catalog. */
    Full,

    /** Only the items that changed on the server were fetched. */
    Changes,

    /** Nothing changed on the server since the last sync, so nothing was written. */
    Unchanged,
}

/**
 * Outcome of one catalog sync. Counts are for display. Writes are all-or-nothing: a failed fetch
 * leaves the stored catalog as it was.
 */
data class SyncResult(
    val artists: Int,
    val albums: Int,
    val tracks: Int,
    val danceLookupsFailed: Int,
    val skippedAlbums: Int,
    /** Rows inserted, updated or removed. Zero when the server catalog did not change. */
    val rowsWritten: Int,
    val mode: SyncMode,
)

/** What a DanceBrainz refresh did: the recordings asked about, and how many of them were in a failed request. */
data class DanceRefresh(
    val checked: Int,
    val failed: Int,
)

/**
 * Local-first library: the UI observes Room; the sync methods refresh Room from the server and
 * DanceBrainz. Playback never depends on the database being fresh.
 *
 * With [syncState], the repository remembers the folksonic change-feed point after each sync, which
 * lets [syncIncremental] ask only for what changed. Without it, every sync is a full listing.
 */
@Suppress("TooManyFunctions") // The sync steps of one repository; splitting them would scatter the write order.
class LibraryRepository(
    private val db: DanceSonicDatabase,
    private val danceSource: DanceMetadataSource,
    private val clock: () -> Long = System::currentTimeMillis,
    private val syncState: SyncStateStore? = null,
    private val timings: SyncTimings = SyncTimings.None,
    /** Where database and network work runs. Tests pass their own (#137). */
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    fun artists(): Flow<List<ArtistEntity>> = db.artistDao().observeAll()

    fun albums(artistId: String): Flow<List<AlbumEntity>> = db.albumDao().observeByArtist(artistId)

    fun tracks(albumId: String): Flow<List<TrackEntity>> = db.trackDao().observeByAlbum(albumId)

    /** Tracks of an album with their tempo: the server's tempo, or DanceBrainz's when the server has none. */
    fun tracksWithTempo(albumId: String): Flow<List<TrackWithTempo>> = db.trackDao().observeByAlbumWithTempo(albumId)

    /** All tracks of an artist's albums with their tempo, album after album, for playing the artist as one queue. */
    fun artistTracksWithTempo(artistId: String): Flow<List<TrackWithTempo>> =
        db.trackDao().observeByArtistWithTempo(artistId)

    /** Tracks by id with their tempo, for playing a playlist. */
    suspend fun tracksWithTempoFor(ids: List<String>): List<TrackWithTempo> = db.trackDao().getAllWithTempo(ids)

    /** The tracks of the dances in [scope], each once, with their tempo as in [tracksWithTempo]. */
    fun tracksForDances(scope: DanceScope): Flow<List<TrackWithTempo>> =
        db.trackDao().observeByDancesWithTempo(scope.tagIds, scope.names)

    /** The library's dances as DanceBrainz orders them, with the parts below each (#182). */
    fun danceTree(): Flow<List<DanceNode>> =
        combine(db.danceMetadataDao().observeDanceTags(), db.danceMetadataDao().observeDanceTracks(), ::danceTree)

    /** The chapter marks of recording [mbid], in order. Empty when it has none or was never looked up. */
    fun chapters(mbid: String): Flow<List<ChapterEntity>> = db.chapterDao().observeFor(mbid)

    suspend fun track(id: String): TrackEntity? = db.trackDao().get(id)

    /** The album with [id], or null when it is not stored. */
    suspend fun album(id: String): AlbumEntity? = db.albumDao().get(id)

    /** The track with its album name, tempo and dance types, from the local database. Null when unknown. */
    suspend fun trackDetail(id: String): TrackDetail? {
        val row = db.trackDao().getAllWithTempo(listOf(id)).firstOrNull() ?: return null
        val track = row.track
        val albumName = db.albumDao().get(track.albumId)?.name
        val danceTypes = track.recordingKey?.let { db.danceMetadataDao().danceTypesFor(it) }.orEmpty()
        return TrackDetail(
            track,
            albumName,
            row.tempoBpm,
            danceTypes,
            track.userBpm,
            track.userBpmDeviation,
            track.userBarShape(),
        )
    }

    suspend fun tracks(ids: List<String>): List<TrackEntity> = db.trackDao().getAll(ids)

    /**
     * Full listing of the server catalog, then DanceBrainz refresh. Used by the Refresh action and
     * as the fallback when an incremental sync cannot be used. Rows not seen in this run are removed.
     *
     * A folksonic server whose change feed carries items (version 2) lists the whole library in the feed's
     * pages, items included, and the feed's own point is saved (#154). Otherwise the change-feed point is read
     * before the listing starts, so a change made during it is picked up by the next sync.
     */
    suspend fun sync(
        client: SubsonicClient,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): SyncResult = withContext(io) { fullSync(client, onProgress, fullFeed = null) }

    /** [sync], with [fullFeed] when a full feed with items was already read and need not be asked again. */
    private suspend fun fullSync(
        client: SubsonicClient,
        onProgress: (done: Int, total: Int) -> Unit,
        fullFeed: LibraryChangesDto?,
    ): SyncResult =
        withContext(io) {
            val runStart = clock()
            val feed =
                fullFeed ?: if (hasItemFeed(client)) {
                    timed("feed") { client.libraryChanges(since = null, withItems = true) }
                } else {
                    null
                }
            val checkpoint =
                if (feed != null) {
                    feed.serverTime.takeIf { syncState != null }
                } else {
                    timed("checkpoint") { changeCheckpoint(client) }
                }

            val fetched =
                if (feed != null) {
                    // The number of albums is only known once the feed is read, so there is no count to report.
                    onProgress(0, 0)
                    catalogFromFeed(feed, runStart)
                } else {
                    timed("listing") { fetchCatalog(client, runStart, onProgress) }
                }
            val rowsWritten = timed("write") { db.withTransaction { writeChangedRows(fetched) } }

            saveSyncPoint(client, checkpoint)
            syncState?.markFull(client.settings.baseUrl.toString(), clock())
            val danceFailures = timed("dance") { refreshDanceMetadata(db.trackDao().allMbids()).failed }

            SyncResult(
                artists = fetched.artists.size,
                albums = fetched.albums.size,
                tracks = fetched.tracks.size,
                danceLookupsFailed = danceFailures,
                skippedAlbums = fetched.skippedAlbums,
                rowsWritten = rowsWritten,
                mode = SyncMode.Full,
            )
        }

    /**
     * Brings the catalog up to date with the least traffic the server allows.
     *
     * - folksonic with a saved sync point: one small request when nothing changed; otherwise only the
     *   reported items are fetched.
     * - any other Subsonic server: artists and album stubs are compared with the stored catalog, and only
     *   the albums whose header or song count differ are fetched. Tag-only edits to a
     *   song are not visible this way and wait for a full Refresh.
     * - folksonic without a sync point yet: a full listing.
     */
    suspend fun syncIncremental(client: SubsonicClient): SyncResult {
        val store = syncState
        val url = client.settings.baseUrl.toString()
        val since = store?.serverTime(url)
        return when {
            !client.supports(CHANGES_EXTENSION) -> syncBySubsonicComparison(client)
            store == null || since == null -> sync(client)
            else -> syncFromFeed(client, store, url, since)
        }
    }

    /** Folksonic path: one info request when unchanged, otherwise the feed; a full listing when the feed says so. */
    private suspend fun syncFromFeed(
        client: SubsonicClient,
        store: SyncStateStore,
        url: String,
        since: Long,
    ): SyncResult =
        withContext(io) {
            if (isUnchanged(client.libraryInfo().lastModified, since)) {
                store.save(url, serverTime = null, checkedAt = clock())
                // Nothing changed in the catalog, but DanceBrainz may have data for tracks not looked up yet.
                unchangedResult(refreshAllDanceMetadata())
            } else {
                val withItems = hasItemFeed(client)
                val feed = client.libraryChanges(since, withItems)
                when {
                    // A full feed with items is the whole library already: list it without asking again.
                    feed.full && withItems -> fullSync(client, onProgress = { _, _ -> }, fullFeed = feed)
                    feed.full -> sync(client)
                    else ->
                        (if (withItems) applyItemChanges(client, feed) else applyChanges(client, feed)).also {
                            store.save(url, serverTime = feed.serverTime, checkedAt = clock())
                        }
                }
            }
        }

    /**
     * The automatic check (#121), run at most once per [intervalMillis]. Returns null when it did nothing.
     *
     * Only a server with the change feed and a saved sync point is checked, and only through the feed: a full listing
     * runs only when the feed reports that it is needed. A standard Subsonic server is never listed on a schedule;
     * its tracks are refreshed one at a time when they are opened or played, and Full rebuild lists the whole catalog.
     */
    suspend fun scheduledSync(
        client: SubsonicClient,
        intervalMillis: Long,
    ): SyncResult? {
        val store = syncState
        val url = client.settings.baseUrl.toString()
        if (store == null || !incrementalCheckDue(url, intervalMillis)) return null
        val since = store.serverTime(url)
        val route = scheduledSyncFor(hasChangeFeed = client.supports(CHANGES_EXTENSION), hasSyncPoint = since != null)
        return if (route == ScheduledSync.Feed && since != null) {
            syncFromFeed(client, store, url, since)
        } else {
            // Asked again only after the next interval, so a standard server is not asked on every start.
            store.save(url, serverTime = null, checkedAt = clock())
            null
        }
    }

    /**
     * Compares a track that just started playing with the server. Updates the stored track when it
     * differs, and its album when the album name differs. Costs one request when nothing differs.
     * A track not in the catalog is left alone; the catalog sync adds it.
     */
    suspend fun refreshTrack(
        client: SubsonicClient,
        songId: String,
    ) {
        withContext(io) {
            val stored = db.trackDao().get(songId) ?: return@withContext
            val song = client.song(songId)
            val albumId = song.albumId ?: return@withContext
            val now = clock()

            val storedAlbum = db.albumDao().get(albumId) ?: return@withContext
            if (storedAlbum.name != albumName(song.album)) {
                refreshAlbum(client, albumId, storedAlbum.artistId, now)
            }

            val current = db.trackDao().get(songId) ?: stored
            val accountBpm = song.userBpm?.takeIf { it in TEMPO_RANGE }
            val fresh =
                TrackEntity(
                    id = songId,
                    albumId = albumId,
                    artistName = song.artist ?: current.artistName,
                    title = song.title.orEmpty().ifBlank { "Untitled" },
                    trackNumber = song.track,
                    durationSec = song.duration,
                    mbid = song.musicBrainzId?.takeIf { it.isNotBlank() },
                    syncedAt = now,
                    bpm = song.bpm?.takeIf { it in TEMPO_RANGE },
                    userBpm = accountBpm ?: current.userBpm,
                    // A tempo from the account carries its own spread. An older server value without one clears the
                    // local spread, which belongs to a different tempo.
                    userBpmDeviation =
                        if (accountBpm == null) {
                            current.userBpmDeviation
                        } else {
                            song.userBpmDeviation?.takeIf { it in 0.0..MAX_USER_BPM_DEVIATION }
                        },
                    trackGain = song.replayGain?.trackGain,
                    trackPeak = song.replayGain?.trackPeak,
                    sizeBytes = song.size?.takeIf { it > 0 },
                ).withUserBarShape(if (accountBpm == null) null else song.userBpmPattern?.toBarShape())
                    .withStoredLocalState(current)
            if (current.copy(syncedAt = now) != fresh) {
                db.trackDao().upsertAll(listOf(fresh))
            }
            fresh.recordingKey?.takeIf { it != stored.recordingKey }?.let { refreshDanceMetadata(listOf(it)) }
        }
    }

    /** Fetches one album with all its songs and writes it, replacing its song list. */
    private suspend fun refreshAlbum(
        client: SubsonicClient,
        albumId: String,
        artistId: String,
        now: Long,
    ) {
        val parentName = db.artistDao().get(artistId)?.name ?: return
        val album = client.album(albumId).copy(artistId = artistId)
        val (albumRow, songRows) = album.toEntities(mapOf(artistId to parentName), now) ?: return
        db.withTransaction {
            writePatch(Patch(emptyList(), listOf(albumRow to songRows), emptySet(), emptySet(), emptySet()))
        }
    }

    /**
     * True when [client]'s server reports its changes in a feed, which keeps every stored track current. A one-track
     * check before playing is then not needed (#154).
     */
    suspend fun hasChangeFeed(client: SubsonicClient): Boolean = client.supports(CHANGES_EXTENSION)

    /** True when [client]'s change feed carries the changed items themselves (`include=items`, version 2). */
    private suspend fun hasItemFeed(client: SubsonicClient): Boolean =
        client.supports(CHANGES_EXTENSION, SubsonicClient.ITEMS_VERSION)

    /** True when no incremental check has run for [serverUrl] within [minAgeMillis]. */
    suspend fun incrementalCheckDue(
        serverUrl: String,
        minAgeMillis: Long,
    ): Boolean {
        val last = syncState?.lastCheck(serverUrl) ?: return true
        return clock() - last >= minAgeMillis
    }

    /**
     * Removes the synced catalog and DanceBrainz data. Playlists are kept: they belong to the device,
     * not to the server, and they survive a reconnect.
     */
    suspend fun clearCatalog() =
        withContext(io) {
            db.withTransaction {
                db.trackDao().deleteAll()
                db.albumDao().deleteAll()
                db.artistDao().deleteAll()
                db.danceMetadataDao().deleteAll()
                db.danceLookupDao().deleteAll()
            }
        }

    /** Serialises DanceBrainz checks, so a manual refresh and a catalog sync never run at once. */
    private val danceMutex = Mutex()

    /**
     * Re-checks the DanceBrainz data of the library's recordings, without touching the server catalog. [full] checks
     * every recording; otherwise only those last checked more than a day ago. Data a recording already has stays
     * until the server answers for it, so a failed request does not empty the Dance view. [onProgress] reports the
     * recordings done out of the total.
     */
    suspend fun refreshDanceBrainz(
        full: Boolean,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): DanceRefresh =
        withContext(io) {
            refreshDanceMetadata(
                db.trackDao().allMbids(),
                maxAgeMillis = if (full) ALL_DUE else REFRESH_MAX_AGE_MILLIS,
                onProgress = onProgress,
            )
        }

    /** Runs [block] and reports how long it took, even when it fails. */
    private suspend fun <T> timed(
        phase: String,
        block: suspend () -> T,
    ): T {
        val started = System.nanoTime()
        try {
            return block()
        } finally {
            timings.record(phase, (System.nanoTime() - started) / NANOS_PER_MILLI)
        }
    }

    /** Rows to write in one transaction, plus the ids to remove. */
    private class Patch(
        val artists: List<ArtistEntity>,
        val albums: List<Pair<AlbumEntity, List<TrackEntity>>>,
        val deletedArtistIds: Set<String>,
        val deletedAlbumIds: Set<String>,
        val deletedSongIds: Set<String>,
    )

    /** The change-feed point to save after a listing, or null when there is no change feed or no store. */
    private suspend fun changeCheckpoint(client: SubsonicClient): Long? =
        if (syncState != null && client.supports(CHANGES_EXTENSION)) client.changeCheckpoint() else null

    private suspend fun saveSyncPoint(
        client: SubsonicClient,
        serverTime: Long?,
    ) {
        syncState?.save(client.settings.baseUrl.toString(), serverTime = serverTime, checkedAt = clock())
    }

    private suspend fun unchangedResult(danceFailures: Int): SyncResult =
        SyncResult(
            artists = db.artistDao().count(),
            albums = db.albumDao().count(),
            tracks = db.trackDao().count(),
            danceLookupsFailed = danceFailures,
            skippedAlbums = 0,
            rowsWritten = 0,
            mode = SyncMode.Unchanged,
        )

    /**
     * Whether nothing changed after [since]. `lastModified` has one-second precision, so a change made
     * just after [since] can read as up to one second earlier; the margin keeps such a change from being
     * skipped. An unreadable timestamp is not treated as unchanged.
     */
    private fun isUnchanged(
        lastModified: String?,
        since: Long,
    ): Boolean {
        val lastMs =
            lastModified?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: return false
        return lastMs + LAST_MODIFIED_PRECISION_MS <= since
    }

    /**
     * Applies one change-feed answer. Changed albums and artists are fetched whole, then written with
     * their songs in one transaction. Tombstones remove songs, albums and artists. Playlist and starred
     * entries are per account and are not part of the catalog.
     *
     * A song change also marks its album in the feed, so songs are not fetched one by one.
     */
    private suspend fun applyChanges(
        client: SubsonicClient,
        feed: LibraryChangesDto,
    ): SyncResult {
        val runStart = clock()
        val deletedArtistIds = feed.deleted.idsOf("artist")
        val deletedAlbumIds = feed.deleted.idsOf("album")
        val deletedSongIds = feed.deleted.idsOf("song")
        val changedAlbumIds =
            feed.albums
                .map { it.id }
                .filter { it !in deletedAlbumIds }
                .distinct()
        val changedArtistIds =
            feed.artists
                .map { it.id }
                .filter { it !in deletedArtistIds }
                .distinct()

        val albums = fetchEach(changedAlbumIds) { client.album(it) }
        // An album needs its artist row: fetch a parent the feed did not list and the store lacks.
        val missingParentIds =
            albums
                .mapNotNull { it.artistId }
                .distinct()
                .filter { it !in changedArtistIds && db.artistDao().get(it) == null }
        val artists = fetchEach(changedArtistIds + missingParentIds) { client.artist(it) }

        val artistRows = artists.map { artistRow(it.id, it.name, runStart) }
        val artistNames = artistRows.associate { it.id to it.name }.toMutableMap()
        for (album in albums) {
            val parentId = album.artistId ?: continue
            if (parentId !in artistNames) {
                db.artistDao().get(parentId)?.let { artistNames[parentId] = it.name }
            }
        }
        val albumRows = albums.mapNotNull { it.toEntities(artistNames, runStart) }
        val patch = Patch(artistRows, albumRows, deletedArtistIds, deletedAlbumIds, deletedSongIds)
        // Albums the server no longer has (code 70) and albums without a known artist both count as skipped.
        return commitPatch(patch, skipped = changedAlbumIds.size - albumRows.size)
    }

    /**
     * Applies a change feed that carries its items (#154): nothing is fetched one by one, except the rare artist of a
     * changed album that neither the feed nor the store has. An album is written without touching its songs; songs
     * change on their own entries, and the feed lists removed songs as deletions. An entry without an item was
     * deleted after the snapshot and is left for the next sync, which reports the deletion.
     */
    private suspend fun applyItemChanges(
        client: SubsonicClient,
        feed: LibraryChangesDto,
    ): SyncResult {
        val runStart = clock()
        val deletedArtistIds = feed.deleted.idsOf("artist")
        val deletedAlbumIds = feed.deleted.idsOf("album")
        val deletedSongIds = feed.deleted.idsOf("song")
        val artists = feed.artists.filter { it.id !in deletedArtistIds }.mapNotNull { it.item }
        val albums = feed.albums.filter { it.id !in deletedAlbumIds }.mapNotNull { it.item }
        val songs = feed.songs.filter { it.id !in deletedSongIds }.mapNotNull { it.item }

        val artistNames = artists.associate { it.id to artistName(it.name) }.toMutableMap()
        val missingParentIds =
            albums
                .mapNotNull { it.artistId }
                .distinct()
                .filter { it !in artistNames && db.artistDao().get(it) == null }
        val fetchedParents = fetchEach(missingParentIds) { client.artist(it) }
        fetchedParents.forEach { artistNames[it.id] = artistName(it.name) }
        val artistRows = (artists + fetchedParents).map { artistRow(it.id, it.name, runStart) }

        for (parentId in albums.mapNotNull { it.artistId }.distinct() - artistNames.keys) {
            db.artistDao().get(parentId)?.let { artistNames[parentId] = it.name }
        }
        val albumRows = albums.mapNotNull { it.copy(song = emptyList()).toEntities(artistNames, runStart)?.first }
        val trackRows = db.songRowsOf(songs, albums, albumRows, runStart)

        val rowsWritten =
            db.withTransaction {
                db.writeItemRows(artistRows, albumRows, trackRows, deletedArtistIds, deletedAlbumIds, deletedSongIds)
            }
        return SyncResult(
            artists = artistRows.size,
            albums = albumRows.size,
            tracks = trackRows.size,
            danceLookupsFailed = refreshAllDanceMetadata(),
            skippedAlbums = albums.size - albumRows.size,
            rowsWritten = rowsWritten,
            mode = if (rowsWritten == 0) SyncMode.Unchanged else SyncMode.Changes,
        )
    }

    /**
     * Subsonic fallback without a change feed. Artists come from the index and albums from the paged
     * album lists, both cheap. An album is fetched whole only when its stored header or song count differs
     * from the listing. Removed artists and albums are deleted.
     */
    private suspend fun syncBySubsonicComparison(client: SubsonicClient): SyncResult =
        withContext(io) {
            val runStart = clock()
            val serverArtistNames = client.artists().associate { it.id to artistName(it.name) }
            val stubs = client.allAlbums()
            val storedArtists = db.artistDao().all().associateBy { it.id }
            val storedAlbums = db.albumDao().all().associateBy { it.id }
            val totals = db.trackDao().totalsByAlbum().associateBy { it.albumId }

            val artistRows =
                serverArtistNames
                    .map { (id, name) -> artistRow(id, name, runStart) }
                    .filter { storedArtists[it.id]?.copy(syncedAt = runStart) != it }
            val stubById = stubs.associateBy { it.id }
            val changedIds =
                stubs
                    .filter { it.differsFrom(storedAlbums[it.id], totals[it.id], serverArtistNames) }
                    .map { it.id }
            val albumRows =
                fetchEach(changedIds) { id ->
                    // The album list is the reliable source for the parent artist.
                    client.album(id).copy(artistId = stubById.getValue(id).artistId)
                }.mapNotNull { it.toEntities(serverArtistNames, runStart) }
            val patch =
                Patch(
                    artists = artistRows,
                    albums = albumRows,
                    deletedArtistIds = storedArtists.keys - serverArtistNames.keys,
                    deletedAlbumIds = storedAlbums.keys - stubs.mapTo(mutableSetOf()) { it.id },
                    deletedSongIds = emptySet(),
                )
            commitPatch(patch, skipped = stubs.count { !it.hasArtistIn(serverArtistNames) })
        }

    /** Writes [patch] in one transaction, then looks up DanceBrainz types for the songs it wrote. */
    private suspend fun commitPatch(
        patch: Patch,
        skipped: Int,
    ): SyncResult {
        val rowsWritten = db.withTransaction { writePatch(patch) }
        val songs = patch.albums.flatMap { it.second }
        val danceFailures = refreshAllDanceMetadata()
        return SyncResult(
            artists = patch.artists.size,
            albums = patch.albums.size,
            tracks = songs.size,
            danceLookupsFailed = danceFailures,
            skippedAlbums = skipped,
            rowsWritten = rowsWritten,
            mode = if (rowsWritten == 0) SyncMode.Unchanged else SyncMode.Changes,
        )
    }

    /** Inside the caller's transaction. Returns the number of rows written or removed. */
    private suspend fun writePatch(patch: Patch): Int {
        val artistDao = db.artistDao()
        val albumDao = db.albumDao()
        val trackDao = db.trackDao()
        // Children before parents for deletes, parents before children for inserts.
        patch.deletedSongIds.chunked(WRITE_BATCH_SIZE).forEach { trackDao.deleteByIds(it) }
        patch.deletedAlbumIds.chunked(WRITE_BATCH_SIZE).forEach { albumDao.deleteByIds(it) }
        patch.deletedArtistIds.chunked(WRITE_BATCH_SIZE).forEach { artistDao.deleteByIds(it) }
        patch.artists.chunked(WRITE_BATCH_SIZE).forEach { artistDao.upsertAll(it) }
        var written = 0
        for ((albumRow, songRows) in patch.albums) {
            if (albumDao.get(albumRow.id)?.copy(syncedAt = albumRow.syncedAt) != albumRow) {
                albumDao.upsertAll(listOf(albumRow))
                written++
            }
            // Only songs that differ are written; songs the server no longer lists for this album are removed.
            val stored = trackDao.forAlbum(albumRow.id).associateBy { it.id }
            val rows = songRows.map { it.withStoredLocalState(stored[it.id]) }
            val changed = rows.filter { stored[it.id]?.copy(syncedAt = it.syncedAt) != it }
            val removed = stored.keys - rows.mapTo(mutableSetOf()) { it.id }
            removed.toList().chunked(WRITE_BATCH_SIZE).forEach { trackDao.deleteByIds(it) }
            changed.chunked(WRITE_BATCH_SIZE).forEach { trackDao.upsertAll(it) }
            written += changed.size + removed.size
        }
        return patch.deletedSongIds.size + patch.deletedAlbumIds.size + patch.deletedArtistIds.size +
            patch.artists.size + written
    }

    /**
     * Writes only what differs from the stored catalog, inside the caller's transaction. A row is
     * unchanged when everything except [AlbumEntity.syncedAt] matches, so unchanged rows are not written
     * at all. Rows missing from the server are removed by id. Returns the number of rows written or removed.
     */
    private suspend fun writeChangedRows(fetched: Fetched): Int {
        val artistDao = db.artistDao()
        val albumDao = db.albumDao()
        val trackDao = db.trackDao()

        val storedArtists = artistDao.all().associateBy { it.id }
        val storedAlbums = albumDao.all().associateBy { it.id }
        val storedTracks = trackDao.all().associateBy { it.id }

        val changedArtists = fetched.artists.filter { storedArtists[it.id]?.copy(syncedAt = it.syncedAt) != it }
        val changedAlbums = fetched.albums.filter { storedAlbums[it.id]?.copy(syncedAt = it.syncedAt) != it }
        val tracks = fetched.tracks.map { it.withStoredLocalState(storedTracks[it.id]) }
        val changedTracks = tracks.filter { storedTracks[it.id]?.copy(syncedAt = it.syncedAt) != it }

        val staleTrackIds = storedTracks.keys - tracks.mapTo(mutableSetOf()) { it.id }
        val staleAlbumIds = storedAlbums.keys - fetched.albums.mapTo(mutableSetOf()) { it.id }
        val staleArtistIds = storedArtists.keys - fetched.artists.mapTo(mutableSetOf()) { it.id }

        // Parents before children for inserts; children before parents for deletes.
        changedArtists.chunked(WRITE_BATCH_SIZE).forEach { artistDao.upsertAll(it) }
        changedAlbums.chunked(WRITE_BATCH_SIZE).forEach { albumDao.upsertAll(it) }
        changedTracks.chunked(WRITE_BATCH_SIZE).forEach { trackDao.upsertAll(it) }
        staleTrackIds.toList().chunked(WRITE_BATCH_SIZE).forEach { trackDao.deleteByIds(it) }
        staleAlbumIds.toList().chunked(WRITE_BATCH_SIZE).forEach { albumDao.deleteByIds(it) }
        staleArtistIds.toList().chunked(WRITE_BATCH_SIZE).forEach { artistDao.deleteByIds(it) }

        return changedArtists.size + changedAlbums.size + changedTracks.size +
            staleTrackIds.size + staleAlbumIds.size + staleArtistIds.size
    }

    /**
     * Artists from the index, albums from paged album lists, and songs from paged search3. Songs are joined to
     * their album by id. Albums whose artist is not in the index are skipped and counted, because a row must
     * have a parent to satisfy the foreign key. Songs of unknown albums are dropped for the same reason.
     */
    private suspend fun fetchCatalog(
        client: SubsonicClient,
        runStart: Long,
        onProgress: (done: Int, total: Int) -> Unit,
    ): Fetched {
        val artistNames = timed("index") { client.artists() }.associate { it.id to artistName(it.name) }
        val albumStubs = timed("album-list") { client.allAlbums() }
        val songs = timed("song-list") { client.allSongs() }
        // The number of albums is not known until the songs are read, so there is no count to report.
        onProgress(0, 0)
        return assembleCatalog(artistNames, albumStubs, songs, runStart)
    }

    /**
     * Whether this album, as listed, differs from the stored album: its header, or its song count. Decides
     * which albums need a full fetch. The listed duration is not compared: the server's album duration is
     * not the sum of its song durations, so it would differ on every unchanged album.
     */
    private fun AlbumDto.differsFrom(
        stored: AlbumEntity?,
        totals: AlbumSongTotals?,
        artistNames: Map<String, String>,
    ): Boolean {
        if (!hasArtistIn(artistNames)) return false
        if (stored == null || headerDiffers(stored)) return true
        val storedSongs = totals?.songCount ?: 0
        return songCount != null && songCount != storedSongs
    }

    private fun AlbumDto.headerDiffers(stored: AlbumEntity): Boolean =
        stored.artistId != artistId || stored.name != albumName(name) || stored.year != year

    /** Fetches each id with at most [MAX_PARALLEL_REQUESTS] in flight. Ids the server no longer has are left out. */
    private suspend fun <T : Any> fetchEach(
        ids: List<String>,
        fetch: suspend (String) -> T,
    ): List<T> =
        coroutineScope {
            val permits = Semaphore(MAX_PARALLEL_REQUESTS)
            ids.map { id -> async { permits.withPermit { fetchOrNull { fetch(id) } } } }.awaitAll().filterNotNull()
        }

    /** Looks up every recording in the library that is due. Cheap when nothing is due. */
    private suspend fun refreshAllDanceMetadata(): Int =
        timed(
            "dance",
        ) { refreshDanceMetadata(db.trackDao().allMbids()).failed }

    /**
     * Drops the stored lookups when they came from another source than the current one, including the
     * placeholder source of earlier builds. Their "checked" marks would otherwise keep the data from being
     * fetched for 30 days.
     */
    private suspend fun dropLookupsFromOtherSource() {
        val store = syncState ?: return
        val current = danceSource.sourceKey
        if (store.danceSource() == current) return
        db.withTransaction {
            db.danceMetadataDao().deleteAll()
            db.danceLookupDao().deleteAll()
            db.chapterDao().deleteAll()
        }
        store.saveDanceSource(current)
    }

    /**
     * Looks up DanceBrainz data for the recordings in [mbids] that were not checked within
     * [DANCE_MAX_AGE_MILLIS], in batches of [DanceMetadataSource.MAX_BATCH_SIZE]. Every recording in a
     * batch that got an answer is recorded, so it is not asked again every sync; one the server did not
     * answer for is recorded with no dance types and no tempo. A failed batch records nothing and is
     * retried next time. Returns the number of recordings in failed batches. Batches after the server's
     * burst allowance wait between requests, so a large library is not refused.
     */

    private suspend fun refreshDanceMetadata(
        mbids: List<String>,
        maxAgeMillis: Long = DANCE_MAX_AGE_MILLIS,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): DanceRefresh =
        danceMutex.withLock {
            dropLookupsFromOtherSource()
            val now = clock()
            val due = dueRecordings(mbids, now, maxAgeMillis)
            var failed = 0
            var done = 0
            onProgress(done, due.size)
            due.chunked(DanceMetadataSource.MAX_BATCH_SIZE).forEachIndexed { index, batch ->
                if (index >= DANCE_BURST_BATCHES) delay(DANCE_BATCH_INTERVAL_MILLIS)
                failed += lookupDanceBatch(batch, now)
                done += batch.size
                onProgress(done, due.size)
            }
            DanceRefresh(checked = due.size, failed = failed)
        }

    /** The distinct recordings in [mbids] last checked before [now] minus [maxAgeMillis]. Zero means all of them. */
    private suspend fun dueRecordings(
        mbids: List<String>,
        now: Long,
        maxAgeMillis: Long,
    ): List<String> {
        val all = mbids.distinct()
        if (maxAgeMillis <= ALL_DUE) return all
        val fresh =
            mbids.chunked(WRITE_BATCH_SIZE).flatMapTo(mutableSetOf()) {
                db.danceLookupDao().checkedSince(it, since = now - maxAgeMillis)
            }
        return all.filter { it !in fresh }
    }

    /** Returns how many recordings of [batch] failed (0 on success). */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun lookupDanceBatch(
        batch: List<String>,
        now: Long,
    ): Int =
        try {
            val answers = danceSource.lookup(batch)
            db.withTransaction {
                batch.forEach { mbid ->
                    val answer = answers[mbid]
                    if (answer != null) {
                        db.danceMetadataDao().replaceDances(mbid, answer.danceTypes.distinct(), answer.dances, now)
                        db.chapterDao().replaceFor(mbid, answer.chapters.map { it.toEntity(mbid) })
                    }
                    db.danceLookupDao().upsert(
                        DanceLookupEntity(
                            mbid,
                            checkedAt = now,
                            chaptersVersion = answer?.chaptersVersion,
                            rhythmTapsVersion = answer?.rhythmTapsVersion,
                            meter = answer?.meter,
                            subMeter = answer?.subMeter,
                        ),
                    )
                }
            }
            0
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Counted and reported; nothing is recorded for this batch, so the next sync retries it.
            batch.size
        }

    /** Null when the server no longer has the item: it changed and was removed within one snapshot. */
    private suspend fun <T> fetchOrNull(block: suspend () -> T): T? =
        try {
            block()
        } catch (e: SubsonicException) {
            if (e.code == NOT_FOUND_CODE) null else throw e
        }

    private companion object {
        const val MAX_PARALLEL_REQUESTS = 6

        /** Rows per insert or delete statement; keeps each statement and its bind list small. */
        const val WRITE_BATCH_SIZE = 500

        /** Extension name of the folksonic change feed. */
        const val CHANGES_EXTENSION = "tinysonicLibraryChanges"

        /** Subsonic error code for "data not found". */
        const val NOT_FOUND_CODE = 70

        const val NANOS_PER_MILLI = 1_000_000L

        /** A recording is looked up again once its last lookup is this old. */
        const val DANCE_MAX_AGE_MILLIS = 30L * 24 * 60 * 60 * 1000

        /** The manual Refresh checks a recording again once its last check is a day old. */
        const val REFRESH_MAX_AGE_MILLIS = 24L * 60 * 60 * 1000

        /** A maximum age of zero makes every recording due: the manual Full rebuild. */
        const val ALL_DUE = 0L

        /** DanceBrainz allows a burst of 10 lookup requests, then one every 2 seconds per client address. */
        const val DANCE_BURST_BATCHES = 10

        const val DANCE_BATCH_INTERVAL_MILLIS = 2_000L

        /** `lastModified` is truncated to whole seconds. */
        const val LAST_MODIFIED_PRECISION_MS = 1_000L
    }
}

private fun List<DeletedDto>.idsOf(type: String): Set<String> =
    filter { it.type == type }.mapTo(mutableSetOf()) { it.id }

private fun AlbumDto.hasArtistIn(artistNames: Map<String, String>): Boolean =
    artistId?.let { it in artistNames } == true

/** A chapter as the lookup or a read returned it, stored under its recording. */
internal fun DanceChapter.toEntity(mbid: String): ChapterEntity =
    ChapterEntity(
        mbid = mbid,
        startMs = startMs,
        endMs = endMs,
        title = title,
        danceTagId = danceTagId,
        danceName = danceName,
    )

/** What the automatic check does for a server (#121). */
internal enum class ScheduledSync {
    /** Nothing: the server has no change feed, or no sync point to ask it from. */
    Skip,

    /** Asks the change feed what changed since the sync point, and fetches only that. */
    Feed,
}

/** The automatic check's route: the change feed when the server has one and a sync point exists, else nothing. */
internal fun scheduledSyncFor(
    hasChangeFeed: Boolean,
    hasSyncPoint: Boolean,
): ScheduledSync = if (hasChangeFeed && hasSyncPoint) ScheduledSync.Feed else ScheduledSync.Skip
