# خط أنابيب أصول GLB

## ما تم
- `render/GlbLoader.kt`: محلل GLB (glTF 2.0 ثنائي) — positions/indices/ألوان
  خامات baseColor وemissive، كاش، وفشل آمن يرجع null فيرسم البديل المرسوم.
- `GlbMesh.lod(maxTriangles)`: تخفيف vertex-clustering بميزانية مثلثات لكل درجة جودة.
- `AssetCatalog`: ربط الأدوار بالملفات وميزانيات المثلثات (LOW 3k،
  MEDIUM/AUTO لاعب 12k ومنافس 6k، HIGH لاعب 33k؛ جراج 25k/60k).
- `GarageCarView.assetPath`: يرسم mesh حقيقي مظلل flat-shaded بفرز عمق،
  ويرجع للعربية المرسومة لو الملف غائب. واجهة RaceRenderView/GarageCarView لم تتغير.
- نسخ محلية خفيفة في `render/src/main/assets/models/` (sports_car, sports_car_lowpoly,
  sedan, audi_r8). الملفات الثنائية لا تُرفع مع الكود النصي؛ تصل عبر Release/assets
  كما اتفقنا، وأسماؤها في AssetCatalog هي العقد.

## خطة ضغط الخامات (قبل دخول أي ملف فوق 3MB)
1. فك الخامات من GLB وإعادة ترميزها ETC2 (أندرويد) أو WebP، بحد أقصى
   1024×1024 لعربيات السباق و512×512 للبيئة، و2048 لعربية جراج واحدة.
2. أولوية الضغط: الكوبري 30MB، البورش 25MB (جراج LOD فقط)، skyline 10MB،
   phoenix 11.7MB — الوزن خامات لا مثلثات (انظر assets/MANIFEST.md).
3. الخامات لا تُفك في الرندر الحالي أصلًا؛ لون الخامة + الإضاءة يحملان الشكل
   على Mali-G57 MC2، والخامات المضغوطة تدخل مع رندر OpenGL ES.

## LOD والجودة على Infinix HOT 60 Pro+
- رندر داخلي 720p أو أقل + upscale، انعكاسات cubemap فقط، ظل واحد متوسط/اتنين عالي.
- البورش 652k مثلث لا تدخل سباقًا أبدًا؛ جراج بـLOD 25k/60k فقط.
- Audi R8 ‏33k للاعب على HIGH فقط، أو LOD 12k على المتوسط.
- بيئة: instancing للشجر واللافتات، ودمج meshes الصغيرة (road_signs 191 mesh).
