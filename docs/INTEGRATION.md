# عقد التكامل بين المحرك والواجهات

ده الملف المشترك اللي الطرفين يبنوا عليه. أي تغيير هنا أو في
`engine/src/main/kotlin/com/abdo/racing/engine/Contracts.kt` لازم اتفاق قبله.

## مين يعمل إيه

- **engine/ + render/ (بودا):** فيزياء، مسار، تصادم، كاميرا، AI، لفات وتوقيت وترتيب،
  **وكل الرندر ثلاثي الأبعاد** — مشهد السباق نفسه وعرض العربية في الجراج
  (إضاءة، خامات، انعكاسات cubemap) بيطلعوا من ريندرر بودا.
- **ui/ (المساعد التاني، Compose):** قوائم، اختيار عربية/مسار، إطار وشاشات
  الجراج والحركة حوالين عرض العربية، إعدادات، شاشة نتيجة، حفظ، صوت واهتزاز.
  ui/ ما بيرسمش المشهد ثلاثي الأبعاد.
- البنية: `engine/` Kotlin نقي (من غير أندرويد، بيتختبر على JVM)،
  و`render/` موديول أندرويد منفصل جنبه للرندر ثلاثي الأبعاد،
  و`ui/` Compose، و`app/` بيجمعهم مع شغل الواجهات.
- الرفع على الريبو من عند بودا؛ ملفات ui/ بتتسلم لعبدو جاهزة وبودا يرفعها على فرع ui/.

## الواجهة بتستخدم المحرك إزاي

```kotlin
val engine = RaceEngine.create(
    RaceConfig(
        mode = RaceMode.QUICK_RACE,       // وضع اللعب صريح، مش مستنتج
        track = TrackCatalog.CITY_LOOP,   // من شاشة اختيار المسار
        playerCar = CarCatalog.SPORT,     // من الجراج
        weather = Weather.CLEAR,          // CLEAR / RAIN (مطر = تماسك أقل)
        surface = SurfaceType.ASPHALT,    // ASPHALT / DIRT / GRAVEL
        opponentCount = 5,                // بيتلغي في TIME_TRIAL وDRIFT
        laps = 3,
        aiSkill = 0.7f,                   // من إعدادات الصعوبة
    )
)

// كل فريم:
engine.step(frameDtSeconds, PlayerInput(steer, throttle, brake, nitro, handbrake))
val snap = engine.snapshot()              // ارسم من دي
val events = engine.drainEvents()
raceRenderView.onEvents(events)           // شرر تصادم/انفجار براميل في الرندر
for (event in events) { /* صوت/اهتزاز/بانر */ }
```

## بيانات الرسم (الريندرر بتاع بودا بيستهلكها، وui/ يعرض الـHUD)

- `snap.trackCenterline` + `snap.roadHalfWidth`: الطريق كشريط حوالين خط المنتصف.
- `snap.cars`: مكان واتجاه وسرعة كل عربية، `isPlayer` للاعب، `drifting` لدخان/علامات، `nitroActive` لشعلة النيترو.
- `snap.camera`: مكان واتجاه وزوم مقترح للريندرر ثلاثي الأبعاد.
- `snap.mode` / `snap.weather` / `snap.surface`: الوضع والطقس والأرضية الحاليين
  (للمطر/الغبار في الريندر ولعرضهم في الـHUD).
- أوضاع اللعب: `RaceMode` = QUICK_RACE / CAREER / TIME_TRIAL / ELIMINATION /
  DRIFT / DAILY_CHALLENGE، وقواعدها كلها شغالة في المحرك:
  TIME_TRIAL سولو ضد الساعة، DRIFT سولو بنقاط انزلاق (`player.driftScore`
  و`player.driftCombo` ١..٥، الخروج عن الطريق بيكسر الكومبو)، ELIMINATION
  بيطرد آخر مركز كل `eliminationIntervalSeconds` (افتراضي ٢٠ث) لحد ما يفضل
  واحد — `snap.nextEliminationInMs` للعدّاد، `snap.aliveCount`،
  `car.eliminated`، وحدث `RaceEvent.CarEliminated`. CAREER نقاطه من
  `CareerPoints.forPosition`، وDAILY_CHALLENGE إعداده الجاهز من
  `DailyChallenge.configFor(year, month, day)` (بذرة ثابتة لليوم).
