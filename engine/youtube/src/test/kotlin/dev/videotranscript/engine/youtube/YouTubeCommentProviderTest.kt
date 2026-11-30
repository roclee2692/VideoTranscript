package dev.videotranscript.engine.youtube

import dev.videotranscript.core.model.CommentFetchRequest
import dev.videotranscript.core.model.CommentFetchStatus
import dev.videotranscript.core.model.CommentSamplingMode
import dev.videotranscript.core.model.ResolvedVideoLink
import dev.videotranscript.core.model.VideoPlatform
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeCommentProviderTest {

    @Test
    fun `extracts comments via official YouTube Data API v3 when key is configured`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val order = request.requestUrl?.queryParameter("order")
                    return if (order == "relevance") {
                        MockResponse().setBody(
                            """
                            {
                              "items": [
                                {
                                  "id": "t1",
                                  "snippet": {
                                    "totalReplyCount": 1,
                                    "topLevelComment": {
                                      "snippet": {
                                        "authorDisplayName": "Alice",
                                        "textOriginal": "Actually this benchmark is outdated and requires a paid subscription.",
                                        "likeCount": 42,
                                        "publishedAt": "2026-11-20T10:00:00Z"
                                      }
                                    }
                                  },
                                  "replies": {
                                    "comments": [
                                      {
                                        "id": "r1",
                                        "snippet": {
                                          "authorDisplayName": "Bob",
                                          "textOriginal": "Confirmed at 04:12, the pricing tier changed.",
                                          "likeCount": 11,
                                          "publishedAt": "2026-11-20T11:00:00Z"
                                        }
                                      }
                                    ]
                                  }
                                }
                              ]
                            }
                            """.trimIndent(),
                        )
                    } else {
                        MockResponse().setBody("""{"items": []}""")
                    }
                }
            }

            val dummyRunner = object : YtDlpCommandRunner {
                override suspend fun currentVersion() = "2026.11.23"
                override suspend fun run(args: List<String>, timeoutMs: Long) = YtDlpCommandResult(1, "", "unused")
            }

            val provider = YouTubeCommentProvider(
                commandRunner = dummyRunner,
                apiKeyProvider = YouTubeApiKeyProvider { "test_yt_api_key" },
                dataApiBaseUrl = server.url("").toString().trimEnd('/'),
            )
            val res = provider.fetchComments(
                CommentFetchRequest(
                    link = ResolvedVideoLink(
                        platform = VideoPlatform.YOUTUBE,
                        canonicalUrl = "https://www.youtube.com/watch?v=jKpwmBlrVkM",
                        videoId = "jKpwmBlrVkM",
                    ),
                    samplingMode = CommentSamplingMode.FAST,
                ),
            )
            assertEquals(CommentFetchStatus.SUCCESS, res.status)
            assertTrue(res.sourceMethod.contains("YouTube Data API v3"))
            assertEquals(2, res.rawFetchedCount)
            assertTrue(res.curatedComments.any { it.commentId == "r1" && it.parentId == "t1" })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `falls back cleanly to bundled yt-dlp comments when no API key is configured`() = runTest {
        val runner = object : YtDlpCommandRunner {
            override suspend fun currentVersion() = "2026.11.23"
            override suspend fun run(args: List<String>, timeoutMs: Long) = YtDlpCommandResult(
                exitCode = 0,
                stdout = """
                    {
                      "id": "jKpwmBlrVkM",
                      "comments": [
                        {"id": "c1", "parent": "root", "author": "@Creator", "text": "Pinned correction: 08:24 cost table updated.", "like_count": 100, "timestamp": 1700000000, "is_pinned": true, "author_is_uploader": true},
                        {"id": "c2", "parent": "c1", "author": "@Viewer", "text": "Thanks, the formula at 03:24 also had a sign error.", "like_count": 15, "timestamp": 1700000100}
                      ]
                    }
                """.trimIndent(),
                stderr = "",
            )
        }
        val provider = YouTubeCommentProvider(commandRunner = runner)
        val res = provider.fetchComments(
            CommentFetchRequest(
                link = ResolvedVideoLink(
                    platform = VideoPlatform.YOUTUBE,
                    canonicalUrl = "https://www.youtube.com/watch?v=jKpwmBlrVkM",
                    videoId = "jKpwmBlrVkM",
                ),
                samplingMode = CommentSamplingMode.FAST,
            ),
        )
        assertEquals(CommentFetchStatus.SUCCESS, res.status)
        assertEquals(2, res.rawFetchedCount)
        assertTrue(res.curatedComments.first().isPinned)
        assertTrue(res.curatedComments.any { it.parentId == "c1" && it.parentAuthor == "@Creator" })
    }

    @Test
    fun `reports invalid API key clearly in testDataApiKey and fallback sourceMethod`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val key = request.requestUrl?.queryParameter("key")
                    return when (key) {
                        "good_key" -> MockResponse().setResponseCode(200).setBody("""{"items": []}""")
                        "disabled_key" -> MockResponse().setResponseCode(403)
                            .setBody("""{"error":{"code":403,"message":"YouTube Data API v3 has not been used","errors":[{"reason":"accessNotConfigured"}]}}""")
                        else -> MockResponse().setResponseCode(400)
                            .setBody("""{"error":{"code":400,"message":"API key not valid","details":[{"reason":"API_KEY_INVALID"}]}}""")
                    }
                }
            }
            val runner = object : YtDlpCommandRunner {
                override suspend fun currentVersion() = "2026.11.23"
                override suspend fun run(args: List<String>, timeoutMs: Long) = YtDlpCommandResult(
                    exitCode = 0,
                    stdout = """{"id":"jKpwmBlrVkM","comments":[{"id":"c1","parent":"root","author":"@laozhou77","text":"Fallback worked","like_count":10,"timestamp":1700000000,"is_pinned":true}]}""",
                    stderr = "",
                )
            }
            val provider = YouTubeCommentProvider(
                commandRunner = runner,
                apiKeyProvider = YouTubeApiKeyProvider { "bad_key" },
                dataApiBaseUrl = server.url("").toString().trimEnd('/'),
            )

            val ok = provider.testDataApiKey("good_key")
            assertTrue(ok.isValid)

            val invalid = provider.testDataApiKey("bad_key")
            assertFalse(invalid.isValid)
            assertTrue(invalid.message.contains("API_KEY_INVALID"))

            val disabled = provider.testDataApiKey("disabled_key")
            assertFalse(disabled.isValid)
            assertTrue(disabled.message.contains("YouTube Data API v3"))

            val fallbackRes = provider.fetchComments(
                CommentFetchRequest(
                    link = ResolvedVideoLink(
                        platform = VideoPlatform.YOUTUBE,
                        canonicalUrl = "https://www.youtube.com/watch?v=jKpwmBlrVkM",
                        videoId = "jKpwmBlrVkM",
                    ),
                    samplingMode = CommentSamplingMode.FAST,
                ),
            )
            assertEquals(CommentFetchStatus.SUCCESS, fallbackRes.status)
            assertTrue(fallbackRes.sourceMethod.contains("已配置的 API v3 失败"))
            assertTrue(fallbackRes.sourceMethod.contains("HTTP 400"))
        } finally {
            server.shutdown()
        }
    }
}
