# عقد التكامل: الواجهات ↔ الرندر والمحرك

آخر تحديث: 25 ديسمبر 2026. مبني على `boda/engine` @ `cad17e96` + شغل الواجهات (فرع `boda/engine` محليًا، الـ`ui` مش مدفوع).

الملف ده مكتوب عشان أي حد يشتغل على `engine/` أو `render/` من غير ما يبص على كود `app/`.

## مين بيملك إيه

| الحاجة | الطرف |
|---|---|
| الفيزياء، المسار، التصادم، الكاميرا، الـAI، اللفات والترتيب | `engine/` |
| كل الرسم: مشهد السباق، عرض العربية في الجراج، أي حاجة ثلاثية الأبعاد | `render/` |
| الشاشات، التنقل، الحفظ، الترقيات، الصوت، الاهتزاز، الـHUD، النصوص والعربي | `app/` |

الملف المشترك الوحيد اللي الواجهات لمسته: `settings.gradle.kts` (سطر `include(":engine", ":render", ":app")`). أي ملف تاني مشترك يتفق عليه قبل ما حد يلمسه.

## السيم — نقطة التلامس الوحيدة

`app/src/main/java/com/abdo/racing/app/ui/render/EngineRender.kt` هو الملف الوحيد في `app/` اللي بيستورد `com.abdo.racing.render`. أي تغيير في واجهة الرندر بيوقف على الملف ده وبس.

فيه اتنين hosts:

```kotlin
RaceRenderHost(context, snapshot = { RaceSnapshot }, graphics = { GraphicsSettings })
GarageRenderHost(context, spec = { CarSpec }, paint = { Int }, graphics = { GraphicsSettings }, modelPath = String?)
```

- `RaceRenderHost` بيدفع `view.graphicsSettings` و`view.setSnapshot(snapshot)` كل فريم.
- `GarageRenderHost` بيدفع `carSpec`, `paintColor`, `graphicsSettings`, و`rotation01` (دورة كاملة كل ~4.5 ثانية).
- الاتنين بيدفعوا مرة واحدة عند التركيب (`onAttachedToWindow`) عشان أي شاشة ثابتة تطلع مش فاضية، وبعدها كل فريم من `Choreographer`.
- الاتجاه واحد: الرندر بياخد snapshot وبيرسم. الواجهة ما بتقرأش أي حالة من الرندر.

الملكية: `RenderBridge` في `ui/render/RenderSurface.kt` بيسجّل السطح بملكية (owner). الشاشة بتعمل `attach` للـhost بتاعها و`detach(owner)` بس لو هي اللي لسه مالكة، فشاشة داخلة مش بتشيل سطح الشاشة اللي بعدها. لو مفيش رندر متسجل، `RenderSurfaceSlot` بيعرض بديل 2D مرسوم من نفس الـ`RaceSnapshot` (ده اللي بيظهر في الاختبارات بس؛ البيلد بيسجل الرندر الحقيقي).

### الحاجات اللي الواجهة بتعدّلها في الـsnapshot قبل الرسم

1. **الزوم:** `zoom × (1 + 0.22 × speed01)`، و`speed01 = |forwardSpeed| / 62` محدود 0..1، والنتيجة محدودة 0.6..1.6. ده إحساس السرعة عندنا، مش في المحرك، فلو المحرك بقى يعملها قول لنا نشيلها.
2. **تأطير الشاشة:** `FRAME_SCALE = 1.45`، تكبير السطح حول حده السفلي لأن الرندر بيحط الأفق عند 52% من الارتفاع، والتكبير بينزّله لـ~35% فيملا الطريق باقي الشاشة. **لو غيّرت موضع الأفق عندك، بلّغنا نشيل الـ`FRAME_SCALE`** وإلا اللقطة تطلع مكبّرة زيادة.

## الكاميرا: HOOD مش شغالة

لقطة من موضع الكابوت طلعت مكسورة، مش ناقصة بس: سقف العربية بيظهر مستطيل أسود في التلت الأسفل، وعلامات الحارة بتطفو مقطوعة عن الطريق وبزاوية مش مطابقة للسطح. السبب إن إسقاط الطريق والعلامات في `RaceRenderView` معمول من مسافة مطاردة ثابتة، فالكاميرا اللي على الكابوت مش بتلاقي طريق تحتها.

عندنا دلوقتي:
- `EngineRaceRunner.setCameraMode` بيرفض `HOOD` ويرجّعه `CHASE` (`core/RaceRunner.kt`)، ومفيش أي زر في اللعبة بيختار كاميرا أصلاً.
- الـharness مش بيصوّر HOOD.

