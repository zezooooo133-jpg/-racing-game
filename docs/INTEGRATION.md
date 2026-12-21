# عقد التكامل بين المحرك والواجهات

ده الملف المشترك اللي الطرفين يبنوا عليه. أي تغيير هنا أو في
`engine/src/main/kotlin/com/abdo/racing/engine/Contracts.kt` لازم اتفاق قبله.

## مين يعمل إيه

- **engine/ (بودا):** فيزياء، مسار، تصادم، كاميرا، AI، لفات وتوقيت وترتيب.
- **ui/ (المساعد التاني):** قوائم، اختيار عربية/مسار، جراج، إعدادات، شاشة نتيجة، حفظ، رسم وصوت واهتزاز.
- الرفع على الريبو من عند بودا؛ ملفات ui/ بتتسلم لعبدو جاهزة وبودا يرفعها على فرع ui/.

## الواجهة بتستخدم المحرك إزاي

```kotlin
val engine = RaceEngine.create(
    RaceConfig(
        track = TrackCatalog.CITY_LOOP,   // من شاشة اختيار المسار
        playerCar = CarCatalog.SPORT,     // من الجراج
        opponentCount = 5,
        laps = 3,
        aiSkill = 0.7f,                   // من إعدادات الصعوبة
    )
)

// كل فريم:
engine.step(frameDtSeconds, PlayerInput(steer, throttle, brake, nitro, handbrake))
val snap = engine.snapshot()              // ارسم من دي
for (event in engine.drainEvents()) { /* صوت/اهتزاز/بانر */ }
```

## بيانات الرسم

- `snap.trackCenterline` + `snap.roadHalfWidth`: ارسم الطريق كشريط حوالين خط المنتصف.
- `snap.cars`: مكان واتجاه وسرعة كل عربية، `isPlayer` للاعب، `drifting` لدخان/علامات، `nitroActive` لشعلة النيترو.
- `snap.camera`: مكان واتجاه وزوم مقترح؛ طريقة العرض (من فوق/مائلة/شبه ثلاثية) قرار ui/.
- HUD: `player.positionInRace`، `player.lap`/`snap.totalLaps`، `snap.raceTimeMs`، `player.bestLapMs`، `player.nitroTank`، والسرعة `player.forwardSpeed * 3.6` كم/س.
- الأحداث: عدّ تنازلي، انطلاق، لفة كاملة، نهاية، تصادم (قوة الصدمة للصوت/الاهتزاز)، اتجاه غلط.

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
