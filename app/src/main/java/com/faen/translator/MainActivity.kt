package com.faen.translator

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.googlecode.tesseract.android.TessBaseAPI
import org.json.JSONArray
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {

    private val executor = Executors.newFixedThreadPool(4)
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var etInput: EditText
    private lateinit var btnTranslate: Button
    private lateinit var btnGallery: Button
    private lateinit var btnCamera: Button
    private lateinit var btnLoadFile: Button
    private lateinit var btnCopy: Button
    private lateinit var tvResult: TextView
    private lateinit var progressBar: ProgressBar

    private var cameraImageUri: Uri? = null

    private val galleryLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            processImageUri(uri)
        }
    }

    private val cameraLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success: Boolean ->
        if (success) {
            cameraImageUri?.let { uri -> processImageUri(uri) }
        }
    }

    private val fileLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            loadTextFile(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etInput = findViewById(R.id.etInput)
        btnTranslate = findViewById(R.id.btnTranslate)
        btnGallery = findViewById(R.id.btnGallery)
        btnCamera = findViewById(R.id.btnCamera)
        btnLoadFile = findViewById(R.id.btnLoadFile)
        btnCopy = findViewById(R.id.btnCopy)
        tvResult = findViewById(R.id.tvResult)
        progressBar = findViewById(R.id.progressBar)

        btnTranslate.setOnClickListener {
            val text = etInput.text.toString().trim()
            if (text.isNotEmpty()) {
                translateText(text)
            } else {
                Toast.makeText(this, "لطفاً متنی وارد کنید", Toast.LENGTH_SHORT).show()
            }
        }

        btnGallery.setOnClickListener {
            galleryLauncher.launch("image/*")
        }

        btnCamera.setOnClickListener {
            openCamera()
        }

        btnLoadFile.setOnClickListener {
            fileLauncher.launch("text/*")
        }

        btnCopy.setOnClickListener {
            copyResultToClipboard()
        }
    }

    private fun openCamera() {
        try {
            val imagesDir = File(cacheDir, "images")
            if (!imagesDir.exists()) imagesDir.mkdirs()
            val file = File(imagesDir, "captured_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(this, "${packageName}.provider", file)
            cameraImageUri = uri
            cameraLauncher.launch(uri)
        } catch (e: Exception) {
            Toast.makeText(this, "خطا در باز کردن دوربین: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun loadTextFile(uri: Uri) {
        showLoading(true)
        executor.execute {
            try {
                contentResolver.openInputStream(uri)?.use { inputStream ->
                    val reader = BufferedReader(InputStreamReader(inputStream))
                    val stringBuilder = StringBuilder()
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        stringBuilder.append(line).append("\n")
                    }
                    val fullText = stringBuilder.toString().trim()
                    mainHandler.post {
                        etInput.setText(fullText)
                        showLoading(false)
                        Toast.makeText(this, "فایل با موفقیت بارگذاری شد", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                mainHandler.post {
                    showLoading(false)
                    Toast.makeText(this, "خطا در خواندن فایل: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun processImageUri(uri: Uri) {
        showLoading(true)
        executor.execute {
            try {
                val bitmap = decodeOrientedBitmap(uri)
                if (bitmap == null) {
                    mainHandler.post {
                        showLoading(false)
                        Toast.makeText(this, "خطا در خواندن تصویر", Toast.LENGTH_SHORT).show()
                    }
                    return@execute
                }

                val recognizedText = runOcr(bitmap)

                mainHandler.post {
                    if (recognizedText.isNotBlank()) {
                        etInput.setText(recognizedText)
                        translateText(recognizedText)
                    } else {
                        showLoading(false)
                        Toast.makeText(this, "متنی در تصویر شناسایی نشد", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                mainHandler.post {
                    showLoading(false)
                    Toast.makeText(this, "خطا در پردازش تصویر: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun runOcr(bitmap: Bitmap): String {
        prepareTessData()
        val tess = TessBaseAPI()
        val dataPath = filesDir.absolutePath

        val initialized = tess.init(dataPath, "fas+eng") ||
                tess.init(dataPath, "eng") ||
                tess.init(dataPath, "fas")

        if (!initialized) {
            return ""
        }

        tess.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
        tess.setImage(bitmap)
        val text = tess.utF8Text ?: ""
        tess.recycle()
        return text.trim()
    }

    private fun prepareTessData() {
        val tessDir = File(filesDir, "tessdata")
        if (!tessDir.exists()) tessDir.mkdirs()

        copyAssetToFile("tessdata/fas.traineddata", File(tessDir, "fas.traineddata"))
        copyAssetToFile("tessdata/eng.traineddata", File(tessDir, "eng.traineddata"))
    }

    private fun copyAssetToFile(assetPath: String, outFile: File) {
        if (outFile.exists() && outFile.length() > 1024 * 50) return
        try {
            assets.open(assetPath).use { input ->
                FileOutputStream(outFile).use { output ->
                    input.copyTo(output)
                }
            }
        } catch (_: Exception) {}
    }

    private fun decodeOrientedBitmap(uri: Uri): Bitmap? {
        val input = contentResolver.openInputStream(uri) ?: return null
        val bitmap = BitmapFactory.decodeStream(input)
        input.close()

        val exifInput = contentResolver.openInputStream(uri) ?: return bitmap
        val exif = ExifInterface(exifInput)
        val orientation = exif.getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL
        )
        exifInput.close()

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun translateText(text: String) {
        showLoading(true)
        executor.execute {
            try {
                val chunks = chunkText(text, 500)
                val translatedBuilder = StringBuilder()

                for (chunk in chunks) {
                    val translatedChunk = callTranslateApi(chunk)
                    translatedBuilder.append(translatedChunk).append(" ")
                }

                val finalResult = decodeHtmlEntities(translatedBuilder.toString().trim())

                mainHandler.post {
                    showLoading(false)
                    tvResult.text = finalResult
                }
            } catch (e: Exception) {
                mainHandler.post {
                    showLoading(false)
                    Toast.makeText(this, "خطا در ترجمه: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun callTranslateApi(text: String): String {
        val encodedText = URLEncoder.encode(text, "UTF-8")
        val urlStr = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=fa&dt=t&q=$encodedText"
        val url = URL(urlStr)
        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        conn.connectTimeout = 10000
        conn.readTimeout = 10000

        val response = conn.inputStream.bufferedReader().use { it.readText() }
        val jsonArray = JSONArray(response)
        val sentences = jsonArray.getJSONArray(0)

        val result = StringBuilder()
        for (i in 0 until sentences.length()) {
            val part = sentences.getJSONArray(i).getString(0)
            result.append(part)
        }
        return result.toString()
    }

    private fun chunkText(text: String, size: Int): List<String> {
        val list = ArrayList<String>()
        var start = 0
        while (start < text.length) {
            val end = (start + size).coerceAtMost(text.length)
            list.add(text.substring(start, end))
            start = end
        }
        return list
    }

    private fun decodeHtmlEntities(text: String): String {
        return text.replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
    }

    private fun copyResultToClipboard() {
        val text = tvResult.text.toString().trim()
        if (text.isNotEmpty()) {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newPlainText("Translated Text", text)
            clipboard.setPrimaryClip(clip)
            Toast.makeText(this, "ترجمه کپی شد", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "متنی برای کپی وجود ندارد", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showLoading(isLoading: Boolean) {
        mainHandler.post {
            progressBar.visibility = if (isLoading) View.VISIBLE else View.GONE
            btnTranslate.isEnabled = !isLoading
            btnGallery.isEnabled = !isLoading
            btnCamera.isEnabled = !isLoading
            btnLoadFile.isEnabled = !isLoading
        }
    }
}
