package com.webridge.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/**
 * 把建好的 MPKG 交给官方 Wallpaper Engine 客户端。
 * 官方注册的接收方：io.wallpaperengine.weclient/.BrowseActivity，MIME application/vnd.mpkg
 */
object ImportBridge {

    const val WE_PACKAGE = Mpkg.WE_PACKAGE
    const val WE_ACTIVITY = Mpkg.WE_IMPORT_ACTIVITY

    fun isInstalled(context: Context): Boolean = runCatching {
        context.packageManager.getPackageInfo(WE_PACKAGE, 0)
        true
    }.getOrDefault(false)

    fun launch(context: Context, mpkg: File, authorityProvider: (File) -> Uri = { file ->
        FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    }): Result<Unit> = runCatching {
        val uri = authorityProvider(mpkg)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setClassName(WE_PACKAGE, WE_ACTIVITY)
            setDataAndType(uri, Mpkg.MIME_MPKG)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