- الطقس والأرضية بيأثروا في الفيزياء فعلًا: المطر والتراب بيقللوا التماسك
  وبيطوّلوا الفرملة، والـAI بيفرمل بدري على قد التماسك.
- HUD: `player.positionInRace`، `player.lap`/`snap.totalLaps`، `snap.raceTimeMs`، `player.bestLapMs`، `player.nitroTank`، والسرعة `player.forwardSpeed * 3.6` كم/س.
- زمن اللفة الحالية `player.currentLapMs` (صفر في العد التنازلي)، وحالة
  الاتجاه الغلط الثابتة `player.wrongWay` لبنر تحذير (الحدث
  `PlayerWrongWay` بييجي مرة عند الدخول، والرندر بيرسم تحذير أحمر نابض).
- زر «رجّع العربية للمسار»: `engine.resetPlayerToTrack()` بيحط اللاعب على
  خط المنتصف باتجاه القيادة واقف عند آخر تقدم معروف (مفيش كسب مختصر)،
  من غير ما يلمس اللفات/القطاعات، وحدث `PlayerResetToTrack` للصوت/الاهتزاز.
  لا يعمل في العد التنازلي أو بعد النهاية/الإقصاء.
- إيقاف مؤقت: `engine.setPaused(true)` بيجمّد المحاكاة كلها
  (عد تنازلي/توقيت/إقصاء) و`step` بتبقى بلا أثر، والاستئناف ما
  بينطش بزمن الوقفة؛ `snap.paused` للرندر (بيعتّم المشهد) وقائمة
  الإيقاف. إعادة السباق بتصفّر الإيقاف.
- فجوات وترتيب: `car.gapToAheadMeters`/`gapToAheadSeconds` (تقريبي)
  و`car.gapToBehindMeters` من تقدم السباق (المتصدر/الأخير null)،
  و`snap.standings` ترتيب حي/نهائي جاهز لبرج الترتيب وشاشة
  النتيجة (زمن نهائي وأفضل لفة وفجوة عن المتصدر لكل عربية).
- الرندر بيرسم خريطة مصغرة أعلى يمين المشهد من `trackCenterline`
  ومواضع العربيات تلقائيًا؛ ui/ ما بيرسمهاش.
- الأحداث: عدّ تنازلي، انطلاق، لفة كاملة، نهاية، تصادم (قوة الصدمة للصوت/الاهتزاز
  و`position` موضع الصدمة للشرر/هزة الكاميرا)، اتجاه غلط.
- الانزلاق: `car.lateralSpeed` (م/ث بإشارة) و`car.driftIntensity` ٠..١ —
  الرندر بيبني عليهم آثار إطارات دائمة (تتلاشى في ٢٠ث) ودخان إطارات
  متدرج، وui/ يقدر يدرّج صوت الإطارات والاهتزاز عليهم. خطوط سرعة في
  الرندر عند سرعة عالية/نيترو (postEffects).

## وحدات واتفاقات

- المسافات بالمتر، السرعة م/ث، الزوايا راديان (صفر = اتجاه +X، عكس عقارب الساعة موجب).
- المحرك حتمي: نفس البذرة ونفس المدخلات = نفس النتيجة، فإعادة السباق (replay) ممكنة بعدين.
- المحرك ما يعرفش حاجة عن أندرويد ولا الحفظ ولا الصوت؛ دي كلها ui/.

## اللي ui/ محتاجة تسلمه

