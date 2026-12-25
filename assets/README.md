# assets/

الموديلات ثلاثية الأبعاد المحسّنة موجودة هنا في `pack/` كقطع
base64 + `manifest.json` (SHA-256 لكل ملف)، لأن أداة دفع GitHub
المتاحة نصية فقط (UTF-8، حد 16MiB للدفعة) ومفيش أداة لرفع
Release assets. بناء Gradle بيفك الحزمة تلقائيًا في
`render/src/main/assets/models/` (مهمة decodeAssetPack) وبيتحقق
من البصمة — clone + build يكفي، مفيش خطوة يدوية.

- المصدر: 19 ملف GLB من عبدو (قال كلها مرخصة، لا نشر Google Play).
- التحسين: `tools/optimize_glb.py` (ضغط خامات 512px، استخراج
  عربيات الحزمة، تخفيف بورش الجراج 652k→60k مثلث).
- الحزم: `tools/pack_assets.py`.
- الأرقام قبل/بعد وخريطة الكتالوج: `OPTIMIZED.md`، والبيان
  الأصلي: `MANIFEST.md`.
