package com.mkm.frame.engine

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Live checks against public posts. Run with MKM_NET=1. */
class VerifierLiveTest {
    private val enabled = System.getenv("MKM_NET") == "1"
    private val work = File(System.getProperty("java.io.tmpdir"), "mkm-live").apply { mkdirs() }

    @Test fun originalServedPostIsDetectedAs4k120() {
        if (!enabled) return
        val r = TikTokVerifier().verify("https://www.tiktok.com/@dickynewsofficial/video/7720696240492563732", null, work, 120.0)
        println(r.toArabic())
        assertTrue(r.post.servedAsOriginal)
        assertEquals(Verdict.PASS, r.verdict)
    }

    @Test fun transcodedPostIsRejected() {
        if (!enabled) return
        val r = TikTokVerifier().verify("https://www.tiktok.com/@tiktok/video/7694797676306615583", null, work, 120.0)
        println(r.toArabic())
        assertEquals(Verdict.FAIL, r.verdict)
    }
}
