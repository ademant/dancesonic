package org.dancesonic.player.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.SimpleCache
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Keeps audio on disk under [maxBytes], least recently used first, except for kept songs (see [setKept]), which stay
 * until they are unmarked. Entries are keyed by song id (see [org.dancesonic.player.playback.PlayerController]),
 * never by the stream URL, which carries the API key. Cleared when the connection changes, because song ids belong
 * to one server.
 */
@Suppress("UnsafeOptInUsageError") // Media3 cache classes are marked unstable; see PlayerController.
class AudioCache(
    context: Context,
    maxBytes: Long = DEFAULT_MAX_BYTES,
    /** Where file work runs. Tests pass their own (#137). */
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /** The songs that must stay on disk, or null until the first set is loaded. See [setKept]. */
    @Volatile
    private var keptSongs: Set<String>? = null

    private val cache: SimpleCache =
        SimpleCache(
            File(context.cacheDir, DIRECTORY),
            // Until the kept set is known, every song counts as kept, so the cache evicts nothing that might be kept.
            KeepAwareEvictor(maxBytes) { songId -> keptSongs?.contains(songId) ?: true },
            StandaloneDatabaseProvider(context),
        )

    /**
     * Replaces the songs that must stay on disk. Until this is first called, nothing is evicted. Read by the evictor
     * when it next has to make room.
     */
    fun setKept(songIds: Set<String>) {
        keptSongs = songIds
    }

    /** Bytes used by the whole cache: kept songs and played ones together. */
    fun cacheBytes(): Long = cache.cacheSpace

    /** Removes every cached song that is not in [songIds], such as songs a sync dropped from the server. */
    suspend fun removeUnknown(songIds: Set<String>) =
        withContext(io) {
            cache.keys
                .toList()
                .filterNot(songIds::contains)
                .forEach(cache::removeResource)
        }

    /**
     * Wraps [upstream] so that bytes already on disk are read from the cache. A cache error falls back to the
     * network instead of failing playback.
     */
    fun dataSourceFactory(upstream: DataSource.Factory): DataSource.Factory = cachingFactory(upstream)

    private fun cachingFactory(upstream: DataSource.Factory): CacheDataSource.Factory =
        CacheDataSource
            .Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstream)
            // Block-on-cache makes a reader wait for a download already in progress for the same bytes, instead of
            // opening a second connection to the server for them.
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR or CacheDataSource.FLAG_BLOCK_ON_CACHE)
            // A waiting reader gets no byte until the download has written a whole block to disk. Media3's blocks
            // are 5 MiB; smaller ones let a track that is already being downloaded start within a second or so.
            .setCacheWriteDataSinkFactory(CacheDataSink.Factory().setCache(cache).setFragmentSize(WRITE_BLOCK_BYTES))

    /**
     * Reads a track from the cache only. A byte the cache lacks is an error, never a download, so whatever reads
     * through this (the waveform decoder) cannot stream a track.
     */
    fun cacheOnlyFactory(): DataSource.Factory =
        CacheDataSource
            .Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(DataSource.Factory { NotCachedDataSource })
            .setFlags(0)

    /** True when the whole track of [size] bytes is on disk under [key]. */
    fun holdsWhole(
        key: String,
        size: Long,
    ): Boolean = cache.isCached(key, 0, size)

    /**
     * Downloads the whole track [uri] into the cache with one request, unless it is already there. It reads the track
     * the way the player does, so playback then comes from disk and the start and end of the file are not fetched
     * twice. Cancelling the caller stops the download.
     */
    suspend fun prefetch(
        key: String,
        uri: Uri,
        size: Long,
        upstream: DataSource.Factory,
    ) = withContext(io) {
        if (holdsWhole(key, size)) return@withContext
        // With the length on record, a reader that reaches the end stops there instead of asking the server for bytes
        // past it, which it answers with 416 (#154).
        rememberLength(key, size)
        // Unbounded, like the player's first request: the cache learns the track's total length from the response,
        // and later unbounded reads are then served from disk.
        // In blocks, as the player writes: without the flag the whole track went to disk as one file, and the
        // player, waiting for the same track, did not start until all of it had arrived.
        val spec =
            DataSpec
                .Builder()
                .setUri(uri)
                .setKey(key)
                .setFlags(DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION)
                .build()
        val source = cachingFactory(upstream).createDataSource()
        try {
            source.open(spec)
            val buffer = ByteArray(PREFETCH_BUFFER_BYTES)
            while (source.read(buffer, 0, buffer.size) != C.RESULT_END_OF_INPUT) {
                ensureActive()
            }
        } finally {
            source.close()
        }
    }

    private fun rememberLength(
        key: String,
        size: Long,
    ) {
        if (ContentMetadata.getContentLength(cache.getContentMetadata(key)) == size) return
        val mutations = ContentMetadataMutations()
        ContentMetadataMutations.setContentLength(mutations, size)
        cache.applyContentMetadataMutations(key, mutations)
    }

    /** Removes every cached track. Runs on IO because it deletes files. */
    suspend fun clear() =
        withContext(io) {
            cache.keys.toList().forEach { cache.removeResource(it) }
        }

    companion object {
        const val DEFAULT_MAX_BYTES: Long = 2L * 1024 * 1024 * 1024
        private const val DIRECTORY = "audio"
        private const val PREFETCH_BUFFER_BYTES = 64 * 1024

        /** Size of the blocks a download writes to disk; a reader waiting for the same track gets each as it lands. */
        internal const val WRITE_BLOCK_BYTES: Long = 512L * 1024
    }
}

/** The upstream of a cache-only read: it refuses every request, so a missing byte fails instead of downloading. */
@Suppress("UnsafeOptInUsageError") // Media3 data source classes are marked unstable; see PlayerController.
private object NotCachedDataSource : DataSource {
    override fun addTransferListener(transferListener: TransferListener) = Unit

    override fun open(dataSpec: DataSpec): Long = throw IOException("Track is not in the audio cache")

    override fun read(
        buffer: ByteArray,
        offset: Int,
        length: Int,
    ): Int = throw IOException("Track is not in the audio cache")

    override fun getUri(): Uri? = null

    override fun close() = Unit
}
