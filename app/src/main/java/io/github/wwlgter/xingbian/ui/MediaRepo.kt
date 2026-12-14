package io.github.wwlgter.xingbian.ui

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import java.io.File

/** 系统媒体库里的一条记录。 */
data class MediaFile(
    val uri: Uri,
    val path: String,
    val name: String,
    val size: Long,
    val durationMs: Long,
    val kind: Kind,
    val dateModified: Long
) {
    enum class Kind { VIDEO, AUDIO, IMAGE }

    val ext: String get() = name.substringAfterLast('.', "").lowercase()
}

/**
 * 直接查系统媒体库。
 *
 * 为什么不用递归扫描 /sdcard：系统已经把全机媒体文件建好了索引（MediaStore），
 * 查一次就是毫秒级，还能直接按名字搜。自己递归扫盘要几十秒还卡界面。
 *
 * targetSdk 是 29，走的是旧存储模型，所以 DATA 这个字段还能拿到真实路径 ——
 * 这点很重要，ffmpeg 需要真实文件路径才能转。
 */
object MediaRepo {

    private const val LIMIT = 4000

    fun query(ctx: Context, kind: MediaFile.Kind?, search: String?): List<MediaFile> {
        val out = ArrayList<MediaFile>()
        val cols = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DISPLAY_NAME,
            MediaStore.Files.FileColumns.SIZE,
            MediaStore.Files.FileColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.Files.FileColumns.DATA,
            MediaStore.MediaColumns.DURATION
        )

        val types = when (kind) {
            MediaFile.Kind.VIDEO -> listOf(MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO)
            MediaFile.Kind.AUDIO -> listOf(MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO)
            MediaFile.Kind.IMAGE -> listOf(MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE)
            null -> listOf(
                MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO,
                MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO,
                MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
            )
        }

        val where = StringBuilder("MEDIA_TYPE IN (" + types.joinToString(",") + ")")
        val args = ArrayList<String>()
        if (!search.isNullOrBlank()) {
            where.append(" AND ").append(MediaStore.Files.FileColumns.DISPLAY_NAME).append(" LIKE ?")
            args.add("%$search%")
        }

        try {
            ctx.contentResolver.query(
                MediaStore.Files.getContentUri("external"),
                cols, where.toString(), args.toTypedArray(),
                MediaStore.Files.FileColumns.DATE_MODIFIED + " DESC"
            )?.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val iName = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val iSize = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val iMod = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_MODIFIED)
                val iType = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
                val iData = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATA)
                val iDur = c.getColumnIndex(MediaStore.MediaColumns.DURATION)

                while (c.moveToNext() && out.size < LIMIT) {
                    val id = c.getLong(iId)
                    val type = c.getInt(iType)
                    val path = c.getString(iData) ?: continue
                    if (path.isBlank()) continue
                    val k = when (type) {
                        MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> MediaFile.Kind.VIDEO
                        MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO -> MediaFile.Kind.AUDIO
                        else -> MediaFile.Kind.IMAGE
                    }
                    val baseUri = when (k) {
                        MediaFile.Kind.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                        MediaFile.Kind.AUDIO -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                        else -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    }
                    out.add(
                        MediaFile(
                            uri = Uri.withAppendedPath(baseUri, id.toString()),
                            path = path,
                            name = c.getString(iName) ?: File(path).name,
                            size = c.getLong(iSize),
                            durationMs = if (iDur >= 0 && !c.isNull(iDur)) c.getLong(iDur) else 0L,
                            kind = k,
                            dateModified = c.getLong(iMod) * 1000
                        )
                    )
                }
            }
        } catch (e: Exception) {
            // 媒体库查不到就返回空，界面自己会降级到文件夹视图
        }
        return out
    }

    /** 媒体库没收录的文件（比如刚下载的），扫一遍让它进索引。 */
    fun refreshHint(ctx: Context, path: String) {
        runCatching {
            android.media.MediaScannerConnection.scanFile(ctx, arrayOf(path), null, null)
        }
    }
}
