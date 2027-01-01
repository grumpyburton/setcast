package app.setcast

import app.setcast.audio.*
import app.setcast.data.*
import app.setcast.stream.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

class LogicTest {
    @Test fun endpoints() {
        assertNull(Endpoints.problem(MIXCLOUD_URL))
        assertNull(Endpoints.problem("rtmps://live.example.com:443/app/"))
        listOf("http://x.com/live", "rtmp://", "rtmp://host", "nonsense", "rtmp://a b/live", "rtmp://u:p@host/live")
            .forEach { assertNotNull(it, Endpoints.problem(it)) }
        assertEquals("rtmp://h/live/abc", Endpoints.join(" rtmp://h/live/ ", " /abc\n"))
        assertEquals("rtmp://h/live", Endpoints.join("rtmp://h/live", ""))
        assertEquals("fail rtmp://h/live/•••", Endpoints.redact("fail rtmp://h/live/abc-123", "abc-123", "", null))
    }

    @Test fun youtubeLinks() {
        val id = "5uZa3-RMFos"
        assertEquals(id, YouTubeLinks.id(Settings().youtubeLink))
        listOf(
            "https://www.youtube.com/watch?v=$id", " youtube.com/watch?app=desktop&v=$id&t=5s ", "https://youtu.be/$id?si=abc",
            "https://m.youtube.com/live/$id?feature=share", "https://www.youtube.com/embed/$id", "https://youtube.com/shorts/$id",
        ).forEach { assertEquals(it, id, YouTubeLinks.id(it)) }
        listOf(
            "", id, "https://www.youtube.com/@webcamsydney", "https://www.youtube.com/watch?v=short", "https://www.youtube.com/watch",
            "https://example.com/watch?v=$id", "https://youtube.com.example.com/watch?v=$id", "javascript://youtube.com/watch?v=$id",
            "https://youtu.be/$id'+alert(1)", "https://www.youtube.com/watch?v=$id%27",
        ).forEach { assertNull(it, YouTubeLinks.id(it)) }
    }

    @Test fun onlyCamerasNeedCameraPermission() =
        assertEquals(listOf(VideoKind.CAMERA, VideoKind.USB_CAMERA), VideoKind.entries.filter { it.usesCamera })

    @Test fun stereoPairs() {
        val four = floatArrayOf(1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f)
        val out = FloatArray(4)
        extractStereo(four, 2, 4, 2, out)
        assertArrayEquals(floatArrayOf(3f, 4f, 7f, 8f), out, 0f)
        extractStereo(floatArrayOf(1f, 2f), 2, 1, 0, out)
        assertArrayEquals(floatArrayOf(1f, 1f, 2f, 2f), out, 0f)
        extractStereo(four, 2, 4, 6, out) // saved pair no longer exists
        assertArrayEquals(floatArrayOf(1f, 2f, 5f, 6f), out, 0f)
    }

    @Test fun limiterHoldsCeilingAndLeavesQuietAudioAlone() {
        val ceiling = dbToGain(-1f)
        val loud = FloatArray(9600) { 3f * sin(it * 0.05f) }
        Limiter(48000).process(loud, 4800)
        assertTrue(loud.all { abs(it) <= ceiling + 1e-4f })
        val quiet = FloatArray(200) { 0.3f * sin(it * 0.05f) }
        val copy = quiet.copyOf()
        Limiter(48000).process(quiet, 100)
        assertArrayEquals(copy, quiet, 1e-6f)
    }

    @Test fun metersAndPcm() {
        val m = measure(floatArrayOf(1f, 0.5f, -1f, -0.5f), 2)
        assertEquals(0f, m.peakL, 0.01f); assertEquals(-6.02f, m.peakR, 0.01f); assertTrue(m.clipped)
        assertEquals(SILENCE_DB, measure(FloatArray(4), 2).peakL, 0f)
        val b = ByteArray(6)
        toPcm16(floatArrayOf(1f, -2f, 0f), 3, b)
        assertArrayEquals(byteArrayOf(-1, 127, 0, -128, 0, 0), b)
    }

    @Test fun audioClockFollowsDriftWithoutGoingBackwards() {
        val clock = AudioClock(48000)
        var now = 1_000_000.0
        var last = Long.MIN_VALUE
        repeat(340_000) { // about two hours with a crystal running 100 ppm off
            now += 1024 * 1_000_000.0 / 48000 * 1.0001
            val pts = clock.next(1024, now.toLong())
            assertTrue(pts > last)
            last = pts
        }
        assertTrue(abs(now - 1024 * 1e6 / 48000 - last) < 5_000)
    }

