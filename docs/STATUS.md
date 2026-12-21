# حالة المشروع — 2026-12-21

## الفروع على الريبو (zezooooo133-jpg/-racing-game)
- `main`: Initial commit فقط (50b3336)، لا دفع مباشر من أي مساعد.
- `boda/engine`: المحرك + العقد + الرندر + خط أنابيب GLB (هذا الفرع).
- لا يوجد فرع `ui` أو `app` حتى وقت كتابة هذا الملف؛ الشاشات لم تصل الريبو بعد.
  المساعد الثاني يسلّم ملفاته لعبدو وبودا يرفعها على فرع ui/ عند وصولها.

## نقاط التكامل المنتظرة من ui/app
- `include(":app")` في settings.gradle.kts (ملف مشترك، متفق عليه، لا تعارض
  مع include(":engine", ":render")).
- استضافة `RaceRenderView` (setSnapshot كل فريم + graphicsSettings) و
  `GarageCarView` (carSpec/paintColor/rotation01/assetPath) عبر AndroidView.
- ربط إعدادات الجودة بـ GraphicsSettings.preset(quality) وحقل reflectionMode.
- تشغيل RaceSimulation وتمرير PlayerInput، وقراءة RaceSnapshot للـHUD.
- ملفات GLB الثنائية تصل عبر Release/assets بأسماء AssetCatalog.

## آخر تقدم (2026-12-21 مساءً)
- قواعد أوضاع اللعب اكتملت في المحرك: ELIMINATION (طرد آخر مركز كل ٢٠ث
  افتراضيًا + عدّاد HUD + حدث CarEliminated)، DRIFT (نقاط وكومبو ١..٥)،
  TIME_TRIAL سولو، CAREER نقاط بطولة، DAILY_CHALLENGE بذرة يوم ثابتة.
  إضافات العقد كلها بقيم افتراضية فلا تكسر ui/ (انظر docs/INTEGRATION.md).
- لا فروع ui/app جديدة على الريبو حتى الآن، وmain ما زال Initial commit.

## تحقق
- engine + render يترجمان نظيفًا بـ kotlinc ضد android-35 (2026-12-21).
- اختبارات المحرك: ١٢/١٢ ناجحة (منها إقصاء حتمي ودريفت وبذرة يومية).
- لا تشغيل على جهاز/محاكي بعد؛ الشكل والفريمات على Infinix حكم عبدو.
