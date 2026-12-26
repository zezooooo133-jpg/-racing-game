package com.abdo.racing.app.ui

import androidx.compose.runtime.staticCompositionLocalOf
import com.abdo.racing.app.core.Language

/**
 * All UI copy in one place, Arabic first. Keeping the strings in Kotlin (rather
 * than res/values) lets the in-game language switch flip instantly without
 * restarting the activity, which matters for a settings screen that must show
 * its own effect immediately.
 */
class Strings(val language: Language) {

    private fun t(ar: String, en: String): String = if (language == Language.AR) ar else en

    val isArabic: Boolean get() = language == Language.AR

    // ---- shell ----
    val appName get() = t("على الآخر", "Flat Out")
    val appTagline get() = t("سرعة · تحكم · تحدي", "Speed · Control · Challenge")

    // ---- menu ----
    val startRace get() = t("ابدأ السباق", "Start race")
    val garage get() = t("الجراج", "Garage")
    val cars get() = t("المعرض", "Showroom")
    val settings get() = t("الإعدادات", "Settings")
    val track get() = t("المسار", "Track")
    val mode get() = t("الوضع", "Mode")
    val weather get() = t("الطقس", "Weather")
    val weatherClear get() = t("صحو", "Clear")
    val weatherRain get() = t("مطر", "Rain")
    val soon get() = t("قريبًا", "Soon")
    val doneToday get() = t("خلصت النهاردة", "Done today")
    val framesLabel get() = t("عدّاد الإطارات", "Frame counter")
    val framesDesc get() = t("قياس حقيقي لزمن الإطار على الجهاز (نسخة تجريبية)", "Real frame time on this device (debug builds)")
    val careerTitle get() = t("المهنة", "Career")
    val careerSubtitle get() = t("أربع كؤوس، نقاط في كل جولة، والكأس اللي بعدها بيفتح لما تخلص اللي قبلها", "Four cups. Points every round, and each cup opens the next")
    val careerRounds get() = t("جولات", "rounds")
    val careerPoints get() = t("نقاط", "points")
    val careerRound get() = t("الجولة", "Round")
    val careerStartRound get() = t("ابدأ الجولة", "Start round")
    val careerCupDone get() = t("الكأس خلص", "Cup complete")
    val careerLocked get() = t("مقفول", "Locked")
    val careerCupReward get() = t("مكافأة الكأس", "Cup reward")
    val careerOffroad get() = t("طرق وعرة", "Off-road")
    val careerNextRound get() = t("الجولة الجاية", "Next round")
    val change get() = t("تغيير", "Change")
    val level get() = t("المستوى", "Level")
    val coins get() = t("العملة", "Coins")
    val xp get() = t("خبرة", "XP")
    val selectedCar get() = t("العربية المختارة", "Your car")
    val rating get() = t("التقييم", "Rating")
    val lapsLabel get() = t("لفات", "laps")

    // ---- modes ----
    val modeQuickRace get() = t("سباق سريع", "Quick race")
    val modeTimeTrial get() = t("ضد الساعة", "Time trial")
    val modeQuickRaceDesc get() = t("٥ منافسين على المضمار", "5 rivals on track")
    val modeTimeTrialDesc get() = t("لوحدك، اقطع أفضل زمن", "Alone, beat the clock")

    // ---- car stats ----
    val statSpeed get() = t("السرعة القصوى", "Top speed")
    val statAccel get() = t("التسارع", "Acceleration")
    val statBrake get() = t("الفرامل", "Braking")
    val statGrip get() = t("التحكم", "Handling")

    // ---- car select ----
    val choose get() = t("اختيار", "Select")
    val chosen get() = t("مختارة", "Selected")
    val owned get() = t("في الجراج", "Owned")
    val unlockFor get() = t("فتح", "Unlock")
    val notEnoughCoins get() = t("عملاتك مش كفاية", "Not enough coins")
    val needsLevel get() = t("يتطلب المستوى", "Requires level")
    val carsTitle get() = t("اختار عربيتك", "Pick your car")
    val carsSubtitle get() = t("كل عربية ليها شخصية مختلفة على الأسفلت", "Every car drives differently")

