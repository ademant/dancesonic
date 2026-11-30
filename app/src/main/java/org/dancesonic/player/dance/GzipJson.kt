package org.dancesonic.player.dance

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer
import okio.GzipSink
import okio.buffer

/** The `Content-Encoding` a body built by [gzipJsonBody] must be sent with. */
internal const val GZIP_ENCODING = "gzip"

private val JSON_MEDIA_TYPE = "application/json".toMediaType()

/**
 * [json] as a gzip-compressed request body. DanceBrainz decodes `Content-Encoding: gzip` on POST and PUT bodies
 * (dancebrainz #346), and a long rhythm tap session is tens of kilobytes of JSON that compresses well. The body is
 * compressed in memory, so its length is known and it is sent with a `Content-Length` rather than chunked.
 */
internal fun gzipJsonBody(json: String): RequestBody {
    val compressed = Buffer()
    GzipSink(compressed).buffer().use { it.writeUtf8(json) }
    return compressed.readByteString().toRequestBody(JSON_MEDIA_TYPE)
}
