package com.webridge.app.data

import android.content.Context
import android.os.Environment
import java.io.File

/**
 * 目录约定：
 *
 *   /sdcard/DSH/WEBridge/            用户可见的产出
 *     source/<id>/                   工坊原始文件
 *     mpkg/<id>.mpkg                 打包结果
 *   /sdcard/Download/DSH-Go/WE-Bridge/export/<id>/  解包导出（相册/下载可见）
 *   cacheDir/work/                   临时件，可随时清空
 */
object Paths {

    lateinit var root: File
        private set
    lateinit var source: File
        private set
    lateinit var mpkg: File
        private set
    lateinit var export: File
        private set
    lateinit var work: File
        private set

    fun init(context: Context) {
        root = if (Environment.getExternalStorageState() == Environment.MEDIA_MOUNTED) {
            File(Environment.getExternalStorageDirectory(), "DSH/WEBridge")
        } else {
            File(context.filesDir, "WEBridge")
        }
        source = File(root, "source")
        mpkg = File(root, "mpkg")
        export = File(Environment.getExternalStorageDirectory(), "Download/DSH-Go/WE-Bridge/export")
        work = File(context.cacheDir, "work")
        listOf(root, source, mpkg, export, work).forEach { it.mkdirs() }
    }

    fun sourceDir(id: Long) = File(source, id.toString())
    fun mpkgFile(id: Long) = File(mpkg, "$id.mpkg")
    fun exportDir(id: Long) = File(export, id.toString())
    fun workDir(id: Long) = File(work, id.toString())

    /** 缓存占用，设置页显示。 */
    fun cacheBytes(): Long = work.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun clearCache() {
        work.deleteRecursively()
        work.mkdirs()
    }

    fun dirBytes(dir: File?): Long = dir?.walkTopDown()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
}
