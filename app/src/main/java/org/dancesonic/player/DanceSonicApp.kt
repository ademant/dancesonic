package org.dancesonic.player

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.work.Configuration
import androidx.work.WorkManager
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath
import org.dancesonic.player.analysis.AnalysisClient
import org.dancesonic.player.analysis.WaveformStore
import org.dancesonic.player.dance.DanceBrainzClient
import org.dancesonic.player.dance.DanceBrainzException
import org.dancesonic.player.dance.DanceBrainzResolveClient
import org.dancesonic.player.dance.DanceBrainzSettingsStore
import org.dancesonic.player.dance.DanceBrainzSource
import org.dancesonic.player.dance.DanceBrainzTokenStore
import org.dancesonic.player.data.ChapterEdits
import org.dancesonic.player.data.DanceBrainzEdits
import org.dancesonic.player.data.KeptCollections
import org.dancesonic.player.data.LibraryRepository
import org.dancesonic.player.data.LogcatSyncTimings
import org.dancesonic.player.data.PlaylistRepository
import org.dancesonic.player.data.PreludeEdits
import org.dancesonic.player.data.RecordingResolver
import org.dancesonic.player.data.RhythmTaps
import org.dancesonic.player.data.Scrobbles
import org.dancesonic.player.data.StepTaps
import org.dancesonic.player.data.SyncStateStore
import org.dancesonic.player.data.SyncTimings
import org.dancesonic.player.data.TrackRefreshThrottle
import org.dancesonic.player.data.UserBpmEditor
import org.dancesonic.player.data.UserBpmUploader
import org.dancesonic.player.data.db.DanceSonicDatabase
import org.dancesonic.player.data.db.TrackEntity
import org.dancesonic.player.data.db.recordingKey
import org.dancesonic.player.playback.AudioCache
import org.dancesonic.player.playback.AudioPrefetcher
import org.dancesonic.player.playback.DownloadConditions
import org.dancesonic.player.playback.DownloadNetwork
import org.dancesonic.player.playback.DownloadScheduler
import org.dancesonic.player.playback.DownloadSettings
import org.dancesonic.player.playback.DownloadSettingsStore
import org.dancesonic.player.playback.OfflineDownloads
import org.dancesonic.player.playback.PlaybackEvents
import org.dancesonic.player.playback.PlaybackRouteReader
import org.dancesonic.player.playback.PlaybackSettings
import org.dancesonic.player.playback.PlaybackSettingsSource
import org.dancesonic.player.playback.PlaybackSettingsStore
import org.dancesonic.player.playback.PlayerController
import org.dancesonic.player.playback.StreamDataSource
import org.dancesonic.player.playback.StreamLengths
import org.dancesonic.player.playback.WorkDownloadScheduler
import org.dancesonic.player.playback.stretch.OnsetCache
import org.dancesonic.player.security.ServerSettingsStore
import org.dancesonic.player.studio.PlayOnTarget
import org.dancesonic.player.studio.RelayClient
import org.dancesonic.player.studio.RelayGateway
import org.dancesonic.player.studio.StudioConnector
import org.dancesonic.player.studio.StudioDiscovery
import org.dancesonic.player.studio.StudioPairingStore
import org.dancesonic.player.studio.StudioRemote
import org.dancesonic.player.studio.ble.BleGateway
import org.dancesonic.player.subsonic.CleartextPolicy
import org.dancesonic.player.subsonic.LanPins
import org.dancesonic.player.subsonic.LocalNetworkAccess
import org.dancesonic.player.subsonic.PlayReporter
import org.dancesonic.player.subsonic.ServerSettings
import org.dancesonic.player.subsonic.SubsonicClient
import org.dancesonic.player.subsonic.SubsonicException
import org.dancesonic.player.subsonic.SubsonicHttp
import org.dancesonic.player.subsonic.UserBpmReporter
import org.dancesonic.player.subsonic.streamUrl
import org.dancesonic.player.subsonic.supports
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "DanceSonicApp"

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "dancesonic_settings")

class DanceSonicApp :
    Application(),
    SingletonImageLoader.Factory,
    Configuration.Provider {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // Android 17 blocks the local network until the permission is granted; requests check it first (#124).
        LocalNetworkAccess.install { LocalNetworkAccess.granted(this) }
        container = AppContainer(this, settingsDataStore)
    }

    /**
     * WorkManager starts on first use with this configuration, not from a startup provider (#139). The default
     * configuration is enough; it is provided here so the first `WorkManager.getInstance` call sets it up.
     */
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()

    /** Cover art loads through the authenticated client; see [AppContainer.imageLoader]. */
    override fun newImageLoader(context: PlatformContext): ImageLoader = container.imageLoader
}