1. موديول `app` أندرويد (Compose أو Views) بيعتمد على `:engine`.
2. شاشات: رئيسية، اختيار عربية، جراج/ترقيات، اختيار مسار، إعدادات، نتيجة.
3. تحكم لمس (دركسيون/أزرار) و/أو ميلان، بيتحول لـ`PlayerInput`.
4. حفظ التقدم والعملات وأفضل الأزمنة محليًا.
5. إضافة `include(":app")` في `settings.gradle.kts` (ملف مشترك — يتوثق في الـcommit).
6. استضافة سطح عرض الريندرر (السباق والجراج) جوه شاشات Compose — الريندر نفسه بتاع بودا.

## نقاط دخول الرندر (render/)

ui/ يستضيفها في Compose بـ `AndroidView` ويرسم الإطار والـHUD حواليها:

```kotlin
AndroidView(factory = { RaceRenderView(it) })   // ثم setSnapshot(snap) كل فريم
AndroidView(factory = { GarageCarView(it) })    // carSpec / paintColor / rotation01
```

الاتنين بياخدوا `GraphicsSettings` (خاصية `graphicsSettings`) وبيحترموا
`renderScale` والظلال والجسيمات والانعكاسات والـpost effects.
التفاصيل في `render/README.md`. و`settings.gradle.kts` مشترك:
إضافة `include(":app")` من ui/ ما تتعارضش مع `include(":engine", ":render")`.

## الكتالوجات والجراج والشبح (إضافات 2026-12-21 ليلًا)
- `CarCatalog.ALL` بقى ١٢ عربية (فئات `CarClass` وأسعار `priceCoins`،
  البداية مجانية) و`TrackCatalog.ALL` بقى ٨ مسارات، كل مسار له
  `defaultSurface`/`defaultWeather`/`recommendedLaps` للاختيار المسبق في ui/.
  الإضافات كلها بقيم افتراضية و`byId()` للبحث بالمعرف الثابت.
- `Garage.applyUpgrades(spec, levels)`: ٦ ترقيات × ٥ مستويات
  (محرك/تيربو/فرامل/إطارات/نيترو/تخفيف وزن) بتعدل `CarSpec` فعلًا،
  و`Garage.upgradeCost` أسعار متصاعدة، و`RaceRewards` مكافآت عملات
  حسب المركز والوضع (+ بونص نقاط الدريفت). ui/ يملك المحفظة والحفظ.
- شبح أفضل لفة: `GhostRecorder` ياخد snapshot اللاعب كل فريم أثناء
  TIME_TRIAL، و`GhostLap.poseAt(timeMs)` يرجع وضع الشبح مستوفى للرندر،
  و`encode()/decode()` لحفظه في ui/. التسجيل وضعي (pose) مش مدخلات.

## عناصر المسار (إضافة 2026-12-22)
- `snap.trackElements`: ١٢ عنصرًا ثابت الموضع لكل مسار (٤ منحدرات سرعة
  BOOST_PAD، ٤ التقاطات نيترو NITRO_PICKUP، ٤ براميل متفجرة
  EXPLOSIVE_BARREL) مع `active` لحالة إعادة الظهور؛ الرندر بيرسمها
  وui/ يعرض الأحداث. تعطيلها من `RaceConfig.trackElements = false`.
- التأثيرات في المحرك فعلًا: المنحدر دفعة سرعة + نيترو (Cooldown لكل
  عربية)، الالتقاطة تعبّي النيترو وترجع بعد ٨ث، البرميل انفجار يبطّئ
  ويزق ويلف العربية ويرجع بعد ١٢ث. أحداث: `BoostPadHit` /
  `NitroPickup` / `BarrelExploded`، وحقل `car.boostPadActive` لشعلة
  الرندر. إضافات العقد كلها بقيم افتراضية فلا تكسر ui/.

