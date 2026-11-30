<div align="center">
  <h1>Voxa</h1>
  <p>Android app that turns recordings into text — Persian, English and German — on the phone, without internet, or online with Groq or Gemini.</p>

  [Download the APK](https://github.com/samaliyan/Voxa/releases/latest/download/Voxa.apk) · [Releases](https://github.com/samaliyan/Voxa/releases)
</div>

## فارسی

Voxa فایل‌هایی را که با ضبط صدای گوشی (یا هر برنامهٔ دیگری) گرفته‌اید به متن تبدیل می‌کند.

- **آفلاین:** مدل Whisper روی خود گوشی اجرا می‌شود؛ بدون اینترنت، و صدا هیچ‌جا فرستاده نمی‌شود.
- **آنلاین:** با کلید رایگان Groq (مدل Whisper large-v3)؛ خیلی سریع.
- **کلاس‌های دو زبانه:** با کلید رایگان Gemini گوگل؛ کلمه‌های آلمانی یا انگلیسی وسط جملهٔ فارسی به همان زبان نوشته می‌شوند.
- فارسی، انگلیسی، آلمانی یا تشخیص خودکار زبان؛ فایل‌های چند ثانیه‌ای تا چند ساعته.
- از برنامهٔ ضبط صدا روی **اشتراک‌گذاری** بزنید و Voxa را انتخاب کنید، یا فایل را از داخل برنامه انتخاب کنید (چند فایل با هم هم می‌شود).
- کار در پس‌زمینه ادامه دارد، حتی با صفحهٔ خاموش؛ وقتی متن آماده شد اعلان می‌آید.
- متن به‌صورت پاراگراف با زمان هر بخش؛ پخش صدا هم‌زمان با متن (با ضربه روی زمان هر پاراگراف به همان‌جا می‌رود)، سرعت پخش، جستجو در متن.
- کپی، اشتراک‌گذاری، ذخیره به‌صورت TXT یا زیرنویس SRT/VTT، ویرایش متن.
- اگر تبدیل نیمه‌کاره بماند (بستن برنامه، قطع اینترنت) از همان‌جا ادامه پیدا می‌کند.

### نصب

1. [Voxa.apk](https://github.com/samaliyan/Voxa/releases/latest/download/Voxa.apk) را روی گوشی دانلود و نصب کنید (اجازهٔ نصب از این منبع را بدهید).
2. برای حالت آفلاین: **مدل‌های آفلاین › دقیق و سریع (Large v3 Turbo)** را یک بار دانلود کنید (حدود ۸۷۰ مگابایت).
   اگر دانلود از huggingface.co ممکن نیست، منبع را روی hf-mirror.com بگذارید، یا فایل مدل را با کامپیوتر بگیرید و با «وارد کردن فایل مدل» اضافه کنید.
3. برای حالت آنلاین: در [console.groq.com/keys](https://console.groq.com/keys) یک کلید رایگان بسازید و در **تنظیمات › کلید API** وارد کنید.

نسخه‌های بعدی از داخل برنامه نصب می‌شوند (تنظیمات › بررسی به‌روزرسانی).

### کدام مدل؟

| مدل | حجم | مناسب برای |
|---|---|---|
| Large v3 Turbo (پیشنهادی، Q8) | ~۸۷۰ MB | بهترین انتخاب برای هر سه زبان؛ دقیق و سریع |
| Small (Q8) | ~۲۶۰ MB | گوشی‌های ضعیف؛ خیلی سریع، دقت کمتر برای فارسی |
| Large v3 Turbo · کم‌حجم (Q5) | ~۵۷۰ MB | همان دقت با حجم کمتر، ولی روی گوشی حدود ۳ برابر کندتر |
| Large v3 | ~۱٫۱ GB | بیشترین دقت فارسی؛ چندین برابر کندتر |

چرا Q8 سریع‌تر از Q5 است با اینکه حجمش بیشتر است؟ پردازندهٔ گوشی برای اعداد ۸ بیتی دستورهای سریع دارد؛
مدل Q5 باید پیش از هر محاسبه باز شود. روی پردازندهٔ ARM اندازه گرفتیم: هر ۳۰ ثانیه صدا با Q8 حدود ۸ ثانیه و با Q5 حدود ۲۵ ثانیه (۴ هسته).

برای فایل‌های طولانی (مثلاً کلاس یک‌ساعته) حالت آنلاین Groq چند ده برابر سریع‌تر است: یک ساعت صدا در حدود یک تا دو دقیقه.

سرعت به گوشی بستگی دارد؛ برنامه سرعت گوشی شما را اندازه می‌گیرد و از بار دوم زمان تقریبی را نشان می‌دهد.
حالت «دقیق» در تنظیمات (beam search) کمی دقیق‌تر و حدود دو برابر کندتر است.

## English

- **Offline**: [whisper.cpp](https://github.com/ggml-org/whisper.cpp) on the phone's CPU. The native build contains one CPU
  backend per ARM instruction-set level; the fastest one the phone supports is loaded at run time.
- **Online**: Whisper large-v3 on [Groq](https://console.groq.com) (free API key).
- **Mixed-language classes**: Google Gemini ([free API key](https://aistudio.google.com/apikey)) writes every word in the language it was spoken in.
- Speech is found with the Silero VAD model (bundled); silences are skipped, which is faster and avoids text that
  Whisper invents on silence. Remaining speech is processed in windows; the transcript is saved after each window,
  so an interrupted job continues where it stopped.
- Recordings are decoded with the phone's own codecs (m4a, mp3, amr, ogg/opus, wav, flac, 3gp, video sound) and
  resampled to 16 kHz with a band-limited resampler.
- Output is cleaned (Persian letters and punctuation, repeated lines, invented subtitle credits) and grouped into
  paragraphs with times. Export: TXT, SRT, VTT.

### Build

GitHub Actions builds, tests and publishes every push to `main` (`.github/workflows/build.yml`):

- `scripts/fetch_native.sh` – whisper.cpp source (pinned) and the VAD model
- `tests/run_core.sh` – unit tests of the plain-Java parts (resampler, VAD, windows, text cleaning, formats)
- `tests/run_native.sh` – builds whisper.cpp and the JNI bridge for the desktop and transcribes a sample recording
- `gradle lintRelease assembleRelease`, then `tests/check_apk_libs.sh` checks the native libraries in the APK
- the emulator test (`.github/workflows/ui-test.yml`, run by hand or by pushing to `ui-test`) shares a recording
  into the app, transcribes it offline and takes screenshots of every screen in light and dark mode

Licences: whisper.cpp (MIT), Whisper models (MIT), Silero VAD (MIT), Vazirmatn font (OFL).
