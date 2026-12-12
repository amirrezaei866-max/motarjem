ساختن یک برنامه ترجمه از فارسی به انگلیسی 
# مترجم فارسی–انگلیسی اندروید

اپلیکیشن بومی Kotlin برای Android (بدون WebView): ورود/جای‌گذاری متن، OCR تصویر گالری یا دوربین دستگاه (با Android TakePicture و FileProvider)، ویرایش متن تشخیص‌داده‌شده و ترجمهٔ دوطرفه. جهت نمایش فارسی راست‌به‌چپ است.

## ساخت و گرفتن APK با GitHub Actions
1. فایل ZIP را باز کنید و محتویات پوشهٔ `AndroidTranslator` را در ریشهٔ یک مخزن خالی GitHub قرار دهید.
2. از ترمینال در همان پوشه اجرا کنید:

```bash
git init -b main
git add .
git commit -m "Add native Android translator"
git remote add origin https://github.com/USERNAME/REPOSITORY.git
git push -u origin main
```

هر push و اجرای دستی (`Actions → Android debug APK → Run workflow`) پروژه را با JDK 17، Gradle 8.9 و Android SDK 35 می‌سازد. فایل `app-debug.apk` را از بخش Artifacts همان اجرای موفق دانلود کنید و روی دستگاه نصب کنید (برای نصب خارج از فروشگاه ممکن است اجازهٔ نصب از منبع ناشناس لازم باشد). این مخزن Gradle wrapper جعلی/آفلاین ندارد؛ برای ساخت محلی، Android Studio یا Gradle 8.9 و Android SDK 35 لازم است.

## ترجمه و حریم خصوصی
OCR با Tesseract روی خود دستگاه انجام می‌شود؛ تصویر بارگذاری/ارسال نمی‌شود. ترجمه با HTTPS به سرویس عمومی MyMemory فرستاده می‌شود؛ بنابراین متن ورودی برای ترجمه به سرویس بیرونی ارسال خواهد شد. کلید API در برنامه نیست و سرویس ممکن است سهمیه/محدودیت داشته باشد. درخواست‌ها timeout دارند و متن به قطعه‌های کوچک UTF-8 تقسیم می‌شود. ترجمهٔ ماشینی را بازبینی کنید.

## جزئیات
- دوربین از دوربین سیستم Android با قرارداد TakePicture استفاده می‌کند؛ برای این مسیر نیازی به وابستگی CameraX نیست. OCR با Tesseract انجام می‌شود و درخواست ترجمه با HttpURLConnection/JSON داخلی Android پیاده‌سازی شده است.
- وابستگی‌های Gradle شامل AndroidX Core/Activity، ExifInterface و Tesseract4Android است؛ مجوز اینترنت در Manifest برای API ترجمه تعریف شده است.
- شناسهٔ برنامه: `com.faen.translator`؛ حداقل Android 7.0 (API 24)، هدف/کامپایل API 35.
- OCR فارسی و انگلیسی بر پایهٔ `tesseract4android 4.8.0` از JitPack است. مدل‌های `fas` و `eng` در `app/src/main/assets/tessdata` همراه برنامه‌اند و نخستین‌بار به‌صورت اتمی در فضای خصوصی برنامه کپی می‌شوند.
- کتابخانه‌های OCR و مدل‌های Tesseract تحت مجوزهای متن‌باز خود هستند؛ جزئیات کتابخانه در مخزن `adaptech-cz/Tesseract4Android` و مجوز مدل‌ها در انتشارهای `tesseract-ocr/tessdata` بررسی شود. کد اپ از AndroidX استفاده می‌کند.
