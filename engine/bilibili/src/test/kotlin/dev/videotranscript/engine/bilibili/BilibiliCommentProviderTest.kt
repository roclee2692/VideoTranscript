package dev.videotranscript.engine.bilibili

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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BilibiliCommentProviderTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `extracts pinned hot latest and sub-reply comments with bili_ticket and falls back on 412`() = runTest {
        var simulate412OnMain = false
        var sawTicketHeader = false
        var sawSubReplyCall = false

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/x/frontend/finger/spi") -> MockResponse().setBody("""{"code":0,"data":{"b_3":"B3","b_4":"B4"}}""")
                    path.startsWith("/bapis/bilibili.api.ticket.v1.Ticket/GenWebTicket") -> MockResponse().setBody(
                        """{"code":0,"data":{"ticket":"TICKET_XYZ"}}""",
                    )
                    path.startsWith("/x/web-interface/nav") -> MockResponse().setBody(
                        """{"code":0,"data":{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}""",
                    )
                    path.startsWith("/x/web-interface/view") -> MockResponse().setBody(
                        """{"code":0,"data":{"aid":5566,"bvid":"BV1comment001","owner":{"mid":999}}}""",
                    )
                    path.startsWith("/x/v2/reply/wbi/main") -> {
                        if (request.getHeader("Cookie").orEmpty().contains("bili_ticket=TICKET_XYZ")) {
                            sawTicketHeader = true
                        }
                        if (simulate412OnMain) return MockResponse().setResponseCode(412)
                        val mode = request.requestUrl?.queryParameter("mode")
                        if (mode == "2") {
                            MockResponse().setBody(
                                """
                                {"code":0,"data":{"cursor":{"next":0,"is_end":true},"replies":[
                                  {"rpid":300,"mid":3,"like":5,"rcount":0,"ctime":1700000300,"member":{"uname":"最新网友"},"content":{"message":"03:24 的公式写反了，大家注意核对。"}}
                                ]}}
                                """.trimIndent(),
                            )
                        } else {
                            MockResponse().setBody(
                                """
                                {"code":0,"data":{
                                  "cursor":{"next":0,"is_end":true},
                                  "top":{"upper":{"rpid":100,"mid":999,"like":120,"rcount":1,"ctime":1700000100,"member":{"uname":"UP主本人"},"content":{"message":"置顶补充：代码和实测数据都在简介仓库里。"}}},
                                  "replies":[
                                    {"rpid":200,"mid":2,"like":88,"rcount":5,"ctime":1700000200,"member":{"uname":"资深用户"},"content":{"message":"这个数据是2018年的，不是今年的，而且实际运营成本要高得多。"}}
                                  ]
                                }}
                                """.trimIndent(),
                            )
                        }
                    }
                    path.startsWith("/x/v2/reply/reply") -> {
                        sawSubReplyCall = true
                        MockResponse().setBody(
                            """
                            {"code":0,"data":{"replies":[
                              {"rpid":201,"mid":4,"like":19,"rcount":0,"ctime":1700000250,"member":{"uname":"补充网友"},"content":{"message":"确实，我实测需要付费订阅才能跑通。"}}
                            ]}}
                            """.trimIndent(),
                        )
                    }
                    path.startsWith("/x/v2/reply") -> MockResponse().setBody(
                        """
                        {"code":0,"data":{"replies":[
                          {"rpid":400,"mid":5,"like":30,"rcount":0,"ctime":1700000400,"member":{"uname":"回退网友"},"content":{"message":"旧接口回退拿到的重要事实纠错评论。"}}
                        ]}}
                        """.trimIndent(),
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val provider = BilibiliCommentProvider(
            apiBaseUrl = server.url("").toString().trimEnd('/'),
            pageDelayMs = 0L,
        )
        val req = CommentFetchRequest(
            link = ResolvedVideoLink(
                platform = VideoPlatform.BILIBILI,
                canonicalUrl = "https://www.bilibili.com/video/BV1comment001",
                videoId = "BV1comment001",
            ),
            samplingMode = CommentSamplingMode.FAST,
        )

        val result = provider.fetchComments(req)
        assertEquals(CommentFetchStatus.SUCCESS, result.status)
        assertTrue(sawTicketHeader)
        assertTrue(sawSubReplyCall)
        assertEquals(4, result.rawFetchedCount)
        assertTrue(result.curatedComments.any { it.isPinned && it.isAuthor })
        assertTrue(result.curatedComments.any { it.parentId == "200" })
        assertTrue(result.curatedComments.any { it.text.contains("03:24") })

        // Verify 412 fallback to legacy /x/v2/reply
        simulate412OnMain = true
        val fallbackResult = provider.fetchComments(req)
        assertEquals(CommentFetchStatus.SUCCESS, fallbackResult.status)
        assertTrue(fallbackResult.sourceMethod.contains("回退"))
        assertTrue(fallbackResult.rawComments.any { it.commentId == "400" })
    }
}
