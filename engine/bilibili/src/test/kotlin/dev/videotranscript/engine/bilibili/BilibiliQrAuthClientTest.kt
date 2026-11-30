package dev.videotranscript.engine.bilibili

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BilibiliQrAuthClientTest {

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
    fun `qr login flow handles generate waiting scanned confirmed via Set-Cookie and account verify`() = runTest {
        var pollStep = 0
        var capturedVerifyCookie: String? = null

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith("/x/passport-login/web/qrcode/generate") -> MockResponse().setBody(
                        """{"code":0,"data":{"url":"https://passport.bilibili.com/h5-app/passport/login/scan?qrcode_key=key123","qrcode_key":"key123"}}""",
                    )
                    path.startsWith("/x/passport-login/web/qrcode/poll") -> {
                        pollStep++
                        when (pollStep) {
                            1 -> MockResponse().setBody("""{"code":0,"data":{"code":86101,"message":"未扫码"}}""")
                            2 -> MockResponse().setBody("""{"code":0,"data":{"code":86090,"message":"已扫码未确认"}}""")
                            3 -> MockResponse()
                                .addHeader("Set-Cookie", "SESSDATA=secret_sess_token; Path=/; HttpOnly")
                                .addHeader("Set-Cookie", "bili_jct=csrf_token; Path=/")
                                .addHeader("Set-Cookie", "DedeUserID=420001; Path=/")
                                .setBody("""{"code":0,"data":{"code":0,"message":"","url":""}}""")
                            else -> MockResponse().setBody("""{"code":0,"data":{"code":86038,"message":"二维码已失效"}}""")
                        }
                    }
                    path.startsWith("/x/web-interface/nav") -> {
                        capturedVerifyCookie = request.getHeader("Cookie")
                        MockResponse().setBody("""{"code":0,"data":{"isLogin":true,"uname":"RaelonTest","mid":420001}}""")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val baseUrl = server.url("").toString().trimEnd('/')
        val client = BilibiliQrAuthClient(passportBaseUrl = baseUrl, apiBaseUrl = baseUrl)

        val session = client.generateQr()
        assertEquals("key123", session.qrcodeKey)
        assertTrue(session.loginUrl.contains("qrcode_key=key123"))

        assertEquals(BiliQrPollState.WAITING, client.pollQr(session.qrcodeKey).state)
        assertEquals(BiliQrPollState.SCANNED, client.pollQr(session.qrcodeKey).state)

        val confirmed = client.pollQr(session.qrcodeKey)
        assertEquals(BiliQrPollState.CONFIRMED, confirmed.state)
        assertTrue(confirmed.cookieHeader.orEmpty().contains("SESSDATA=secret_sess_token"))
        assertTrue(confirmed.cookieHeader.orEmpty().contains("bili_jct=csrf_token"))

        assertEquals(BiliQrPollState.EXPIRED, client.pollQr(session.qrcodeKey).state)

        val profile = client.verifyAccount(confirmed.cookieHeader!!)
        assertTrue(profile.isLoggedIn)
        assertEquals("RaelonTest", profile.username)
        assertEquals(420001L, profile.mid)
        assertTrue(capturedVerifyCookie.orEmpty().contains("SESSDATA=secret_sess_token"))
    }

    @Test
    fun `qr login extracts SESSDATA from cross-domain redirect url fallback when Set-Cookie omitted`() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path.orEmpty().startsWith("/x/passport-login/web/qrcode/poll") -> MockResponse().setBody(
                    """{"code":0,"data":{"code":0,"message":"","url":"https://passport.biligame.com/x/passport-login/web/crossDomain?DedeUserID=99&SESSDATA=url_sess_99&bili_jct=jct99"}}""",
                )
                else -> MockResponse().setResponseCode(404)
            }
        }

        val baseUrl = server.url("").toString().trimEnd('/')
        val client = BilibiliQrAuthClient(passportBaseUrl = baseUrl, apiBaseUrl = baseUrl)

        val confirmed = client.pollQr("fallbackKey")
        assertEquals(BiliQrPollState.CONFIRMED, confirmed.state)
        assertTrue(confirmed.cookieHeader.orEmpty().contains("SESSDATA=url_sess_99"))
        assertTrue(confirmed.cookieHeader.orEmpty().contains("DedeUserID=99"))

        val emptyProfile = client.verifyAccount("")
        assertFalse(emptyProfile.isLoggedIn)
    }
}
