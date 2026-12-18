package org.dancesonic.player.data

import org.dancesonic.player.data.db.DanceTagEntity
import org.dancesonic.player.data.db.DanceTrackRow
import org.dancesonic.player.data.db.UNKNOWN_DANCE_TAG

/**
 * One dance of the Dance tab with the parts below it (#182). [key] names it within the tree: a tag id, or the name
 * while the id is not known yet. [ownTrackIds] are the tracks tagged with this dance itself; [allTrackIds] adds the
 * tracks of every part below it.
 */
data class DanceNode(
    val key: String,
    val name: String,
    val tagId: Long,
    val parts: List<DanceNode>,
    val ownTrackIds: Set<String>,
    val allTrackIds: Set<String>,
) {
    /** The dances to read the tracks of: this one alone, or with [withParts] this one and every part below it. */
    fun scope(withParts: Boolean): DanceScope {
        val nodes = if (withParts) flatten() else listOf(this)
        return DanceScope(
            tagIds = nodes.filter { it.tagId != UNKNOWN_DANCE_TAG }.map { it.tagId },
            names = nodes.filter { it.tagId == UNKNOWN_DANCE_TAG }.map { it.name },
        )
    }

    private fun flatten(): List<DanceNode> = listOf(this) + parts.flatMap { it.flatten() }
}

/** A set of dances: by tag id, and by name for dances whose id is not known yet. */
data class DanceScope(
    val tagIds: List<Long>,
    val names: List<String>,
)

/**
 * The dances of the library as DanceBrainz orders them (#182). Only dances that have a track, themselves or in a part
 * below them, are kept. The top dances are sorted by name, the parts of a dance by tag id, which is the order they were
 * added to DanceBrainz in, such as ton simple, tamm-kreizh, ton double.
 *
 * A dance whose tag is missing from [tags], or whose parent is, stands at the top. A dance stored before tag ids were
 * kept stands at the top by name until the next lookup fills in its id.
 */
fun danceTree(
    tags: List<DanceTagEntity>,
    rows: List<DanceTrackRow>,
): List<DanceNode> {
    val known = tags.associateBy { it.id }
    val byId = rows.filter { it.danceTagId != UNKNOWN_DANCE_TAG }.groupBy { it.danceTagId }
    // A tag a track uses but the tree does not hold yet still gets a node, named as the track's row names it.
    val nodes =
        known.mapValues { it.value.name } +
            byId.filterKeys { it !in known }.mapValues { (_, list) -> list.first().danceType }
    val parentOf = { id: Long -> known[id]?.parentId?.takeIf { it in nodes } }
    val partsOf = nodes.keys.groupBy(parentOf)

    fun build(id: Long): DanceNode? {
        val parts = partsOf[id].orEmpty().sorted().mapNotNull(::build)
        val own = byId[id].orEmpty().mapTo(mutableSetOf()) { it.trackId }
        val all = own + parts.flatMap { it.allTrackIds }
        if (all.isEmpty()) return null
        return DanceNode(tagKey(id), nodes.getValue(id), id, parts, own, all)
    }

    val tops = partsOf[null].orEmpty().mapNotNull(::build)
    val byName =
        rows
            .filter { it.danceTagId == UNKNOWN_DANCE_TAG }
            .groupBy { it.danceType }
            .map { (name, list) ->
                val ids = list.mapTo(mutableSetOf()) { it.trackId }
                DanceNode(nameKey(name), name, UNKNOWN_DANCE_TAG, emptyList(), ids, ids)
            }
    return (tops + byName).sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
}

/**
 * The dances along [keys], starting at the top of [tree]. It stops at the first key that is no longer there, such as
 * a dance whose last track left the library, so the caller can drop the rest of its path.
 */
fun List<DanceNode>.walk(keys: List<String>): List<DanceNode> {
    val found = mutableListOf<DanceNode>()
    var level = this
    for (key in keys) {
        val node = level.firstOrNull { it.key == key } ?: break
        found += node
        level = node.parts
    }
    return found
}

private fun tagKey(id: Long) = "t$id"

private fun nameKey(name: String) = "n:$name"