    // ---- garage ----
    val garageTitle get() = t("الجراج", "Garage")
    val garageSubtitle get() = t("طوّر عربياتك بالعملات اللي كسبتها", "Spend what you won on your cars")
    val upgrades get() = t("الترقيات", "Upgrades")
    val upgrade get() = t("ترقية", "Upgrade")
    val maxed get() = t("أقصى مستوى", "Maxed")
    val levelShort get() = t("مستوى", "Lv")
    val setAsCurrent get() = t("خليها عربيتك", "Make it my car")
    val currentCar get() = t("عربيتك الحالية", "Current car")
    val nextLevel get() = t("المستوى الجاي", "Next level")
    val upgradePartEngine get() = t("المحرك", "Engine")
    val upgradePartTurbo get() = t("التيربو", "Turbo")
    val upgradePartBrakes get() = t("الفرامل", "Brakes")
    val upgradePartTires get() = t("الإطارات", "Tyres")
    val upgradePartEngineDesc get() = t("سرعة قصوى أعلى", "Higher top speed")
    val upgradePartTurboDesc get() = t("تسارع أسرع", "Faster acceleration")
    val upgradePartBrakesDesc get() = t("فرملة أقوى", "Stronger braking")
    val upgradePartTiresDesc get() = t("تحكم أفضل", "Better grip")
    val upgradePartNitro get() = t("النيترو", "Nitro")
    val upgradePartNitroDesc get() = t("دفعة أطول وأقوى", "Longer, stronger boost")
    val upgradePartWeight get() = t("الوزن", "Weight")
    val upgradePartWeightDesc get() = t("أخف يعني تسارع وفرملة أحسن", "Lighter: quicker to accelerate, quicker to stop")

    // ---- settings ----
    val settingsTitle get() = t("الإعدادات", "Settings")
    val sectionGeneral get() = t("عام", "General")
    val sectionGraphics get() = t("الجرافيك", "Graphics")
    val sectionAudio get() = t("الصوت", "Audio")
    val masterVolume get() = t("مستوى الصوت", "Master volume")
    val effectsVolume get() = t("المؤثرات", "Effects")
    val muteAll get() = t("كتم الصوت", "Mute")
    val muteAllDesc get() = t("يقفل كل الأصوات", "Silences everything")
    val sectionAbout get() = t("عن اللعبة", "About")
    val languageLabel get() = t("اللغة", "Language")
    val arabic get() = t("العربية", "Arabic")
    val english get() = t("الإنجليزية", "English")
    val speedUnit get() = t("وحدة السرعة", "Speed unit")
    val unitKph get() = t("كم/س", "km/h")
    val unitMph get() = t("ميل/س", "mph")
    val quality get() = t("الجودة", "Quality")
    val qualityAuto get() = t("تلقائي", "Auto")
    val qualityLow get() = t("منخفض", "Low")
    val qualityMedium get() = t("متوسط", "Medium")
    val qualityHigh get() = t("عالي", "High")
    val qualityAutoDesc get() = t("اللعبة تختار أنسب مستوى لجهازك", "The game picks for your device")
    val qualityLowDesc get() = t("أخف على البطارية والأداء", "Lightest on battery")
    val qualityMediumDesc get() = t("التوازن الموصى به", "Recommended balance")
    val qualityHighDesc get() = t("أعلى تفاصيل، يحتاج جهاز قوي", "Most detail, needs a strong phone")
    val particles get() = t("الجسيمات", "Particles")
    val particlesDesc get() = t("خطوط سرعة وشرار على الشاشة", "Speed lines and sparks")
    val postFx get() = t("تأثيرات الصورة", "Post effects")
    val postFxDesc get() = t("توهج وتظليل سينمائي", "Glow and cinematic shading")
    val haptics get() = t("الاهتزاز", "Haptics")
    val hapticsDesc get() = t("اهتزاز خفيف عند الصدمات واللفات", "A pulse on hits and laps")
    val reducedMotion get() = t("تقليل الحركة", "Reduce motion")
    val reducedMotionDesc get() = t("انتقالات أهدى بدون حركة زيادة", "Calmer transitions")
    val resetProgress get() = t("إعادة ضبط التقدم", "Reset progress")
    val resetProgressDesc get() = t("يمسح العملات والترقيات وأفضل الأزمنة", "Clears coins, upgrades and records")
    val resetConfirmTitle get() = t("متأكد؟", "Are you sure?")
    val resetConfirmBody get() = t("ده هيمسح كل تقدمك وترقياتك وأفضل أزمنتك. مش ممكن ترجع.", "This erases your coins, upgrades and records. It cannot be undone.")
    val confirm get() = t("امسح", "Erase")
    val cancel get() = t("إلغاء", "Cancel")
    val offlineNote get() = t("اللعبة شغالة من غير إنترنت ومن غير حساب", "Offline, no account needed")
    val version get() = t("الإصدار", "Version")

