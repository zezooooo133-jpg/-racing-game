# الأصول المحسّنة — نتائج tools/optimize_glb.py

تُولّد تلقائيًا بتشغيل `python3 tools/optimize_glb.py` (قابل لإعادة التشغيل؛
يقرأ الأصول الأصلية من `~/workspace/user/files/` ويكتب في
`render/src/main/assets/models/`). لا تُحرّر يدويًا.

## ما تم

- الصور المدمجة: تصغير لحد أقصى 512px للضلع الطويل (عربيات وبيئة).
  المعتمة -> JPEG بجودة 82؛ ذات قناة ألفا (شفافية أو قناة بيانات
  مثل specular) وخرائط الـnormal -> PNG حفاظًا على البيانات. لا WebP:
  glTF الأساسي لا يعرف إلا JPEG/PNG وWebP يحتاج EXT_texture_webp
  غير معلن في المحمّل الحالي. صورة صغيرة أصلًا لا تُستبدل إن لم تصغر.
- حزمة العربيات: كل عربية ملف مستقل بعقدها فقط (الجسم + عقد العجلات
  الأربع بأسمائها، كانت إخوات للجسم لا أولاده)، متمركزة: XZ عند الأصل
  وأدنى نقطة عند Y=0.
- porsche_911: تخفيف vertex-clustering من 652,660 إلى ~60,000
  مثلث (ميزانية جراج HIGH في docs/ASSETS.md)؛ لا blender/gltfpack على
  الجهاز. تبقى جراج فقط، لا سباق.
- كل ملف ناتج تم التحقق منه: ترويسة GLB وقطعها، حدود bufferViews/
  accessors، مدى الفهارس، وفك كل صورة مدمجة.

## النتائج

| الملف | المصدر | الحجم قبل | بعد | مثلثات قبل | بعد | ملحوظة |
|---|---|---|---|---|---|---|
| `sports_car.glb` | sports_car_10_xcz4.glb | 758 KB | 520 KB | 4,289 | 4,289 | صور 4 (تصغير 4، JPEG 2، PNG 2، كما هي 0) |
| `sports_car_lowpoly.glb` | low-poly_sports_car_free_12_p8ju.glb | 3.08 MB | 587 KB | 5,042 | 5,042 | صور 8 (تصغير 6، JPEG 5، PNG 1، كما هي 2) |
| `sedan.glb` | low-poly_sedan_car_23_am56.glb | 412 KB | 412 KB | 6,346 | 6,346 |  |
| `audi_r8.glb` | low_poly_audi_r8_11_cl3v.glb | 1.85 MB | 1.85 MB | 33,062 | 33,062 |  |
| `phoenix.glb` | phoenix_455_71_-_low_poly_model_16_kjpm.glb | 11.18 MB | 1.65 MB | 25,943 | 25,943 | صور 13 (تصغير 11، JPEG 8، PNG 5، كما هي 0) |
| `porsche_911.glb` | free_porsche_911_carrera_4s_19_z034.glb | 24.18 MB | 1.99 MB | 652,660 | 59,848 | تخفيف vertex-clustering من 652,660 مثلث (جراج فقط) صور 10 (تصغير 8، JPEG 4، PNG 6، كما هي 0) |
| `tree.glb` | low_poly_tree_-_game-ready__free_download_25_yle8.glb | 96 KB | 96 KB | 1,172 | 1,172 |  |
| `city_lights.glb` | low_poly_city_lights_13_cpkj.glb | 434 KB | 434 KB | 7,718 | 7,718 |  |
| `tunnel.glb` | tunnel_road_14_x5kb.glb | 2.47 MB | 69 KB | 688 | 688 | صور 1 (تصغير 1، JPEG 1، PNG 0، كما هي 0) |
| `gas_station.glb` | low-poly_gas_station__game-ready_3d_environment_22_kyfj.glb | 1.82 MB | 591 KB | 3,973 | 3,973 | صور 2 (تصغير 2، JPEG 1، PNG 1، كما هي 0) |
| `police_station.glb` | police_station_21_ixsu.glb | 2.13 MB | 621 KB | 10,151 | 10,151 | صور 1 (تصغير 1، JPEG 1، PNG 0، كما هي 0) |
| `storefront.glb` | free_simple_storefront_interior_pack_20_rlli.glb | 1.38 MB | 274 KB | 4,777 | 4,777 | صور 1 (تصغير 1، JPEG 1، PNG 0، كما هي 0) |
| `night_city.glb` | low_poly_night_city_building_skyline_17_gq1m.glb | 9.54 MB | 1.09 MB | 6,076 | 6,076 | صور 5 (تصغير 5، JPEG 4، PNG 1، كما هي 0) |
| `office_building.glb` | modern_office_building_26_593s.glb | 6.63 MB | 1.85 MB | 9,060 | 9,060 | صور 33 (تصغير 33، JPEG 19، PNG 14، كما هي 0) |
| `road_signs.glb` | road_signs_27_oiew.glb | 6.28 MB | 1.41 MB | 14,236 | 14,236 | صور 4 (تصغير 4، JPEG 1، PNG 3، كما هي 0) |
| `bridge.glb` | american_road_bridge_29_faqc.glb | 28.67 MB | 5.21 MB | 17,294 | 17,294 | صور 27 (تصغير 27، JPEG 18، PNG 9، كما هي 0) |
| `city_roads.glb` | modular_city_road_pack__game_ready_24_96g5.glb | 2.96 MB | 1.56 MB | 9,402 | 9,402 | صور 9 (تصغير 1، JPEG 8، PNG 1، كما هي 0) |
| `sedan_pack.glb` | free_low_poly_vehicles_pack_15_t7pm.glb | جزء من حزمة 2.98 MB | 116 KB | 1,466 | 1,466 | مستخرجة من الحزمة «Sedan» + عجلاتها، متمركزة عند الأصل؛ الأبعاد 2.81×2.01×5.23م |
| `hatchback.glb` | free_low_poly_vehicles_pack_15_t7pm.glb | جزء من حزمة 2.98 MB | 110 KB | 1,378 | 1,378 | مستخرجة من الحزمة «Hatchback» + عجلاتها، متمركزة عند الأصل؛ الأبعاد 2.81×2.01×5.11م |
| `suv.glb` | free_low_poly_vehicles_pack_15_t7pm.glb | جزء من حزمة 2.98 MB | 135 KB | 1,748 | 1,748 | مستخرجة من الحزمة «SUV» + عجلاتها، متمركزة عند الأصل؛ الأبعاد 2.81×2.30×5.04م |
| `pickup.glb` | free_low_poly_vehicles_pack_15_t7pm.glb | جزء من حزمة 2.98 MB | 128 KB | 1,658 | 1,658 | مستخرجة من الحزمة «Pickup» + عجلاتها، متمركزة عند الأصل؛ الأبعاد 2.81×2.21×5.04م |
| `muscle.glb` | free_low_poly_vehicles_pack_15_t7pm.glb | جزء من حزمة 2.98 MB | 139 KB | 1,732 | 1,732 | مستخرجة من الحزمة «Muscle» + عجلاتها، متمركزة عند الأصل؛ الأبعاد 2.81×1.91×6.06م |
| `muscle_2.glb` | free_low_poly_vehicles_pack_15_t7pm.glb | جزء من حزمة 2.98 MB | 152 KB | 1,936 | 1,936 | مستخرجة من الحزمة «Muscle 2» + عجلاتها، متمركزة عند الأصل؛ الأبعاد 2.81×1.91×6.06م |
| `roadster.glb` | free_low_poly_vehicles_pack_15_t7pm.glb | جزء من حزمة 2.98 MB | 142 KB | 1,770 | 1,770 | مستخرجة من الحزمة «Roadster» + عجلاتها، متمركزة عند الأصل؛ الأبعاد 2.63×1.84×5.73م |
| `monster_truck.glb` | free_low_poly_vehicles_pack_15_t7pm.glb | جزء من حزمة 2.98 MB | 272 KB | 3,588 | 3,588 | مستخرجة من الحزمة «Monster Truck» + عجلاتها، متمركزة عند الأصل؛ الأبعاد 4.47×3.73×5.49م |
| `police_sports.glb` | free_low_poly_vehicles_pack_15_t7pm.glb | جزء من حزمة 2.98 MB | 118 KB | 1,418 | 1,418 | مستخرجة من الحزمة «Police Sports» + عجلاتها، متمركزة عند الأصل؛ الأبعاد 2.63×1.95×5.73م |

