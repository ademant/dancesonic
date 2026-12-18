package org.dancesonic.player.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.dancesonic.player.data.DanceNode
import org.dancesonic.player.data.DanceScope
import org.dancesonic.player.data.db.TrackWithTempo
import org.dancesonic.player.data.walk
import org.dancesonic.player.playback.PlayerController
import kotlin.random.Random

/**
 * The Dance tab (#182). It opens on the top dances; a dance with parts, such as Gavotte des Montagnes, opens a list
 * of "All tracks", the dance "as a whole" when tracks are tagged with it rather than a part, and its parts. A dance
 * without parts opens straight on its tracks. The path at the top and the back gesture go up one level.
 */
@Composable
@Suppress("LongParameterList") // One view model per section of the screen; the root is the only caller.
fun DanceScreen(
    vm: LibraryViewModel,
    player: PlayerController,
    playlistVm: PlaylistViewModel,
    onOpenConfig: () -> Unit,
    // Starts a list at an index as the new queue. A parameter so tests can see what Play and a row tap start.
    play: (List<TrackWithTempo>, Int) -> Unit = player::play,
) {
    val tree by vm.danceTree.collectAsStateWithLifecycle()
    var path by rememberSaveable(stateSaver = PATH_SAVER) { mutableStateOf(emptyList<String>()) }
    val level = danceLevel(tree, path)
    BackHandler(enabled = level.path.isNotEmpty()) { path = level.path.dropLast(1) }

    Column(Modifier.fillMaxSize()) {
        TabHeader("Dance", onOpenConfig)
        val crumbs = level.crumbs { path = it }
        val dance = level.dance
        when {
            dance == null ->
                TopDances(tree, vm) { path = listOf(it.key) }
            level.tracks != null ->
                DanceTracks(level.path, level.tracks, crumbs, vm, playlistVm, play)
            else ->
                DanceParts(dance, crumbs) { path = level.path + it }
        }
    }
}

/** The top dances, grouped by first letter. */
@Composable
private fun TopDances(
    tree: List<DanceNode>,
    vm: LibraryViewModel,
    onOpen: (DanceNode) -> Unit,
) {
    if (tree.isEmpty()) {
        EmptyHint("No dance metadata yet. Tracks appear here once they match a DanceBrainz recording.")
        return
    }
    val listState = keptListState(vm, "dances")
    val groups = remember(tree) { groupByFirstLetter(tree) { it.name } }
    LetterGroupedList(
        groups = groups,
        listState = listState,
        sections = vm.danceSections,
        key = { it.key },
        row = { node: DanceNode ->
            ListRow(title = node.name, subtitle = danceSubtitle(node), onClick = { onOpen(node) })
        },
    )
}

/** The choices under a dance with parts: all its tracks, the dance as a whole, and each part. */
@Composable
private fun DanceParts(
    dance: DanceNode,
    crumbs: List<Crumb>,
    onOpen: (String) -> Unit,
) {
    Breadcrumbs(crumbs)
    LazyColumn {
        item(key = ALL) {
            ListRow(
                title = ALL_TRACKS,
                subtitle = count(dance.allTrackIds.size, "track"),
                onClick = { onOpen(ALL) },
            )
        }
        if (dance.ownTrackIds.isNotEmpty()) {
            item(key = WHOLE) {
                ListRow(
                    title = "${dance.name} $AS_A_WHOLE",
                    subtitle = count(dance.ownTrackIds.size, "track"),
                    onClick = { onOpen(WHOLE) },
                )
            }
        }
        items(dance.parts, key = { it.key }) { part ->
            ListRow(title = part.name, subtitle = danceSubtitle(part), onClick = { onOpen(part.key) })
        }
    }
}