    // ---- race HUD ----
    val lap get() = t("لفة", "Lap")
    val position get() = t("المركز", "Pos")
    val of get() = t("من", "of")
    val pause get() = t("إيقاف", "Pause")
    val paused get() = t("اللعبة متوقفة", "Paused")
    val resume get() = t("استئناف", "Resume")
    val restart get() = t("من الأول", "Restart")
    val quitToMenu get() = t("الخروج للقائمة", "Quit to menu")
    val go get() = t("انطلق!", "GO!")
    val finalLap get() = t("اللفة الأخيرة", "Final lap")
    val newBestLap get() = t("أفضل لفة ليك", "Your best lap")
    val wrongWay get() = t("اتجاه غلط", "Wrong way")
    val eliminated get() = t("خرجت من السباق", "Knocked out")
    val remainingCars get() = t("متبقي", "Left")
    val driftScore get() = t("دريفت", "Drift")
    val achievements get() = t("الإنجازات", "Achievements")
    val nextDrop get() = t("الخروج بعد", "Out in")
    val nitro get() = t("نيترو", "Nitro")
    val bestLapLabel get() = t("أفضل لفة", "Best lap")
    val gas get() = t("بنزين", "Gas")
    val brake get() = t("فرامل", "Brake")
    val steerLeft get() = t("شمال", "Left")
    val steerRight get() = t("يمين", "Right")

    // ---- result ----
    val resultTitle get() = t("خلص السباق", "Race over")
    val place1 get() = t("الأول", "1st")
    val place2 get() = t("التاني", "2nd")
    val place3 get() = t("التالت", "3rd")
    fun place(n: Int): String = when (n) {
        1 -> place1
        2 -> place2
        3 -> place3
        else -> t("المركز $n", "P$n")
    }
    fun positionOf(position: Int, total: Int): String = t("المركز $position من $total", "$position of $total")
    val totalTime get() = t("الوقت الكلي", "Total time")
    val topSpeedLabel get() = t("أعلى سرعة", "Top speed")
    val lapTimes get() = t("أزمنة اللفات", "Lap times")
    fun lapNumber(n: Int): String = t("اللفة $n", "Lap $n")
    val rewardsTitle get() = t("المكافآت", "Rewards")
    val levelUp get() = t("مستوى جديد", "Level up")
    val unlockedTitle get() = t("اتفتح جديد", "Newly unlocked")
    val newRecord get() = t("رقم قياسي جديد", "New record")
    val raceAgain get() = t("إعادة السباق", "Race again")
    val backToMenu get() = t("القائمة الرئيسية", "Main menu")
    val unfinished get() = t("السباق ما كملش", "Race not finished")

    // ---- misc ----
    val difficulty get() = t("الصعوبة", "Difficulty")
    val trackLength get() = t("طول المسار", "Length")
    val meters get() = t("م", "m")
    fun trackLaps(n: Int): String = t("$n لفات", "$n laps")
    val locked get() = t("مقفول", "Locked")
}

val LocalStrings = staticCompositionLocalOf { Strings(Language.AR) }
