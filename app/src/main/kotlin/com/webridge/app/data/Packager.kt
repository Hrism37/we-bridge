package com.webridge.app.data

import com.webridge.app.ui.Kind
import java.io.File

/**
 * 把工坊原始文件打成 Wallpaper Engine 安卓端能吃的 MPKG。
 *
 * 视频壁纸：   [视频, preview.*, project.json]
 * 场景壁纸：   scene.pkg 里的条目 + 预设依赖 + project.json + preview.*
 *
 * 魔数：视频 PKGM0014，场景 PKGM0020。
 */
object Packager {

    class UnsupportedException(message: String) : IllegalArgumentException(message)

    data class Result(val file: File, val magic: String, val entries: Int, val bytes: Long)

    /** 看目录里有什么，判断类型。 */
    fun detectKind(dir: File): Kind {
        if (!dir.isDirectory) return Kind.OTHER
        val names = dir.list()?.map { it.lowercase() } ?: return Kind.OTHER
        return when {
            names.any { it == "scene.pkg" } -> Kind.SCENE
            names.any { it.startsWith("scene.pkg.") } -> Kind.SCENE
            names.any { it == "index.html" } -> Kind.WEB
            names.any { VIDEO_EXT.any { ext -> it.endsWith(ext) } } -> Kind.VIDEO
            else -> Kind.OTHER
        }
    }

    /** 取目录里最大的视频文件（视频壁纸的正片）。 */
    fun videoOf(dir: File): File? = dir.listFiles()
        ?.filter { it.isFile && VIDEO_EXT.any { ext -> it.name.lowercase().endsWith(ext) } }
        ?.maxByOrNull { it.length() }

    fun projectName(dir: File): String {
        val p = File(dir, "project.json")
        if (!p.isFile) return dir.name
        return runCatching {
            val json = org.json.JSONObject(p.readText(Charsets.UTF_8))
            json.optString("title").ifBlank { dir.name }
        }.getOrDefault(dir.name)
    }

    /**
     * 打包。视频走直通，场景会先把 scene.pkg 展开再重排。
     *
     * @param onStep 给界面打日志用的回调
     */
    fun build(id: Long, sourceDir: File, kind: Kind, onStep: (String) -> Unit = {}): Result {
        if (!sourceDir.isDirectory) throw UnsupportedException("源目录不存在")
        return when (kind) {
            Kind.VIDEO -> buildVideo(id, sourceDir, onStep)
            Kind.SCENE -> buildScene(id, sourceDir, onStep)
            Kind.WEB -> throw UnsupportedException("网页壁纸不需要打包")
            Kind.OTHER -> throw UnsupportedException("不认识这个壁纸的格式")
        }
    }

    // ------------------------------------------------------------ 视频

    private fun buildVideo(id: Long, dir: File, onStep: (String) -> Unit): Result {
        val video = dir.listFiles()
            ?.filter { it.isFile && VIDEO_EXT.any { ext -> it.name.lowercase().endsWith(ext) } }
            ?.maxByOrNull { it.length() }
            ?: throw UnsupportedException("没找到视频文件")

        onStep("视频 ${video.name}")

        val files = ArrayList<Pair<String, Payload>>()
        files += video.name to FilePayload(video)

        previewOf(dir)?.let { files += it.name to FilePayload(it) }

        val project = File(dir, "project.json")
        if (project.isFile) {
            files += "project.json" to FilePayload(project)
        } else {
            files += "project.json" to BytesPayload(minimalProject(type = "video", file = video.name))
        }

        return write(id, Mpkg.MAGIC_VIDEO, files, onStep)
    }

    // ------------------------------------------------------------ 场景

