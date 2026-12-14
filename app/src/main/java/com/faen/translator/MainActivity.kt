
---------------------------------------------------------------------------------
package com.faen.translator

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.googlecode.tesseract.android.TessBaseAPI
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import kotlin.math.max

class MainActivity : ComponentActivity() {
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var source: EditText
    private lateinit var result: EditText
    private lateinit var status: TextView
    private lateinit var direction: Button
    private lateinit var runButton: Button
    private var faToEn = true
    private var busy = false
    private var cameraUri: Uri? = null

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { recognize(it) }
    }

    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { loadTextFile(it) }
    }

    private val takePicture = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) cameraUri?.let { recognize(it) }
        else showStatus("عکسی ثبت نشد.")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        makeUi()
    }

    private fun button(label: String, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            setOnClickListener { if (!busy) action() }
        }

    private fun makeUi() {
        val pad = (16 * resources.displayMetrics.density).toInt()
        val scroll = ScrollView(this)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        scroll.addView(box)
        setContentView(scroll)

        box.addView(TextView(this).apply {
            text = "مترجم فارسی و انگلیسی"
            textSize = 24f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, pad)
        })

        direction = button("فارسی ← انگلیسی") {
            faToEn = !faToEn
            updateDirection()
        }
        box.addView(direction)

        box.addView(TextView(this).apply {
            text = "متن ورودی (قابل ویرایش)"
            textSize = 16f
        })

        source = EditText(this).apply {
            minLines = 5
            gravity = Gravity.TOP or Gravity.START
            hint = "متن را تایپ یا جای‌گذاری کنید"
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
        }
        box.addView(source, LinearLayout.LayoutParams(-1, dp(150)))

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(button("انتخاب عکس") { pickImage.launch("image/*") }, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(button("عکس‌برداری") { launchCamera() }, LinearLayout.LayoutParams(0, -2, 1f))
        box.addView(row)

        box.addView(button("بارگذاری فایل متنی") {
            pickFile.launch(arrayOf("text/plain", "text/*"))
        })

        runButton = button("ترجمه") { translate() }
        box.addView(runButton)

        box.addView(TextView(this).apply {
            text = "ترجمه (قابل ویرایش)"
            textSize = 16f
        })

        result = EditText(this).apply {
            minLines = 5
            gravity = Gravity.TOP or Gravity.START
            hint = "نتیجهٔ ترجمه"
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
        }
        box.addView(result, LinearLayout.LayoutParams(-1, dp(150)))

        box.addView(button("کپی ترجمه") { copyText(result.text.toString()) })

        status = TextView(this).apply {
            text = "OCR روی دستگاه انجام می‌شود. ترجمه از سرویس MyMemory استفاده می‌کند."
            textSize = 14f
            setPadding(0, pad, 0, pad)
        }
        box.addView(status)
        updateDirection()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun updateDirection() {
        direction.text = if (faToEn) "فارسی → انگلیسی" else "انگلیسی → فارسی"
    }

    private fun launchCamera() {
        try {
            val dir = File(cacheDir, "camera").apply { mkdirs() }
            val f = File.createTempFile("photo_", ".jpg", dir)
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
            cameraUri = uri
            takePicture.launch(uri)
        } catch (e: Exception) {
            showStatus("باز کردن دوربین ناموفق بود: ${e.localizedMessage ?: "خطای نامشخص"}")
        }
    }

    private fun loadTextFile(uri: Uri) {
        setBusy(true)
        showStatus("در حال خواندن فایل...")
        worker.execute {
            try {
                val text = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    ?: throw IllegalStateException("خواندن فایل ناموفق بود")
                if (text.toByteArray(StandardCharsets.UTF_8).size > 12000) {
                    throw IllegalArgumentException("فایل بیش از حد طولانی است؛ حداکثر ۱۲۰۰۰ بایت مجاز است.")
                }
                runOnUiThread {
                    source.setText(text)
                    showStatus("فایل بارگذاری شد. برای ترجمه دکمه ترجمه را بزنید.")
                }
            } catch (e: Exception) {
                runOnUiThread { showStatus("خطا در خواندن فایل: ${e.localizedMessage ?: "خطای نامشخص"}") }
            } finally {
                runOnUiThread { setBusy(false) }
            }
        }
    }

    private fun openAsset(lang: String) = try {
        assets.open("tessdata/$lang.traineddata")
    } catch (_: Exception) {
        assets.open("tessdata/$lang.trainddata")
    }

    private fun recognize(uri: Uri) {
        setBusy(true)
        showStatus("در حال تشخیص متن روی دستگاه…")
        val from = if (faToEn) "fa" else "en"
        val to = if (faToEn) "en" else "fa"

        worker.execute {
            try {
                val bmp = decodeOriented(uri)
                try {
                    val data = File(filesDir, "tesseract")
                    val td = File(data, "tessdata")
                    td.mkdirs()

                    for (lang in listOf("eng", "fas")) {
                        val out = File(td, "$lang.traineddata")
                        val expected = openAsset(lang).use { it.available().toLong() }
                        if (!out.exists() || out.length() != expected) {
                            openAsset(lang).use { input ->
                                val tmp = File(td, "$lang.tmp")
                                tmp.outputStream().use { input.copyTo(it) }
                                if (out.exists()) out.delete()
                                if (!tmp.renameTo(out)) throw IllegalStateException("کپی مدل OCR ناموفق بود")
                            }
                        }
                    }

                    val api = TessBaseAPI()
                    try {
                        val candidates = listOf(if (faToEn) "fas+eng" else "eng+fas", "fas", "eng")
                        var inited = false
                        for (c in candidates) {
                            if (api.init(data.absolutePath, c)) { inited = true; break }
                        }
                        if (!inited) throw IllegalStateException("راه‌اندازی OCR ناموفق بود")

                        api.setVariable("tessedit_pageseg_mode", "6")
                        api.setImage(bmp)
                        val text = api.getUTF8Text()?.trim().orEmpty()

                        var translationError: String? = null
                        var translated = ""
                        if (text.isNotEmpty()) {
                            try { translated = translateChunks(text, from, to) }
                            catch (e: Exception) { translationError = e.localizedMessage ?: "خطای ترجمه" }
                        }
                        val err = translationError

                        runOnUiThread {
                            if (text.isEmpty()) {
                                showStatus("متنی در تصویر پیدا نشد؛ تصویر واضح‌تری انتخاب کنید.")
                            } else {
                                source.setText(text)
                                if (translated.isNotEmpty()) {
                                    result.setText(translated)
                                    showStatus("تشخیص متن و ترجمه با موفقیت انجام شد.")
                                } else {
                                    showStatus("متن تشخیص داده شد، اما ترجمه انجام نشد: $err")
                                }
                            }
                        }
                    } finally {
                        api.recycle()
                    }
                } finally {
                    bmp.recycle()
                }
            } catch (e: Exception) {
                runOnUiThread { showStatus("خطا در خواندن تصویر: ${e.localizedMessage ?: "فرمت پشتیبانی‌نشده"}") }
            } finally {
                runOnUiThread { setBusy(false) }
            }
        }
    }

    private fun decodeOriented(uri: Uri): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IllegalArgumentException("تصویر معتبر نیست")

        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > 2200) sample *= 2

        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bitmap = contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, opts) }
            ?: throw IllegalArgumentException("خواندن تصویر ناموفق بود")

        val orientation = try {
            contentResolver.openInputStream(uri).use {
                ExifInterface(it!!).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            }
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }

        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (degrees == 0f) return bitmap

        val m = Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true).also {
            if (it !== bitmap) bitmap.recycle()
        }
    }

    private fun translate() {
        val text = source.text.toString().trim()
        if (text.isEmpty()) { showStatus("ابتدا متن را وارد کنید."); return }
        if (text.toByteArray(StandardCharsets.UTF_8).size > 12000) {
            showStatus("متن بیش از حد طولانی است؛ آن را کوتاه‌تر کنید."); return
        }
        setBusy(true)
        showStatus("در حال ترجمه…")
        val from = if (faToEn) "fa" else "en"
        val to = if (faToEn) "en" else "fa"
        worker.execute {
            try {
                val translated = translateChunks(text, from, to)
                runOnUiThread {
                    result.setText(translated)
                    showStatus("ترجمه آماده است. سرویس ممکن است محدودیت استفاده داشته باشد.")
                }
            } catch (e: Exception) {
                runOnUiThread { showStatus("ترجمه انجام نشد: ${e.localizedMessage ?: "ارتباط یا سهمیهٔ سرویس را بررسی کنید"}") }
            } finally {
                runOnUiThread { setBusy(false) }
            }
        }
    }

    private fun translateChunks(text: String, from: String, to: String): String {
        val pieces = mutableListOf<String>()
        var chunk = StringBuilder()
        for (word in text.split(Regex("(?<=\\s)"))) {
            if (chunk.toString().toByteArray(StandardCharsets.UTF_8).size +
                word.toByteArray(StandardCharsets.UTF_8).size > 430 && chunk.isNotEmpty()) {
                pieces.add(chunk.toString())
                chunk = StringBuilder()
            }
            var remaining = word
            while (remaining.toByteArray(StandardCharsets.UTF_8).size > 430) {
                var cut = remaining.length
                while (cut > 0 && remaining.substring(0, cut).toByteArray(StandardCharsets.UTF_8).size > 430) cut--
                if (cut == 0) throw IllegalArgumentException("بخش‌بندی متن ناموفق بود")
                pieces.add(remaining.substring(0, cut))
                remaining = remaining.substring(cut)
            }
            chunk.append(remaining)
        }
        if (chunk.isNotEmpty()) pieces.add(chunk.toString())
        return pieces.joinToString("") { part -> requestTranslation(part, from, to) }
    }

    private fun requestTranslation(text: String, from: String, to: String): String {
        val url = URL("https://api.mymemory.translated.net/get?q=${URLEncoder.encode(text, "UTF-8")}&langpair=$from|$to")
        val c = url.openConnection() as HttpURLConnection
        c.connectTimeout = 12000
        c.readTimeout = 15000
        c.requestMethod = "GET"
        try {
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val body = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (code !in 200..299) throw IllegalStateException("سرویس پاسخ HTTP $code داد")
            val json = JSONObject(body)
            val response = json.optJSONObject("responseData") ?: throw IllegalStateException("پاسخ سرویس نامعتبر است")
            if (json.optInt("responseStatus", 200) != 200) {
                throw IllegalStateException(json.optString("responseDetails", "سرویس ترجمه درخواست را نپذیرفت"))
            }
            return decodeEntities(response.optString("translatedText"))
        } finally {
            c.disconnect()
        }
    }

    private fun decodeEntities(s: String) =
        android.text.Html.fromHtml(s, android.text.Html.FROM_HTML_MODE_LEGACY).toString()

    private fun copyText(s: String) {
        if (s.isBlank()) { showStatus("متنی برای کپی وجود ندارد."); return }
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
            .setPrimaryClip(ClipData.newPlainText("ترجمه", s))
        showStatus("ترجمه کپی شد.")
    }

    private fun setBusy(value: Boolean) {
        busy = value
        runButton.isEnabled = !value
        direction.isEnabled = !value
    }

    private fun showStatus(s: String) { status.text = s }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }
}


--------------------------------------------------
بعد از کامیت هر ۳ فایل:
- صبر کن Build APK سبز شود
- Artifact به نام app-debug را دانلود کن و نصب کن
- مهم: نسخه قبلی برنامه را اول پاک کن (uninstall) تا مدل OCR خراب کش‌شده در گوشی هم پاک شود
--------------------------------------------------
