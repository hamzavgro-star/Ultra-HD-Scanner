package com.hamzashabbir.ultrahdscanner

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import java.io.File

class MainActivity : ComponentActivity() {
    private val pages = mutableListOf<Bitmap>()
    private lateinit var status: TextView
    private var cameraFile: File? = null

    private val camera = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val file = cameraFile
        if (ok && file != null && file.exists()) {
            try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 2200 || bounds.outHeight / sample > 2200) sample *= 2
                val bitmap = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
                if (bitmap != null) {
                    pages.add(bitmap)
                    updateStatus()
                    toast("Scan added successfully")
                } else toast("Camera image could not be read. Please try again.")
            } catch (e: Exception) {
                toast("Unable to load photo: ${e.localizedMessage ?: "unknown error"}")
            } finally {
                file.delete()
                cameraFile = null
            }
        } else {
            file?.delete()
            cameraFile = null
            if (!ok) toast("Camera cancelled")
        }
    }

    private val gallery = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { uri ->
            try {
                contentResolver.openInputStream(uri)?.use { input ->
                    BitmapFactory.decodeStream(input)?.let(pages::add)
                }
            } catch (_: Exception) { }
        }
        updateStatus()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 24)
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val heading = TextView(this).apply {
            text = "ULTRA HD SCANNER"
            textSize = 25f
            setTextColor(Color.rgb(20, 55, 95))
            gravity = Gravity.CENTER
            setPadding(0, 20, 0, 18)
        }
        status = TextView(this).apply {
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(0, 12, 0, 24)
        }
        layout.addView(heading)
        layout.addView(status)
        addButton(layout, "SCAN WITH CAMERA") { openCamera() }
        addButton(layout, "IMPORT PAGES FROM GALLERY") { gallery.launch(arrayOf("image/*")) }
        addButton(layout, "CREATE MULTI-PAGE PDF") { createPdf() }
        addButton(layout, "CLEAR PAGES") { pages.clear(); updateStatus() }
        layout.addView(TextView(this).apply {
            text = "Each PDF page includes: BY HAMZA SHABBIR"
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, 24, 0, 0)
        })
        setContentView(layout)
        updateStatus()
    }

    private fun openCamera() {
        try {
            val file = File.createTempFile("ultrahd_scan_", ".jpg", cacheDir)
            cameraFile = file
            val uri = FileProvider.getUriForFile(this, "$packageName.provider", file)
            camera.launch(uri)
        } catch (e: Exception) {
            cameraFile?.delete()
            cameraFile = null
            toast("Unable to open camera: ${e.localizedMessage ?: "Please check camera app"}")
        }
    }

    private fun addButton(parent: LinearLayout, label: String, action: () -> Unit) {
        parent.addView(Button(this).apply {
            text = label
            setOnClickListener { action() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = 10
        })
    }

    private fun updateStatus() {
        status.text = "Pages ready: ${pages.size}\nScan documents or import images, then create PDF."
    }

    private fun createPdf() {
        if (pages.isEmpty()) {
            toast("Please scan or import at least one page first.")
            return
        }
        try {
            val pdf = PdfDocument()
            pages.forEachIndexed { index, bitmap ->
                val pageInfo = PdfDocument.PageInfo.Builder(595, 842, index + 1).create()
                val page = pdf.startPage(pageInfo)
                val canvas = page.canvas
                val margin = 24f
                val maxW = 595f - 2 * margin
                val maxH = 842f - 92f
                val scale = minOf(maxW / bitmap.width, maxH / bitmap.height)
                val w = bitmap.width * scale
                val h = bitmap.height * scale
                val dst = RectF((595 - w) / 2, 24f, (595 + w) / 2, 24f + h)
                canvas.drawColor(Color.WHITE)
                canvas.drawBitmap(bitmap, null, dst, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.DKGRAY
                    textSize = 13f
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText("BY HAMZA SHABBIR", 297.5f, 820f, p)
                pdf.finishPage(page)
            }
            val name = "UltraHD_Scanner_${System.currentTimeMillis()}.pdf"
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Unable to create PDF")
            contentResolver.openOutputStream(uri)?.use { pdf.writeTo(it) }
            pdf.close()
            toast("PDF saved in Downloads: $name")
        } catch (e: Exception) {
            toast("PDF error: ${e.message}")
        }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}
