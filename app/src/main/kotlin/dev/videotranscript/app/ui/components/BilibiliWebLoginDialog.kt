package dev.videotranscript.app.ui.components

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import dev.videotranscript.app.ui.BiliQrUiState
import kotlinx.coroutines.delay
import java.net.URLEncoder

private const val BILI_OFFICIAL_LOGIN_URL = "https://passport.bilibili.com/h5-app/passport/login"

/**
 * Single-phone ergonomic Bilibili login using official Bilibili mobile web login inside WebView.
 * Supports SMS verification code or password directly on the user's phone (no second device needed).
 * Once `SESSDATA` appears in the official cookie jar, it is extracted, encrypted into Keystore,
 * and all WebView cookies/storage are immediately wiped.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BilibiliWebLoginDialog(
    onCookieCaptured: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var pageLoading by remember { mutableStateOf(true) }
    var statusHint by remember { mutableStateOf("请在下方 B 站官方页面用手机号验证码或密码登录，登录成功后将自动加密保存并关闭。") }
    var capturedOnce by remember { mutableStateOf(false) }

    fun tryHarvestCookie(): Boolean {
        if (capturedOnce) return true
        val cm = CookieManager.getInstance()
        cm.flush()
        val combinedRaw = listOf(
            cm.getCookie("https://www.bilibili.com").orEmpty(),
            cm.getCookie("https://api.bilibili.com").orEmpty(),
            cm.getCookie("https://m.bilibili.com").orEmpty(),
            cm.getCookie("https://passport.bilibili.com").orEmpty(),
        ).filter { it.isNotBlank() }.joinToString("; ")

        val cookieMap = LinkedHashMap<String, String>()
        combinedRaw.split(";").forEach { item ->
            val pair = item.trim().split("=", limit = 2)
            if (pair.size == 2 && pair[0].isNotBlank() && pair[1].isNotBlank()) {
                cookieMap[pair[0].trim()] = pair[1].trim()
            }
        }
        val sessdata = cookieMap["SESSDATA"]
        if (!sessdata.isNullOrBlank()) {
            capturedOnce = true
            val keepKeys = listOf("SESSDATA", "bili_jct", "DedeUserID", "DedeUserID__ckMd5", "buvid3", "buvid4")
            val header = keepKeys.mapNotNull { k -> cookieMap[k]?.let { "$k=$it" } }.joinToString("; ")
            // Immediately wipe WebView cookies & storage so no plaintext session lingers outside Keystore
            cm.removeAllCookies(null)
            cm.flush()
            runCatching { WebStorage.getInstance().deleteAllData() }
            onCookieCaptured(header)
            return true
        }
        return false
    }

    // Periodically check official cookie jar so even SPA redirects capture SESSDATA immediately
    LaunchedEffect(Unit) {
        while (!capturedOnce) {
            delay(1_500L)
            tryHarvestCookie()
        }
    }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                webViewRef?.apply {
                    stopLoading()
                    loadUrl("about:blank")
                    clearHistory()
                    removeAllViews()
                    destroy()
                }
                webViewRef = null
            }
            if (!capturedOnce) {
                runCatching {
                    CookieManager.getInstance().removeAllCookies(null)
                    CookieManager.getInstance().flush()
                }
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            shape = RoundedCornerShape(16.dp),
            tonalElevation = 4.dp,
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "B 站官方登录（单机直登）",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "手机号验证码 / 密码 · 自动加密进 Keystore",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilledTonalButton(
                            onClick = {
                                if (!tryHarvestCookie()) {
                                    statusHint = "暂未检测到登录态，请先完成 B 站登录验证后再点此按钮。"
                                }
                            },
                        ) {
                            Text("读取登录态")
                        }
                        TextButton(onClick = onDismiss) {
                            Text("关闭")
                        }
                    }
                }

                Text(
                    text = statusHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                )

                if (pageLoading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else {
                    HorizontalDivider()
                }

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            CookieManager.getInstance().setAcceptCookie(true)
                            WebView(ctx).apply {
                                webViewRef = this
                                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.useWideViewPort = true
                                settings.loadWithOverviewMode = true
                                webChromeClient = WebChromeClient()
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                    ): Boolean {
                                        val urlStr = request?.url?.toString().orEmpty()
                                        // Prevent external bilibili:// app hijack from breaking WebView cookie capture
                                        if (urlStr.startsWith("http://") || urlStr.startsWith("https://")) {
                                            return false
                                        }
                                        return true
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        pageLoading = false
                                        tryHarvestCookie()
                                    }

                                    override fun doUpdateVisitedHistory(
                                        view: WebView?,
                                        url: String?,
                                        isReload: Boolean,
                                    ) {
                                        tryHarvestCookie()
                                    }
                                }
                                loadUrl(BILI_OFFICIAL_LOGIN_URL)
                            }
                        },
                    )
                }
            }
        }
    }
}

/**
 * Alternative passwordless Bilibili login dialog that works on a SINGLE phone via:
 * 1. Saving the pure-white QR PNG to the phone gallery (open Bilibili App -> Scan -> Album)
 * 2. Launching the installed Bilibili App directly via deep link
 * 3. Or scanning from another device if handy.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BilibiliQrLoginDialog(
    qrState: BiliQrUiState,
    onRefresh: () -> Unit,
    onCopyUrl: () -> Unit,
    onNotify: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val qrMatrix = remember(qrState.loginUrl) {
        if (qrState.loginUrl.isBlank()) {
            null
        } else {
            runCatching {
                QRCodeWriter().encode(
                    qrState.loginUrl,
                    BarcodeFormat.QR_CODE,
                    41,
                    41,
                    mapOf(EncodeHintType.MARGIN to 2),
                )
            }.getOrNull()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("B 站 App 授权 / 相册扫码") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "单手机免输密码用法：点「一键跳 B 站 App」，或点「存相册」后在本机 B 站 App「扫一扫 → 右上角相册」选图确认即可。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (qrState.isLoading) {
                    CircularProgressIndicator()
                } else if (qrMatrix != null) {
                    // Pure white #FFFFFF background for reliable scanning
                    Box(
                        modifier = Modifier
                            .size(196.dp)
                            .background(Color.White, RoundedCornerShape(12.dp))
                            .padding(10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val cols = qrMatrix.width
                            val rows = qrMatrix.height
                            val cellW = size.width / cols
                            val cellH = size.height / rows
                            for (y in 0 until rows) {
                                for (x in 0 until cols) {
                                    if (qrMatrix.get(x, y)) {
                                        drawRect(
                                            color = Color.Black,
                                            topLeft = Offset(x * cellW, y * cellH),
                                            size = Size(cellW + 0.5f, cellH + 0.5f),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Text(
                    text = qrState.statusText,
                    style = MaterialTheme.typography.bodyMedium,
                )

                if (qrState.loginUrl.isNotBlank()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Button(
                            onClick = {
                                val opened = openInBilibiliApp(context, qrState.loginUrl)
                                if (opened) {
                                    onNotify("正在跳转到 B 站 App，请在 B 站中点击确认登录")
                                } else {
                                    onCopyUrl()
                                    onNotify("未检测到支持的 B 站客户端入口，已复制链接；你也可以点「存相册」或直接用「官方网页登录」")
                                }
                            },
                        ) {
                            Text("一键跳 B 站 App")
                        }
                        FilledTonalButton(
                            onClick = {
                                val saved = savePureWhiteQrToGallery(context, qrState.loginUrl)
                                if (saved) {
                                    onNotify("二维码已保存到相册！打开 B 站 App → 扫一扫 → 右上角「相册」选图确认")
                                } else {
                                    onNotify("保存到相册失败，请改用「官方网页登录」或复制链接")
                                }
                            },
                        ) {
                            Text("存相册扫码")
                        }
                        OutlinedButton(onClick = onCopyUrl) {
                            Text("复制链接")
                        }
                    }
                }

                if (qrState.isExpired) {
                    Spacer(Modifier.height(2.dp))
                    Button(onClick = onRefresh) {
                        Text("刷新二维码")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}

private fun openInBilibiliApp(context: Context, loginUrl: String): Boolean {
    val encoded = runCatching { URLEncoder.encode(loginUrl, "UTF-8") }.getOrDefault(loginUrl)
    val candidates = listOf(
        Intent(Intent.ACTION_VIEW, Uri.parse("bilibili://browser?url=$encoded")).apply {
            setPackage("tv.danmaku.bili")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        },
        Intent(Intent.ACTION_VIEW, Uri.parse("bilibili://browser?url=$encoded")).apply {
            setPackage("com.bilibili.app.in")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        },
        Intent(Intent.ACTION_VIEW, Uri.parse(loginUrl)).apply {
            setPackage("tv.danmaku.bili")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        },
    )
    for (intent in candidates) {
        if (intent.resolveActivity(context.packageManager) != null) {
            return runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
        }
    }
    return false
}

private fun savePureWhiteQrToGallery(context: Context, loginUrl: String): Boolean = runCatching {
    val sizePx = 640
    val matrix = QRCodeWriter().encode(
        loginUrl,
        BarcodeFormat.QR_CODE,
        sizePx,
        sizePx,
        mapOf(EncodeHintType.MARGIN to 4),
    )
    val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    try {
        for (y in 0 until sizePx) {
            for (x in 0 until sizePx) {
                bitmap.setPixel(x, y, if (matrix.get(x, y)) AndroidColor.BLACK else AndroidColor.WHITE)
            }
        }
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "VideoTranscript_BiliQR_${System.currentTimeMillis()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/VideoTranscript")
            }
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return@runCatching false
        context.contentResolver.openOutputStream(uri)?.use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        } ?: return@runCatching false
        true
    } finally {
        if (!bitmap.isRecycled) bitmap.recycle()
    }
}.getOrDefault(false)
