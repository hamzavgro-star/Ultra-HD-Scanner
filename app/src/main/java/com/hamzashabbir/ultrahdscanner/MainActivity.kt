package com.hamzashabbir.ultrahdscanner

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Matrix
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.content.Intent
import android.net.Uri
import android.graphics.pdf.PdfDocument
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.SeekBar
import android.app.AlertDialog
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

class MainActivity : ComponentActivity() {
    private val pages = mutableListOf<Bitmap>()
    private val pageNames = mutableListOf<String>()
    private val selectedPages = linkedSetOf<Int>()
    private lateinit var pageStatus: TextView
    private lateinit var previewArea: LinearLayout
    private var cameraFile: java.io.File? = null
    private var lastPdfUri: Uri? = null
    private val imageExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private val navy = Color.rgb(12, 25, 48)
    private val blue = Color.rgb(37, 99, 235)
    private val muted = Color.rgb(112, 125, 148)
    private val ink = Color.rgb(27, 39, 59)
    private val paper = Color.rgb(246, 248, 252)

    // Google ML Kit Document Scanner supplies a complete capture, edge detection,
    // perspective crop, multi-page review and document filter flow.
    private val documentScannerLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val scan = com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
                .fromActivityResultIntent(result.data)
            val scannedPages = scan?.pages.orEmpty()
            imageExecutor.execute {
                val imported = ArrayList<Bitmap>()
                scannedPages.forEach { page ->
                    try {
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        contentResolver.openInputStream(page.imageUri)?.use {
                            BitmapFactory.decodeStream(it, null, bounds)
                        }
                        var sample = 1
                        while (bounds.outWidth / sample > 3600 || bounds.outHeight / sample > 3600) sample *= 2
                        val bitmap = contentResolver.openInputStream(page.imageUri)?.use {
                            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
                        }
                        if (bitmap != null) imported.add(bitmap)
                    } catch (_: Exception) { }
                }
                mainHandler.post {
                    if (!isFinishing && !isDestroyed) {
                        pages.addAll(imported)
                        updateStatus()
                        toast(if (imported.isNotEmpty()) "${imported.size} scanned page(s) added" else "No scanned pages were returned")
                    } else imported.forEach { if (!it.isRecycled) it.recycle() }
                }
            }
        } else if (result.resultCode != RESULT_CANCELED) {
            toast("Document scan was not completed")
        }
    }

    private val camera = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val file = cameraFile
        cameraFile = null
        if (ok && file != null && file.exists()) {
            toast("Processing camera scan…")
            imageExecutor.execute {
                var bitmap: Bitmap? = null
                var detected: Bitmap? = null
                var failure: String? = null
                try {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(file.absolutePath, bounds)
                    var sample = 1
                    while (bounds.outWidth / sample > 3600 || bounds.outHeight / sample > 3600) sample *= 2
                    bitmap = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
                    if (bitmap == null) error("Camera image could not be read")
                    detected = ScannerVision.autoCrop(bitmap!!)
                } catch (e: Exception) {
                    failure = e.localizedMessage ?: "unknown error"
                } finally {
                    file.delete()
                }
                mainHandler.post {
                    val original = bitmap
                    val result = detected ?: original
                    if (result != null && !isFinishing && !isDestroyed) {
                        if (detected != null && original != null && detected !== original && !original.isRecycled) original.recycle()
                        pages.add(result)
                        updateStatus()
                        toast(if (detected != null) "Document detected and perspective-corrected" else "Scan added • adjust crop in editor if needed")
                    } else {
                        if (detected != null && !detected!!.isRecycled) detected!!.recycle()
                        if (original != null && !original.isRecycled) original.recycle()
                        toast("Unable to load photo: ${failure ?: "please try again"}")
                    }
                }
            }
        } else {
            file?.delete()
            if (!ok) toast("Camera cancelled")
        }
    }

    private val gallery = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            toast("Importing ${uris.size} image(s)…")
            imageExecutor.execute {
                val imported = ArrayList<Bitmap>()
                uris.forEach { uri ->
                    var bitmap: Bitmap? = null
                    try {
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                        var sample = 1
                        while (bounds.outWidth / sample > 3600 || bounds.outHeight / sample > 3600) sample *= 2
                        bitmap = contentResolver.openInputStream(uri)?.use {
                            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
                        }
                        if (bitmap != null) {
                            val detected = ScannerVision.autoCrop(bitmap!!)
                            if (detected != null) {
                                imported.add(detected)
                                if (!bitmap!!.isRecycled) bitmap!!.recycle()
                            } else imported.add(bitmap!!)
                            bitmap = null
                        }
                    } catch (_: Exception) {
                    } finally {
                        if (bitmap != null && !bitmap!!.isRecycled) bitmap!!.recycle()
                    }
                }
                mainHandler.post {
                    if (!isFinishing && !isDestroyed) {
                        pages.addAll(imported)
                        updateStatus()
                        toast("${imported.size} image(s) imported")
                    } else imported.forEach { if (!it.isRecycled) it.recycle() }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ScannerVision.initialize()
        // Draw safely around Android system bars: app controls never sit beneath
        // the status bar, gesture handle, or three-button navigation area.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = navy
        window.navigationBarColor = Color.WHITE
        WindowInsetsControllerCompat(window, window.decorView).isAppearanceLightNavigationBars = true

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(paper)
        }
        val scroll = ScrollView(this).apply { clipToPadding = false }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(24))
        }

        // CamScanner-inspired home: search, 8 quick tools, recent document list.
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(14))
        }
        val search = android.widget.EditText(this).apply {
            hint = "Search documents"
            textSize = 13f
            maxLines = 1
            setPadding(dp(14), 0, dp(12), 0)
            background = rounded(Color.WHITE, 1, Color.rgb(228, 233, 241), 0, 0, 22)
            setCompoundDrawablesWithIntrinsicBounds(android.R.drawable.ic_menu_search, 0, 0, 0)
            compoundDrawablePadding = dp(8)
        }
        topBar.addView(search, LinearLayout.LayoutParams(0, dp(46), 1f))
        val brandMark = TextView(this).apply {
            text = "✦"
            textSize = 22f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(205, 153, 49))
            background = rounded(Color.WHITE, 1, Color.rgb(239, 229, 205), 0, 0, 14)
        }
        topBar.addView(brandMark, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(9) })
        content.addView(topBar)

        val brandLine = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), dp(10))
        }
        brandLine.addView(label("ULTRA HD SCANNER", 18f, ink, true), LinearLayout.LayoutParams(0, -2, 1f))
        brandLine.addView(label("PRO", 10f, blue, true).apply {
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = rounded(Color.rgb(232, 241, 255), 0, 0, 0, 0, 16)
        })
        content.addView(brandLine)

        val toolsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(8), dp(6), dp(8))
            background = rounded(Color.WHITE, 1, Color.rgb(235, 239, 245), 0, 0, 16)
        }
        fun quickTool(symbol: String, title: String, action: () -> Unit): View {
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(3), dp(9), dp(3), dp(8))
                isClickable = true
                isFocusable = true
                setOnClickListener { action() }
            }
            tile.addView(label(symbol, 23f, blue, true).apply {
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, dp(5))
            })
            tile.addView(label(title, 10f, ink, false).apply {
                gravity = Gravity.CENTER
                maxLines = 2
            })
            return tile
        }
        val toolActions: List<Triple<String, String, () -> Unit>> = listOf(
            Triple("▣", "PDF Tools", { createPdf() }),
            Triple("▤", "Multi-page Scan", { openDocumentScanner() }),
            Triple("T", "Image to Text", { if (pages.isNotEmpty()) extractTextFromPage(pages.lastIndex) else gallery.launch(arrayOf("image/*")) }),
            Triple("▧", "Image to PDF", { if (pages.isNotEmpty()) createPdf() else gallery.launch(arrayOf("image/*")) }),
            Triple("▣", "Import Photo", { gallery.launch(arrayOf("image/*")) }),
            Triple("＋", "Import Images", { gallery.launch(arrayOf("image/*")) }),
            Triple("▦", "OCR Text", { if (pages.isNotEmpty()) extractTextFromPage(pages.lastIndex) else gallery.launch(arrayOf("image/*")) }),
            Triple("•••", "All Tools", {
                val items = arrayOf("Scan document", "Multi-page scan (up to 20 pages)", "Import images", "Create PDF", "Extract text (OCR)")
                AlertDialog.Builder(this).setTitle("All tools").setItems(items) { _, which ->
                    when (which) {
                        0 -> openDocumentScanner()
                        1 -> openDocumentScanner()
                        2 -> gallery.launch(arrayOf("image/*"))
                        3 -> createPdf()
                        4 -> if (pages.isNotEmpty()) extractTextFromPage(pages.lastIndex) else toast("Scan a page first")
                    }
                }.show()
            })
        )
        toolActions.chunked(4).forEach { rowTools ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            rowTools.forEach { (symbol, title, action) ->
                row.addView(quickTool(symbol, title, action), LinearLayout.LayoutParams(0, dp(78), 1f))
            }
            if (rowTools.size < 4) repeat(4 - rowTools.size) {
                row.addView(View(this), LinearLayout.LayoutParams(0, dp(78), 1f))
            }
            toolsCard.addView(row)
        }
        content.addView(toolsCard, matchWrap(dp(16)))

        val recentHeader = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(4), dp(2), dp(9))
        }
        recentHeader.addView(label("Recent Docs", 18f, ink, true), LinearLayout.LayoutParams(0, -2, 1f))
        recentHeader.addView(label("SEND SELECTED", 10f, blue, true).apply {
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setOnClickListener { shareSelectedPages() }
        })
        recentHeader.addView(label("VIEW ALL", 10f, muted, true).apply {
            setPadding(dp(8), dp(6), 0, dp(6))
            setOnClickListener { scroll.post { scroll.smoothScrollTo(0, this@MainActivity.previewArea.top) } }
        })
        content.addView(recentHeader)
        val recentCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = rounded(Color.WHITE, 1, Color.rgb(235, 239, 245), 0, 0, 14)
        }
        pageStatus = label("", 12f, muted, true)
        pageStatus.setPadding(dp(4), dp(3), dp(4), dp(5))
        recentCard.addView(pageStatus)
        previewArea = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(3), 0, 0)
        }
        recentCard.addView(previewArea)
        content.addView(recentCard, matchWrap())
        val appCredit = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, dp(8))
        }
        appCredit.addView(label("ULTRA HD SCANNER", 9f, muted, true))
        appCredit.addView(label("BY HAMZA SHABBIR", 6f, muted, false).apply { setPadding(0, dp(2), 0, 0) })
        content.addView(appCredit)
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        // CamScanner-inspired persistent bottom navigation: clear destinations,
        // a prominent central scan action, and quick access to document tools.
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(5), dp(8), dp(5), dp(8))
            setBackgroundColor(Color.WHITE)
            elevation = dp(14).toFloat()
        }
        fun navItem(icon: String, title: String, action: () -> Unit, primary: Boolean = false) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                setPadding(dp(5), dp(3), dp(5), dp(3))
                setOnClickListener { action() }
            }
            if (primary) {
                val bubble = TextView(this).apply {
                    text = icon
                    textSize = 22f
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    background = rounded(blue, 0, 0, 0, 0, 17)
                }
                item.addView(bubble, LinearLayout.LayoutParams(dp(48), dp(42)))
                item.addView(label(title, 10f, blue, true).apply { setPadding(0, dp(3), 0, 0) })
            } else {
                item.addView(label(icon, 21f, if (title == "Home") blue else muted, true).apply { gravity = Gravity.CENTER })
                item.addView(label(title, 10f, if (title == "Home") blue else muted, title == "Home").apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(2), 0, 0)
                })
            }
            bottom.addView(item, LinearLayout.LayoutParams(0, -2, 1f))
        }
        navItem("⌂", "Home", { scroll.smoothScrollTo(0, 0) })
        navItem("▤", "Documents", { scroll.post { scroll.smoothScrollTo(0, recentCard.top) } })
        navItem("+", "Scan", { openDocumentScanner() }, true)
        navItem("▦", "Tools", {
            val tools = arrayOf("Create PDF", "Share latest PDF", "Import from gallery", "Extract text (OCR)")
            AlertDialog.Builder(this).setTitle("Document tools")
                .setItems(tools) { _, which ->
                    when (which) {
                        0 -> createPdf()
                        1 -> sharePdf()
                        2 -> gallery.launch(arrayOf("image/*"))
                        3 -> if (pages.isNotEmpty()) extractTextFromPage(pages.lastIndex) else toast("Scan a page first")
                    }
                }.show()
        })
        navItem("●", "Profile", {
            AlertDialog.Builder(this).setTitle("Ultra HD Scanner")
                .setMessage("Professional document scanning, image enhancement, OCR and PDF export.\n\nMade by Hamza Shabbir.")
                .setPositiveButton("OK", null).show()
        })
        root.addView(bottom, matchWrap())
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            // Insets become real padding inside the app's own bounds, keeping the
            // scroll area and fixed Share PDF action clear of all phone controls.
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
        setContentView(root)
        ViewCompat.requestApplyInsets(root)
        restorePages()
        updateStatus()
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) {
                val query = text?.toString()?.trim()?.lowercase().orEmpty()
                for (i in 0 until previewArea.childCount) {
                    val child = previewArea.getChildAt(i)
                    val key = child.tag?.toString()?.lowercase().orEmpty()
                    child.visibility = if (query.isEmpty() || key.contains(query)) View.VISIBLE else View.GONE
                }
            }
            override fun afterTextChanged(text: android.text.Editable?) = Unit
        })
    }

    private fun actionTile(symbol: String, title: String, subtitle: String, accent: Int, action: () -> Unit): View {
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(15), dp(16), dp(15))
            background = rounded(accent, 0, 0, 0, 0, 18)
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }
        val icon = TextView(this).apply {
            text = symbol
            textSize = 27f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = rounded(Color.argb(38, 255, 255, 255), 0, 0, 0, 0, 14)
        }
        tile.addView(icon, LinearLayout.LayoutParams(dp(54), dp(54)))
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
        }
        texts.addView(label(title, 17f, Color.WHITE, true))
        texts.addView(label(subtitle, 12f, Color.rgb(220, 232, 255), false))
        tile.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        tile.addView(label("›", 30f, Color.WHITE, false))
        return tile
    }

    private fun smallAction(symbol: String, title: String, subtitle: String, bg: Int, accent: Int, action: () -> Unit): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(13), dp(12), dp(10), dp(10))
            background = rounded(bg, 0, 0, 0, 0, 16)
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }
        box.addView(label(symbol, 19f, accent, true))
        box.addView(label(title, 14f, ink, true).apply { setPadding(0, dp(5), 0, dp(1)) })
        box.addView(label(subtitle, 10f, muted, false))
        return box
    }

    private fun restorePages() {
        val folder = java.io.File(filesDir, "scans")
        if (folder.exists()) {
            folder.listFiles()?.filter { it.extension.equals("jpg", true) }
                ?.sortedBy { it.nameWithoutExtension.substringAfter("page_", "0").toIntOrNull() ?: 0 }
                ?.forEach { file ->
                    try {
                        val bitmap = BitmapFactory.decodeFile(file.absolutePath)
                        if (bitmap != null) pages.add(bitmap)
                    } catch (_: Exception) { }
                }
        }
        loadPageNames()
    }

    private fun loadPageNames() {
        pageNames.clear()
        val saved = getSharedPreferences("scanner_documents", MODE_PRIVATE).getString("page_names", null)
        if (!saved.isNullOrBlank()) {
            try {
                val array = org.json.JSONArray(saved)
                for (i in 0 until array.length()) pageNames.add(array.optString(i))
            } catch (_: Exception) { pageNames.clear() }
        }
        while (pageNames.size < pages.size) pageNames.add("Scanned Document ${pageNames.size + 1}")
        while (pageNames.size > pages.size) pageNames.removeAt(pageNames.lastIndex)
    }

    private fun persistPageNames() {
        val array = org.json.JSONArray()
        pageNames.forEach { array.put(it) }
        getSharedPreferences("scanner_documents", MODE_PRIVATE).edit()
            .putString("page_names", array.toString()).apply()
    }

    private fun renameDocument(index: Int) {
        if (index !in pages.indices) return
        val field = android.widget.EditText(this).apply {
            setSingleLine(true)
            textSize = 16f
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setText(pageNames.getOrNull(index) ?: "Scanned Document ${index + 1}")
            selectAll()
        }
        AlertDialog.Builder(this)
            .setTitle("Rename document")
            .setMessage("Enter a name for this scanned document")
            .setView(field)
            .setNegativeButton("CANCEL", null)
            .setPositiveButton("SAVE") { _, _ ->
                val name = field.text.toString().trim()
                if (name.isNotEmpty()) {
                    while (pageNames.size < pages.size) pageNames.add("Scanned Document ${pageNames.size + 1}")
                    pageNames[index] = name
                    persistPageNames()
                    updateStatus()
                    toast("Document renamed")
                } else toast("Please enter a document name")
            }
            .show()
    }

    private fun persistPages() {
        // Write a complete new snapshot first. Only replace the previous scans
        // after every page has been encoded successfully, so interruption cannot
        // leave the user with an empty or half-written document set.
        val root = filesDir
        val folder = java.io.File(root, "scans")
        val staging = java.io.File(root, "scans_staging")
        val backup = java.io.File(root, "scans_backup")
        try {
            if (staging.exists()) staging.deleteRecursively()
            if (!staging.mkdirs()) error("Unable to prepare scan storage")
            pages.forEachIndexed { index, bitmap ->
                val target = java.io.File(staging, "page_$index.jpg")
                java.io.FileOutputStream(target).use { out ->
                    if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 98, out)) {
                        error("Unable to encode page ${index + 1}")
                    }
                    out.fd.sync()
                }
            }
            if (backup.exists()) backup.deleteRecursively()
            if (folder.exists() && !folder.renameTo(backup)) error("Unable to preserve previous scans")
            if (!staging.renameTo(folder)) {
                if (backup.exists()) backup.renameTo(folder)
                error("Unable to commit saved scans")
            }
            if (backup.exists()) backup.deleteRecursively()
        } catch (_: Exception) {
            if (!folder.exists() && backup.exists()) backup.renameTo(folder)
            if (staging.exists()) staging.deleteRecursively()
            toast("Could not save the latest scan changes. Your previous saved pages were preserved.")
        }
    }

    private fun updateStatus() {
        while (pageNames.size < pages.size) pageNames.add("Scanned Document ${pageNames.size + 1}")
        while (pageNames.size > pages.size) pageNames.removeAt(pageNames.lastIndex)
        persistPageNames()
        pageStatus.text = if (pages.isEmpty()) "No scans yet" else "${pages.size} page${if (pages.size == 1) "" else "s"} ready"
        previewArea.removeAllViews()
        if (pages.isEmpty()) {
            previewArea.addView(label("Your scanned documents will appear here.", 12f, muted, false).apply {
                setPadding(0, dp(5), 0, dp(4))
            })
        } else {
            pages.takeLast(4).forEachIndexed { index, bitmap ->
                val row = LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(6), 0, dp(6))
                }
                val thumb = android.widget.ImageView(this).apply {
                    setImageBitmap(bitmap)
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    background = rounded(paper, 1, Color.rgb(222, 229, 240), 0, 0, 9)
                    clipToOutline = true
                    elevation = dp(2).toFloat()
                }
                val displayPageNumber = pages.size - (pages.takeLast(4).size - 1 - index)
                row.tag = pageNames.getOrElse(pages.size - pages.takeLast(4).size + index) { "Scanned Document $displayPageNumber" }
                val pageIndex = pages.size - pages.takeLast(4).size + index
                val select = android.widget.CheckBox(this).apply {
                    isChecked = pageIndex in selectedPages
                    buttonTintList = android.content.res.ColorStateList.valueOf(blue)
                    setOnCheckedChangeListener { _, checked ->
                        if (checked) selectedPages.add(pageIndex) else selectedPages.remove(pageIndex)
                    }
                }
                row.addView(select, LinearLayout.LayoutParams(dp(34), dp(48)))
                row.addView(thumb, LinearLayout.LayoutParams(dp(56), dp(68)))
                thumb.setOnClickListener { openEditor(pageIndex) }
                val text = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), 0, 0, 0)
                }
                text.addView(label(pageNames.getOrElse(pages.size - pages.takeLast(4).size + index) { "Scanned Document $displayPageNumber" }, 13f, ink, true))
                text.addView(label("Ready to export • PDF", 11f, muted, false))
                row.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
                previewArea.addView(row)
                val tools = LinearLayout(this).apply {
                    gravity = Gravity.END or Gravity.CENTER_VERTICAL
                    setPadding(0, 0, 0, dp(8))
                }
                val pageIndex = pages.size - pages.takeLast(4).size + index
                tools.tag = "Scanned page $displayPageNumber"
                tools.addView(toolButton("ROTATE") { rotatePage(pageIndex) })
                tools.addView(toolButton("HD") { applyQuickFilter(pageIndex, "HD Enhance") { ScannerVision.enhance(it) ?: enhanceBitmap(it) } })
                tools.addView(toolButton("B&W") { applyQuickFilter(pageIndex, "Black & white") { ScannerVision.blackWhite(it) ?: blackWhiteBitmap(it) } })
                tools.addView(toolButton("OCR") { extractTextFromPage(pageIndex) })
                tools.addView(toolButton("RENAME") { renameDocument(pageIndex) })
                tools.addView(toolButton("SEND") { sharePageAsPdf(pageIndex) })
                tools.addView(toolButton("EDIT") { openEditor(pageIndex) })
                tools.addView(toolButton("DELETE") {
                    if (pageIndex in pages.indices) {
                        val removed = pages.removeAt(pageIndex)
                        if (pageIndex in pageNames.indices) pageNames.removeAt(pageIndex)
                        selectedPages.clear()
                        if (!removed.isRecycled) removed.recycle()
                        updateStatus()
                    }
                })
                previewArea.addView(tools)
            }
            val clear = TextView(this).apply {
                text = "CLEAR ALL PAGES"
                textSize = 10f
                setTextColor(Color.rgb(210, 65, 65))
                gravity = Gravity.END
                setPadding(0, dp(8), 0, 0)
                setOnClickListener { pages.forEach { if (!it.isRecycled) it.recycle() }; pages.clear(); pageNames.clear(); selectedPages.clear(); lastPdfUri = null; updateStatus() }
            }
            previewArea.addView(clear)
        }
        persistPages()
    }

    private fun toolButton(title: String, action: () -> Unit): TextView =
        TextView(this).apply {
            text = title
            textSize = 10f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(blue)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            isClickable = true
            isFocusable = true
            setOnClickListener { action() }
        }

    private fun applyQuickFilter(index: Int, label: String, transform: (Bitmap) -> Bitmap) {
        if (index !in pages.indices) return
        val source = pages[index]
        if (source.isRecycled) return
        toast("$label processing…")
        imageExecutor.execute {
            var output: Bitmap? = null
            var failure: String? = null
            try {
                output = transform(source)
            } catch (e: Exception) {
                failure = e.localizedMessage ?: "please try again"
            }
            mainHandler.post {
                if (output != null && output !== source && index in pages.indices && pages[index] === source && !source.isRecycled) {
                    pages[index] = output!!
                    source.recycle()
                    updateStatus()
                    toast("$label applied")
                } else {
                    if (output != null && output !== source && !output!!.isRecycled) output!!.recycle()
                    if (failure != null) toast("$label failed: $failure")
                }
            }
        }
    }

    private fun rotatePage(index: Int) {
        if (index !in pages.indices) return
        val source = pages[index]
        val matrix = Matrix().apply { postRotate(90f) }
        val rotated = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        pages[index] = rotated
        if (rotated !== source) source.recycle()
        updateStatus()
        toast("Page rotated")
    }

    private fun grayscaleBitmap(source: Bitmap): Bitmap {
        val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
        }
        canvas.drawBitmap(source, 0f, 0f, paint)
        return output
    }

    private fun toggleGrayscale(index: Int) {
        if (index !in pages.indices) return
        val source = pages[index]
        val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(output)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
        }
        canvas.drawBitmap(source, 0f, 0f, paint)
        pages[index] = output
        source.recycle()
        updateStatus()
        toast("Black & white filter applied")
    }


    private fun extractTextFromPage(index: Int) {
        if (index !in pages.indices) return
        val recognizer = com.google.mlkit.vision.text.TextRecognition.getClient(
            com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS
        )
        val input = com.google.mlkit.vision.common.InputImage.fromBitmap(pages[index], 0)
        toast("Reading document text...")
        recognizer.process(input)
            .addOnSuccessListener { result ->
                recognizer.close()
                if (result.text.isBlank()) {
                    toast("No readable text found on this page.")
                } else {
                    val textBox = android.widget.EditText(this).apply {
                        setText(result.text)
                        textSize = 14f
                        setTextIsSelectable(true)
                        minLines = 8
                        maxLines = 18
                        setPadding(dp(14), dp(12), dp(14), dp(12))
                    }
                    val scroll = ScrollView(this).apply {
                        addView(textBox)
                        setPadding(dp(8), dp(4), dp(8), dp(4))
                    }
                    AlertDialog.Builder(this)
                        .setTitle("Extracted text • OCR")
                        .setView(scroll)
                        .setPositiveButton("COPY TEXT") { _, _ ->
                            val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Scanned text", result.text))
                            toast("Text copied to clipboard")
                        }
                        .setNegativeButton("CLOSE", null)
                        .show()
                }
            }
            .addOnFailureListener { error ->
                recognizer.close()
                toast("Text recognition failed: ${error.localizedMessage ?: "try again"}")
            }
    }

    private fun openEditor(index: Int) {
        if (index !in pages.indices) return
        val original = pages[index]
        var left = 0
        var top = 0
        var right = 0
        var bottom = 0
        var previewBitmap: Bitmap = original
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(18))
            setBackgroundColor(Color.rgb(244, 247, 252))
        }
        val editorHeading = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(2), dp(4), dp(12))
        }
        editorHeading.addView(label("DOCUMENT EDITOR", 11f, blue, true))
        editorHeading.addView(label("Adjust • Enhance • Export", 19f, ink, true).apply {
            setPadding(0, dp(3), 0, 0)
        })
        panel.addView(editorHeading)
        val previewStage = FrameLayout(this).apply {
            background = rounded(navy, 0, 0, 0, 0, 18)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageBitmap(original)
            adjustViewBounds = true
            background = rounded(Color.WHITE, 1, Color.rgb(221, 228, 239), 0, 0, 8)
            elevation = dp(3).toFloat()
        }
        previewStage.addView(image, FrameLayout.LayoutParams(-1, dp(330)))
        panel.addView(previewStage, matchWrap(dp(4)))
        panel.addView(label("PREVIEW", 10f, muted, true).apply {
            setPadding(dp(4), dp(12), 0, dp(7))
        })
        fun refreshCrop() {
            val x = (original.width * left / 100).coerceAtMost(original.width / 3)
            val y = (original.height * top / 100).coerceAtMost(original.height / 3)
            val w = original.width - x - (original.width * right / 100).coerceAtMost(original.width / 3)
            val h = original.height - y - (original.height * bottom / 100).coerceAtMost(original.height / 3)
            if (w > 10 && h > 10) {
                val previousPreview = previewBitmap
                val nextPreview = Bitmap.createBitmap(original, x, y, w, h)
                previewBitmap = nextPreview
                image.setImageBitmap(nextPreview)
                if (previousPreview !== original && previousPreview !== nextPreview && !previousPreview.isRecycled) {
                    previousPreview.recycle()
                }
            }
        }
        fun cropControl(title: String, update: (Int) -> Unit) {
            panel.addView(label(title, 11f, muted, true))
            panel.addView(SeekBar(this).apply {
                max = 25
                progress = 0
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, value: Int, fromUser: Boolean) {
                        update(value)
                        refreshCrop()
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                })
            })
        }
        var activeDialog: AlertDialog? = null
        val autoDetectButton = Button(this).apply {
            text = "AUTO DETECT & STRAIGHTEN"
            isAllCaps = false
            textSize = 12f
            setTextColor(Color.WHITE)
            backgroundTintList = android.content.res.ColorStateList.valueOf(blue)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setOnClickListener {
                isEnabled = false
                text = "DETECTING EDGES..."
                imageExecutor.execute {
                    val corrected = ScannerVision.autoCrop(original)
                    mainHandler.post {
                        if (corrected != null && index in pages.indices && pages[index] === original && !original.isRecycled) {
                            pages[index] = corrected
                            original.recycle()
                            activeDialog?.dismiss()
                            updateStatus()
                            toast("Document edges corrected")
                        } else {
                            corrected?.takeIf { !it.isRecycled }?.recycle()
                            isEnabled = true
                            text = "AUTO DETECT & STRAIGHTEN"
                            toast("Document edges not found clearly. Adjust crop manually.")
                        }
                    }
                }
            }
        }
        panel.addView(autoDetectButton, matchWrap(dp(6)))
        val ocrButton = Button(this).apply {
            text = "EXTRACT TEXT  •  OCR"
            isAllCaps = false
            textSize = 12f
            setTextColor(blue)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(235, 243, 255))
            setOnClickListener { extractTextFromPage(index) }
        }
        panel.addView(ocrButton, matchWrap(dp(6)))
        val documentActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        documentActions.addView(Button(this).apply {
            text = "RENAME DOCUMENT"
            isAllCaps = false
            textSize = 11f
            setOnClickListener { renameDocument(index) }
        }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(6) })
        documentActions.addView(Button(this).apply {
            text = "SEND DOCUMENT"
            isAllCaps = false
            textSize = 11f
            setTextColor(Color.WHITE)
            backgroundTintList = android.content.res.ColorStateList.valueOf(blue)
            setOnClickListener { sharePageAsPdf(index, previewBitmap) }
        }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginStart = dp(6) })
        panel.addView(documentActions, matchWrap(dp(6)))
        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun applyFilter(title: String, transform: (Bitmap) -> Bitmap) {
            filterRow.addView(Button(this).apply {
                text = title
                isAllCaps = false
                textSize = 10f
                setPadding(dp(5), dp(4), dp(5), dp(4))
                setTextColor(blue)
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                backgroundTintList = android.content.res.ColorStateList.valueOf(Color.rgb(235, 243, 255))
                setOnClickListener {
                    if (index in pages.indices) {
                        activeDialog?.dismiss()
                        applyQuickFilter(index, title) { transform(it) }
                    }
                }
            }, LinearLayout.LayoutParams(dp(112), dp(46)).apply {
                marginEnd = dp(8)
            })
        }
        applyFilter("AUTO") { ScannerVision.enhance(it) ?: enhanceBitmap(it) }
        applyFilter("MAGIC COLOR") { ScannerVision.magicColor(it) ?: magicColorBitmap(it) }
        applyFilter("B&W") { ScannerVision.blackWhite(it) ?: blackWhiteBitmap(it) }
        applyFilter("ORIGINAL") { it.copy(Bitmap.Config.ARGB_8888, false) }
        applyFilter("GRAY") { grayscaleBitmap(it) }
        applyFilter("SHARP HD") { ScannerVision.enhance(it) ?: enhanceBitmap(it) }
        panel.addView(label("PRO DOCUMENT FILTERS", 11f, muted, true).apply {
            setPadding(dp(4), dp(12), 0, dp(7))
        })
        val filterScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(filterRow)
        }
        panel.addView(filterScroll, matchWrap(dp(2)))
        cropControl("CROP LEFT") { left = it }
        cropControl("CROP TOP") { top = it }
        cropControl("CROP RIGHT") { right = it }
        cropControl("CROP BOTTOM") { bottom = it }
        val scroll = ScrollView(this).apply { addView(panel) }
        val dialog = AlertDialog.Builder(this)
            .setTitle("PAGE ${index + 1}  •  ULTRA HD EDITOR")
            .setView(scroll)
            .setPositiveButton("SAVE CHANGES") { _, _ ->
                if (previewBitmap !== original) {
                    pages[index] = previewBitmap
                    if (original !== previewBitmap) original.recycle()
                    updateStatus()
                }
            }
            .setNeutralButton("AUTO ENHANCE") { _, _ ->
                pages[index] = ScannerVision.enhance(pages[index]) ?: enhanceBitmap(pages[index])
                updateStatus()
                openEditor(index)
            }
            .setNegativeButton("CLOSE", null)
            .create()
        activeDialog = dialog
        dialog.setOnShowListener {
            dialog.setButton(AlertDialog.BUTTON_NEUTRAL, "AUTO ENHANCE") { _, _ ->
                dialog.dismiss()
                applyQuickFilter(index, "Auto enhance") { ScannerVision.enhance(it) ?: enhanceBitmap(it) }
            }
        }
        dialog.setOnDismissListener {
            if (previewBitmap !== original && (index !in pages.indices || previewBitmap !== pages[index])) {
                previewBitmap.recycle()
            }
        }
        dialog.show()
        dialog.window?.setLayout(-1, -1)
        dialog.window?.setBackgroundDrawableResource(android.R.color.white)
    }

    // Document-oriented enhancement: compensate uneven lighting using a local
    // background estimate, whiten paper while retaining ink, then apply mild
    // luminance sharpening. This is an original implementation, not CamScanner code.
    private fun enhanceBitmap(source: Bitmap): Bitmap {
        // The pure-Kotlin fallback uses several pixel buffers and an integral
        // image. Work at a bounded size on devices where OpenCV is unavailable
        // to avoid allocating hundreds of megabytes for a high-resolution scan.
        val longestSide = maxOf(source.width, source.height)
        if (longestSide > 1800) {
            val scale = 1800f / longestSide
            val small = Bitmap.createScaledBitmap(
                source,
                (source.width * scale).toInt().coerceAtLeast(1),
                (source.height * scale).toInt().coerceAtLeast(1),
                true
            )
            return try {
                val enhancedSmall = enhanceBitmap(small)
                Bitmap.createScaledBitmap(enhancedSmall, source.width, source.height, true).also {
                    if (enhancedSmall !== small && !enhancedSmall.isRecycled) enhancedSmall.recycle()
                }
            } finally {
                if (!small.isRecycled) small.recycle()
            }
        }
        val width = source.width
        val height = source.height
        val count = width * height
        val pixels = IntArray(count)
        source.getPixels(pixels, 0, width, 0, 0, width, height)

        // Integral image makes local paper/illumination estimation O(1) per pixel.
        val stride = width + 1
        val integral = LongArray((width + 1) * (height + 1))
        for (y in 1..height) {
            var rowSum = 0L
            val srcRow = (y - 1) * width
            val dstRow = y * stride
            val prevRow = (y - 1) * stride
            for (x in 1..width) {
                val p = pixels[srcRow + x - 1]
                val lum = (Color.red(p) * 299L + Color.green(p) * 587L + Color.blue(p) * 114L) / 1000L
                rowSum += lum
                integral[dstRow + x] = integral[prevRow + x] + rowSum
            }
        }

        val corrected = IntArray(count)
        val radius = (minOf(width, height) / 55).coerceIn(12, 34)
        for (y in 0 until height) {
            val y0 = (y - radius).coerceAtLeast(0)
            val y1 = (y + radius + 1).coerceAtMost(height)
            for (x in 0 until width) {
                val x0 = (x - radius).coerceAtLeast(0)
                val x1 = (x + radius + 1).coerceAtMost(width)
                val area = (x1 - x0) * (y1 - y0)
                val sum = integral[y1 * stride + x1] - integral[y0 * stride + x1] -
                    integral[y1 * stride + x0] + integral[y0 * stride + x0]
                val localPaper = (sum / area).toInt().coerceAtLeast(65)
                val p = pixels[y * width + x]
                val r = Color.red(p); val g = Color.green(p); val b = Color.blue(p)
                val lum = (r * 299 + g * 587 + b * 114) / 1000
                // Normalize paper toward white without flattening dark text.
                val targetLum = (lum * 232f / localPaper).toInt().coerceIn(0, 255)
                val scale = if (lum < 8) 1f else (targetLum.toFloat() / lum).coerceIn(0.72f, 3.2f)
                val nr = (r * scale).toInt().coerceIn(0, 255)
                val ng = (g * scale).toInt().coerceIn(0, 255)
                val nb = (b * scale).toInt().coerceIn(0, 255)
                corrected[y * width + x] = Color.rgb(nr, ng, nb)
            }
        }

        // Gentle unsharp mask on luminance, keeping original colour information.
        val output = IntArray(count)
        for (y in 0 until height) {
            val ym = (y - 1).coerceAtLeast(0)
            val yp = (y + 1).coerceAtMost(height - 1)
            for (x in 0 until width) {
                val xm = (x - 1).coerceAtLeast(0)
                val xp = (x + 1).coerceAtMost(width - 1)
                val i = y * width + x
                val p = corrected[i]
                val r = Color.red(p); val g = Color.green(p); val b = Color.blue(p)
                val center = (r * 299 + g * 587 + b * 114) / 1000
                fun yAt(xx: Int, yy: Int): Int {
                    val q = corrected[yy * width + xx]
                    return (Color.red(q) * 299 + Color.green(q) * 587 + Color.blue(q) * 114) / 1000
                }
                val blur = (yAt(xm, y) + yAt(xp, y) + yAt(x, ym) + yAt(x, yp)) / 4
                val sharp = (center + (center - blur) * 0.28f).toInt().coerceIn(0, 255)
                val delta = sharp - center
                output[i] = Color.rgb((r + delta).coerceIn(0,255), (g + delta).coerceIn(0,255), (b + delta).coerceIn(0,255))
            }
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            it.setPixels(output, 0, width, 0, 0, width, height)
        }
    }

    private fun magicColorBitmap(source: Bitmap): Bitmap {
        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = Color.red(p); val g = Color.green(p); val b = Color.blue(p)
            val y = (0.299 * r + 0.587 * g + 0.114 * b).toInt()
            val lift = if (y > 175) ((y - 175) * 0.9).toInt() else 0
            val contrast = 1.12f
            fun adjust(v: Int) = (((v - 128) * contrast + 128 + lift).toInt()).coerceIn(0, 255)
            pixels[i] = Color.argb(Color.alpha(p), adjust(r), adjust(g), adjust(b))
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            it.setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }

    private fun blackWhiteBitmap(source: Bitmap): Bitmap {
        val width = source.width
        val height = source.height
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        val histogram = IntArray(256)
        var sum = 0L
        for (p in pixels) {
            val y = (Color.red(p) * 0.299 + Color.green(p) * 0.587 + Color.blue(p) * 0.114).toInt().coerceIn(0, 255)
            histogram[y]++
            sum += y
        }
        var backgroundSum = 0L
        var backgroundWeight = 0
        var bestVariance = -1.0
        var threshold = 160
        val total = pixels.size
        for (t in 0..255) {
            backgroundWeight += histogram[t]
            if (backgroundWeight == 0) continue
            val foregroundWeight = total - backgroundWeight
            if (foregroundWeight == 0) break
            backgroundSum += t.toLong() * histogram[t]
            val meanBackground = backgroundSum.toDouble() / backgroundWeight
            val meanForeground = (sum - backgroundSum).toDouble() / foregroundWeight
            val variance = backgroundWeight.toDouble() * foregroundWeight * (meanBackground - meanForeground) * (meanBackground - meanForeground)
            if (variance > bestVariance) { bestVariance = variance; threshold = t }
        }
        for (i in pixels.indices) {
            val p = pixels[i]
            val y = (Color.red(p) * 0.299 + Color.green(p) * 0.587 + Color.blue(p) * 0.114).toInt()
            val value = if (y > threshold) 255 else 0
            pixels[i] = Color.rgb(value, value, value)
        }
        return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            it.setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }

    private fun openDocumentScanner() {
        try {
            val options = com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions.Builder()
                .setGalleryImportAllowed(true)
                .setPageLimit(20)
                .setResultFormats(
                    com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions.RESULT_FORMAT_JPEG
                )
                .setScannerMode(
                    com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions.SCANNER_MODE_FULL
                )
                .build()
            com.google.mlkit.vision.documentscanner.GmsDocumentScanning.getClient(options)
                .getStartScanIntent(this)
                .addOnSuccessListener { sender ->
                    documentScannerLauncher.launch(
                        androidx.activity.result.IntentSenderRequest.Builder(sender).build()
                    )
                }
                .addOnFailureListener {
                    toast("Document scanner unavailable. Opening camera instead.")
                    openCamera()
                }
        } catch (_: Exception) {
            toast("Document scanner unavailable. Opening camera instead.")
            openCamera()
        }
    }

    private fun openCamera() {
        try {
            val file = java.io.File.createTempFile("ultrahd_scan_", ".jpg", cacheDir)
            cameraFile = file
            val uri = FileProvider.getUriForFile(this, "$packageName.provider", file)
            camera.launch(uri)
        } catch (e: Exception) {
            cameraFile?.delete()
            cameraFile = null
            toast("Unable to open camera: ${e.localizedMessage ?: "Please check camera app"}")
        }
    }

    private fun sharePdf() {
        val uri = lastPdfUri
        if (uri == null) {
            toast("Please create a PDF first, then tap Share PDF.")
            return
        }
        try {
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(share, "Share PDF via WhatsApp or other apps"))
        } catch (e: Exception) {
            toast("Unable to share PDF: ${e.localizedMessage ?: "unknown error"}")
        }
    }

    private fun savePdfToDownloads(bitmapList: List<Bitmap>, documentName: String): Uri {
        require(bitmapList.isNotEmpty()) { "No scanned pages to export" }
        val safeName = documentName.trim().replace(Regex("[^A-Za-z0-9._-]+"), "_").trim('_').ifBlank { "Scanned_Document" }
        val pdf = PdfDocument()
        try {
            bitmapList.forEachIndexed { index, bitmap ->
                val pageWidth = 1654
                val pageHeight = 2339
                val info = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, index + 1).create()
                val page = pdf.startPage(info)
                val canvas = page.canvas
                canvas.drawColor(Color.WHITE)
                val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = blue }
                canvas.drawRoundRect(RectF(66f, 38f, 150f, 122f), 18f, 18f, mark)
                val markText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textSize = 58f
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText("U", 108f, 99f, markText)
                val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = navy
                    textSize = 42f
                    typeface = android.graphics.Typeface.DEFAULT_BOLD
                }
                canvas.drawText("ULTRA HD SCANNER", 178f, 78f, brandPaint)
                val margin = 66f
                val topForDocument = 150f
                val bottomMargin = 112f
                val maxW = pageWidth - 2 * margin
                val maxH = pageHeight - topForDocument - bottomMargin
                val scale = minOf(maxW / bitmap.width, maxH / bitmap.height)
                val w = bitmap.width * scale
                val h = bitmap.height * scale
                val dst = RectF((pageWidth - w) / 2f, topForDocument, (pageWidth + w) / 2f, topForDocument + h)
                canvas.drawBitmap(bitmap, null, dst, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
                val bylinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(130, 140, 155)
                    textSize = 12f
                    textAlign = Paint.Align.CENTER
                }
                canvas.drawText("BY HAMZA SHABBIR", pageWidth / 2f, pageHeight - 34f, bylinePaint)
                pdf.finishPage(page)
            }
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, "$safeName.pdf")
                put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("Unable to create PDF")
            try {
                contentResolver.openOutputStream(uri)?.use { pdf.writeTo(it) } ?: error("Unable to write PDF")
            } catch (e: Exception) {
                contentResolver.delete(uri, null, null)
                throw e
            }
            return uri
        } finally {
            pdf.close()
        }
    }

    private fun createPdf() {
        if (pages.isEmpty()) {
            toast("Please scan or import at least one page first.")
            return
        }
        try {
            val documentName = pageNames.firstOrNull() ?: "UltraHD_Scanner"
            val uri = savePdfToDownloads(pages.toList(), documentName)
            lastPdfUri = uri
            toast("PDF saved in Downloads: $documentName.pdf")
            shareUri(uri, "Share your scanned PDF")
        } catch (e: Exception) {
            toast("PDF error: ${e.message}")
        }
    }

    private fun shareSelectedPages() {
        val indices = selectedPages.filter { it in pages.indices }.sorted()
        if (indices.isEmpty()) {
            toast("Select one or more documents first using the checkboxes.")
            return
        }
        try {
            val chosen = indices.map { pages[it] }
            val baseName = pageNames.getOrNull(indices.first()) ?: "Scanned_Document"
            val name = if (indices.size == 1) baseName else baseName + "_Combined_" + indices.size + "_Pages"
            val uri = savePdfToDownloads(chosen, name)
            lastPdfUri = uri
            toast(indices.size.toString() + " selected page(s) ready to send")
            shareUri(uri, "Send selected documents via WhatsApp or another app")
        } catch (e: Exception) {
            toast("Unable to prepare selected documents: " + (e.localizedMessage ?: "please try again"))
        }
    }

    private fun sharePageAsPdf(index: Int, currentPreview: Bitmap? = null) {
        if (index !in pages.indices) return
        try {
            val name = pageNames.getOrElse(index) { "Scanned_Document_${index + 1}" }
            val selectedPage = currentPreview?.takeUnless { it.isRecycled } ?: pages[index]
            val uri = savePdfToDownloads(listOf(selectedPage), name)
            lastPdfUri = uri
            toast("Document PDF ready: $name.pdf")
            shareUri(uri, "Send $name via WhatsApp or another app")
        } catch (e: Exception) {
            toast("Unable to prepare document: ${e.localizedMessage ?: "please try again"}")
        }
    }

    private fun shareUri(uri: Uri, chooserTitle: String) {
        try {
            val share = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(share, chooserTitle))
        } catch (e: Exception) {
            toast("Unable to share PDF: ${e.localizedMessage ?: "unknown error"}")
        }
    }
    private fun label(value: String, size: Float, color: Int, bold: Boolean): TextView =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) typeface = android.graphics.Typeface.DEFAULT_BOLD
        }

    private fun rounded(color: Int, strokeWidth: Int, strokeColor: Int, left: Int, top: Int, radius: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radius).toFloat()
            if (strokeWidth > 0) setStroke(dp(strokeWidth), strokeColor)
        }

    private fun matchWrap(top: Int = 0) = LinearLayout.LayoutParams(-1, -2).apply {
        if (top > 0) topMargin = top
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}