    @Test fun audioClockJumpsForwardAfterGap() {
        val clock = AudioClock(48000)
        clock.next(1024, 1_000_000)
        assertTrue(clock.next(1024, 6_000_000) > 5_900_000)
    }

    @Test fun reconnect() {
        assertEquals(listOf(2000L, 4000L, 8000L, 16000L, 30000L, 30000L), (1..6).map(ReconnectPolicy::delayMs))
        assertFalse(ReconnectPolicy.shouldRetry("onStatus: NetStream.Publish.BadName", false, 1))
        assertTrue(ReconnectPolicy.shouldRetry("onStatus: NetStream.Publish.BadName", true, 50))
        assertTrue(ReconnectPolicy.shouldRetry("Broken pipe", false, 1))
        assertFalse(ReconnectPolicy.shouldRetry("Broken pipe", false, 5))
        assertFalse(ReconnectPolicy.shouldRetry("Endpoint malformed", true, 1))
    }

    @Test fun budgetProtectsAudio() {
        val b = BitrateBudget(2_500_000, 320_000)
        assertEquals(2_820_000, b.total)
        assertEquals(1_180_000, b.videoFor(1_500_000))
        assertEquals(250_000, b.videoFor(100_000))
        assertEquals(2_500_000, b.videoFor(9_000_000))
    }

    @Test fun fanoutRunsOneEncoderForAllServers() {
        val log = mutableListOf<String>()
        val f = Fanout<String>({ log += "enc+" }, { log += "enc-" }, { log += "+$it" }, { log += "-$it" })
        f.add("a", "A"); f.add("b", "B"); f.remove("a"); f.remove("a"); f.remove("b")
        assertEquals(listOf("enc+", "+A", "+B", "-A", "-B", "enc-"), log)
        log.clear(); f.add("a", "A"); f.clear()
        assertEquals(listOf("enc+", "+A", "-A", "enc-"), log)
    }

    @Test fun tracklist() {
        val s = SetEntry("1", "My \"set\"", 0, tracks = listOf(Track(3_725_500, ""), Track(65_000, "Artist - Tune")))
        assertEquals("My \"set\"\n1. 01:05  Artist - Tune\n2. 1:02:05  Unknown track", TracklistExport.text(s))
        val cue = TracklistExport.cue(s, "a.mp4")
        assertTrue(cue.contains("TITLE \"My 'set'\"")); assertTrue(cue.contains("PERFORMER \"Artist\""))
        assertTrue(cue.contains("INDEX 01 62:05:37"))
    }

    @Test fun cameraRotation() {
        val c = app.setcast.video.CameraRotation
        assertTrue(c.portrait(90, 0)); assertFalse(c.portrait(90, 270)); assertFalse(c.portrait(270, 90)) // phone
        assertFalse(c.portrait(0, 0)); assertTrue(c.portrait(0, 90)) // naturally landscape tablet
        assertEquals(0, c.settle(0, 40)); assertEquals(90, c.settle(0, 65))
        assertEquals(0, c.settle(270, 350)); assertEquals(270, c.settle(0, 262))
    }

    @Test fun congestionSkipsVideoUntilACleanKeyframe() {
        val g = VideoGate()
        assertTrue(g.allow(159, false)); assertFalse(g.allow(160, false)); assertFalse(g.allow(5, false))
        assertFalse(g.allow(80, true)); assertTrue(g.allow(40, true)); assertTrue(g.allow(40, false))
        assertEquals(3L, g.skipped)
    }

    @Test fun queueHoldsAMinuteOfAudioOnceVideoStops() {
        val audioFramesPerSecond = 48_000 / 1024.0
        assertTrue((VideoGate.QUEUE_FRAMES - VideoGate.SKIP_AT) / audioFramesPerSecond >= 60)
    }

    @Test fun libraryStillHasTheRendererField() =
        assertEquals(java.util.concurrent.ExecutorService::class.java, FanoutStream.RENDERER.type)

    @Test fun serversAreToldTheRealBitrates() =
        assertEquals(mapOf("audiodatarate" to 320.0, "videodatarate" to 2500.0), BitrateBudget(2_500_000, 320_000).metadata())

    @Test fun previewPausesOnlyWhenIdleAndOffAir() {
        val touch = 1_000L
        assertEquals(PREVIEW_IDLE_MS, previewPauseIn(touch, touch, busy = false))
        assertEquals(1L, previewPauseIn(touch + PREVIEW_IDLE_MS - 1, touch, busy = false))
        assertEquals(0L, previewPauseIn(touch + PREVIEW_IDLE_MS * 3, touch, busy = false))
        assertTrue(previewPauseIn(touch + PREVIEW_IDLE_MS * 50, touch, busy = true) > 0)
    }
}