لو عايز نرجّعها: الطريق والعلامات لازم يترسموا من موضع الكاميرا نفسه، مش من مسافة مفترضة.

## اللي الواجهة بتطلبه من الرندر (بالترتيب)

1. **مسار mesh لكل عربية في `RaceRenderView`.** المفتاح موجود: `CarSnapshot.specId` في الـsnapshot. الواجهة مش محتاجة تضيف حاجة، ومش عايزين نعرف حاجات الـmesh من جوه.
2. **إصلاح `drawGlbMesh` مع node transforms.** اتجرب بـKhronos ToyCar (CC0-1.0) وطلع مثلثات متفرقة بدل الموديل.
3. **geometry على جانب الطريق:** حواجز، كيرب بعد حرف الأسفلت، شجر، لافتات، مدرجات.
4. **pass إضاءة:** ظلال، انعكاس، وعمق. الرندر الحالي canvas 2D بإسقاط، ومفيش depth buffer.

## الأصول

- مكان الموديلات: `app/src/main/assets/models/` — **فاضي دلوقتي**. مفيش أي GLB في الـAPK (اللي دخل تجربة اتشال، وملاحظة الترخيص محفوظة في `assets-test/README.md`).
- الأسماء اللي `AssetCatalog` في `render/GlbLoader.kt` بيستخدمها، ومش بنغيّرها:
  - عربيات: `sports_car.glb`, `sports_car_lowpoly.glb`, `sedan.glb`, `audi_r8.glb`
  - جراج: `porsche_911.glb`
  - مسار: `city_roads.glb`, `city_lights.glb`, `tunnel.glb`, `tree.glb`, `gas_station.glb`, `police_station.glb`
- لو الملف ناقص، الجراج بيرجع للجسم المرسوم (`GlbLoader.loadFromAssets` بترجع null و`GarageCarView` بترسم الـbody). متأكدين من المسار ده بالكود.
- **مفيش نت:** البيلد مفيهوش `INTERNET` (الصلاحية الوحيدة `VIBRATE`). أي أصل لازم يكون جوه الـAPK أو في Release المستخدم بيثبته؛ مفيش تحميل وقت التشغيل.
- **الصوت** بيتولّد في الكود (`audio/RaceSynth.kt`)، مفيش ملفات صوت. **الخطوط** في `res/font` (Tajawal + Changa) وبتتحمّل من الـresources مش من assets.

## الاتجاه والنصوص

- المانيفست: `screenOrientation="sensorLandscape"`، والـactivity بتخفي الـsystem bars (immersive sticky). الرندر بيملا أي سطح بياخده، وميفترضش وجود شريط حالة.
- كل كلمة ورقم بيتكتبوا في Compose مش في الرندر: عربي RTL، أرقام غربية، خط Tajawal. الرندر ما بيرسمش نص ولا أرقام.

## إيه اللي مش حقيقي (بصراحة)

1. الرندر canvas 2D: مفيش إضاءة، ظلال، انعكاسات، ولا depth buffer.
2. مفيش موديل عربية على الحلبة (الـfindings فوق).
3. مفيش geometry جانب الطريق: العالم = طريق + أرض + سما.
4. HOOD مش متاحة للاعب.
5. `ScriptedRaceRunner` بديل للاختبارات واللقطات بس؛ البيلد بيستخدم `RealRaceRunnerFactory`.
6. الحفظ `progress.json` بـ`schemaVersion = 1` في `filesDir` (كتابة ذرّية). مفيش اعتماد على `SaveGame` من المحرك، وده عمد: المحرك يكسب طبقة البيانات في migration متعمدة، مش دلوقتي.
7. مفيش تجربة على جهاز حقيقي في بيئة البناء: التحقق بـ`apksigner`/`aapt2` + لقطات Robolectric.

## البناء

```bash
echo "sdk.dir=/path/to/android-sdk" > local.properties
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
```

`com.abdo.racing.app`، `compileSdk 35`, `minSdk 26`, `targetSdk 35`, JDK 17, build-tools 36.1.0. مفتاح التوقيع مش في الريبو.

## الأربع findings — المرجع

الملخص فوق في قسم «اللي الواجهة بتطلبه من الرندر» هو نفسه الـissue المفتوح: [issue #1](https://github.com/zezooooo133-jpg/-racing-game/issues/1). الترتيب المطلوب: mesh path، إصلاح `drawGlbMesh`، geometry جانب الطريق، الإضاءة.
