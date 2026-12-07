package com.frscan.app.engine

data class ReleaseHistoryEntry(
    val version: String,
    val date: String,
    val summaryEn: String,
    val summaryAr: String,
    val addedEn: List<String> = emptyList(),
    val addedAr: List<String> = emptyList(),
    val improvedEn: List<String> = emptyList(),
    val improvedAr: List<String> = emptyList(),
    val fixedEn: List<String> = emptyList(),
    val fixedAr: List<String> = emptyList()
) {
    fun summary(isArabic: Boolean): String = if (isArabic) summaryAr else summaryEn
    fun added(isArabic: Boolean): List<String> = if (isArabic) addedAr else addedEn
    fun improved(isArabic: Boolean): List<String> = if (isArabic) improvedAr else improvedEn
    fun fixed(isArabic: Boolean): List<String> = if (isArabic) fixedAr else fixedEn
}

/**
 * Offline-first bundled changelog of all Frscan releases (newest first).
 * Works completely offline with zero network calls.
 */
object ReleaseHistory {

    val entries: List<ReleaseHistoryEntry> = listOf(
        ReleaseHistoryEntry(
            version = "1.5.0",
            date = "2026-12-07",
            summaryEn = "Automatically fixes upside-down Arabic and English pages, adds one-tap Undo and Flip All, and makes saving, sharing, and importing smoother and safer.",
            summaryAr = "تصحيح تلقائي للصفحات المقلوبة في المستندات العربية والإنجليزية، مع زر تراجع فوري وقلب كل الصفحات بضغطة واحدة، وتحسينات تجعل الحفظ والمشاركة والاستيراد أكثر سلاسة وأماناً.",
            addedEn = listOf(
                "Automatically detects and flips upside-down Arabic and English pages right on your phone, completely offline",
                "One-tap Undo right after an automatic flip, plus a Flip all 180° button in the page editor",
                "New setting to turn automatic page-flip fixing on or off anytime",
                "App icon that matches your phone wallpaper colors on Android 13 and newer",
                "Open-source licenses page in Settings"
            ),
            addedAr = listOf(
                "اكتشاف وقلب الصفحات المقلوبة تلقائياً في المستندات العربية والإنجليزية على جهازك بدون إنترنت",
                "زر تراجع فوري بعد التصحيح التلقائي، وخيار قلب كل الصفحات 180° بضغطة واحدة داخل المحرر",
                "خيار في الإعدادات لتشغيل أو إيقاف التصحيح التلقائي لاتجاه الصفحات في أي وقت",
                "أيقونة تطبيق تتناسق مع ألوان خلفية جهازك على أندرويد 13 والأحدث",
                "صفحة تراخيص المصادر المفتوحة داخل الإعدادات"
            ),
            improvedEn = listOf(
                "Clear, helpful messages whenever importing, editing, or exporting runs into a problem",
                "Open PDF files straight from your phone's Files app using Open with",
                "Update notices wait until you return to the home screen so they never interrupt your work",
                "Rotating your phone or switching dark mode no longer cancels or loses long imports"
            ),
            improvedAr = listOf(
                "رسائل واضحة ومفهومة عند حدوث أي مشكلة أثناء الاستيراد أو التعديل أو التصدير",
                "فتح ملفات PDF مباشرة من مدير الملفات عبر خيار الفتح باستخدام",
                "إشعار التحديث ينتظر عودتك للشاشة الرئيسية حتى لا يقاطعك أثناء تصفح مستند",
                "تدوير الشاشة أو تغيير المظهر لم يعد يقطع أو يضيع عمليات الاستيراد الطويلة"
            ),
            fixedEn = listOf(
                "Locked (password-protected) PDFs now tell you clearly that a password is required",
                "Safer saving during crop, hide, and book split so pages never get damaged if interrupted",
                "Files shared to Frscan while locked are no longer lost if you rotate your phone",
                "App lock turns itself off with a clear notice if you remove your phone's screen lock",
                "Fixed a rare crash when closing crop, hide, or book-split previews, and kept scans out of cloud backups for privacy"
            ),
            fixedAr = listOf(
                "ملفات PDF المحمية بكلمة سر توضح لك الآن أنها مقفلة بكلمة مرور بدلاً من رسالة خطأ عامة",
                "حفظ أكثر أماناً أثناء القص والإخفاء وتقسيم الكتاب لضمان عدم تلف أي صفحة عند الانقطاع",
                "الملفات المشتركة إلى التطبيق وهو مقفل لم تعد تضيع عند تدوير الشاشة",
                "قفل التطبيق يتوقف تلقائياً مع تنبيه واضح إذا أزلت قفل الشاشة من إعدادات الهاتف",
                "إصلاح توقف نادر عند إغلاق معاينة القص أو الإخفاء أو التقسيم، ومنع نسخ مستنداتك تلقائياً إلى السحابة حفاظاً على خصوصيتك"
            )
        ),
        ReleaseHistoryEntry(
            version = "1.4.0",
            date = "2026-12-07",
            summaryEn = "In-app release history, batch filter application, full folder management, crop magnifier loupe, and Material 3 polish.",
            summaryAr = "سجل التحديثات داخل التطبيق، تطبيق الفلتر على كل الصفحات، إدارة المجلدات الكاملة، عدسة القص المكبرة، وتحسينات Material 3.",
            addedEn = listOf(
                "In-app Release History screen in Settings showing every patch offline in Arabic and English",
                "Apply-to-all action in the document filter bar to style every page in one tap",
                "Full folder management: long-press any folder chip to rename or delete it safely",
                "Live circular magnifier loupe and Full Page reset button in Manual Crop",
                "Gallery picker shortcut right inside ID Card mode alongside Camera capture",
                "Numbered merge order badges and cross-folder document merging"
            ),
            addedAr = listOf(
                "شاشة سجل التحديثات داخل الإعدادات لعرض تاريخ كل الإصدارات بدون إنترنت بالعربية والإنجليزية",
                "خيار تطبيق الفلتر على كل الصفحات بضغطة واحدة داخل عارض المستند",
                "إدارة كاملة للمجلدات: اضغط مطولاً على أي مجلد لإعادة تسميته أو حذفه بأمان",
                "عدسة مكبرة دائرية أثناء سحب زوايا القص اليدوي وزر تحديد الصفحة كاملة",
                "زر اختيار الصور من المعرض مباشرة داخل وضع البطاقة الشخصية بجانب الكاميرا",
                "شارات ترقيم ترتيب الدمج وإمكانية الدمج بين المستندات من مجلدات مختلفة"
            ),
            improvedEn = listOf(
                "Explicit Material 3 surface tokens removing default tinted dialogs and bottom sheets",
                "Auto-focus for search and rename inputs plus TalkBack and touch-target accessibility polish"
            ),
            improvedAr = listOf(
                "تخصيص ألوان أسطح Material 3 لإزالة الصبغة الافتراضية من النوافذ والقوائم",
                "التركيز التلقائي لحقل البحث وإعادة التسمية وتحسين إمكانية الوصول لقارئ الشاشة"
            )
        ),
        ReleaseHistoryEntry(
            version = "1.3.0",
            date = "2026-12-07",
            summaryEn = "Streaming O(1)-memory PDF export, full Arabic PDF titles, shadow-removing B&W crisp filter, Convex Hull edge detection, and Room v2 indexing.",
            summaryAr = "محرك PDF متدفق بذاكرة ثابتة، دعم العناوين العربية في ملفات PDF، إزالة الظلال في فلتر أبيض وأسود حاد، كاشف حواف Convex Hull، وترقية قاعدة البيانات.",
            addedEn = listOf(
                "UTF-16BE PDF title encoding so Arabic document names appear properly in PDF viewers",
                "JPEG SOF0/SOF2 and Adobe APP14 inspection for accurate DeviceGray, DeviceRGB, and DeviceCMYK output",
                "Illumination-aware shadow normalization for B&W Crisp scans"
            ),
            addedAr = listOf(
                "ترميز عناوين ملفات PDF بصيغة UTF-16BE لظهور الأسماء العربية بشكل سليم في كل القارئات",
                "فحص ترويسات JPEG لضبط مساحة الألوان بدقة داخل ملف الـ PDF",
                "إزالة الظلال والإضاءة غير المتساوية تلقائياً في فلتر أبيض وأسود حاد"
            ),
            improvedEn = listOf(
                "Page-by-page streaming PDF export (O(1) RAM) and 3-5x faster single-decode target-KB compression",
                "Resolution-proportional diagonal watermarks with a subtle halo for dark IDs",
                "Convex Hull 4-corner detection with median border sampling and Room v2 composite indexing"
            ),
            improvedAr = listOf(
                "تصدير PDF متدفق صفحة بصفحة بذاكرة منخفضة وضغط أسرع 3 إلى 5 مرات",
                "تحجيم نسبي للعلامة المائية على الصفحات عالية الدقة مع هالة خفيفة للوضوح على البطاقات الداكنة",
                "كشف حواف رباعي الأضلاع عبر Convex Hull وترقية قاعدة البيانات بفهرس مركب وإدراج كاش Coil"
            )
        ),
        ReleaseHistoryEntry(
            version = "1.2.3",
            date = "2026-12-07",
            summaryEn = "Atomic file writes, peak-RAM OOM protection, non-seekable PDF import fallback, ID card aspect-ratio preservation, and export UX fixes.",
            summaryAr = "الكتابة الذرية ومنع تلف الملفات، حماية الذاكرة من الـ OOM، دعم استيراد PDF من Gmail وTelegram، حفظ أبعاد البطاقة، وتحسين شاشة التصدير.",
            improvedEn = listOf(
                "Atomic temp-file writes, automatic document rollback on errors, and orphan folder cleanup",
                "Single-pass rotation + color filtering (-33% peak RAM) and tighter high-megapixel sampling",
                "Seekable temp-file fallback for PDFs shared from Gmail, Telegram, and Drive",
                "Fit-center ID card proportions, Arabic plural rules, and serialized page edits"
            ),
            improvedAr = listOf(
                "كتابة ذرية عبر ملفات مؤقتة واسترجاع تلقائي عند الأخطاء وتنظيف المجلدات اليتيمة",
                "دمج الدوران والفلتر في تمريرة واحدة لتقليل استهلاك الرام وحماية الصور عالية الدقة",
                "دعم استيراد ملفات PDF من Gmail وTelegram وDrive مع تنبيه عند تجاوز حد 50 صفحة",
                "الحفاظ على أبعاد البطاقة الشخصية، قواعد الجمع العربية الصحيحة، وتنظيم تعديلات الصفحة"
            ),
            fixedEn = listOf(
                "Fixed ExportSheet spinner placement, hidden save confirmations, and MediaStore pending leaks",
                "Fixed PerspectiveCropEngine flipped quads, EXIF TRANSPOSE/TRANSVERSE matrices, and SQLite LIKE escaping",
                "Fixed SemVer numeric pre-release ordering and ReleaseNotesParser edge cases"
            ),
            fixedAr = listOf(
                "إصلاح مؤشر التحميل ورسالة الحفظ في شاشة التصدير ومنع تسريب سجلات MediaStore",
                "إصلاح الزوايا المقلوبة في القص المنظوري ومصفوفتي EXIF وعلامات البحث في SQLite",
                "إصلاح مقارنة الإصدارات التجريبية وتحليل ملاحظات التحديث"
            )
        ),
        ReleaseHistoryEntry(
            version = "1.2.2",
            date = "2026-12-07",
            summaryEn = "Critical biometric App Lock hardening, pixel-accurate editor coordinates, zoom gesture fixes, and verified APK updates.",
            summaryAr = "تأمين قفل البصمة، ضبط إحداثيات القص والطمس وتقسيم الكتاب، إصلاح إيماءات التكبير، وتأمين التحقق من التحديثات.",
            improvedEn = listOf(
                "Asynchronous off-main-thread preview decoding with automatic bitmap recycling in editor dialogs",
                "Saveable camera, ID card, and crop session state across rotations and low-memory recreations",
                "Runtime storage permission request for Save to Downloads on Android 7 to 9"
            ),
            improvedAr = listOf(
                "فك صور المعاينة في الخلفية مع تحرير الذاكرة تلقائياً في شاشات التعديل",
                "حفظ حالة الكاميرا والبطاقة والقص عند تدوير الشاشة أو إعادة إنشاء التطبيق",
                "طلب صلاحية التخزين على Android 7 إلى 9 وتحديث تسمية زر الاستيراد بالعربية"
            ),
            fixedEn = listOf(
                "Fixed Biometric Lock cold-start and rotation bypasses, preserved scans via overlay, and enabled FLAG_SECURE",
                "Fixed Redact, Manual Crop, and Book Split coordinate letterboxing and inverted Arabic Book Split badges",
                "Fixed double-tap zoom out, bounded panning, stuck pager swiping, and HTTPS/SHA-256 APK update checks"
            ),
            fixedAr = listOf(
                "إصلاح تخطي قفل البصمة عند التشغيل أو التدوير وحفظ المسحات عبر Overlay وتفعيل FLAG_SECURE",
                "إصلاح ترحيل الإحداثيات في الطمس والقص وتقسيم الكتاب وتصحيح عكس أرقام الصفحات في العربي",
                "إصلاح التصغير بالضغط المزدوج وتقييد السحب والتحقق من HTTPS وحجم وSHA-256 للتحديثات"
            )
        ),
        ReleaseHistoryEntry(
            version = "1.2.1",
            date = "2026-12-06",
            summaryEn = "Lossless original PDF export, single-page export toggle, and 300-DPI lossless PDF import pass-through.",
            summaryAr = "تصدير PDF بجودة أصلية بدون إعادة ضغط، تصدير صفحة واحدة، واستيراد PDF بدقة 300 DPI.",
            addedEn = listOf(
                "Single-page export toggle inside Export Sheet and quick JPG page export"
            ),
            addedAr = listOf(
                "خيار تصدير الصفحة الحالية فقط داخل شاشة التصدير وتصدير سريع كصورة JPG"
            ),
            improvedEn = listOf(
                "Verbatim JPEG pass-through for Original PDF exports and 300-DPI PDF import rendering",
                "Hardened Share Target handling for Android 13+ clipData and multi-image shares"
            ),
            improvedAr = listOf(
                "تضمين مباشر للـ JPEG في وضع الجودة الأصلية واستيراد PDF بدقة 300 DPI",
                "تحسين استقبال الملفات المشتركة من التطبيقات الأخرى على Android 13+"
            )
        ),
        ReleaseHistoryEntry(
            version = "1.2.0",
            date = "2026-12-05",
            summaryEn = "System Share Target, permanent Redact/Blur, Book Spread Split, and Selective Page Export/Extract.",
            summaryAr = "الاستقبال المباشر من المشاركة، الطمس والتمويه الدائم، تقسيم صفحات الكتاب، وتصدير أو فصل صفحات محددة.",
            addedEn = listOf(
                "System Share Target for images and PDFs from WhatsApp, Telegram, and Gallery",
                "Permanent Redact tool with solid Blackout and Pixelate mosaic styles",
                "Book Spread Split with Arabic RTL and English LTR page ordering",
                "Selective multi-page export and extract-to-new-document workflow"
            ),
            addedAr = listOf(
                "استقبال الصور وملفات PDF مباشرة من قائمة المشاركة في واتساب وتيليجرام والمعرض",
                "أداة إخفاء دائمة بالتعتيم الأسود أو التمويه للبيانات الحساسة",
                "تقسيم صفحتي الكتاب بترتيب عربي من اليمين أو إنجليزي من اليسار",
                "تحديد صفحات معينة للتصدير أو فصلها في مستند مستقل"
            )
        ),
        ReleaseHistoryEntry(
            version = "1.1.0",
            date = "2026-12-04",
            summaryEn = "Full-screen in-app GitHub Release updater with structured release notes and direct APK installation.",
            summaryAr = "نظام تحديث مدمج بشاشة كاملة من GitHub Releases مع عرض منظم لما الجديد وتثبيت مباشر.",
            addedEn = listOf(
                "Optional GitHub Release update checker with full-screen Release Notes page and direct APK installer"
            ),
            addedAr = listOf(
                "فاحص تحديثات اختياري من GitHub Releases مع شاشة ما الجديد والتثبيت المباشر"
            )
        ),
        ReleaseHistoryEntry(
            version = "1.0.0",
            date = "2026-12-03",
            summaryEn = "Initial release of Frscan: lightweight, offline-first bilingual document scanner for Android.",
            summaryAr = "الإصدار الأول من Frscan: ماسح مستندات خفيف يعمل بدون إنترنت باللغتين العربية والإنجليزية.",
            addedEn = listOf(
                "ML Kit smart scanner and portrait-locked Direct Camera with 4-corner perspective crop",
                "ID Card A4 composer, target-size PDF compression, diagonal watermarks, PDF import, merge, folders, and biometric App Lock"
            ),
            addedAr = listOf(
                "الماسح الذكي والكاميرا المباشرة بقفل الاتجاه والقص المنظوري بأربع زوايا",
                "دمج البطاقة الشخصية في A4، ضغط PDF بحجم محدد، العلامة المائية، استيراد PDF، الدمج، المجلدات، وقفل البصمة"
            )
        )
    )
}
