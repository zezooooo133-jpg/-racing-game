package com.abdo.racing.app.data

import com.abdo.racing.engine.TrackCatalog
import com.abdo.racing.engine.TrackSpec

/** Mood decides the palette of the race view and the menu art for a track. */
enum class TrackMood { DAY, SUNSET, NIGHT }

data class TrackMeta(
    val id: String,
    val nameAr: String,
    val nameEn: String,
    val taglineAr: String,
    val taglineEn: String,
    val difficulty: Int,   // 1..5
    val laps: Int,
    val unlockLevel: Int,
    val mood: TrackMood,
)

object TrackMetaCatalog {

    val all: List<TrackMeta> = listOf(
        TrackMeta(
            id = "city_loop",
            nameAr = "حلبة المدينة",
            nameEn = "City loop",
            taglineAr = "شوارع المدينة: منعطفات ضيقة وسرعات عالية",
            taglineEn = "City streets: tight corners, big speed",
            difficulty = 2,
            laps = 3,
            unlockLevel = 1,
            mood = TrackMood.NIGHT,
        ),
        TrackMeta(
            id = "oval",
            nameAr = "المضمار البيضاوي",
            nameEn = "Oval",
            taglineAr = "مضمار بيضاوي: كل الفرق في السرعة القصوى",
            taglineEn = "Oval: it is all about top speed",
            difficulty = 1,
            laps = 4,
            unlockLevel = 2,
            mood = TrackMood.DAY,
        ),
        TrackMeta(
            id = "mountain",
            nameAr = "الطريق الجبلي",
            nameEn = "Mountain road",
            taglineAr = "طريق جبلي ملفوف: غلطة واحدة تكفي",
            taglineEn = "Mountain switchbacks: one mistake is enough",
            difficulty = 4,
            laps = 3,
            unlockLevel = 4,
            mood = TrackMood.SUNSET,
        ),
        // The engine ships eight tracks; the app names every one of them so a
        // career round can never show a raw id instead of a place.
        TrackMeta(
            id = "coastal",
            nameAr = "الطريق الساحلي",
            nameEn = "Coastal road",
            taglineAr = "ساحل مفتوح: سرعات عالية وخط طويل",
            taglineEn = "Open coast: long straights, big speed",
            difficulty = 2,
            laps = 3,
            unlockLevel = 2,
            mood = TrackMood.DAY,
        ),
        TrackMeta(
            id = "forest",
            nameAr = "درب الغابة",
            nameEn = "Forest trail",
            taglineAr = "شجر قريب من الحافة: مفيش مجال للغلط",
            taglineEn = "Trees close to the edge: no room for error",
            difficulty = 3,
            laps = 3,
            unlockLevel = 4,
            mood = TrackMood.DAY,
        ),
        TrackMeta(
            id = "port",
            nameAr = "ميناء الحاويات",
            nameEn = "Container port",
            taglineAr = "حاويات ومنعطفات قاسية على الأسفلت",
            taglineEn = "Containers and hard corners on asphalt",
            difficulty = 3,
            laps = 3,
            unlockLevel = 5,
            mood = TrackMood.NIGHT,
        ),
        TrackMeta(
            id = "desert",
            nameAr = "رمال الصحراء",
            nameEn = "Desert sands",
            taglineAr = "رمل وتراب: الجر أقل والانزلاق أكتر",
            taglineEn = "Sand and dust: less grip, more slide",
            difficulty = 4,
            laps = 2,
            unlockLevel = 5,
            mood = TrackMood.DAY,
        ),
        TrackMeta(
            id = "pro_circuit",
            nameAr = "الحلبة الاحترافية",
            nameEn = "Pro circuit",
            taglineAr = "حلبة المحترفين: أطول لفات وأصعب منافسين",
            taglineEn = "The pro circuit: longer laps, harder field",
            difficulty = 5,
            laps = 4,
            unlockLevel = 7,
            mood = TrackMood.SUNSET,
        ),
    )

    private val byId = all.associateBy { it.id }

    fun of(id: String): TrackMeta = byId[id] ?: all.first()

    fun spec(id: String): TrackSpec =
        TrackCatalog.ALL.firstOrNull { it.id == id } ?: TrackCatalog.CITY_LOOP

    /** Playable length in meters, measured the same way the engine measures it. */
    fun lengthMeters(id: String): Int =
        com.abdo.racing.engine.Track(spec(id)).length.toInt()

    val defaultTrackId: String = "city_loop"
}
