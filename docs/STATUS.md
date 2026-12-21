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

## تحقق
- engine + render يترجمان نظيفًا بـ kotlinc ضد android-35 (2026-12-21).
- لا تشغيل على جهاز/محاكي بعد؛ الشكل والفريمات على Infinix حكم عبدو.
