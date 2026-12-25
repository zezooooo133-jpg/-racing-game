# render/ — الريندر ثلاثي الأبعاد (بودا)

موديول أندرويد منفصل جنب `engine/`، مسؤول عن **كل** الرندر ثلاثي
الأبعاد: مشهد السباق وعرض العربية في الجراج (إضاءة، خامات بسيطة،
انعكاسات cubemap). الانفصال مقصود: `engine/` يفضل Kotlin نقي من غير
أي اعتماد على أندرويد، فبيتختبر على JVM وبيفضل حتمي.

## البنية

```
engine/   Kotlin نقي: فيزياء، مسار، تصادم، كاميرا، AI، لفات، عقود
render/   أندرويد (الموديول ده): OpenGL ES 2.0، مشهد السباق + عرض الجراج
ui/       Compose (المساعد التاني): قوائم، إطار الجراج، HUD، حفظ
app/      بييجي مع شغل ui/ وبيعتمد على التلاتة
```

## العقد مع باقي الموديولات

- المدخلات من `engine/`: `RaceSnapshot` كل فريم (عربيات، كاميرا،
  مسار، وضع/طقس/أرضية) و`GraphicsSettings` من الإعدادات.
- ui/ بيستضيف سطح العرض بتاع الموديول ده جوه شاشات Compose
  (السباق والجراج) ويرسم الإطار والقوائم والـHUD حواليه،
  وما بيرسمش المشهد ثلاثي الأبعاد بنفسه.
- حدود الجهاز (Infinix HOT 60 Pro+، Mali-G57 MC2): رندر داخلي
  720p أو أقل + upscale، مفيش SSR (cubemap بس)، ظل أو اتنين كحد
  أقصى، انعكاسات وpost effects مقفولين افتراضيًا — التفاصيل في
  `docs/GRAPHICS.md` و`GraphicsSettings.preset()`.

## نقاط الدخول العامة (ui/ يستضيفها)

```kotlin
// سباق: AndroidView(factory = { RaceRenderView(it) }) ثم كل فريم:
raceView.graphicsSettings = GraphicsSettings.preset(RenderQuality.AUTO)
raceView.setSnapshot(engine.snapshot())

// جراج: AndroidView(factory = { GarageCarView(it) })
garageView.carSpec = CarCatalog.SPORT
garageView.paintColor = 0xFFE63B2E.toInt()
garageView.graphicsSettings = settings
garageView.rotation01 = angle01 // ui/ يحركها للترنتيبل
```

- التنفيذ الحالي Canvas بمنظور ثلاثي الأبعاد حقيقي من `RaceSnapshot`:
  طريق من خط المنتصف، عربيات مرتبة بالعمق، ظلال، نيترو/دريفت، مطر،
  وvignette عند تفعيل postEffects. رندر OpenGL ES هيستبدل الداخل
  ورا نفس الواجهة من غير تغيير على ui/.
- `GraphicsSettings` محترمة: `renderScale` رندر داخلي + upscale،
  `shadows/maxShadowCasters`، `particles`، `reflectionMode` (CUBEMAP
  = لمعة/انعكاس أرضية)، `postEffects`.
- `settings.gradle.kts` ملف مشترك: ui/ هيضيف `include(":app")`،
  و`include(":engine", ":render")` يفضل زي ما هو من غير تعارض.

- صوت السباق: `RaceAudioEngine` بيبث توليف `RaceAudioSynth`
  الإجرائي (محرك/انزلاق/نيترو/خبطات/عدّ تنازلي) من غير أصول
  صوتية؛ ui/ يوصل start/stop وupdate/onEvents وحجم الإعدادات.