/** The tracks of [scope], with the path, Play and the sort over them. */
@Composable
@Suppress("LongParameterList") // The level's path and scope, its bar and the models its rows use.
private fun DanceTracks(
    path: List<String>,
    scope: DanceScope,
    crumbs: List<Crumb>,
    vm: LibraryViewModel,
    playlistVm: PlaylistViewModel,
    play: (List<TrackWithTempo>, Int) -> Unit,
) {
    val shoes by vm.shoes.collectAsStateWithLifecycle()
    var trackSort by rememberSaveable { mutableStateOf(TrackSort.ARTIST_TITLE) }
    var shuffleSeed by rememberSaveable { mutableLongStateOf(0L) }
    val listKey = "dance:" + path.joinToString("/")
    key(listKey) {
        val tracks by remember(scope) { vm.tracksForDances(scope) }.collectAsStateWithLifecycle(emptyList())
        val shown =
            remember(tracks, trackSort, shuffleSeed, shoes) { sortTracks(tracks, trackSort, shuffleSeed, shoes) }
        val listState = keptListState(vm, listKey)
        ScrollToTopOnReorder(listState, order = trackSort to shuffleSeed)
        // The header names the tab; the path, Play and the sort only appear once a dance is open.
        DanceTracksBar(
            crumbs = crumbs,
            sort = trackSort,
            canPlay = shown.isNotEmpty(),
            onPlayAll = { play(shown, 0) },
            onSort = { option ->
                // Each pick of Randomize deals a new order.
                if (option == TrackSort.RANDOM) shuffleSeed = Random.nextLong()
                trackSort = option
            },
        )
        TrackList(
            tracks = shown,
            onPlay = { index -> play(shown, index) },
            playlistVm = playlistVm,
            libraryVm = vm,
            listState = listState,
            shoes = shoes,
            tabularDetails = true,
        )
    }
}

/**
 * Where the Dance tab stands. [path] is the part of the saved path that still exists: the keys of the open dances,
 * then [ALL] or [WHOLE] when one of those lists is open. [dance] is the deepest open dance, null at the top. [tracks]
 * is the scope to list, null while a dance's parts are shown.
 */
internal data class DanceLevel(
    val path: List<String>,
    val nodes: List<DanceNode>,
    val tracks: DanceScope?,
) {
    val dance: DanceNode? get() = nodes.lastOrNull()

    /** Dance › each open dance › the open list; a tap goes to that level. */
    fun crumbs(goTo: (List<String>) -> Unit): List<Crumb> =
        buildList {
            add(Crumb("Dance", current = path.isEmpty()) { goTo(emptyList()) })
            nodes.forEachIndexed { index, node ->
                val upTo = nodes.take(index + 1).map { it.key }
                add(Crumb(node.name, current = upTo == path) { goTo(upTo) })
            }
            when (path.lastOrNull()) {
                ALL -> add(Crumb(ALL_TRACKS, current = true))
                WHOLE -> add(Crumb("As a whole", current = true))
            }
        }
}

/** Resolves the saved [path] against [tree]. A dance that is gone ends the path there. */
internal fun danceLevel(
    tree: List<DanceNode>,
    path: List<String>,
): DanceLevel {
    val list = path.lastOrNull()?.takeIf { it == ALL || it == WHOLE }
    val keys = if (list != null) path.dropLast(1) else path
    val nodes = tree.walk(keys)
    val dance = nodes.lastOrNull()
    val shownList = list.takeIf { nodes.size == keys.size && dance != null && dance.parts.isNotEmpty() }
    val tracks =
        when {
            dance == null -> null
            dance.parts.isEmpty() -> dance.scope(withParts = false)
            shownList == ALL -> dance.scope(withParts = true)
            shownList == WHOLE -> dance.scope(withParts = false)
            else -> null
        }
    return DanceLevel(nodes.map { it.key } + listOfNotNull(shownList), nodes, tracks)
}

/** "12 tracks", and the number of parts when the dance has any. */
private fun danceSubtitle(node: DanceNode): String {
    val tracks = count(node.allTrackIds.size, "track")
    return if (node.parts.isEmpty()) tracks else "$tracks · ${count(node.parts.size, "part")}"
}

/** The path is a list of keys; a saved state holds it as such. */
private val PATH_SAVER = listSaver<List<String>, String>(save = { it }, restore = { it })

/** Path keys of the two lists under a dance with parts. Dance keys start with `t` or `n:`, so they never clash. */
internal const val ALL = "*all"
internal const val WHOLE = "*whole"

internal const val ALL_TRACKS = "All tracks"
internal const val AS_A_WHOLE = "as a whole"
