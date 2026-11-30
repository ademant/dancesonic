package org.dancesonic.player.dance

/** How long a finger stays down for one tap of a rhythm pattern. */
enum class RhythmTapKind {
    Short,
    Long,
}

/** One tap of a rhythm pattern: its label in the notation (`m`, `3`, `et`) and whether it is a long or short tap. */
data class RhythmToken(
    val label: String,
    val kind: RhythmTapKind,
)

/**
 * The DanceBrainz rhythm notation (dancebrainz #346): a digit `1`–`9` is a short tap on that beat, `et` is a short
 * offbeat after the beat before it, `m` is a long tap, and `-` only separates groups. So `m123` is long, short,
 * short, short, and `1-3` is two short taps.
 *
 * The server derives each pattern's taps itself and the app uses its answer. This copy of the grammar labels the
 * taps for display and checks a new pattern before it is sent.
 */
object RhythmNotation {
    private const val OFFBEAT = "et"
    private const val SEPARATOR = '-'
    private const val LONG = 'm'

    /** The taps of [pattern] in order, or null when it is not valid notation. Mirrors the server's parser. */
    @Suppress("CyclomaticComplexMethod") // One branch per token of the grammar, as on the server.
    fun parse(pattern: String): List<RhythmToken>? {
        val tokens = mutableListOf<RhythmToken>()
        var afterDigit = false
        var offbeatUsed = false
        var needToken = true
        var i = 0
        while (i < pattern.length) {
            val c = pattern[i]
            when {
                c in '1'..'9' -> {
                    tokens += RhythmToken(c.toString(), RhythmTapKind.Short)
                    afterDigit = true
                    offbeatUsed = false
                    needToken = false
                    i++
                }
                pattern.startsWith(OFFBEAT, i) -> {
                    if (!afterDigit || offbeatUsed) return null
                    tokens += RhythmToken(OFFBEAT, RhythmTapKind.Short)
                    offbeatUsed = true
                    needToken = false
                    i += OFFBEAT.length
                }
                c == LONG -> {
                    tokens += RhythmToken(LONG.toString(), RhythmTapKind.Long)
                    afterDigit = false
                    offbeatUsed = false
                    needToken = false
                    i++
                }
                c == SEPARATOR && !needToken && i + 1 < pattern.length -> {
                    needToken = true
                    i++
                }
                else -> return null
            }
        }
        return tokens.takeUnless { needToken || it.isEmpty() }
    }
}
