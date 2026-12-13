package com.faen.translator

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Executors
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private lateinit var inputEditText: EditText
    private lateinit var outputTextView: TextView
    private lateinit var statusTextView: TextView
    
    private var cameraUri: Uri? = null
    private val executor = Executors.newSingleThreadExecutor()

    private val takePictureLauncher = registerForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        if (success) {
            cameraUri?.let { uri ->
                showStatus("تصویر گرفته شد. در حال پردازش OCR...")
                runOcr(uri)
            } ?: run {
                showStatus("خطا: مسیر تصویر نامعتبر است.")
            }
        } else {
            showStatus("گرفتن عکس لغو شد.")
        }
    }

    private val pickGalleryLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        uri?.let {
            showStatus("تصویر انتخاب شد. در حال پردازش OCR...")
            runOcr(it)
        }
    }

    private val requestPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
        if (isGranted) {
            openCamera()
        } else {
            showStatus("مجوز دوربین صادر نشد.")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        // ایجاد رابط کاربری به‌صورت پویا بدون نیاز به XML جداگانه
        val rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        statusTextView = TextView(this).apply {
            text = "آماده"
            textSize = 14f
            setPadding(0, 0, 0, 16)
        }
        rootLayout.addView(statusTextView)

        inputEditText = EditText(this).apply {
            hint = "متن را وارد کنید یا عکس بگیرید..."
            minLines = 4
            gravity = Gravity.TOP or Gravity.START
        }
        rootLayout.addView(inputEditText)

        val btnLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val btnCamera = createButton("دوربین (OCR)") { checkCameraPermissionAndOpen() }
        val btnGallery = createButton("گالری (OCR)") { pickGalleryLauncher.launch("image/*") }
        val btnTranslate = createButton("ترجمه") {
            val text = inputEditText.text.toString().trim()
            if (text.isNotEmpty()) {
                translateText(text)
            } else {
                showStatus("لطفاً متنی برای ترجمه وارد کنید.")
            }
        }

        btnLayout.addView(btnCamera)
        btnLayout.addView(btnGallery)
        btnLayout.addView(btnTranslate)
        rootLayout.addView(btnLayout)

        outputTextView = TextView(this).apply {
            text = "ترجمه اینجا نمایش داده می‌شود..."
            textSize = 16f
            setPadding(0, 24, 0, 0)
        }

        val scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            addView(outputTextView)
        }
        rootLayout.addView(scrollView)

        setContentView(rootLayout)
        ensureTessData()
    }

    private fun createButton(title: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = title
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
            setOnClickListener { onClick() }
        }
    }

    private fun showStatus(message: String) {
        runOnUiThread {
            statusTextView.text = message
        }
    }

    private fun checkCameraPermissionAndOpen() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            openCamera()
        } else {
            requestPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun openCamera() {
        try {
            val photoFile = File.createTempFile("JPEG_", ".jpg", getExternalFilesDir(Environment.DIRECTORY_PICTURES))
            cameraUri = FileProvider.getUriForFile(this, "$packageName.fileprovider", photoFile)
            cameraUri?.let { takePictureLauncher.launch(it) }
        } catch (e: Exception) {
            showStatus("خطا در ایجاد فایل دوربین: ${e.localizedMessage}")
        }
    }

    private fun ensureTessData() {
        executor.execute {
            try {
                val tessDir = File(filesDir, "tessdata")
                if (!tessDir.exists()) tessDir.mkdirs()

                val languages = arrayOf("eng", "fas")
                for (lang in languages) {
                    val file = File(tessDir, "$lang.traineddata")
                    if (!file.exists()) {
                        assets.open("tessdata/$lang.traineddata").use { input ->
                            FileOutputStream(file).use { output ->
                                input.copyTo(output)
                            }
                        }
                    }
                }
                showStatus("آماده به کار (مدل‌های OCR بارگذاری شدند)")
            } catch (e: Exception) {
                showStatus("خطا در آماده‌سازی مدل‌های OCR: ${e.localizedMessage}")
            }
        }
    }

    private fun runOcr(uri: Uri) {
        executor.execute {
            try {
                val bitmap = contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream)
                } ?: run {
                    showStatus("خطا: خواندن تصویر امکان‌پذیر نیست.")
                    return@execute
                }

                val tess = TessBaseAPI()
                val dataPath = filesDir.absolutePath
                
                // مقداردهی اولیه تەسراکت برای فارسی و انگلیسی
                if (tess.init(dataPath, "fas+eng")) {
                    tess.setImage(bitmap)
                    val resultText = tess.utputText ?: ""
                    tess.end()

                    runOnUiThread {
                        inputEditText.setText(resultText.trim())
                        showStatus("OCR با موفقیت انجام شد.")
                    }
                } else {
                    tess.end()
                    showStatus("خطا در راه‌اندازی موتور OCR.")
                }
            } catch (e: Exception) {
                showStatus("خطا در پردازش تصویر: ${e.localizedMessage}")
            }
        }
    }

    private fun translateText(text: String) {
        showStatus("در حال ترجمه...")
        executor.execute {
            try {
                // تعیین جهت ترجمه (فارسی به انگلیسی یا برعکس)
                val isPersian = text.any { it in '\u0600'..'\u06FF' }
                val langPair = if (isPersian) "fa|en" else "en|fa"
                
                val encodedText = URLEncoder.encode(text, "UTF-8")
                val urlStr = "https://api.mymemory.translated.net/get?q=$encodedText&langpair=$langPair"
                
                val url = URL(urlStr)
                val connection = url.openConnection() as HttpURLConnection
                connection.requestMethod = "GET"
                connection.connectTimeout = 10000
                connection.readTimeout = 10000

                if (connection.responseCode == HttpURLConnection.HTTP_OK) {
                    val responseStr = connection.inputStream.bufferedReader().use { it.readText() }
                    val jsonObject = JSONObject(responseStr)
                    val responseData = jsonObject.getJSONObject("responseData")
                    val translatedText = responseData.getString("translatedText")

                    // پاکسازی کاراکترهای اضافی
                    val cleanedText = translatedText
                        .replace("&quot;", "\"")
                        .replace("&#39;", "'")
                        .replace("&amp;", "&")

                    runOnUiThread {
                        outputTextView.text = cleanedText
                        showStatus("ترجمه با موفقیت انجام شد.")
                    }
                } else {
                    showStatus("خطا در اتصال به سرور ترجمه (کد: ${connection.responseCode})")
                }
            } catch (e: Exception) {
                showStatus("خطا در ترجمه: ${e.localizedMessage}")
            }
        }
    }
}