## شخصيات AI والمهنة والتقدم (إضافة 2026-12-22 صباحًا)
- كل منافس له شخصية `AiPersonality` (CLEAN نظيف / AGGRESSIVE عدواني /
  RECKLESS متهور) باينة في `car.aiPersonality` (اللاعب null)؛ الشخصية
  بتأثر فعلًا في التجاوز وجرأة المنعطفات واستخدام النيترو ومعدل أخطاء
  بشرية حتمية بالبذرة (فرملة متأخرة + انحراف توجيه ~ثانية). الميدان
  بيخلط الشخصيات الثلاث بالتناوب من البذرة.
- بطولات المهنة في `Career.kt`: ٤ كؤوس متدرجة (مبتدئين/شوارع/طرق
  وعرة/أبطال) بتغطي المسارات الثمانية، كل جولة إعداد CAREER جاهز من
  `Career.configFor(cup, progress, playerCar)`، وفتح المستوى التالي
  بعد إكمال السابق (`Career.isUnlocked`)، و`CareerProgress.applyResult`
  بيجمع النقاط/الفوز/المنصات. ui/ يعرض ويحفظ، والمكافأة في
  `cupRewardCoins`.
- تقدم اللاعب في `Profile.kt`: `PlayerStats` (سباقات/فوز/منصات/دريفت/
  عملات/XP) مع `applyRace` و`encode()/decode()` للحفظ، ومستويات
  `Progression` (XP لكل مركز ووضع، مستوى لحد ٥٠، نسبة تقدم للشريط)،
  و١٤ إنجازًا في `Achievements` — `newlyEarned(stats, unlockedIds)`
  يرجع الجديد بس عشان ui/ يدفع مكافأته مرة واحدة ويحفظ معرفاته.

## تسوية النتيجة والتحديات الأسبوعية (إضافة 2026-12-22)
- عند نهاية أي سباق ui/ ينادي مرة واحدة
  `RaceSettlement.settle(stats, position, fieldSize, mode, driftScore, unlockedIds)`
  ويرجع `Settlement`: عملات المركز + الدريفت + الإنجازات الجديدة،
  XP، المستوى قبل/بعد (`leveledUp`)، والإحصائيات المحدثة جاهزة للحفظ
  (`updatedStats.encode()`). ui/ يضيف `totalCoins` للمحفظة ويحفظ
  معرفات `newAchievements` عشان ما تتدفعش تاني.
- تحديات أسبوعية في `WeeklyChallenges.forWeek(epochDay / 7)`: ٣ تحديات
  حتمية بمقاييس مختلفة (سباقات/فوز/منصات/دريفت/تحديات يومية)، نفس
  الأسبوع = نفس التحديات لكل اللاعبين من غير سيرفر، و
  `valueFor(metric, weekDelta)` + `progress()/isComplete()` للعرض.

## الحفظ الموحّد والتخصيص والمكافأة اليومية (إضافة 2026-12-22)
- ui/ يحفظ `SaveGame.encode()` في ملف/DataStore واحد ويسترجع بـ
  `SaveGame.decode(text)`؛ لو رجع null (ملف تالف/إصدار أحدث) يحتفظ
  بالملف القديم نسخة احتياطية وما يمسحش تقدم اللاعب.
- الشراء كله من المحرك: `buyCar` / `buyUpgrade` / `buyCustom` /
  `equipCustom` / `selectCar` ترجع SaveGame جديد أو null (عملات ما
  تكفيش/مملوك/آخر مستوى)، و`effectiveSpec(carId)` هو الـ CarSpec
  اللي يتبني بيه السباق بعد الترقيات. التخصيص من `CustomCatalog`
  (PAINT/WHEELS/SPOILER/DECAL/NEON، ألوان ARGB للدهان والنيون)
  والرندر يقرأ `garage[carId].equippedOption(slot)`.
