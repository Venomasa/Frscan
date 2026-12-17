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
            version = "2.0.0",
            date = "2026-12-17",
            summaryEn = "Offline full-text Arabic and English search, document tags, encrypted AES-256 backups, expanded PDF/PNG/ZIP exports, drag-to-reorder pages, editor zoom and redo, 50% storage savings, and a smaller APK.",
            summaryAr = "بحث نصي أوفلاين داخل الصفحات بالعربية والإنجليزية، ووسوم لتنظيم المستندات، ونسخ احتياطي مشفر بـ AES-256، وخيارات تصدير PDF وPNG وZIP موسعة، وسحب وإفلات لترتيب الصفحات، وتقريب وإعادة في المحررات، وتوفير 50% من المساحة مع حجم تطبيق أصغر.",
            addedEn = listOf(
                "Offline full-text search across indexed pages with forgiving Arabic normalization, jumping straight to the matching page",
                "Color-coded document tags with quick filtering on the home screen and multi-tag assignment per document",
                "Optional AES-256-GCM password encryption for manual backups, plus battery-aware background scheduling for automatic backups",
                "PNG lossless export, ZIP image archive export, Letter / Legal / A5 page sizes, page margins, and 2-pages-per-sheet (2-up) PDF printing",
                "Multi-select on the home screen (long-press to pin, move, merge, or trash multiple documents) and batch rotate, filter, and delete in the page grid",
                "Long-press drag-and-drop page reordering in the document overview grid",
                "Copy detected tables as tab-separated values (TSV) straight from the page text reader",
                "Actual 1:1 physical ISO ID-1 and Passport layouts plus per-side 90-degree rotation in ID Card mode",
                "Two-finger pinch-to-zoom and Redo across Markup, Erase, and Redact editors"
            ),
            addedAr = listOf(
                "بحث نصي أوفلاين داخل الصفحات المفهرسة مع تطبيع ذكي للعربية والفتح المباشر على الصفحة المطابقة",
                "وسوم ملونة للمستندات مع فلترة سريعة من الشاشة الرئيسية وإمكانية إضافة أكثر من وسم لكل مستند",
                "تشفير اختياري بكلمة مرور (AES-256-GCM) للنسخ الاحتياطية اليدوية، وجدولة خلفية تراعي البطارية للنسخ الاحتياطي التلقائي",
                "تصدير صور PNG بدون فقد جودة، وأرشيف ZIP، ومقاسات Letter وLegal وA5، وهوامش للصفحات، وطباعة صفحتين في الورقة (2-up)",
                "تحديد متعدد بالضغط المطول على المستندات (تثبيت، نقل، دمج، أو نقل للسلة جماعياً) وتدوير وفلترة وحذف جماعي في شبكة الصفحات",
                "إعادة ترتيب الصفحات بالسحب والإفلات بالضغط المطول داخل عرض الشبكة",
                "نسخ الجداول المكتشفة مباشرة بصيغة TSV من نافذة قراءة نص الصفحة",
                "قوالب حجم حقيقي 1:1 لبطاقة الهوية وجواز السفر مع تدوير كل وجه في وضع البطاقة",
                "تكبير بإصبعين وزر إعادة (Redo) داخل محررات التعليق والممحاة والإخفاء"
            ),
            improvedEn = listOf(
                "Up to 50% lower internal storage usage by avoiding duplicate JPEGs for unmodified pages, with smaller, faster backups",
                "Reorganized the page viewer toolbar into 6 clean groups with focal-point pinch zoom and smoother double-tap animation",
                "Stronger Arabic BiDi searchable PDF text layers, sharper watermarks without overlapping letter blotches, and faster export budgeting with cancel support for every format",
                "Adaptive grid columns on tablets and foldables, predictive back gesture support, and a smaller Release APK (-466 KB)"
            ),
            improvedAr = listOf(
                "توفير يصل إلى 50% من مساحة التخزين الداخلية بعدم تكرار صور الصفحات غير المعدلة، مع نسخ احتياطية أصغر وأسرع",
                "تنظيم شريط أدوات المستند في 6 مجموعات واضحة مع تقريب بؤري وحركة نقر مزدوج أكثر سلاسة",
                "طبقة نص عربي أدق في ملفات PDF القابلة للبحث، وعلامات مائية أنقى بدون تداخل الحروف، وإمكانية إيقاف أي عملية تصدير",
                "شبكة متكيفة على الأجهزة اللوحية والشاشات القابلة للطي، ودعم إيماءة الرجوع التنبؤية، وحجم APK أصغر بحوالي 466 كيلوبايت"
            ),
            fixedEn = listOf(
                "Hardened App Lock: prevents dialogs from showing over the lock screen, requires biometric verification before disabling App Lock, and immediately purges unredacted PDF and OCR caches after redaction",
                "Fixed highlighter colors turning muddy on JPEG export and wrapped long Arabic/English text notes inside page bounds",
                "Fixed Manual Crop magnifier alignment near image edges and blocked self-crossing crop corners",
                "Fixed signature tapping duplicating copies instead of moving the active signature, and fixed the Eraser spinner getting stuck on Undo",
                "Fixed PDF encryption/decryption edge cases (V4 AES, R6 UTF-8 passwords, hybrid xref streams, and AcroForm parent links) and hardware-bitmap crashes on Android 9+"
            ),
            fixedAr = listOf(
                "تعزيز قفل التطبيق: منع ظهور النوافذ فوق شاشة القفل، وطلب التحقق البايومتري قبل إيقاف القفل، ومسح فوري لملفات PDF وكاش النصوص غير المحجوبة بعد الإخفاء",
                "إصلاح بهتان لون التظليل (الهايلايتر) عند الحفظ والتفاف الملاحظات النصية العربية والإنجليزية داخل حدود الصفحة",
                "إصلاح محاذاة العدسة المكبرة في القص اليدوي قرب حواف الصورة ومنع الزوايا المتقاطعة",
                "إصلاح تكرار التوقيع عند النقر بدلاً من تحريكه، وإصلاح تعليق مؤشر التحميل في الممحاة عند التراجع",
                "إصلاح حالات خاصة في تشفير وقراءة ملفات PDF وكراشات الـ Hardware Bitmap على أندرويد 9 والأحدث"
            )
        ),
        ReleaseHistoryEntry(
            version = "1.9.1",
            date = "2026-12-12",
            summaryEn = "A cleaner eraser, searchable PDFs that read upside-down pages, a smarter crop and book split, and fixes for landscape viewing, page turning and Arabic display.",
            summaryAr = "ممحاة أنظف، وملفات PDF قابلة للبحث تقرأ الصفحات المقلوبة، وقص وتقسيم كتب أذكى، وإصلاحات للعرض الأفقي وتدوير الصفحات والعرض بالعربية.",
            improvedEn = listOf(
                "Landscape: the page now fills the screen; move and delete buttons sit in the tool bar",
                "Update check: tells you when GitHub is busy instead of blaming your internet, and waits longer on slow connections",
                "Document list says Just now for pages edited in the last minute, and filing a document in a folder no longer moves it to the top",
                "Erase fills with the paper colour, so erasing over printed text no longer leaves a grey smudge",
                "Copied text and searchable PDFs read pages that were left upside down",
                "Manual crop on a photo that was not cleaned up starts on the detected sheet; Reset goes back to it",
                "Book split starts in the middle on a single tall page and remembers the page order you used last",
                "As captured: a tool bar button that undoes any turn of a page, also after the notice is gone",
                "The tool bar fades at its edges to show there are more tools to scroll to",
                "Saving to Downloads or your folder no longer keeps a second copy of the file in the app cache"
            ),
            improvedAr = listOf(
                "العرض الأفقي: الصفحة تملأ الشاشة الآن، وأزرار النقل والحذف صارت في شريط الأدوات",
                "التحقق من التحديثات: يخبرك عندما يكون GitHub مشغولاً بدل أن يلوم اتصالك، وينتظر أطول على الاتصالات البطيئة",
                "قائمة المستندات تعرض كلمة الآن للصفحات المعدلة خلال آخر دقيقة، ونقل مستند إلى مجلد لم يعد يرفعه إلى أعلى القائمة",
                "الممحاة تملأ بلون الورق، فالمسح فوق النص المطبوع لم يعد يترك بقعة رمادية",
                "النص المنسوخ وملفات PDF القابلة للبحث تقرأ الصفحات التي بقيت مقلوبة",
                "القص اليدوي لصورة لم تُنظف يبدأ على الورقة المكتشفة، وزر إعادة الضبط يرجع إليها",
                "تقسيم الكتب يبدأ من المنتصف في الصفحة الطويلة المفردة ويتذكر ترتيب الصفحات الذي استخدمته آخر مرة",
                "كما التُقطت: زر في شريط الأدوات يلغي أي تدوير للصفحة، حتى بعد اختفاء الإشعار",
                "شريط الأدوات يتلاشى عند أطرافه ليوضح أن هناك أدوات أخرى بالتمرير",
                "الحفظ في التنزيلات أو في مجلدك لم يعد يترك نسخة ثانية من الملف في ذاكرة التطبيق المؤقتة"
            ),
            fixedEn = listOf(
                "Manual crop starts on the whole page, so pressing Apply without dragging no longer cuts off the edges",
                "Pictures without text, such as a checkerboard, are no longer turned upside down on import",
                "ID card buttons are no longer cut off in Arabic",
                "File sizes read correctly in Arabic (7.55 MB instead of MB 7.55)",
                "Merging documents no longer suggests a name ending in a plus sign",
                "The Split into 2 pages button no longer wraps onto two lines"
            ),
            fixedAr = listOf(
                "القص اليدوي يبدأ على الصفحة كاملة، فالضغط على تطبيق دون سحب الزوايا لم يعد يقص الحواف",
                "الصور التي لا تحتوي على نص، مثل لوحة الشطرنج، لم تعد تُقلب رأساً على عقب عند الاستيراد",
                "أزرار وضع البطاقة لم تعد مقطوعة بالعربية",
                "أحجام الملفات تظهر صحيحة بالعربية (7.55 MB بدلاً من MB 7.55)",
                "دمج المستندات لم يعد يقترح اسماً ينتهي بعلامة زائد",
                "زر تقسيم لصفحتين لم يعد ينقسم على سطرين"
            )
        ),
        ReleaseHistoryEntry(
            version = "1.9.0",
            date = "2026-12-12",
            summaryEn = "Copy text from pages, searchable PDFs, flattening for curved book pages, an eraser, a whiteboard filter, scanning straight into other apps, smart names and automatic backups.",
            summaryAr = "نسخ النص من الصفحات، وملفات PDF قابلة للبحث، وتسوية صفحات الكتب المقوسة، وممحاة، وفلتر للسبورة، والمسح مباشرة لتطبيقات أخرى، وأسماء ذكية، ونسخ احتياطي تلقائي.",
            addedEn = listOf(
                "Text: read the Arabic and English text of any page on your device, then copy or share it",
                "Searchable text for exported PDFs, so the text can be searched, selected and copied in any PDF reader",
                "Flatten: straightens text lines that bend on curved book pages, with a before and after preview",
                "Erase: paint over stains, fingers, holes or marks to remove them",
                "Whiteboard filter: clears glare and shadows and keeps marker colours bright",
                "Scan with Frscan from other apps: when an app such as your mail asks for a file, scan a page or pick a document and it is attached as a PDF or image",
                "Names for new documents from your own pattern, such as Receipt {date}, and a button that suggests a name from the page's heading",
                "Save folder: exports go to a folder you choose, such as a memory card or a folder another app syncs",
                "Automatic backup every day, week or month into your save folder, keeping the 3 newest"
            ),
            addedAr = listOf(
                "النص: قراءة النص العربي والإنجليزي في أي صفحة على جهازك، ثم نسخه أو مشاركته",
                "نص قابل للبحث في ملفات PDF المصدّرة، فيمكن البحث في النص وتحديده ونسخه في أي قارئ PDF",
                "التسوية: تعدّل أسطر النص المنحنية في صفحات الكتب المقوسة، مع معاينة قبل وبعد",
                "الممحاة: امسح بإصبعك على البقع والأصابع والثقوب والعلامات لإزالتها",
                "فلتر السبورة: يزيل الانعكاس والظلال ويبقي ألوان الأقلام زاهية",
                "المسح بواسطة Frscan من تطبيقات أخرى: عندما يطلب تطبيق مثل البريد ملفاً، امسح صفحة أو اختر مستنداً فيُرفق كملف PDF أو صورة",
                "أسماء المستندات الجديدة من نمط تختاره مثل إيصال {date}، وزر يقترح اسماً من عنوان الصفحة",
                "مجلد الحفظ: تذهب الملفات المصدّرة إلى مجلد تختاره، مثل بطاقة الذاكرة أو مجلد يزامنه تطبيق آخر",
                "نسخ احتياطي تلقائي يومياً أو أسبوعياً أو شهرياً إلى مجلد الحفظ، مع الاحتفاظ بأحدث 3 نسخ"
            )
        ),
        ReleaseHistoryEntry(
            version = "1.8.8",
            date = "2026-12-11",
            summaryEn = "Auto-crop now finds small documents, such as an ID card or a receipt photographed from a distance.",
            summaryAr = "القص التلقائي صار يجد المستندات الصغيرة، مثل بطاقة الهوية أو الإيصال المصوَّر من بعيد.",
            improvedEn = listOf(
                "When the page takes up only a small part of the photo, the detector takes a second, closer look around it, so ID cards, passports and receipts on a desk are cropped right far more often, with no extra crops on photos without paper"
            ),
            improvedAr = listOf(
                "عندما تشغل الصفحة جزءاً صغيراً من الصورة، يلقي الكاشف نظرة ثانية أقرب حولها، فتُقص بطاقات الهوية وجوازات السفر والإيصالات الموضوعة على مكتب صحيحة في حالات أكثر بكثير، دون أي قص زائد للصور التي لا تحتوي على ورق"
            )
        ),
        ReleaseHistoryEntry(
            version = "1.8.7",
            date = "2026-12-11",
            summaryEn = "Book split now places its divider on the fold between the two pages for you.",
            summaryAr = "تقسيم الكتاب صار يضع الخط الفاصل على طيّة الكتاب بين الصفحتين تلقائياً.",
            improvedEn = listOf(
                "Book split finds the fold of an open book in the photo and starts the divider there instead of the middle, so most spreads split right without dragging; you can still drag it, and Reset returns it to the fold"
            ),
            improvedAr = listOf(
                "تقسيم الكتاب يجد طيّة الكتاب المفتوح في الصورة ويبدأ الخط الفاصل عندها بدل المنتصف، فتنقسم أغلب الصفحات المزدوجة صحيحة دون سحب، ويمكنك سحبه كالعادة، وزر الإعادة يرجعه إلى الطيّة"
            )
        ),
        ReleaseHistoryEntry(
            version = "1.8.6",
            date = "2026-12-11",
            summaryEn = "Photos with no paper in them are no longer cropped by mistake, and the crop check is quicker.",
            summaryAr = "الصور التي لا تحتوي على ورق لم تعد تُقص بالخطأ، وصار فحص القص أسرع.",
            improvedEn = listOf(
                "Auto-clean's crop check takes less time for each photo, with exactly the same crops"
            ),
            improvedAr = listOf(
                "فحص القص في التنظيف التلقائي يستغرق وقتاً أقل لكل صورة، بنفس القص تماماً"
            ),
            fixedEn = listOf(
                "Photos without a document, such as an empty desk, are no longer cropped to a small patch the detector mistook for paper"
            ),
            fixedAr = listOf(
                "الصور التي لا تحتوي على مستند، مثل مكتب فارغ، لم تعد تُقص على جزء صغير ظنّه الكاشف ورقة"
            )
        ),
        ReleaseHistoryEntry(
            version = "1.8.5",
            date = "2026-12-11",
            summaryEn = "Auto-clean double-checks its own crops and fixes more pages cropped to the wrong area, uses less memory, and saves turned pages faster.",
            summaryAr = "التنظيف التلقائي يراجع القص بنفسه ويصلح صفحات أكثر قُصّت على المنطقة الخطأ، ويستهلك ذاكرة أقل، ويحفظ الصفحات المُدارة أسرع.",
            improvedEn = listOf(
                "Auto-clean now checks every crop against the area it recognised as paper, and when the two disagree it looks for a better fit, so about one in ten badly cropped pages is now cropped right",
                "The page detector holds less than half the memory it kept between photos, about 6 MB instead of 13 MB",
                "Pages that Auto-clean turns the right way up are saved faster, because the finished page is turned instead of being cleaned a second time"
            ),
            improvedAr = listOf(
                "التنظيف التلقائي يقارن كل قص بالمنطقة التي تعرّف عليها كورق، وإذا اختلفا يبحث عن تطابق أفضل، فصارت نحو صفحة من كل عشر صفحات كانت تُقص بشكل سيئ تُقص الآن صحيحة",
                "كاشف الصفحات يحتفظ بأقل من نصف الذاكرة التي كان يحجزها بين الصور، نحو 6 ميجابايت بدل 13",
                "الصفحات التي يديرها التنظيف التلقائي للاتجاه الصحيح تُحفظ أسرع، لأن الصفحة الجاهزة تُدار بدل تنظيفها مرة ثانية"
            )
        ),
        ReleaseHistoryEntry(
            version = "1.8.4",
            date = "2026-12-11",
            summaryEn = "Faster auto-clean imports that use less memory, smaller page files, and full speed from the first import after installing or updating.",
            summaryAr = "استيراد أسرع بالتنظيف التلقائي مع ذاكرة أقل، وملفات صفحات أصغر، وسرعة كاملة من أول استيراد بعد التثبيت أو التحديث.",
            improvedEn = listOf(
                "Auto-clean finds the page on a quick reduced copy of the photo while the full photo is still loading, so each page is ready sooner with the same crop",
                "The page detector reuses its working memory instead of taking about 19 MB for every photo, which keeps large batch imports smoother on phones with less memory",
                "The scanning engine is prepared for speed when the app is installed, so the first import after installing or updating no longer runs slowly",
                "Auto-clean and Enhanced pages take about a fifth less storage with no visible difference, which also makes exported PDFs and backups smaller"
            ),
            improvedAr = listOf(
                "التنظيف التلقائي يحدد الصفحة على نسخة مصغرة سريعة من الصورة بينما تُحمَّل الصورة الكاملة، فتجهز كل صفحة أسرع بنفس القص",
                "كاشف الصفحات يعيد استخدام ذاكرة العمل بدل حجز نحو 19 ميجابايت لكل صورة، فيصبح الاستيراد الجماعي الكبير أنعم على الهواتف ذات الذاكرة الأقل",
                "محرك المسح يُجهَّز للسرعة عند تثبيت التطبيق، فلم يعد أول استيراد بعد التثبيت أو التحديث بطيئاً",
                "صفحات التنظيف التلقائي والتحسين تشغل مساحة أقل بنحو الخُمس دون فرق مرئي، فتصغر أيضاً ملفات PDF المصدّرة والنسخ الاحتياطية"
            )
        ),
        ReleaseHistoryEntry(
            version = "1.8.3",
            date = "2026-12-10",
            summaryEn = "Cleaner auto-clean pages with shadows and colour casts removed, a more accurate page detector, and faster orientation checks.",
            summaryAr = "صفحات أنظف بعد التنظيف التلقائي بإزالة الظلال وألوان الإضاءة، وكاشف صفحات أدق، وفحص اتجاه أسرع.",
            improvedEn = listOf(
                "The Enhanced filter now evens out hand shadows and uneven light into clean white paper, removes yellow or blue light casts, and keeps faint text and photos",
                "The page detector was retrained on the photos it found hardest and crops more documents and receipts exactly",
                "Checking which way up a page is takes about a third less time, with the same decisions"
            ),
            improvedAr = listOf(
                "فلتر التحسين يحوّل ظلال اليد والإضاءة غير المتساوية إلى ورق أبيض نظيف، ويزيل ألوان الإضاءة الصفراء أو الزرقاء، ويحافظ على النص الباهت والصور",
                "كاشف الصفحات أُعيد تدريبه على أصعب الصور فصار يقص مستندات وإيصالات أكثر بدقة",
                "فحص اتجاه الصفحة يستغرق وقتاً أقل بنحو الثلث مع نفس القرارات"
            )
        ),
        ReleaseHistoryEntry(
            version = "1.8.2",
            date = "2026-12-10",
            summaryEn = "Importing many photos at once is faster: phones with enough memory now work on two or three photos at the same time.",
            summaryAr = "استيراد صور كثيرة مرة واحدة أصبح أسرع: الهواتف ذات الذاكرة الكافية تعالج الآن صورتين أو ثلاثاً في الوقت نفسه.",
            improvedEn = listOf(
                "Batch imports process two or three photos at the same time on phones with 4 GB of memory or more, and keep the page order",
                "Smaller and older phones keep importing one photo at a time, so large batches stay safe",
                "The progress screen follows the pages in order without jumping back"
            ),
            improvedAr = listOf(
                "الاستيراد الجماعي يعالج صورتين أو ثلاثاً في الوقت نفسه على الهواتف ذات ذاكرة 4 جيجابايت أو أكثر، مع الحفاظ على ترتيب الصفحات",
                "الهواتف الأصغر والأقدم تواصل الاستيراد صورة بصورة، فتبقى الدفعات الكبيرة آمنة",
                "شاشة التقدم تتابع الصفحات بالترتيب دون أن ترجع للخلف"
            )
        ),
        ReleaseHistoryEntry(
            version = "1.8.1",
            date = "2026-12-10",
            summaryEn = "Auto-clean finds the page more than twice as fast, so large photo imports finish much sooner.",
            summaryAr = "التنظيف التلقائي يكتشف الصفحة بسرعة تزيد عن الضعف، فينتهي استيراد الصور الكثيرة أسرع بكثير.",
            improvedEn = listOf(
                "The page detector uses several processor cores and does its work in fewer steps",
                "Each auto-cleaned photo is checked for the paper once instead of twice",
                "The kept original photo is stored as is instead of being compressed again, saving time on every page"
            ),
            improvedAr = listOf(
                "كاشف الصفحات يستخدم أكثر من نواة في المعالج وينجز عمله بخطوات أقل",
                "كل صورة في التنظيف التلقائي يُبحث فيها عن الورقة مرة واحدة بدل مرتين",
                "الصورة الأصلية المحفوظة تُخزن كما هي بدل ضغطها من جديد، فيُوفَّر وقت في كل صفحة"
            )
        ),
        ReleaseHistoryEntry(
            version = "1.8.0",
            date = "2026-12-10",
            summaryEn = "A new on-device page detector finds the paper in cluttered photos and crops right on its edge.",
            summaryAr = "كاشف صفحات جديد يعمل على الجهاز يحدد الورقة حتى في الصور المزدحمة ويقصها على حافتها بالضبط.",
            addedEn = listOf(
                "Auto-clean now uses a small detection model that runs fully on the phone, with no internet and no extra size worth noticing"
            ),
            addedAr = listOf(
                "التنظيف التلقائي يستخدم الآن نموذج كشف صغير يعمل بالكامل على الهاتف، بدون إنترنت وبدون زيادة تُذكر في الحجم"
            ),
            improvedEn = listOf(
                "The front sheet is picked out of a stack of papers instead of the whole pile",
                "Pages on white or patterned desks, in shadow, or tilted steeply are found and cropped",
                "Each crop edge is snapped onto the real paper edge in the photo"
            ),
            improvedAr = listOf(
                "الورقة الأمامية تُحدد من بين رزمة الأوراق بدل الرزمة كلها",
                "الصفحات على مكتب أبيض أو منقوش أو في الظل أو المائلة بشدة تُكتشف وتُقص",
                "كل حافة من حواف القص تُضبط على حافة الورقة الحقيقية في الصورة"
            )
        ),
        ReleaseHistoryEntry(
            version = "1.7.2",
            date = "2026-12-08",
            summaryEn = "Much more accurate automatic cropping, and pages are no longer turned the wrong way.",
            summaryAr = "قص تلقائي أدق بكثير، والصفحات لم تعد تُقلب في الاتجاه الخطأ.",
            improvedEn = listOf(
                "Auto-clean finds the paper by its straight edges, so it no longer runs into other papers, a calculator or the desk",
                "Tilted pages and pages that run past the edge of the photo are cropped along the paper",
                "Dark headers and bands printed near the edge of a page are no longer mistaken for the paper edge"
            ),
            improvedAr = listOf(
                "التنظيف التلقائي يحدد الورقة من حوافها المستقيمة، فلم يعد يمتد إلى ورق آخر أو آلة حاسبة أو المكتب",
                "الصفحات المائلة والصفحات التي تخرج عن حدود الصورة تُقص على حافة الورقة",
                "العناوين والأشرطة الداكنة المطبوعة قرب حافة الصفحة لم تعد تُحسب على أنها حافة الورقة"
            ),
            fixedEn = listOf(
                "Upright pages could be turned upside down by mistake",
                "Sideways pages are now only turned when the text can be read, so they never end up upside down"
            ),
            fixedAr = listOf(
                "صفحات معدولة كانت تُقلب رأسًا على عقب بالخطأ",
                "الصفحات المصورة على جنبها لا تُلف إلا عندما يمكن قراءة النص، فلا تنتهي مقلوبة"
            )
        ),
        ReleaseHistoryEntry(
            version = "1.7.1",
            date = "2026-12-08",
            summaryEn = "Better automatic cropping and pages photographed sideways are turned the right way up.",
            summaryAr = "قص تلقائي أدق، والصفحات المصورة على جنبها تتعدل للاتجاه الصحيح.",
            improvedEn = listOf(
                "Pages from the gallery and the camera are now turned the right way up too, not only scanner pages"
            ),
            improvedAr = listOf(
                "صور المعرض والكاميرا أصبحت تتعدل للاتجاه الصحيح أيضًا، وليس صفحات الماسح فقط"
            ),
            fixedEn = listOf(
                "Auto-clean now cuts along the edge of the paper instead of cutting into a table on the page",
                "Auto-clean now crops pages that fill almost the whole photo",
                "Pages photographed sideways are turned upright automatically"
            ),
            fixedAr = listOf(
                "التنظيف التلقائي أصبح يقص على حافة الورقة بدلًا من القص داخل جدول في الصفحة",
                "التنظيف التلقائي أصبح يقص الصفحات التي تملأ الصورة تقريبًا",
                "الصفحات المصورة على جنبها تتعدل تلقائيًا للاتجاه الصحيح"
            )
        ),
        ReleaseHistoryEntry(
            version = "1.7.0",
            date = "2026-12-08",
            summaryEn = "Sign and write on your pages, lock PDFs with a password, back up your documents, and get them back from the trash.",
            summaryAr = "وقّع واكتب على صفحاتك، واقفل ملفات PDF بكلمة مرور، وخذ نسخة احتياطية من مستنداتك، واسترجعها من سلة المحذوفات.",
            addedEn = listOf(
                "Sign your pages with your own signature",
                "Write, highlight, draw and add arrows on any page",
                "Lock a PDF with a password when you save or share it",
                "Back up all your documents to one file and restore them on any phone",
                "Deleted documents go to the trash and can be restored for 30 days",
                "Home screen widget to scan quickly and open recent documents",
                "Pin important documents to the top of the list",
                "Sort documents by name, date or size"
            ),
            addedAr = listOf(
                "وقّع على صفحاتك بتوقيعك الخاص",
                "اكتب وظلّل وارسم وأضف أسهمًا على أي صفحة",
                "اقفل ملف PDF بكلمة مرور عند الحفظ أو المشاركة",
                "خذ نسخة احتياطية من كل مستنداتك في ملف واحد واسترجعها على أي هاتف",
                "المستندات المحذوفة تذهب إلى سلة المحذوفات ويمكن استعادتها خلال 30 يومًا",
                "أداة على الشاشة الرئيسية للمسح بسرعة وفتح آخر المستندات",
                "ثبّت المستندات المهمة في أعلى القائمة",
                "رتّب المستندات حسب الاسم أو التاريخ أو الحجم"
            )
        ),
        ReleaseHistoryEntry(
            version = "1.6.1",
            date = "2026-12-08",
            summaryEn = "Open PDFs that have a password, import bigger PDFs, and free up space on your phone.",
            summaryAr = "افتح ملفات PDF المقفولة بكلمة مرور، واستورد ملفات PDF أكبر، ووفّر مساحة على هاتفك.",
            addedEn = listOf(
                "Open PDF files that are locked with a password",
                "New option in Settings > Storage to delete saved original photos and free up space"
            ),
            addedAr = listOf(
                "فتح ملفات PDF المقفولة بكلمة مرور",
                "خيار جديد في الإعدادات > التخزين لحذف الصور الأصلية المحفوظة وتوفير مساحة"
            ),
            improvedEn = listOf(
                "Import PDFs of up to 200 pages instead of 50",
                "Importing stops safely if your phone is almost out of space",
                "Locked PDFs keep their text and drawings sharp when you save or share them"
            ),
            improvedAr = listOf(
                "استيراد ملفات PDF حتى 200 صفحة بدلًا من 50",
                "الاستيراد يتوقف بأمان إذا كانت مساحة الهاتف على وشك الامتلاء",
                "ملفات PDF المقفولة تحتفظ بوضوح النصوص والرسومات عند الحفظ أو المشاركة"
            )
        ),
        ReleaseHistoryEntry(
            version = "1.6.0",
            date = "2026-12-07",
            summaryEn = "Imported PDFs keep their sharp text and drawings when you save or share them, photo imports let you choose Auto-clean or As-is, every scan shows its progress, and Settings got a cleaner layout.",
            summaryAr = "ملفات PDF المستوردة تحتفظ بوضوح النصوص والرسومات عند الحفظ أو المشاركة، واستيراد الصور يخيّرك بين التنظيف التلقائي أو الاستيراد كما هي، وكل عملية مسح تعرض خطواتها أمامك، مع تنظيم أنيق جديد لصفحة الإعدادات.",
            addedEn = listOf(
                "Choose Auto-clean or Import as-is when importing one or many photos, with a Remember my choice option",
                "Undo auto-clean for any page in the editor to get the original photo back, then crop it yourself or keep it",
                "A clear step-by-step animation while photos, scans and PDFs are processed, with page progress and a Cancel button",
                "New Photo import setting to always ask, always auto-clean or always import as-is"
            ),
            addedAr = listOf(
                "اختيار التنظيف التلقائي أو الاستيراد كما هي عند استيراد صورة أو أكثر، مع خيار تذكّر اختياري",
                "زر إلغاء التنظيف لأي صفحة داخل المحرر لاستعادة الصورة الأصلية ثم قصها بنفسك أو تركها كما هي",
                "عرض متحرك واضح لخطوات معالجة الصور والمسح وملفات PDF مع عداد الصفحات وزر إلغاء",
                "إعداد جديد لاستيراد الصور: اسألني كل مرة أو تنظيف تلقائي دائمًا أو استيراد كما هي دائمًا"
            ),
            improvedEn = listOf(
                "Pages imported from a PDF are saved and shared as the original PDF pages, so text and vector drawings stay sharp at any zoom",
                "Documents imported from a PDF now default to Original quality when exporting",
                "Settings reorganized into clear groups with simple rows and choice dialogs",
                "Folder chips (All, folders and New folder) now line up evenly with matching icons"
            ),
            improvedAr = listOf(
                "صفحات PDF المستوردة تُحفظ وتُشارك كصفحات PDF الأصلية، فتبقى النصوص والرسومات المتجهة واضحة مهما كبّرت",
                "المستندات المستوردة من PDF تبدأ بجودة الأصل تلقائيًا عند التصدير",
                "إعادة تنظيم الإعدادات في مجموعات واضحة بصفوف بسيطة ونوافذ اختيار",
                "أزرار المجلدات (الكل والمجلدات ومجلد جديد) أصبحت على نفس الخط وبأيقونات متناسقة"
            ),
            fixedEn = listOf(
                "Fixed PDF drawings and SVG graphics turning blurry or into flat images after editing, saving or sharing",
                "Reduced the screen jump when opening the scanner or camera"
            ),
            fixedAr = listOf(
                "إصلاح تحول رسومات PDF وعناصر SVG إلى صور مشوشة أو مسطحة بعد التعديل أو الحفظ أو المشاركة",
                "تقليل اهتزاز الشاشة عند فتح الماسح أو الكاميرا"
            )
        ),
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
