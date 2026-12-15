package com.cse489.studymononai.utils

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.cse489.studymononai.model.PdfPageText
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

object PdfTextExtractor {

    private var initialized = false

    private fun ensureInit(context: Context) {
        if (!initialized) {
            PDFBoxResourceLoader.init(context.applicationContext)
            initialized = true
        }
    }

    suspend fun extractPagesFromUrl(context: Context, pdfUrl: String): List<PdfPageText> =
        withContext(Dispatchers.IO) {
            ensureInit(context)
            val cachedFile = getOrDownloadPdf(context, pdfUrl)
            PDDocument.load(cachedFile).use { document ->
                extractFromDocument(document)
            }
        }

    suspend fun extractPagesFromUri(context: Context, pdfUri: Uri): List<PdfPageText> =
        withContext(Dispatchers.IO) {
            ensureInit(context)
            val input = context.contentResolver.openInputStream(pdfUri)
                ?: throw IllegalStateException("Cannot open selected PDF from device")
            input.use { stream ->
                PDDocument.load(stream).use { document ->
                    extractFromDocument(document)
                }
            }
        }

    fun getFileNameFromUri(context: Context, uri: Uri): String {
        var name = "Selected_Document.pdf"
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameIdx != -1 && cursor.moveToFirst()) {
                name = cursor.getString(nameIdx) ?: name
            }
        }
        return name.removeSuffix(".pdf").removeSuffix(".PDF")
    }

    private fun extractFromDocument(document: PDDocument): List<PdfPageText> {
        val totalPages = document.numberOfPages
        val result = mutableListOf<PdfPageText>()
        val stripper = PDFTextStripper().apply {
            sortByPosition = true
        }
        for (page in 1..totalPages) {
            stripper.startPage = page
            stripper.endPage = page
            val rawText = stripper.getText(document)
                .replace(Regex("\\s+"), " ")
                .trim()
            if (rawText.isNotEmpty()) {
                result.add(PdfPageText(pageNumber = page, text = rawText))
            }
        }
        return result
    }

    private fun getOrDownloadPdf(context: Context, pdfUrl: String): File {
        val hash = sha256(pdfUrl).take(20)
        val outFile = File(context.cacheDir, "pdf_ai_$hash.pdf")
        if (outFile.exists() && outFile.length() > 0L) {
            return outFile
        }

        val conn = (URL(pdfUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20_000
            readTimeout = 30_000
            instanceFollowRedirects = true
        }
        conn.connect()
        if (conn.responseCode !in 200..299) {
            throw IllegalStateException("Could not download PDF (HTTP ${conn.responseCode})")
        }

        conn.inputStream.use { input ->
            FileOutputStream(outFile).use { output ->
                input.copyTo(output)
            }
        }
        return outFile
    }

    private fun sha256(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return bytes.joinToString("") { "%02x".format(it) }
    }
}