- `recordBestLap(trackId, lapMs)` يسجل بس لو أسرع من المحفوظ،
  و`claimDailyReward(epochDay)` مكافأة يومية بسلسلة لحد ٧ أيام
  (null لو اتاخدت النهاردة). تسوية السباق: ui/ يضيف totalCoins
  لـ save.coins ويحدّث stats/unlockedAchievementIds من Settlement.

## الأجواء والضرر البصري (إضافة 2026-12-22)
- كل مسار له `defaultTimeOfDay` (DAY/SUNSET/NIGHT) وui/ يعرضه في
  اختيار المسار؛ اللاعب يغيّره بـ `RaceConfig.timeOfDay` (null =
  افتراضي المسار). الضباب `snap.fogDensity` ٠..١ محلول من وقت
  اليوم + المطر، أو صريحًا من `RaceConfig.fogDensity`.
- `car.damage` ٠..١ ضرر بصري من التصادمات والبراميل؛ الرندر
  بيخبط ويدخّن على قدّه، والفيزياء ما بتتأثرش. ui/ يقدر يعرض
  مؤشر حالة عربية من نفس الحقل.

## قطاعات التوقيت وأوضاع الكاميرا (إضافة 2026-12-23)
- قطاعات S1/S2/S3 من تقدم اللفة (ثلث/ثلثين/خط النهاية)، مستقلة عن
  قطاعات التحقق الثمانية: `car.currentSector` ١..٣،
  `car.lastSectorMs`، `car.bestSectorMs` (٣ قيم، null = لسه)،
  `car.lastSectorDeltaMs` (سالب = أسرع من أفضل سابق)، وحدث
  `RaceEvent.SectorCompleted` لكل عربية — لبانر «S2 -0.4s» في HUD
  خصوصًا ضد الوقت. أول لفة بتشمل مشوار الشبكة لخط البداية زي زمن
  اللفة نفسه؛ إعادة العربية للمسار ما بتكسبش ولا تخسر قطاع.
- الكاميرا: `engine.cycleCameraMode()` بيلف CHASE ← CHASE_FAR ← HOOD
  (أو `setCameraMode`)، و`snap.camera.mode` للرندر — HOOD بيخفي جسم
  عربية اللاعب ويرسم كبوت، وCHASE_FAR بيبعد ويوسّع الرؤية. الاختيار
  بيصمد بعد إعادة السباق. تحديث الكاميرا بقى جوه خطوة المحاكاة
  الثابتة، فإحساسها ما بيتغيرش بعدد مرات طلب snapshot.

## السحب الهوائي وصوت المحرك (إضافة 2026-12-23)
- `car.slipstream01` ٠..١: قوة السحب الهوائي من العربية اللي قدامك
  (٤..٢٨م وراها ومحاذيها وعلى سرعة). الفيزياء مطبقاه فعلًا: سحب
  هواء أقل وسرعة قصوى +٦٪ كحد أقصى، فالتقرب من اللي قدامك بيجهز
  تجاوز من غير ما يلغي النيترو. ui/ يعرض مؤشر رياح/«سحب!» من نفس
  الحقل، والرندر بيرسم خطوط هواء وقت السحب.
- `car.engineRpm01` ٠..١ (خامل..خط أحمر) و`car.gear` ١..٦
  (٠ = ريفرس): لصوت المحرك (pitch على rpm) وشريط لفات/رقم غيار في
  HUD. مشتقة من السرعة والغيار والبنزين، فبتطلع وتنزل مع كل نقلة.

## انطلاقة الشبكة (إضافة 2026-12-23)
- وقت العد التنازلي `car.engineRpm01` بيتبع البنزين فعلًا (اللاعب)
  أو هدف تزويد الـAI، فشريط اللفات وصوت المحرك بيعلّموا الانطلاقة.
