package com.cse489.studymononai.utils

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import com.cse489.studymononai.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

data class CloudinaryUploadResult(
    val secureUrl: String,
    val publicId: String,
    val bytes: Long
)

object CloudinaryUploader {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    fun getFileName(context: Context, uri: Uri): String {
        var name = "document.pdf"
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index != -1 && cursor.moveToFirst()) {
                name = cursor.getString(index) ?: name
            }
        }
        return name
    }

    fun getFileSize(context: Context, uri: Uri): Long {
        var size = 0L
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (index != -1 && cursor.moveToFirst()) {
                size = cursor.getLong(index)
            }
        }
        return size
    }

    fun formatFileSize(bytes: Long): String {
        if (bytes <= 0L) return "Unknown size"
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        return if (mb >= 1.0) {
            String.format(Locale.US, "%.2f MB", mb)
        } else {
            String.format(Locale.US, "%.0f KB", kb)
        }
    }

    suspend fun uploadPdf(context: Context, uri: Uri, fileName: String): CloudinaryUploadResult =
        withContext(Dispatchers.IO) {
            val cloudName = BuildConfig.CLOUDINARY_CLOUD_NAME.trim()
            val preset = BuildConfig.CLOUDINARY_UPLOAD_PRESET.trim()

            if (cloudName.isBlank() || preset.isBlank()) {
                throw IllegalStateException("Missing CLOUDINARY_CLOUD_NAME or CLOUDINARY_UPLOAD_PRESET in local.properties")
            }

            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalStateException("Could not read selected PDF file.")

            val maxFreeBytes = 10L * 1024L * 1024L
            if (bytes.size > maxFreeBytes) {
                throw IllegalStateException("PDF exceeds Cloudinary's 10 MB free-tier limit per file.")
            }

            val safeFileName = if (fileName.lowercase(Locale.US).endsWith(".pdf")) {
                fileName
            } else {
                "$fileName.pdf"
            }

            val requestBody = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("upload_preset", preset)
                .addFormDataPart(
                    "file",
                    safeFileName,
                    bytes.toRequestBody("application/pdf".toMediaTypeOrNull())
                )
                .build()

            val url = "https://api.cloudinary.com/v1_1/$cloudName/raw/upload"
            val request = Request.Builder()
                .url(url)
                .post(requestBody)
                .build()

            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val errorMsg = try {
                        JSONObject(rawBody).optJSONObject("error")?.optString("message")
                    } catch (_: Exception) {
                        null
                    }
                    throw IllegalStateException(errorMsg ?: "Cloudinary upload failed (${response.code})")
                }

                val json = JSONObject(rawBody)
                val secureUrl = json.getString("secure_url")
                val publicId = json.optString("public_id", "")
                val uploadedBytes = json.optLong("bytes", bytes.size.toLong())

                CloudinaryUploadResult(
                    secureUrl = secureUrl,
                    publicId = publicId,
                    bytes = uploadedBytes
                )
            }
        }

    suspend fun uploadPngBytes(bytes: ByteArray, fileName: String): CloudinaryUploadResult =
        withContext(Dispatchers.IO) {
            val cloudName = BuildConfig.CLOUDINARY_CLOUD_NAME.trim()
            val preset = BuildConfig.CLOUDINARY_UPLOAD_PRESET.trim()

            if (cloudName.isBlank() || preset.isBlank()) {
                throw IllegalStateException("Missing CLOUDINARY_CLOUD_NAME or CLOUDINARY_UPLOAD_PRESET in local.properties")
            }

            val requestBody = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("upload_preset", preset)
                .addFormDataPart(
                    "file",
                    fileName,
                    bytes.toRequestBody("image/png".toMediaTypeOrNull())
                )
                .build()

            val url = "https://api.cloudinary.com/v1_1/$cloudName/image/upload"
            val request = Request.Builder()
                .url(url)
                .post(requestBody)
                .build()

            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val errorMsg = try {
                        JSONObject(rawBody).optJSONObject("error")?.optString("message")
                    } catch (_: Exception) {
                        null
                    }
                    throw IllegalStateException(errorMsg ?: "Handwriting upload failed (${response.code})")
                }

                val json = JSONObject(rawBody)
                CloudinaryUploadResult(
                    secureUrl = json.getString("secure_url"),
                    publicId = json.optString("public_id", ""),
                    bytes = json.optLong("bytes", bytes.size.toLong())
                )
            }
        }

    suspend fun downloadBitmap(imageUrl: String): Bitmap? = withContext(Dispatchers.IO) {
        if (imageUrl.isBlank()) return@withContext null
        try {
            val request = Request.Builder().url(imageUrl).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val bytes = response.body?.bytes() ?: return@withContext null
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
        } catch (_: Exception) {
            null
        }
    }
}