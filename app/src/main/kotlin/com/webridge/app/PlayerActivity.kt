package com.webridge.app

import android.content.pm.ActivityInfo
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.io.File

/**
 * 全屏播放下载好的桌面壁纸。
 *
 * - 视频壁纸：工坊里的 mp4/webm，和桌面 Wallpaper Engine 播放的是同一个文件。
 * - 网页壁纸：工坊里的 index.html + 脚本/贴图，用 WebView 本地加载（不联网）。
 *
 * 不依赖官方安卓端，也不需要打包成 MPKG。
 */
class PlayerActivity : ComponentActivity() {

    private var videoView: VideoView? = null
    private var webView: WebView? = null
    private var prepared = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val webDir = intent.getStringExtra(EXTRA_DIR)?.let { File(it) }
            ?.takeIf { File(it, "index.html").isFile }
        val file = intent.getStringExtra(EXTRA_PATH)?.let { File(it) }
        if (webDir == null && (file == null || !file.isFile)) {
            Toast.makeText(this, "壁纸文件不存在", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val params = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )

        if (webDir != null) {
            val web = WebView(this).apply {
                layoutParams = params
                setBackgroundColor(Color.BLACK)
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    allowFileAccess = true
                    allowContentAccess = true
                    @Suppress("DEPRECATION")
                    allowFileAccessFromFileURLs = true
                    @Suppress("DEPRECATION")
                    allowUniversalAccessFromFileURLs = true
                    mediaPlaybackRequiresUserGesture = false
                }
                webViewClient = WebViewClient()
                webChromeClient = WebChromeClient()
            }
            root.addView(web)
            web.loadUrl(Uri.fromFile(File(webDir, "index.html")).toString())
            webView = web
        } else {
            val video = VideoView(this).apply { layoutParams = params }
            root.addView(video)
            videoView = video

            video.setOnPreparedListener { mp ->
                mp.isLooping = true
                prepared = true
                video.start()
            }
            video.setOnErrorListener { _, _, _ ->
                Toast.makeText(this, "播放失败，文件可能不是标准 mp4/webm", Toast.LENGTH_SHORT).show()
                true
            }
            video.setVideoPath(file!!.absolutePath)
        }

        val close = TextView(this).apply {
            text = "关闭"
            textSize = 15f
            setTextColor(Color.WHITE)
            setBackgroundColor(0x66000000)
            setPadding(28, 14, 28, 14)
            setOnClickListener { finish() }
        }
        root.addView(
            close,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END,
            ).apply { setMargins(20, 28, 28, 20) },
        )
        setContentView(root)
    }

    override fun onPause() {
        super.onPause()
        // 离开就停，避免后台继续解码耗电。
        videoView?.pause()
        webView?.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (prepared) videoView?.start()
        webView?.onResume()
    }

    override fun onDestroy() {
        webView?.let {
            it.loadUrl("about:blank")
            it.destroy()
        }
        webView = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PATH = "path"
        const val EXTRA_DIR = "dir"
    }
}
