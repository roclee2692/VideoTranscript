package dev.videotranscript.core.link

import dev.videotranscript.core.model.SubtitleErrorType
import dev.videotranscript.core.model.SubtitleExtractionException
import dev.videotranscript.core.model.VideoPlatform
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class LinkResolverTest {

    @Test
    fun `resolves real multiline chat copy with bili2233 cn short links without user editing`() = runTest {
        val seenUrls = mutableListOf<String>()
        val resolver = LinkResolver(
            redirectResolver = object : RedirectResolver {
                override suspend fun resolveSingleHop(url: String): String? {
                    seenUrls.add(url)
                    return when (url) {
                        "https://bili2233.cn/MF1nCJO" ->
                            "https://www.bilibili.com/video/BV1971tzeENP?buvid=abc&p=1&share_source=COPY"
                        "https://bili2233.cn/VIXY4Lv" ->
                            "https://www.bilibili.com/video/BV1YX1czREpX?buvid=xyz&p=1&share_source=COPY"
                        else -> null
                    }
                }
            },
        )

        val raw1 = "Raelon\n2026/11/28 12:37\n[AI一统广义相对论与量子力学？值得瘫坐眩晕吗？-bilibili] https://bili2233.cn/MF1nCJO"
        val res1 = resolver.resolve(raw1)
        assertEquals(VideoPlatform.BILIBILI, res1.platform)
        assertEquals("BV1971tzeENP", res1.videoId)
        assertEquals("https://www.bilibili.com/video/BV1971tzeENP", res1.canonicalUrl)

        val raw2 = "Raelon\n2026/11/28 12:37\n[想象中 vs 真实的：越南百万富翁的生活-bilibili] https://bili2233.cn/VIXY4Lv"
        val res2 = resolver.resolve(raw2)
        assertEquals(VideoPlatform.BILIBILI, res2.platform)
        assertEquals("BV1YX1czREpX", res2.videoId)
        assertEquals("https://www.bilibili.com/video/BV1YX1czREpX", res2.canonicalUrl)

        assertEquals(listOf("https://bili2233.cn/MF1nCJO", "https://bili2233.cn/VIXY4Lv"), seenUrls)
    }

    @Test
    fun `resolves b23 tv multipart and bilibili collection links`() = runTest {
        val resolver = LinkResolver(
            redirectResolver = object : RedirectResolver {
                override suspend fun resolveSingleHop(url: String): String? =
                    if (url.startsWith("https://b23.tv/")) {
                        "https://m.bilibili.com/video/BV13x41117TL?buvid=xyz&share_source=copy_web&p=3"
                    } else {
                        null
                    }
            },
        )

        val multi = resolver.resolve("https://b23.tv/xyz999")
        assertEquals("BV13x41117TL", multi.videoId)
        assertEquals(3, multi.pageNumber)
        assertEquals("https://www.bilibili.com/video/BV13x41117TL?p=3", multi.canonicalUrl)

        val collection = resolver.resolve("https://www.bilibili.com/list/watchlater?bvid=BV1971tzeENP&p=2&spm_id_from=333")
        assertEquals("BV1971tzeENP", collection.videoId)
        assertEquals(2, collection.pageNumber)
        assertEquals("https://www.bilibili.com/video/BV1971tzeENP?p=2", collection.canonicalUrl)
    }

    @Test
    fun `resolves real youtube share links with is and si tracking params`() = runTest {
        val resolver = LinkResolver(redirectResolver = object : RedirectResolver {
            override suspend fun resolveSingleHop(url: String): String? = null
        })

        val cases = listOf(
            "Raelon\n2026/11/28 12:37\nhttps://youtu.be/9fpb8EgJV1o?is=m67TUsjEPEpg-CQ5" to "9fpb8EgJV1o",
            "Raelon\n2026/11/28 12:37\nhttps://youtu.be/jKpwmBlrVkM?is=hkFtz_sGGmoIYeeh" to "jKpwmBlrVkM",
            "https://www.youtube.com/watch?v=jKpwmBlrVkM&si=track&feature=share" to "jKpwmBlrVkM",
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ&pp=ygU" to "dQw4w9WgXcQ",
            "https://www.youtube.com/shorts/dQw4w9WgXcQ?feature=share" to "dQw4w9WgXcQ",
            "https://www.youtube.com/live/dQw4w9WgXcQ?si=live123" to "dQw4w9WgXcQ",
        )
        for ((input, expectedId) in cases) {
            val resolved = resolver.resolve(input)
            assertEquals(VideoPlatform.YOUTUBE, resolved.platform)
            assertEquals(expectedId, resolved.videoId)
            assertEquals("https://www.youtube.com/watch?v=$expectedId", resolved.canonicalUrl)
        }
    }

    @Test
    fun `throws UNRECOGNIZED_LINK on unsupported domain and NETWORK_ERROR on redirect io failure`() = runTest {
        val resolver = LinkResolver(redirectResolver = object : RedirectResolver {
            override suspend fun resolveSingleHop(url: String): String? =
                throw IOException("timeout")
        })

        try {
            resolver.resolve("https://example.com/not-a-video")
            fail("Expected UNRECOGNIZED_LINK")
        } catch (e: SubtitleExtractionException) {
            assertEquals(SubtitleErrorType.UNRECOGNIZED_LINK, e.errorType)
        }

        try {
            resolver.resolve("https://bili2233.cn/broken")
            fail("Expected NETWORK_ERROR")
        } catch (e: SubtitleExtractionException) {
            assertEquals(SubtitleErrorType.NETWORK_ERROR, e.errorType)
            assertTrue(e.diagnostic.detail.contains("timeout"))
        }
    }

    @Test
    fun `v3_1_0 hardening handles preceding channel url, offline b23 explicit BV, trailing exclamation, and rejects false AV tokens`() = runTest {
        val offlineResolver = LinkResolver(
            object : RedirectResolver {
                override suspend fun resolveSingleHop(url: String): String? {
                    throw IOException("offline")
                }
            },
        )

        // Non-video channel link before real video link must NOT abort resolution
        val withPrefixSpace = offlineResolver.resolve(
            "关注UP主 https://space.bilibili.com/12345 推荐视频 https://www.bilibili.com/video/BV1xx411c7mD!",
        )
        assertEquals(VideoPlatform.BILIBILI, withPrefixSpace.platform)
        assertEquals("BV1xx411c7mD", withPrefixSpace.videoId)

        // Trailing ASCII '!' on YouTube URL stripped cleanly
        val ytExclaim = offlineResolver.resolve("Check this out https://youtu.be/dQw4w9WgXcQ!")
        assertEquals(VideoPlatform.YOUTUBE, ytExclaim.platform)
        assertEquals("dQw4w9WgXcQ", ytExclaim.videoId)

        // Explicit BV on b23.tv resolves locally even if offline
        val offlineShort = offlineResolver.resolve("https://b23.tv/BV1xx411c7mD")
        assertEquals("BV1xx411c7mD", offlineShort.videoId)

        // False positive AV tokens & non-positive aid rejected
        for (invalid in listOf("AV100fps video benchmark", "https://www.bilibili.com/video/?aid=0", "https://www.bilibili.com/video/?aid=-5")) {
            try {
                offlineResolver.resolve(invalid)
                fail("Expected UNRECOGNIZED_LINK for $invalid")
            } catch (e: SubtitleExtractionException) {
                assertEquals(SubtitleErrorType.UNRECOGNIZED_LINK, e.errorType)
            }
        }
    }
}
