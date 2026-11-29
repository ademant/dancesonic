package org.dancesonic.player.testsupport

import mockwebserver3.MockResponse

/** A copy of this response with the HTTP status [code]; mockwebserver3 responses are immutable. */
fun MockResponse.withCode(code: Int): MockResponse = newBuilder().code(code).build()