/**
 * Manual dependency container. Small enough that a DI framework is not yet warranted.
 */
class AppContainer(
    context: Context,
    dataStore: DataStore<Preferences>,
    /** Where offline download passes are scheduled: WorkManager in the app (#139), a stand-in in tests. */
    downloadScheduler: DownloadScheduler = WorkDownloadScheduler { WorkManager.getInstance(context) },
    /** Opens the database: the app's file on disk, or a private in-memory one in tests, so no two tests share it. */
    openDatabase: (Context) -> DanceSonicDatabase = DanceSonicDatabase::create,
) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * Stops the background work, waits for it to end, then closes the database. The app's container lives as long as
     * the process and is never closed; a test closes its own, so no work of it reads a closed database during the
     * next test.
     */
    suspend fun close() {
        appScope.coroutineContext.job.cancelAndJoin()
        database.close()
    }

    /** Current server settings, kept in memory for the HTTP interceptor. Written only by [settingsStore]'s flow. */
    @Volatile
    var currentSettings: ServerSettings? = null
        private set

    val settingsStore = ServerSettingsStore(dataStore)

    /** Shared client for media streaming; sends requests to the configured server with the API key. */
    val httpClient: OkHttpClient = SubsonicHttp.okHttpClient { currentSettings }

    /**
     * Loads cover art from the server through [httpClient], so the API key is added as for every Subsonic request.
     * Cover images are cached on disk with a size cap. Coil keys the cache by the cover-art URL, which holds only the
     * album id and size: [httpClient] adds the API key to the request, never to that URL (#140).
     */
    val imageLoader: ImageLoader by lazy {
        ImageLoader
            .Builder(context.applicationContext)
            .components { add(OkHttpNetworkFetcherFactory(callFactory = { httpClient })) }
            .diskCache {
                DiskCache
                    .Builder()
                    .directory(context.cacheDir.resolve(COVER_CACHE_DIR).toOkioPath())
                    .maxSizeBytes(COVER_CACHE_BYTES)
                    .build()
            }.build()
    }

    /**
     * Audio kept on disk: played songs and the songs of kept albums and playlists. Created on first use. Until the
     * kept songs are known, the cache evicts nothing (see [AudioCache.setKept]).
     */
    val audioCache: AudioCache by lazy { AudioCache(context) }

    /** File sizes of the queued songs, read by the stream source to bound its requests. */
    val streamLengths = StreamLengths()

    /** The stream source for playback, prefetch and downloads: the authenticated client, bounded by known sizes. */
    @Suppress("UnsafeOptInUsageError") // Media3 stream classes are marked unstable; see PlayerController.
    private val streamSource =
        StreamDataSource.Factory(
            OkHttpDataSource.Factory(httpClient),
            sizeOf = streamLengths::sizeOf,
        )

    /**
     * Waveforms for the seek bar: the server's analysis, or one decoded from a track once it is wholly cached.
     * Built after [database] and [audioCache] are created.
     */
    val waveforms: WaveformStore by lazy {
        WaveformStore(
            database.waveformDao(),
            database.trackDao(),
            audioCache,
            { currentSettings },
            // The catalog client asks for the extension list once per server, not once per track (#154).
            serverSupportsAnalysis = { catalogClient(it).supports(AnalysisClient.EXTENSION) },
        )
    }

    /** Onsets of the songs playing now and next, in memory for the time-stretch on the audio thread. */
    val onsetCache: OnsetCache by lazy { OnsetCache(appScope) { songId -> waveforms.onsets(songId) } }

    /**
     * Downloads a track into the audio cache when it starts, so playback reads it once. When a download completes, the
     * track's waveform is decoded from the cache if the server had none.
     */
    private val audioPrefetcher: AudioPrefetcher by lazy {
        AudioPrefetcher(audioCache, streamSource, appScope, onCached = { songId, size ->
            waveforms.analyseCached(songId, size)
        })
    }

    val database: DanceSonicDatabase = openDatabase(context)

    /** The download choices, kept in memory so the downloads read them without waiting for the store. */
    @Volatile
    var currentDownloadSettings: DownloadSettings = DownloadSettings()
        private set

    val downloadSettingsStore = DownloadSettingsStore(dataStore)

    /** Downloads the tracks of kept albums and playlists. Started in [init]. */
    val offline =
        OfflineDownloads(
            database,
            { audioCache },
            streamSource,
            conditions = { DownloadConditions(currentSettings, currentDownloadSettings.allowMobileData) },
            network = DownloadNetwork(context),
            scheduler = downloadScheduler,
            scope = appScope,
        )

    val keptCollections = KeptCollections(database)

    /** Plays waiting to be reported to the server (#89). */
    val scrobbles =
        Scrobbles(database, currentServer = { currentSettings }, reporterFor = { PlayReporter(it, httpClient) })

    /** Sync points (change-feed position, last check). Not secret; cleared on disconnect. */
    val syncState = SyncStateStore(dataStore)

    /** The DanceBrainz address. Written only by [danceBrainzSettings]'s flow. */
    @Volatile
    var currentDanceBrainzUrl: HttpUrl = DanceBrainzClient.DEFAULT_BASE_URL
        private set

    val danceBrainzSettings = DanceBrainzSettingsStore(dataStore)

    /** Paired DanceSonic Studios (#88). Their device keys live in the Keystore; the list lives in the settings. */
    val studioPairings = StudioPairingStore(dataStore)

    /** Decides whether playback runs on this phone or on a paired Studio (#88). */
    val playOn =
        PlayOnTarget(
            scope = appScope,
            reconnect = { record, dropped -> studioRemote.reconnect(record, dropped) },
        )

    /** Pairs with and reconnects to Studios over Bluetooth, folksonic's relay and the local network. */
    val studioRemote: StudioRemote by lazy {
        StudioRemote(
            store = studioPairings,
            discovery = StudioDiscovery(context.applicationContext),
            connector = StudioConnector(timeoutSeconds = 10),
            scope = appScope,
            ble = BleGateway(context.applicationContext, appScope),
            relay =
                RelayGateway(
                    endpoint = {
                        currentSettings?.takeIf { RelayClient.usable(it) }?.let { RelayClient(httpClient, it) }
                    },
                    store = studioPairings,
                    scope = appScope,
                    phoneName = { android.os.Build.MODEL ?: "Phone" },
                ),
        )
    }

    /** The DanceBrainz sign-in token, encrypted. Empty until the user signs in. */
    val danceBrainzTokens = DanceBrainzTokenStore(dataStore)

    /** DanceBrainz changes made on this phone (shoes ratings, dance tags) and the queue of those not yet sent. */
    val edits =
        DanceBrainzEdits(database, danceBrainzTokens, { currentDanceBrainzUrl })

    /** Rhythm patterns and tap sessions on DanceBrainz (#174). Saved sessions go out through [edits]' queue. */
    val rhythmTaps = RhythmTaps(database, danceBrainzTokens, { currentDanceBrainzUrl }, flush = { edits.flush() })

    /** Dance step tap sessions on DanceBrainz (#178). Saved sessions go out through [edits]' queue. */
    val stepTaps = StepTaps(database, danceBrainzTokens, { currentDanceBrainzUrl }, flush = { edits.flush() })

    /** How the phone plays sound right now, stored with a dance step session. */
    val playbackRoute = PlaybackRouteReader(context)

    /** Chapter marks changed on DanceBrainz. Sent at once; a failed send is shown, not queued. */
    val chapters = ChapterEdits(database, danceBrainzTokens, { currentDanceBrainzUrl })

    /** The viewer's prelude on DanceBrainz, cached per recording for the waveform (#160). */
    val preludes =
        PreludeEdits(
            database,
            credential = { danceBrainzTokens.credential.first() },
            baseUrl = { currentDanceBrainzUrl },
        )

    val library =
        LibraryRepository(
            database,
            DanceBrainzSource { currentDanceBrainzUrl },
            syncState = syncState,
            timings = if (BuildConfig.DEBUG) LogcatSyncTimings() else SyncTimings.None,
        )
    val playlists = PlaylistRepository(database)

    /** Resolves songs without an MBID to their DanceBrainz recording by fingerprint (#188). */
    val recordings =
        RecordingResolver(
            database,
            credential = { danceBrainzTokens.credential.first() },
            source = { DanceBrainzResolveClient(currentDanceBrainzUrl) },
        )

    /**
     * Resolves, in the background, the songs without an MBID that are due (#188), then looks up DanceBrainz data for
     * those that got a recording. Run after a sync. Needs folksonic's analysis, which holds the fingerprints, and a
     * DanceBrainz sign-in; without either it does nothing. A failure leaves the songs due for the next sync.
     */
    fun resolveRecordings() {
        val settings = currentSettings ?: return
        appScope.launch {
            try {
                if (!catalogClient(settings).supports(AnalysisClient.EXTENSION)) return@launch
                val analysis = AnalysisClient(settings)
                val run = recordings.resolveDue { songId -> analysis.fetch(songId).fingerprint }
                if (run.resolved > 0) library.refreshDanceBrainz(full = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Log.d(TAG, "Recording resolve skipped: ${e.javaClass.simpleName}")
            }
        }
    }

    /** The listener's own tempos: written locally at once, then saved to their folksonic account. */
    val userBpms =
        UserBpmEditor(
            database,
            currentServer = { currentSettings },
            reporterFor = { UserBpmReporter(it, httpClient) },
            scope = appScope,
            sendsBarShape = { settings, shape ->
                catalogClient(settings)
                    .supports(UserBpmReporter.PATTERN_EXTENSION, UserBpmReporter.patternVersionFor(shape))
            },
        )

    /** One-time upload of tempos tapped before the account sync existed. Safe to repeat. */
    val userBpmUploader =
        UserBpmUploader(
            database,
            clientFor = ::catalogClient,
            reporterFor = { UserBpmReporter(it, httpClient) },
        )

    /** The playback choices, kept in memory so the player reads them without waiting for the store. */
    @Volatile
    var currentPlaybackSettings: PlaybackSettings = PlaybackSettings()
        private set

    val playbackSettingsStore = PlaybackSettingsStore(dataStore)

    val player =
        PlayerController(
            context,
            appScope,
            { currentSettings },
            settings =
                object : PlaybackSettingsSource {
                    override fun current(): PlaybackSettings = currentPlaybackSettings

                    override fun saveTempo(settings: PlaybackSettings) {
                        appScope.launch { playbackSettingsStore.save(settings) }
                    }
                },
            events =
                object : PlaybackEvents {
                    override fun trackStarted(songId: String) {
                        refreshPlayingTrack(songId)
                        prefetchStarted(songId)
                        appScope.launch { scrobbles.flush() }
                        appScope.launch {
                            waveforms.loadFromServer(songId)
                            onsetCache.refresh(songId)
                        }
                    }

                    override fun queued(
                        queue: List<TrackEntity>,
                        startIndex: Int,
                        settings: ServerSettings,
                    ) = onQueued(queue, startIndex, settings)

                    override fun playCounted(
                        songId: String,
                        startedAtMs: Long,
                    ) {
                        appScope.launch { scrobbles.record(songId, startedAtMs) }
                    }
                },
        )

    /**
     * Downloads a track as it starts, so that playing it reads one whole copy and the player does not reopen the
     * file. A track started with Next was not in the queue's first slot, so it would otherwise be streamed twice.
     */
    private fun prefetchStarted(songId: String) {
        val settings = currentSettings ?: return
        val size = streamLengths.sizeOf(songId) ?: return
        audioPrefetcher.prefetch(songId, settings.streamUrl(songId), size)
    }

    /** Records the queue's sizes, then downloads the track that begins when its size is known. */
    private fun onQueued(
        queue: List<TrackEntity>,
        startIndex: Int,
        settings: ServerSettings,
    ) {
        streamLengths.remember(queue)
        val first = queue.getOrNull(startIndex) ?: return
        first.sizeBytes?.let { audioPrefetcher.prefetch(first.id, settings.streamUrl(first.id), it) }
    }

    private var cachedCatalogClient: SubsonicClient? = null

    /**
     * Makes [client] the catalog client when it is for the same server and key. The connect check uses it,
     * so its extension list is not asked for again by the sync that follows.
     */
    @Synchronized
    fun adoptCatalogClient(client: SubsonicClient) {
        cachedCatalogClient = client
    }

    /**
     * The client for catalog sync. Reused while the server and key are unchanged, so the server's extension
     * list is asked for once rather than on every Refresh.
     */
    @Synchronized
    fun catalogClient(settings: ServerSettings): SubsonicClient {
        val cached = cachedCatalogClient ?: return SubsonicClient(settings).also { cachedCatalogClient = it }
        if (cached.settings.baseUrl == settings.baseUrl &&
            cached.settings.auth == settings.auth &&
            cached.settings.keyInHeader == settings.keyInHeader
        ) {
            return cached
        }
        return SubsonicClient(settings).also { cachedCatalogClient = it }
    }

    /**
     * Forgets what belongs to the current server before the app disconnects or switches to another one: the synced
     * catalog and sync point, cached audio and waveforms, kept collections, waiting plays, and the player's queue and
     * state (#130). Playlists stay. The stored settings are left to the caller.
     */
    suspend fun forgetServerData() {
        player.reset()
        synchronized(this) { cachedCatalogClient = null }
        library.clearCatalog()
        syncState.clear()
        audioCache.clear()
        waveforms.clear()
        keptCollections.forgetAll()
        scrobbles.forgetAll()
    }

    /**
     * Compares a track that just started with the server, in the background. Playback never waits for it,
     * and a failed check only leaves the stored rows as they were.
     */
    private fun refreshPlayingTrack(songId: String) {
        val settings = currentSettings ?: return
        appScope.launch {
            // The shoes rating is cached, and read again at most once a day. A failure leaves the cached value.
            val mbid = database.trackDao().get(songId)?.recordingKey
            mbid?.let { edits.refreshShoes(listOf(it)) }
            if (mbid != null) {
                try {
                    preludes.refresh(mbid)
                } catch (e: DanceBrainzException) {
                    // A failed read leaves the last cached prelude; the write itself still reports failures to the UI.
                    Log.d(TAG, "Prelude refresh failed: ${e.message}")
                }
            }
        }
        refreshTrack(songId)
    }

    /** Throttles the one-track refreshes, so a track is asked for at most every few hours (#121). */
    private val trackRefresh = TrackRefreshThrottle()

    /**
     * Compares one stored track with the server, in the background: when it starts playing, and when its details are
     * opened (#121). On a standard Subsonic server this replaces a scheduled catalog-wide sync. Throttled per track;
     * a failure only leaves the stored rows as they were.
     */
    fun refreshTrack(songId: String) {
        val settings = currentSettings ?: return
        appScope.launch {
            try {
                val client = catalogClient(settings)
                // A server with a change feed keeps every stored track current through the sync (#154).
                if (library.hasChangeFeed(client)) return@launch
                trackRefresh.run(songId) { library.refreshTrack(client, songId) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SubsonicException) {
                // Deliberately not shown: the stored track still plays, and the next sync corrects it.
                Log.d(TAG, "Track refresh skipped: ${e.javaClass.simpleName}")
            }
        }
    }

    /** Analyses being fetched ahead, so a song asked for again while one runs is not fetched twice. */
    private val analysisAhead = ConcurrentHashMap.newKeySet<String>()

    /**
     * Fetches the server's analysis of the song that plays next, so its start does not wait for the request (#154).
     * Does nothing for a song already stored or already being fetched.
     */
    fun prepareUpcoming(songId: String) {
        if (!analysisAhead.add(songId)) return
        appScope.launch {
            try {
                waveforms.loadFromServer(songId)
                onsetCache.refresh(songId)
            } finally {
                analysisAhead.remove(songId)
            }
        }
    }

    init {
        // Every stored track's size bounds its stream requests, however the track was started (#154).
        database
            .trackDao()
            .observeSizes()
            .onEach { rows -> streamLengths.replaceAll(rows.associate { it.id to it.sizeBytes }) }
            .launchIn(appScope)
        settingsStore.settings
            .onEach {
                currentSettings = it
                LanPins.remember(it)
                CleartextPolicy.remember(it)
                offline.kick()
            }.launchIn(appScope)
        downloadSettingsStore.settings
            .onEach {
                currentDownloadSettings = it
                offline.kick()
            }.launchIn(appScope)
        offline.start()
        danceBrainzSettings.baseUrl
            .onEach { currentDanceBrainzUrl = it }
            .launchIn(appScope)
        playbackSettingsStore.settings
            .onEach {
                currentPlaybackSettings = it
                // A tap tempo only records a measurement; its target save must not retime the track being heard.
                if (playbackSettingsStore.consumeApplyToPlayback()) player.settingsChanged()
            }.launchIn(appScope)
    }
}

private const val COVER_CACHE_DIR = "cover_art"
private const val COVER_CACHE_BYTES = 64L * 1024 * 1024
