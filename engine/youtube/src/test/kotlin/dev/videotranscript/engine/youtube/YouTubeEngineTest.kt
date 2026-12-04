package dev.videotranscript.engine.youtube

import dev.videotranscript.core.model.CompletenessStatus
import dev.videotranscript.core.model.EngineChannel
import dev.videotranscript.core.model.EngineUpdateResult
import dev.videotranscript.core.model.ExtractionRequest
import dev.videotranscript.core.model.ExtractionStatus
import dev.videotranscript.core.model.ResolvedVideoLink
import dev.videotranscript.core.model.SavedTrackTranscript
import dev.videotranscript.core.model.SubtitleErrorType
import dev.videotranscript.core.model.SubtitleExtractionException
import dev.videotranscript.core.model.SubtitleOrigin
import dev.videotranscript.core.model.VideoPlatform
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files

class YouTubeEngineTest {

    @Test
    fun `selects at most one zh and one en track without requesting 12 variants`() {
        val sampleJson = """
            {
              "id": "jKpwmBlrVkM",
              "title": "Regression Video With Many Tracks",
              "duration": 900,
              "language": "en",
              "subtitles": {
                "zh-Hans": [{"ext": "json3", "url": "https://example.com/zh-hans.json3", "name": "中文（简体）"}],
                "zh-Hant": [{"ext": "json3", "url": "https://example.com/zh-hant.json3", "name": "中文（繁體）"}],
                "zh-TW": [{"ext": "vtt", "url": "https://example.com/zh-tw.vtt", "name": "中文（台灣）"}],
                "zh-HK": [{"ext": "vtt", "url": "https://example.com/zh-hk.vtt", "name": "中文（香港）"}],
                "ja": [{"ext": "vtt", "url": "https://example.com/ja.vtt", "name": "Japanese"}],
                "ko": [{"ext": "vtt", "url": "https://example.com/ko.vtt", "name": "Korean"}],
                "fr": [{"ext": "vtt", "url": "https://example.com/fr.vtt", "name": "French"}]
              },
              "automatic_captions": {
                "en-orig": [{"ext": "json3", "url": "https://example.com/en-orig.json3", "name": "English (Original)"}],
                "en-US": [{"ext": "vtt", "url": "https://example.com/en-us.vtt", "name": "English (US)"}],
                "zh-Hans": [{"ext": "vtt", "url": "https://example.com/zh-auto.vtt?tlang=zh-Hans", "name": "Chinese (auto-translated)"}],
                "ab-en": [{"ext": "vtt", "url": "https://example.com/ab.vtt?tlang=ab", "name": "Abkhazian"}]
              }
            }
        """.trimIndent()

        val meta = YouTubeTrackSelector.parseMetadata(sampleJson)
        val targets = YouTubeTrackSelector.selectTargetTracks(meta, targetFamilies = listOf("zh", "en"))

        // Strictly AT MOST 2 tracks (1 zh + 1 en), never 12!
        assertEquals(2, targets.size)
        assertEquals("zh-Hans", targets[0].languageCode)
        assertEquals(SubtitleOrigin.MANUAL, targets[0].origin)
        assertEquals("en-orig", targets[1].languageCode)
        assertEquals(SubtitleOrigin.AUTO_ORIGINAL, targets[1].origin)
    }