- عند الأخضر كل عربية بتتدرج من لفاتها الممسوكة: المنطقة الحلوة
  ٠.٦٢..٠.٨٢ = `StartQuality.PERFECT` (تسارع +٣٥٪ لمدة ١.٢ث)،
  الأكتاف `GOOD` (+١٥٪، ٠.٩ث)، البنزين على الآخر = عجل بيلف في
  مكانه والخامل = العربية بتتخنق (الاتنين `POOR` وتسارع أضعف لحظة).
  عد تنازلي أقصر من ٠.٥ث (معاينة) ما بيتدرجش (`NONE`).
- `car.startQuality` و`car.launching` في الـsnapshot، وحدث
  `RaceEvent.RaceStart(carId, quality)` مرة لكل عربية — ui/ يعمل
  بانر «انطلاقة مثالية!» للاعب من دول. إضافات بقيم افتراضية.

## طقس ديناميكي (إضافة 2026-12-23)
- اختياري: `RaceConfig.dynamicWeather = true` بيقلب الطقس
  CLEAR ↔ RAIN أثناء السباق على جدول حتمي بالبذرة، متوسطه
  `weatherChangeSeconds` (افتراضي ٧٥ث، اهتزاز ±٣٥٪، حد أدنى ١٥ث).
  مقفول افتراضيًا، فالسباق ثابت الطقس زي ما هو بالظبط.
- `snap.weather` هو الطقس الحالي فعلًا (بيتغير)، و`snap.wetness01`
  ٠..١ بلل الطريق: بيزيد في ~٢٠ث مطر وينشف في ~٤٠ث. التماسك
  وفرملة الـAI والضباب بيتبعوا البلل تدريجيًا، مش قفزة مع القلبة.
- توقع للـHUD: `snap.upcomingWeather` + `snap.weatherChangeInMs`
  (null في الطقس الثابت أو بعد النهاية) لبانر «مطر جاي»، وحدث
  `RaceEvent.WeatherChanged(weather)` عند القلبة للصوت/البانر.
- الرندر بيغمّق الأسفلت ويرش رذاذ ورا العجل على قد البلل، وخطوط
  المطر بتكتر كل ما الطريق يبتل. إضافات بقيم افتراضية.

## إعادة السباق Replay (إضافة 2026-12-23)
- كل سباق بيتسجل افتراضيًا (`RaceConfig.recordReplay = true`): مدخلات
  اللاعب كل خطوة ثابتة 120Hz بعد تقريبها لخطوات ١٪ (الفيزياء نفسها
  بتشتغل بالمقرب، فالتسجيل مطابق للي اتحاكى بالظبط)، والإعدادات
  الكاملة معاه — عربية مطوّرة من الجراج ومسار غير كتالوجي بيتلعبوا
  زي ما كانوا. الإيقاف المؤقت ما بيتسجلش (الإعادة بتتخطى زمن
  الوقفة)، وإعادة العربية للمسار بتتسجل، والكاميرا اختيار عرض حر
  وقت التشغيل. إيقاف التسجيل من `recordReplay = false`.
- بعد السباق (أو أثناءه) ui/ ياخد `engine.replay()` ويحفظ
  `replay.encode()` نصًا مضغوطًا (RLE؛ سباق ٣ دقائق بضعة KB) في أي
  مكان، ويسترجعه بـ `RaceReplay.decode(text)` — ملف تالف/مقصوص/
  إصدار أحدث بيرجع null (عدد خطوات + بصمة تحقق) فما يتلعبش سباق
  مختلف بالغلط.
- التشغيل: `RaceReplayPlayer(replay)` بيتمشى بـ `step(frameDt)` زي
  السباق الحي ويدي `snapshot()`/`drainEvents()` لنفس
  `RaceRenderView` والبانرات/الصوت، و`progress01`/`isFinished`
  لشريط تقدم، وسرعة التشغيل بضرب frameDt من ui/. إعادة السباق
  بتبدأ تسجيل جديد. إضافات بقيم افتراضية فلا تكسر ui/.