**المجموع: 106.81 MB قبل (الملفات الكاملة + الحزمة مرة واحدة) -> 21.43 MB بعد** (26 ملفًا في `render/src/main/assets/models/`).

## خريطة مقترحة لعربيات الكتالوج الـ12

| الكتالوج | الملف | مثلثات | ملحوظة |
|---|---|---|---|
| starter | `hatchback.glb` | 1,378 | خفيفة جدًا، بداية مناسبة |
| hatch | `sedan_pack.glb` | 1,466 | من الحزمة؛ أو تبادل مع starter |
| sedan | `sedan.glb` | 6,346 | السيدان المفصلة |
| sport | `sports_car.glb` | 4,289 |  |
| drift | `muscle_2.glb` | 1,936 | عضلات خفيفة تنفع دريفت |
| muscle | `phoenix.glb` | 25,943 | الأقوى بصريًا؛ LOD على المتوسط (26k) |
| classic | `muscle.glb` | 1,732 | شكل كلاسيكي من الحزمة |
| rally | `pickup.glb` | 1,658 | أو suv / monster_truck لوضع أوف-رود |
| gt | `sports_car_lowpoly.glb` | 5,042 | خامات مضغوطة الآن |
| drift_pro | `roadster.glb` | 1,770 |  |
| supercar | `audi_r8.glb` | 33,062 | 33k: لاعب HIGH أو LOD 12k متوسط |
| hyper | `porsche_911.glb` | 59,848 | جراج فقط حتى بعد التخفيف (~60k)؛ لا تدخل سباقًا |

إضافات خارج الكتالوج (ترافيك/أوضاع خاصة): `suv.glb`، `monster_truck.glb`،
`police_sports.glb` (مطاردة/ترافيك شرطة).

## حدود معروفة

- التخفيف clustering يفقد تفاصيل دقيقة (حواف حادة، شعارات)؛ البورش
  للجراج فقط ولا تُحكم جودتها البصرية إلا على الجهاز.
- JPEG على خرائط metallicRoughness/occlusion يحرّك القيم قليلًا؛
  مقبول عند ميزانية 512px، والـnormal/الألفا محفوظة PNG.
- الرندر الحالي لا يفك الخامات أصلًا (لون خامة + إضاءة)؛ الخامات
  المضغوطة جاهزة لرندر OpenGL ES لاحقًا.
- لم يُختبر أي ملف على الجهاز بعد؛ التحقق هنا بنيوي (GLB سليم،
  فهارس وصور سليمة) لا بصري.
- عربيات الحزمة أبعادها كبيرة/عريضة (عرض ~2.8م) كما في المصدر؛
  لم تُعد تحجيمها هنا — التحجيم قرار الرندر/الكتالوج.
- bridge فيه primitive خطوط (LINES، 118 رأسًا) بجانب المثلثات؛
  عدد المثلثات أعلاه لا يشمله (MANIFEST القديم حسبه مثلثات).
