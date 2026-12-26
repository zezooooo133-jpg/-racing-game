# ملاحظات التكامل — شغل الواجهات (ui/ + app/)

آخر تحديث: 21 ديسمبر 2026. مبني على `boda/engine` @ `dc10524`.

## اللي اتسلّم

- موديول `app/` كامل: كل الشاشات، الحفظ، الترقيات، التحكم باللمس، حاوية الرندر.
- `app` = `com.abdo.racing.app` (namespace و applicationId).
- `compileSdk 35`, `minSdk 26`, `targetSdk 35`, JDK 17, build-tools 36.1.0.
- بيعتمد على `:engine` و `:render`.

## الملف المشترك الوحيد اللي اتلمس

`settings.gradle.kts` — سطر واحد:

```kotlin
include(":engine", ":render", ":app")
```

لازم يتذكر في رسالة الـcommit. مفيش أي ملف مشترك تاني اتلمس: `build.gradle.kts` في الروت زي ما هو،
و`gradle.properties` زي ما هو. بلوجن الـCompose متعرّف بإصداره جوه `app/build.gradle.kts` نفسه
(`org.jetbrains.kotlin.plugin.compose` 2.0.21) عشان مانلمسش الروت.

## البناء

```bash
echo "sdk.dir=/path/to/android-sdk" > local.properties
# مفيش مفتاح توقيع ولا كلمة سر في الريبو؛ نسخة التجربة بتتوقع بمفتاح debug بتاع الجهاز.
./gradlew :app:assembleDebug
```

الـAPK: `app/build/outputs/apk/debug/app-debug.apk`.

## حاوية الرندر — السطر الوحيد اللي محتاج منك

الحاوية جاهزة في `app/.../ui/render/RenderSurface.kt`:

```kotlin
fun interface RenderSurfaceFactory { fun createView(context: Context): View }
object RenderBridge { var factory: RenderSurfaceFactory? }
```

- لو `RenderBridge.factory == null` الشاشة بترسم بديل مؤقت (منظر 2D من فوق من نفس `RaceSnapshot`).
- أول ما `render/` يبعت أي `View` (GLSurfaceView/SurfaceView/TextureView) وتسجّله مرة واحدة:

```kotlin
RenderBridge.factory = RenderSurfaceFactory { ctx -> MyRaceSurface(ctx) }
```

كل مكان فيه `RenderSurfaceSlot` بيقلب على الحقيقي فورًا: شاشة السباق والجراج.
الحاوية بتستضيف الـView من خلال `AndroidView`، فالـlifecycle (create/resize/pause/destroy)
والتخطيط والـclipping بيتحلّوا من Compose. مفيش أي حالة شاشة متخزنة في الحاوية نفسها،
فتبديل السطح مش بيفقد حالة الشاشة اللي حواليه.

**اللي محتاجينه من `render/` لما يوصل:** دالة واحدة بترجع `View`، وبس. لو محتاج
`RaceSnapshot` و`GraphicsSettings` كل فريم، خدهم من `GameState.session.snapshot` و
`game.settings.graphics` وادفعهم للسطح من برّه.

## اللي أنا ضفته ومش في العقد (وسببه)

| نوع | مكانه | ليه |
|---|---|---|
| `CarMeta` | `data/CarMeta.kt` | السعر، اللون، اللمسة الفنية، والـtier — بيانات عرض ومتجر، مش فيزياء. مفتاحها `CarSpec.id` من `CarCatalog`. مفيش نسخة تانية من أرقام الفيزياء. |
| `CarUpgrades` + `CarTuning` | `data/Tuning.kt` | الترقيات بتطلع `CarSpec` معدّل (`spec.copy(...)`) وبس. المحرك مش عارف حاجة عن الترقيات. |
| `GameMode` | `data/GameModes.kt` | كل وضع بيحط `RaceMode` + `Weather` + `SurfaceType` + عدد المنافسين + اللفات. تلات أوضاع شغالة: سباق سريع، ضد الساعة، سباق مطر. |
| `Progression` | `data/Progression.kt` | عملات، XP، مستويات، وفتح عربيات/مسارات. |
| `SaveSchema` v1 | `data/SaveSchema.kt` | حفظ JSON بإصدار + سلسلة migrations. |
| `PreviewAngle` | `ui/render/CarPreview.kt` | زاوية الكاميرا لعرض العربية — قرار عرض. |

## الترقيات → `CarSpec` (بالأرقام)

