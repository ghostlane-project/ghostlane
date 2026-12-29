# نصب و اولین اتصال

برنامهٔ سیستم خودتان را بگیرید، فهرستتان را اضافه کنید و **اتصال** را بزنید. Ghostlane یک برنامهٔ VPN رایگان و متن‌باز است. ارائه‌دهنده‌تان به شما یک فهرست سرور می‌دهد و برنامه به سرورهای او وصل می‌شود. برنامه سرور، حساب کاربری و چیزی برای خریدن ندارد.

## نصب

<!-- tabs -->
#### Android

اندروید 7 و جدیدتر و Android TV: [Google Play](https://play.google.com/store/apps/details?id=org.proofkit.app) یا فایل [APK](https://github.com/ghostlane-project/ghostlane/releases/latest/download/Ghostlane-universal.apk) (به مرورگر اجازهٔ نصب برنامه بدهید).

اجازه: متن **اتصال VPN چگونه کار می‌کند** را بخوانید، **متوجه شدم** را بزنید و بعد در پنجرهٔ اندروید **OK** را. بعد از اولین اتصال، اندروید 13 و جدیدتر می‌پرسد برنامه اجازهٔ اعلان داشته باشد یا نه.

Android TV: مثل اندروید، بدون پرسش اعلان.

#### iPhone

آیفون و آیپد، iOS 15 و جدیدتر: [App Store](https://apps.apple.com/app/id6795355210).

اجازه: **متوجه شدم** را بزنید و بعد در پنجرهٔ سیستم **Allow** را.

#### Mac

مک، macOS 11 و جدیدتر: [پردازندهٔ Apple](https://github.com/ghostlane-project/ghostlane/releases/latest/download/Ghostlane-mac-arm64.dmg) یا [Intel](https://github.com/ghostlane-project/ghostlane/releases/latest/download/Ghostlane-mac-x64.dmg): فایل را باز کنید و Ghostlane را به Applications بکشید.

اجازه: اول کار، برنامه مثل پراکسی کار می‌کند. برای محافظت از کل مک (macOS 13 و جدیدتر): **تنظیمات**، **حالت اتصال** را باز کنید، **تونل سراسری سیستم** را بزنید و اگر خواسته شد، Ghostlane را در System Settings › General › Login Items روشن کنید. بعد **تونل سراسری سیستم** را انتخاب کنید.

#### Windows

ویندوز: [فایل نصب](https://github.com/ghostlane-project/ghostlane/releases/latest/download/Ghostlane-win-x64.exe).

اجازه: **ادامه** را بزنید. ویندوز دسترسی مدیر می‌خواهد و Ghostlane دوباره باز می‌شود.

#### Linux

لینوکس: [AppImage](https://github.com/ghostlane-project/ghostlane/releases/latest/download/Ghostlane-linux-x64.AppImage): اجازهٔ اجرا بدهید (Properties یا `chmod +x`) و بازش کنید.

اجازه: **ادامه** را بزنید. سیستم گذرواژه‌تان را می‌پرسد.
<!-- /tabs -->

فایل‌های دیگر در [صفحهٔ نسخه‌ها](https://github.com/ghostlane-project/ghostlane/releases) هستند. برای سرور بدون صفحه‌نمایش یا روتر، [خط فرمان](../../../cli.md) و [روترها](../../../routers.md) را ببینید.

## اتصال

در اولین اجرا، برنامه یک خوشامد کوتاه نشان می‌دهد.

1. [سرورهایتان را اضافه کنید](add-servers.md).
2. یک سرور از فهرست انتخاب کنید.
3. **اتصال** را بزنید. بار اول سیستم اجازه می‌خواهد.
4. برای قطع، **قطع اتصال** را بزنید.

## حالت پراکسی چیزهای کمتری را پوشش می‌دهد

حالت **پراکسی** (در ویندوز **استفاده از پراکسی**) فقط برنامه‌هایی را محافظت می‌کند که از پراکسی سیستم استفاده می‌کنند. بقیهٔ برنامه‌ها مثل قبل وصل می‌شوند، تماس‌های داخل مرورگر (WebRTC) هم همین‌طور، و سایت‌ها می‌توانند از این راه نشانی واقعی شما را ببینند. در اندروید، پراکسی فقط یک پراکسی روی گوشی باز می‌کند و خودش ترافیکی را نمی‌گیرد؛ **TUN** را نگه دارید (**حالت اتصال**).
