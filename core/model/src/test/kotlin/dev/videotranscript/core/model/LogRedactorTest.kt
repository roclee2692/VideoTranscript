package dev.videotranscript.core.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogRedactorTest {

    @Test
    fun `redacts cookies tokens ips and keeps safe video query params`() {
        val raw = "Cookie: SESSDATA=secret123; buvid3=abc-999 " +
            "GET https://api.bilibili.com/x/player/wbi/v2?aid=12345&cid=67890&w_rid=deadbeef&token=topsecret from 192.168.1.42"
        val redacted = LogRedactor.redact(raw)

        assertFalse(redacted.contains("secret123"))
        assertFalse(redacted.contains("abc-999"))
        assertFalse(redacted.contains("deadbeef"))
        assertFalse(redacted.contains("topsecret"))
        assertFalse(redacted.contains("192.168.1.42"))
        assertTrue(redacted.contains("aid=12345"))
        assertTrue(redacted.contains("cid=67890"))
    }

    @Test
    fun `diagnostic report redacts sensitive strings`() {
        val diag = DiagnosticInfo(
            errorType = SubtitleErrorType.AUTH_REQUIRED,
            platform = VideoPlatform.BILIBILI,
            sanitizedUrl = "https://www.bilibili.com/video/BV1xx411c7mD?p=2&buvid=secretval",
            engineVersion = "Bilibili-WBI-Native",
            detail = "SESSDATA=my_cookie_token failed",
        )
        val report = diag.toCopyableReport()
        assertTrue(report.contains("AUTH_REQUIRED"))
        assertTrue(report.contains("p=2"))
        assertFalse(report.contains("secretval"))
        assertFalse(report.contains("my_cookie_token"))
    }
}
