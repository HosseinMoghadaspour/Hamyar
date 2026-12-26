# انتشار نسخه‌های همیار

این مخزن دو خروجی جدا دارد:

- **Debug artifact**: برای تست داخلی از اجرای Android CI؛ با کلید debug امضا می‌شود و انتشار رسمی نیست.
- **GitHub Release**: فقط APK نسخه‌ی Release، امضاشده با Keystore خصوصی پروژه، به‌همراه فایل SHA-256.

## آماده‌سازی یک‌باره‌ی امضای انتشار

در مخزن GitHub به مسیر **Settings → Secrets and variables → Actions → New repository secret** برو و این secretها را بساز:

| Secret | مقدار |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | محتوای فایل JKS/Keystore به شکل Base64 |
| `ANDROID_KEYSTORE_PASSWORD` | رمز Keystore |
| `ANDROID_KEY_ALIAS` | نام alias کلید |
| `ANDROID_KEY_PASSWORD` | رمز کلید؛ در صورت یکسان بودن با رمز Keystore می‌توان همان مقدار را وارد کرد |

فایل Keystore و فایل حاوی رمزها را در Git commit نکن. از کلید انتشار قبلی و معتبر برنامه استفاده کن؛ ساخت کلید جدید برای یک برنامه‌ی نصب‌شده می‌تواند امکان به‌روزرسانی مستقیم را از بین ببرد. فایل اصلی JKS را در محل امن و خارج از مخزن نگه‌داری و از آن نسخه‌ی پشتیبان تهیه کن.

برای تولید مقدار Base64 روی PowerShell:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("C:\path\to\hamyar-release.jks"))
```

خروجی را مستقیماً به‌عنوان مقدار secret ثبت کن؛ آن را در فایل متنی داخل مخزن ذخیره نکن.

## انتشار نسخه‌ی ۲.۴.۱

ابتدا مطمئن شو commit انتشار روی `main` است و چهار secret بالا ثبت شده‌اند. سپس از یک clone محلی اجرا کن:

```bash
git switch main
git pull --ff-only origin main
git tag -a v2.4.1 -m "Hamyar 2.4.1"
git push origin v2.4.1
```

ارسال tag، ورک‌فلو **Android Release** را اجرا می‌کند. این ورک‌فلو:

1. بررسی می‌کند نام tag با `versionName` در `app/build.gradle` یکی باشد.
2. تست‌های Release، Android Lint و ساخت APK را اجرا می‌کند.
3. APK را فقط با Keystore خصوصی امضا می‌کند و امضا را با `apksigner` بررسی می‌کند.
4. فایل APK و `SHA256SUMS.txt` را به‌عنوان artifact نگه می‌دارد.
5. GitHub Release را ایجاد یا به‌روزرسانی می‌کند و فایل‌ها را در صفحه‌ی Releases قرار می‌دهد.

همچنین می‌توان از **Actions → Android Release → Run workflow** یک tag موجود را وارد و مجدداً منتشر کرد. تگ ورودی باید در مخزن موجود باشد و نسخه‌ی داخل همان تگ را نشان دهد.

## انتشار نسخه‌های بعدی

برای هر انتشار جدید:
- `versionCode` را افزایش بده؛ نباید از نسخه‌ی منتشرشده‌ی قبلی کمتر یا مساوی باشد.
- `versionName` و بخش متناظر در `CHANGELOG.md` را به‌روزرسانی کن.
- تغییرات را روی `main` ادغام کن، سپس tag متناظر `v<versionName>` را بساز و push کن.
- همان Keystore انتشار را برای امضای به‌روزرسانی‌ها استفاده کن.

## محدودیت فعلی انتشار

نسخه‌ی ۲.۴.۱ دارای `minSdk 23` و `targetSdk 28` است. این APK می‌تواند برای نصب و آزمایش خارج از Google Play ساخته شود، اما تا تکمیل مهاجرت سرویس‌های پس‌زمینه، اعلان‌ها و زمان‌بندی‌ها به target API جدید و تست روی دستگاه واقعی، آن را آماده‌ی انتشار در Google Play در نظر نگیر. جزئیات در [راهنمای مهاجرت اندروید](android-modernization.md) است.