`CarTuning.apply(spec, upgrades)` بيعمل copy لـ:
`maxSpeed ×(1+0.022×engine)`, `acceleration ×(1+0.045×turbo)`,
`brakePower ×(1+0.040×brakes)`, `grip ×(1+0.020×tires) ≤ 1`, `steerRate ×(1+0.012×tires)`.
٥ مستويات لكل جزء، فالعربية المطوّرة بالكامل ≈ +11% سرعة قصوى. المحرك بيلاقي `CarSpec` عادي.

## الحفظ

`progress.json` في `filesDir`، كتابة ذرّية (tmp + rename)، إصدار `schemaVersion = 1`.
كل قراءة بـ`opt*` مع default، فأي حقل جديد مش بيكسر حفظ قديم. ملف تالف بيتحفظ جانبًا
كـ`progress.corrupt.json` واللعبة تفتح على حفظ جديد بدل ما تقع.

## ملاحظات على المحرك

ثلاث ملاحظات من قراءة كود `engine/` الحالي (`boda/engine` @ `dc10524`). مكتوبة هنا لأن الواجهة
ما تقدرش تفتح issue في الريبو.

1. **ساعة السباق بتجري أبطأ ٤٪.** في `RaceSimulation.fixedStep`: `raceTimeMs += (dt * 1000f).toLong()`
   و`dt = 1f / 120f`. يعني ٨.٣٣ مللي بتتقصّ لـ٨ مللي في كل خطوة، و١٢٠ خطوة في الثانية
   بتطلع ٩٦٠ مللي بدل ١٠٠٠. كل زمن لفة في اللعبة أقصر بحوالي ٤٪: لفة ٧٤ ثانية تتسجّل ٧١.
   الحل: عدّاد خطوات، `raceTimeMs = stepCount * 1000L / 120L`.
   لحد ما يتصلح، أي وقت بيظهر في الواجهة هو رقم المحرك نفسه ومش مضمون.

2. **الكاميرا بتتحدّث مرة كل فريم مش كل خطوة.** `camera.update()` بتتنادى جوه `snapshot()`،
   اللي بتشتغل مرة كل فريم مرسوم، لكن بتبعت لها `FIXED_DT` ثابت. يعني نعومة الكاميرا بتتبع
   معدل الفريمات مش معدل المحاكاة، ونفس السباق بيتلعب غير على ٦٠ إطار وغير على ١٤٤.
   الحل: تحديث الكاميرا جوه `fixedStep`، و`snapshot` تقرا بس.

3. **المنافسين بيتاخدوا عشوائي من الكتالوج كله.** في `reset()` عربية كل منافس بتتاخد
   `CarCatalog.ALL[random.nextInt(...)]`، فاللاعب على عربية البداية ممكن يلاقي جنبه عربية خارقة.
   الصعوبة بقت حظ مش مهارة. المقترح: اختيار المنافسين من نطاق حوالين تقييم عربية اللاعب،
   و`aiSkill` هي اللي تحمل الصعوبة.

## نواقص/مخاطر لازم تتقال

1. **الرندر مش موجود**، فشاشة السباق بترسم منظر 2D من فوق من نفس `RaceSnapshot`. بديل موسوم، مش الرندر النهائي.
2. **مطلوب تغيير في العقد — أزمنة اللفات:** `CarSnapshot` فيه `bestLapMs` و`lastLapMs` بس.
   الواجهة بتجمع أزمنة اللفات من أحداث `LapCompleted`، وده بيشتغل في سباق كامل من أوله لآخره،
   لكنه بيفقد أي لفة قبل استئناف أو إعادة تشغيل الجلسة.
   **المطلوب من بودا:** `lapTimesMs: List<Long>` على `CarSnapshot` (أو على `RaceSnapshot` للاعب)،
   مصدره المحرك نفسه، عشان شاشة النتيجة والـreplay يبقوا صح بعد أي استئناف.
3. **الطقس/الأرضية** بيتبعتوا للمحرك وبيأثروا على الفيزياء، لكن الـHUD لسه مش بيعرض شيب للطقس.
4. **التحكم بالميلان** مش موجود (أزرار بس). `PlayerInput` جاهز لأي مصدر تاني.
5. **الأصوات** مش موجودة، فمفيش إعدادات صوت (مش عايزين إعداد بيعمل لا شيء).
6. **مفيش جهاز** في بيئة البناء، فالـAPK اتأكد إنه موقّع وسليم بـapksigner/aapt2، ومحدش جرّبه على موبايل فعلي.