    private fun buildScene(id: Long, dir: File, onStep: (String) -> Unit): Result {
        val scenePkg = dir.listFiles()?.firstOrNull { it.isFile && it.name.startsWith("scene.pkg") }
            ?: throw UnsupportedException("没找到 scene.pkg")

        onStep("展开 ${scenePkg.name}")
        val entries = ArrayList<Pair<String, Payload>>()

        // 先解包到临时目录，TEX 顺手转成 PNG；转不了的原样带走，官方客户端自己认 RGBA/DXT。
        val work = Paths.workDir(id).also { it.mkdirs() }
        val unpacked = File(work, "scene").also { it.deleteRecursively(); it.mkdirs() }
        Pkg.extract(scenePkg, unpacked) { path, _ -> onStep("解包 $path") }

        val pkgEntries = Pkg.read(scenePkg).entries
        var converted = 0
        var kept = 0

        pkgEntries.forEach { entry ->
            val src = File(unpacked, entry.path.trimStart('/'))
            if (!src.isFile) return@forEach
            val name = if (entry.path.startsWith("/")) entry.path.drop(1) else entry.path

            if (name.endsWith(".tex", ignoreCase = true)) {
                val png = runCatching { toPng(src) }.getOrNull()
                if (png != null) {
                    entries += name.removeSuffix(".tex").plus(".png") to BytesPayload(png)
                    converted++
                } else {
                    entries += name to FilePayload(src)
                    kept++
                }
            } else {
                entries += name to FilePayload(src)
            }
        }

        onStep("贴图 $converted 张转 PNG，$kept 张原样保留")

        // 预设依赖：桌面端会把 materials/ 之类放 scene.pkg 里，外面的 loose 文件也一并带上。
        dir.listFiles()?.forEach { f ->
            if (f.isFile && f.name != scenePkg.name && !f.name.equals("project.json", true)) {
                when {
                    f.name.endsWith(".json") && f.name.lowercase().startsWith("preset") ->
                        entries += f.name to FilePayload(f)
                    PREVIEW_EXT.any { f.name.lowercase().endsWith(it) } ->
                        entries += f.name to FilePayload(f)
                }
            }
        }

        val project = File(dir, "project.json")
        if (project.isFile) {
            entries += "project.json" to FilePayload(project)
        } else {
            entries += "project.json" to BytesPayload(minimalProject(type = "scene", file = "scene.pkg"))
        }

        return write(id, Mpkg.MAGIC_SCENE, entries, onStep)
    }

    private fun toPng(tex: File): ByteArray? {
        val bitmap = runCatching { TexDecoder.decode(tex) }.getOrNull() ?: return null
        return runCatching {
            java.io.ByteArrayOutputStream().use { out ->
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                out.toByteArray()
            }
        }.also { bitmap.recycle() }.getOrNull()
    }

    // ------------------------------------------------------------ 公共

    private fun write(
        id: Long,
        magic: String,
        files: List<Pair<String, Payload>>,
        onStep: (String) -> Unit,
    ): Result {
        val out = Paths.mpkgFile(id)
        out.parentFile?.mkdirs()
        if (out.exists()) out.delete()

        // Mpkg.write 要 path 列表 + 取 payload 的函数；这里先用 map 存下来。
        val map = files.toMap()
        onStep("打包 ${files.size} 个条目")
        Mpkg.write(out, magic, map.keys.toList()) { path -> map.getValue(path) }

        // 顺带丢一份到 inbox，用户也能自己在文件管理器里点开导入。
        runCatching {
            val inbox = WE_DIR.also { it.mkdirs() }
            val target = File(inbox, out.name)
            if (target.exists()) target.delete()
            out.copyTo(target, overwrite = true)
        }

        val bytes = out.length()
        onStep("完成 ${out.name}，${"%.1f".format(bytes / 1024f / 1024f)} MB")
        return Result(out, magic, files.size, bytes)
    }

    private fun previewOf(dir: File): File? = dir.listFiles()?.firstOrNull { f ->
        f.isFile && PREVIEW_EXT.any { f.name.lowercase().endsWith(it) }
    }

    private fun minimalProject(type: String, file: String): ByteArray {
        val json = org.json.JSONObject().apply {
            put("type", type)
            put("file", file)
            put("title", "")
            put("contentrating", "Everyone")
        }
        return json.toString().toByteArray(Charsets.UTF_8)
    }

    private val VIDEO_EXT = listOf(".mp4", ".webm", ".mkv", ".mov", ".avi")
    private val PREVIEW_EXT = listOf(".jpg", ".jpeg", ".png", ".webp", ".gif")

    /** 用户自己往里放文件也能被 WE 扫到的目录（存在才用）。 */
    private val WE_DIR: File get() = File(Paths.root, "inbox")
}