    @Test
    fun `preserves zh track via immediate callback when en hits HTTP 429`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val zhUrl = server.url("/sub/zh.json3").toString()
            val enUrl = server.url("/sub/en.json3").toString()
            var enAttempts = 0

            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/sub/zh.json3" -> MockResponse().setBody(
                        """{"events":[{"tStartMs":0,"dDurationMs":2000,"segs":[{"utf8":"这是完整的中文字幕。"}]}]}""",
                    )
                    "/sub/en.json3" -> {
                        enAttempts++
                        MockResponse().setResponseCode(429).addHeader("Retry-After", "1")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }

            val runner = object : YtDlpCommandRunner {
                override suspend fun currentVersion(): String = "2026.11.23"
                override suspend fun run(args: List<String>, timeoutMs: Long) = YtDlpCommandResult(
                    exitCode = 0,
                    stdout = """
                        {
                          "id": "jKpwmBlrVkM",
                          "title": "Bilingual Test",
                          "duration": 120,
                          "language": "en",
                          "subtitles": {
                            "zh-Hans": [{"ext": "json3", "url": "$zhUrl", "name": "中文（简体）"}],
                            "en": [{"ext": "json3", "url": "$enUrl", "name": "English"}]
                          },
                          "automatic_captions": {}
                        }
                    """.trimIndent(),
                    stderr = "",
                )
            }

            val immediatelyPersisted = mutableListOf<SavedTrackTranscript>()
            val provider = YouTubeProvider(
                commandRunner = runner,
                maxRetries = 1,
                interTrackDelayMs = 10L,
                maxRetryAfterMs = 200L,
            )

            val res = provider.extract(
                ExtractionRequest(
                    link = ResolvedVideoLink(
                        platform = VideoPlatform.YOUTUBE,
                        canonicalUrl = "https://www.youtube.com/watch?v=jKpwmBlrVkM",
                        videoId = "jKpwmBlrVkM",
                    ),
                    targetLanguageFamilies = listOf("zh", "en"),
                    onTrackSaved = { track ->
                        immediatelyPersisted.add(track)
                        track
                    },
                ),
            )

            // zh succeeded and was persisted IMMEDIATELY before en failed with 429!
            assertEquals(1, immediatelyPersisted.size)
            assertEquals("zh-Hans", immediatelyPersisted.first().languageCode)
            assertEquals(ExtractionStatus.PARTIAL_SUCCESS, res.extractionStatus)
            assertEquals("这是完整的中文字幕。", res.cleanText)
            assertEquals(1, res.failedLanguages.size)
            assertEquals("en", res.failedLanguages.first().languageFamily)
            assertEquals(429, res.failedLanguages.first().httpCode)
            assertTrue("Expected retry on 429", enAttempts >= 2)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `handles segmented M3U8 long subtitle playlist with checkpointing and flags missing chunks`() = runTest {
        val server = MockWebServer()
        server.start()
        val tempCheckpoint = Files.createTempDirectory("vt_seg_test").toFile()
        try {
            val playlistUrl = server.url("/playlist.m3u8").toString()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/playlist.m3u8" -> MockResponse().setBody(
                        """
                        #EXTM3U
                        #EXTINF:30.0,
                        /seg1.vtt
                        #EXTINF:30.0,
                        /seg2.vtt
                        #EXTINF:30.0,
                        /seg3.vtt
                        """.trimIndent(),
                    )
                    "/seg1.vtt" -> MockResponse().setBody(
                        "WEBVTT\n\n00:00:00.000 --> 00:00:10.000\n第一小时开场。\n",
                    )
                    "/seg2.vtt" -> MockResponse().setResponseCode(500)
                    "/seg3.vtt" -> MockResponse().setBody(
                        "WEBVTT\n\n01:00:00.000 --> 01:00:10.000\n一小时后结语。\n",
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }

            val runner = object : YtDlpCommandRunner {
                override suspend fun currentVersion(): String = "2026.11.23"
                override suspend fun run(args: List<String>, timeoutMs: Long) = YtDlpCommandResult(
                    exitCode = 0,
                    stdout = """{"id":"longLive001","title":"1 Hour Live Replay","duration":3610,"language":"zh","subtitles":{"zh":[{"ext":"vtt","url":"$playlistUrl","name":"中文"}]},"automatic_captions":{}}""",
                    stderr = "",
                )
            }

            val provider = YouTubeProvider(
                commandRunner = runner,
                checkpointRootProvider = { tempCheckpoint },
                maxRetries = 0,
                interTrackDelayMs = 0L,
            )

            val res = provider.extract(
                ExtractionRequest(
                    taskId = "task-seg-1",
                    link = ResolvedVideoLink(
                        platform = VideoPlatform.YOUTUBE,
                        canonicalUrl = "https://www.youtube.com/watch?v=longLive001",
                        videoId = "longLive001",
                    ),
                    targetLanguageFamilies = listOf("zh"),
                ),
            )

            // Segment 1 & 3 preserved, segment 2 missing -> MUST NOT be marked COMPLETE!
            assertEquals(ExtractionStatus.PARTIAL_SUCCESS, res.extractionStatus)
            assertEquals(CompletenessStatus.INCOMPLETE_TIMELINE, res.integrity.completeness)
            assertEquals(1, res.integrity.missingSegments)
            assertTrue(res.cleanText.contains("第一小时开场。"))
            assertTrue(res.cleanText.contains("一小时后结语。"))
        } finally {
            tempCheckpoint.deleteRecursively()
            server.shutdown()
        }
    }

    @Test
    fun `error classifier distinguishes all required failure types`() {
        assertEquals(
            SubtitleErrorType.PLATFORM_RATE_LIMITED,
            YtDlpErrorClassifier.classify("ERROR: [youtube] id: Sign in to confirm you're not a bot", "https://youtu.be/abc", "2026.11.23").errorType,
        )
        assertEquals(
            SubtitleErrorType.AUTH_REQUIRED,
            YtDlpErrorClassifier.classify("ERROR: [youtube] id: Sign in to confirm your age", "https://youtu.be/abc", "2026.11.23").errorType,
        )
        assertEquals(
            SubtitleErrorType.VIDEO_UNAVAILABLE,
            YtDlpErrorClassifier.classify("ERROR: [youtube] id: Private video", "https://youtu.be/abc", "2026.11.23").errorType,
        )
        assertEquals(
            SubtitleErrorType.NETWORK_ERROR,
            YtDlpErrorClassifier.classify("ERROR: Unable to download webpage: Connection timed out", "https://youtu.be/abc", "2026.11.23").errorType,
        )
        assertEquals(
            SubtitleErrorType.ENGINE_FAILURE,
            YtDlpErrorClassifier.classify("ERROR: Unable to extract player response", "https://youtu.be/abc", "2026.11.23").errorType,
        )
    }

    @Test
    fun `release verifier checks trusted origins and SHA2-256SUMS integrity`() {
        assertTrue(YtDlpReleaseVerifier.isTrustedUpdateUrl("https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest"))
        assertTrue(YtDlpReleaseVerifier.isTrustedUpdateUrl("https://github.com/yt-dlp/yt-dlp/releases/download/2026.11.23/yt-dlp"))
        assertFalse(YtDlpReleaseVerifier.isTrustedUpdateUrl("http://github.com/yt-dlp/yt-dlp"))
        assertFalse(YtDlpReleaseVerifier.isTrustedUpdateUrl("https://evil-mirror.example.com/yt-dlp"))

        val sums = """
            aaaaaaaa00000000000000000000000000000000000000000000000000000000  yt-dlp.exe
            e8665ed64d6b9172773e812f891fb707a0cb1ee8d9ef4fc1acb00cabee4c5256  yt-dlp
        """.trimIndent()
        assertEquals(
            "e8665ed64d6b9172773e812f891fb707a0cb1ee8d9ef4fc1acb00cabee4c5256",
            YtDlpReleaseVerifier.parseExpectedSha256(sums, "yt-dlp"),
        )
        assertNull(YtDlpReleaseVerifier.parseExpectedSha256(sums, "missing-asset"))

        val tmp = File.createTempFile("vt_hash_test", ".bin")
        try {
            tmp.writeText("#!/usr/bin/env python3\n" + "a".repeat(120_000))
            assertTrue(YtDlpReleaseVerifier.isPlausibleYtDlpZipapp(tmp))
            assertEquals(64, YtDlpReleaseVerifier.computeSha256(tmp).length)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun `falls back once to alternate player_client on ENGINE_FAILURE but never on VIDEO_UNAVAILABLE`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val enUrl = server.url("/sub/fallback-en.json3").toString()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/sub/fallback-en.json3" -> MockResponse().setBody(
                        """{"events":[{"tStartMs":0,"dDurationMs":3000,"segs":[{"utf8":"Fallback client succeeded cleanly."}]}]}""",
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }

            val recordedInvocations = mutableListOf<List<String>>()
            val fallbackRunner = object : YtDlpCommandRunner {
                override suspend fun currentVersion(): String = "2026.11.23"
                override suspend fun run(args: List<String>, timeoutMs: Long): YtDlpCommandResult {
                    recordedInvocations.add(args)
                    return if (args.any { it.contains("android_vr,tv_simply") }) {
                        YtDlpCommandResult(
                            exitCode = 0,
                            stdout = """{"id":"fbVid01","title":"Fallback Video","duration":60,"language":"en","subtitles":{"en":[{"ext":"json3","url":"$enUrl","name":"English"}]},"automatic_captions":{}}""",
                            stderr = "",
                        )
                    } else {
                        YtDlpCommandResult(
                            exitCode = 1,
                            stdout = "",
                            stderr = "ERROR: Unable to extract player response",
                        )
                    }
                }
            }

            val provider = YouTubeProvider(
                commandRunner = fallbackRunner,
                maxRetries = 0,
                interTrackDelayMs = 0L,
            )
            val res = provider.extract(
                ExtractionRequest(
                    link = ResolvedVideoLink(
                        platform = VideoPlatform.YOUTUBE,
                        canonicalUrl = "https://www.youtube.com/watch?v=fbVid01",
                        videoId = "fbVid01",
                    ),
                    targetLanguageFamilies = listOf("en"),
                ),
            )
            assertEquals(2, recordedInvocations.size)
            assertTrue(recordedInvocations[1].contains("youtube:player_client=android_vr,tv_simply"))
            assertEquals("Fallback client succeeded cleanly.", res.cleanText)

            // Private/unavailable video must NOT trigger alternate client fallback
            var privateCalls = 0
            val privateProvider = YouTubeProvider(
                commandRunner = object : YtDlpCommandRunner {
                    override suspend fun currentVersion(): String = "2026.11.23"
                    override suspend fun run(args: List<String>, timeoutMs: Long): YtDlpCommandResult {
                        privateCalls++
                        return YtDlpCommandResult(1, "", "ERROR: [youtube] priv1: Private video")
                    }
                },
                maxRetries = 0,
                interTrackDelayMs = 0L,
            )
            try {
                privateProvider.extract(
                    ExtractionRequest(
                        link = ResolvedVideoLink(
                            platform = VideoPlatform.YOUTUBE,
                            canonicalUrl = "https://www.youtube.com/watch?v=priv1",
                            videoId = "priv1",
                        ),
                    ),
                )
                fail("Expected VIDEO_UNAVAILABLE")
            } catch (e: SubtitleExtractionException) {
                assertEquals(SubtitleErrorType.VIDEO_UNAVAILABLE, e.errorType)
                assertEquals(1, privateCalls)
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `engine manager enforces trusted host sha256 checksums and rollback safety`() = runTest {
        val server = MockWebServer()
        server.start()
        val tempCache = Files.createTempDirectory("vt_engine_mgr_test").toFile()
        try {
            val validBinaryBytes = ("#!/usr/bin/env python3\n" + "P".repeat(130_000)).toByteArray()
            val validBinaryTmp = File(tempCache, "expected_ref.bin").apply { writeBytes(validBinaryBytes) }
            val expectedHash = YtDlpReleaseVerifier.computeSha256(validBinaryTmp)
            validBinaryTmp.delete()

            var mode = "MISSING_SUMS"
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val base = server.url("").toString().trimEnd('/')
                    return when (request.path) {
                        "/release" -> when (mode) {
                            "MISSING_SUMS" -> MockResponse().setBody(
                                """{"tag_name":"2026.12.01","assets":[{"name":"yt-dlp","browser_download_url":"$base/yt-dlp"}]}""",
                            )
                            "BAD_SHA", "GOOD", "SMOKE_FAIL" -> MockResponse().setBody(
                                """{"tag_name":"2026.12.01","assets":[{"name":"yt-dlp","browser_download_url":"$base/yt-dlp"},{"name":"SHA2-256SUMS","browser_download_url":"$base/SHA2-256SUMS"}]}""",
                            )
                            else -> MockResponse().setResponseCode(404)
                        }
                        "/SHA2-256SUMS" -> {
                            val hashToServe = if (mode == "BAD_SHA") "0".repeat(64) else expectedHash
                            MockResponse().setBody("$hashToServe  yt-dlp\n")
                        }
                        "/yt-dlp" -> MockResponse().setBody(okio.Buffer().write(validBinaryBytes))
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }

            var currentInstalledVersion = "2026.11.23"
            var shouldThrowOnSwap = false
            val fakeRuntime = object : YtDlpRuntimePort {
                override suspend fun currentVersion(): String = currentInstalledVersion
                override suspend fun run(args: List<String>, timeoutMs: Long) = YtDlpCommandResult(0, "", "")
                override fun installedVersionSync(): String = currentInstalledVersion
                override fun isCustomUpdatedSync(): Boolean = currentInstalledVersion != "2026.11.23"
                override fun lastUpdatedMsSync(): Long = 0L
                override suspend fun atomicReplaceYtDlp(stagedBinary: File, newVersionTag: String): String {
                    if (shouldThrowOnSwap) throw IllegalStateException("smoke test --version failed")
                    currentInstalledVersion = newVersionTag
                    return newVersionTag
                }
            }

            val releaseUrl = server.url("/release").toString()

            // 1. Default strict validator MUST reject localhost/untrusted URL
            val strictManager = EngineManager(cacheDirProvider = { tempCache }, runtime = fakeRuntime)
            val untrustedRes = strictManager.updateEngine(EngineChannel.STABLE, releaseApiUrlOverride = releaseUrl)
            assertTrue(untrustedRes is EngineUpdateResult.Failed)
            assertEquals("2026.11.23", (untrustedRes as EngineUpdateResult.Failed).preservedVersion)

            // Use MockWebServer-allowed manager for downstream checksum & rollback tests
            val testManager = EngineManager(
                cacheDirProvider = { tempCache },
                runtime = fakeRuntime,
                trustedUrlValidator = { true },
            )

            // 2. Missing SHA2-256SUMS rejected
            mode = "MISSING_SUMS"
            val missingSumsRes = testManager.updateEngine(EngineChannel.STABLE, releaseApiUrlOverride = releaseUrl)
            assertTrue(missingSumsRes is EngineUpdateResult.Failed)
            assertEquals("2026.11.23", currentInstalledVersion)

            // 3. SHA-256 mismatch rejected
            mode = "BAD_SHA"
            val badShaRes = testManager.updateEngine(EngineChannel.STABLE, releaseApiUrlOverride = releaseUrl)
            assertTrue(badShaRes is EngineUpdateResult.Failed)
            assertTrue((badShaRes as EngineUpdateResult.Failed).reason.contains("SHA-256"))
            assertEquals("2026.11.23", currentInstalledVersion)

            // 4. Atomic swap smoke-test failure rolls back & preserves old version
            mode = "SMOKE_FAIL"
            shouldThrowOnSwap = true
            val rollbackRes = testManager.updateEngine(EngineChannel.STABLE, releaseApiUrlOverride = releaseUrl)
            assertTrue(rollbackRes is EngineUpdateResult.Failed)
            assertEquals("2026.11.23", (rollbackRes as EngineUpdateResult.Failed).preservedVersion)
            assertEquals("2026.11.23", currentInstalledVersion)

            // 5. Valid release updates cleanly
            mode = "GOOD"
            shouldThrowOnSwap = false
            val okRes = testManager.updateEngine(EngineChannel.STABLE, releaseApiUrlOverride = releaseUrl)
            assertTrue(okRes is EngineUpdateResult.Updated)
            assertEquals("2026.12.01", (okRes as EngineUpdateResult.Updated).toVersion)
            assertEquals("2026.12.01", currentInstalledVersion)
        } finally {
            tempCache.deleteRecursively()
            server.shutdown()
        }
    }

    @Test
    fun `v3_1_0 track selector preserves native ASR track when video language metadata is null and code lacks -orig`() {
        val jsonWithoutLang = """
            {
              "id": "noLang001",
              "title": "Japanese Talk",
              "duration": 180,
              "language": null,
              "subtitles": {},
              "automatic_captions": {
                "ja": [{"ext": "json3", "url": "https://www.youtube.com/api/timedtext?v=noLang001&lang=ja", "name": "Japanese (auto-generated)"}],
                "en": [{"ext": "json3", "url": "https://www.youtube.com/api/timedtext?v=noLang001&lang=ja&tlang=en", "name": "English"}]
              }
            }
        """.trimIndent()
        val parsed = YouTubeTrackSelector.parseMetadata(jsonWithoutLang)
        assertEquals(1, parsed.autoOriginalTracks.size)
        assertEquals("ja", parsed.autoOriginalTracks.first().languageCode)
        assertEquals(SubtitleOrigin.AUTO_ORIGINAL, parsed.autoOriginalTracks.first().origin)
        assertTrue(parsed.autoTranslatedTracks.any { it.languageCode == "en" })
        // Fallback selection for a non-zh/en Japanese video with no manual tracks selects native 'ja' ASR
        val selected = YouTubeTrackSelector.selectTargetTracks(parsed, targetFamilies = listOf("ja"))
        assertEquals(1, selected.size)
        assertEquals("ja", selected.first().languageCode)
        assertEquals(SubtitleOrigin.AUTO_ORIGINAL, selected.first().origin)
    }
}
