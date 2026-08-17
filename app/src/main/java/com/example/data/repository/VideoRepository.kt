package com.example.data.repository

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.graphics.Bitmap
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.provider.MediaStore
import android.util.Size
import com.example.data.model.RecordedVideo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class VideoRepository(private val context: Context) {

    suspend fun getRecordings(): List<RecordedVideo> = withContext(Dispatchers.IO) {
        val videos = mutableListOf<RecordedVideo>()
        val collection: Uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }

        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.Video.Media.RELATIVE_PATH else MediaStore.Video.Media.DATA
        )

        // Filter for screen recordings or videos created by our app
        val selection = "${MediaStore.Video.Media.DISPLAY_NAME} LIKE ? OR ${MediaStore.Video.Media.DISPLAY_NAME} LIKE ?"
        val selectionArgs = arrayOf("ScreenRecord_%", "SR_%")
        val sortOrder = "${MediaStore.Video.Media.DATE_ADDED} DESC"

        try {
            val cursor: Cursor? = context.contentResolver.query(
                collection,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )

            cursor?.use { c ->
                val idColumn = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameColumn = c.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val durationColumn = c.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                val sizeColumn = c.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                val dateColumn = c.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
                val widthColumn = c.getColumnIndexOrThrow(MediaStore.Video.Media.WIDTH)
                val heightColumn = c.getColumnIndexOrThrow(MediaStore.Video.Media.HEIGHT)

                while (c.moveToNext()) {
                    val id = c.getLong(idColumn)
                    val name = c.getString(nameColumn) ?: "Recording"
                    val duration = c.getLong(durationColumn)
                    val size = c.getLong(sizeColumn)
                    val dateAdded = c.getLong(dateColumn)
                    val width = c.getInt(widthColumn)
                    val height = c.getInt(heightColumn)

                    val contentUri: Uri = ContentUris.withAppendedId(collection, id)

                    videos.add(
                        RecordedVideo(
                            id = id,
                            uri = contentUri,
                            title = name,
                            durationMs = duration,
                            sizeBytes = size,
                            dateAddedSec = dateAdded,
                            width = width,
                            height = height
                        )
                    )
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        // Fallback: If no screen recordings matched pattern, load general recent recordings if any exist in cache/movies directory
        if (videos.isEmpty()) {
            val fallbackVideos = loadFallbackLocalRecordings()
            videos.addAll(fallbackVideos)
        }

        videos
    }

    private fun loadFallbackLocalRecordings(): List<RecordedVideo> {
        val list = mutableListOf<RecordedVideo>()
        try {
            val moviesDir = File(context.getExternalFilesDir(null), "ScreenRecordings")
            if (moviesDir.exists() && moviesDir.isDirectory) {
                val files = moviesDir.listFiles { file -> file.extension.equals("mp4", ignoreCase = true) }
                files?.sortedByDescending { it.lastModified() }?.forEachIndexed { index, file ->
                    list.add(
                        RecordedVideo(
                            id = (index + 1000).toLong(),
                            uri = Uri.fromFile(file),
                            title = file.name,
                            durationMs = 0L,
                            sizeBytes = file.length(),
                            dateAddedSec = file.lastModified() / 1000,
                            width = 1080,
                            height = 1920
                        )
                    )
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return list
    }

    suspend fun deleteVideo(video: RecordedVideo): Boolean = withContext(Dispatchers.IO) {
        return@withContext try {
            if (video.uri.scheme == "content") {
                val rows = context.contentResolver.delete(video.uri, null, null)
                rows > 0
            } else {
                val file = File(video.uri.path ?: "")
                if (file.exists()) file.delete() else false
            }
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    suspend fun renameVideo(video: RecordedVideo, newNameWithoutExt: String): Boolean = withContext(Dispatchers.IO) {
        return@withContext try {
            val finalName = if (newNameWithoutExt.endsWith(".mp4", ignoreCase = true)) newNameWithoutExt else "$newNameWithoutExt.mp4"
            if (video.uri.scheme == "content" && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, finalName)
                }
                val rows = context.contentResolver.update(video.uri, values, null, null)
                rows > 0
            } else {
                val file = File(video.uri.path ?: "")
                if (file.exists()) {
                    val dest = File(file.parentFile, finalName)
                    file.renameTo(dest)
                } else {
                    false
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun createShareIntent(video: RecordedVideo): Intent {
        return Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, video.uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    suspend fun loadThumbnail(video: RecordedVideo): Bitmap? = withContext(Dispatchers.IO) {
        val retriever = android.media.MediaMetadataRetriever()
        try {
            if (video.uri.scheme == "content") {
                retriever.setDataSource(context, video.uri)
            } else if (video.uri.path != null) {
                retriever.setDataSource(video.uri.path)
            } else {
                return@withContext null
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    1000000, // 1 second into video
                    android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    360,
                    202
                )
            } else {
                retriever.getFrameAtTime(
                    1000000,
                    android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                )
            }
        } catch (e: Exception) {
            null
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {}
        }
    }

    companion object {
        @Volatile
        private var instance: VideoRepository? = null

        fun getInstance(context: Context): VideoRepository {
            return instance ?: synchronized(this) {
                instance ?: VideoRepository(context.applicationContext).also { instance = it }
            }
        }
    }
}
