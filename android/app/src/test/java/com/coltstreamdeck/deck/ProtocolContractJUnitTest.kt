package com.coltstreamdeck.deck

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Runs the protocol contract checks under `./gradlew :app:testDebugUnitTest`.
 *
 * The checks themselves live in [ProtocolContract] so they can also run on a
 * bare JVM via tools/verify-kotlin-core.sh, which is how they get exercised in
 * environments with no Android SDK.
 */
class ProtocolContractJUnitTest {

    @Test
    fun `client and host agree on the wire format`() {
        // The host's shipped profile is the real cross-language fixture. When the
        // test runs outside the repo checkout it is simply skipped.
        val hostProfile = sequenceOf(
            "../../host/profiles/claude-code.json",
            "../host/profiles/claude-code.json",
            "host/profiles/claude-code.json",
        ).map(::File).firstOrNull { it.exists() }?.readText()

        assertEquals(0, ProtocolContract.runAll(hostProfile))
    }
}
