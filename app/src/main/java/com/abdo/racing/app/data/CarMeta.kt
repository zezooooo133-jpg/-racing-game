package com.abdo.racing.app.data

import com.abdo.racing.engine.CarCatalog
import com.abdo.racing.engine.CarSpec

/** Presentation + progression metadata for a car. The physics numbers stay in
 *  the engine's CarSpec (single source of truth); this adds only what the shop
 *  and the garage need and what the renderer wants for paint. */
data class CarMeta(
    val specId: String,
    val nameAr: String,
    val nameEn: String,
    val taglineAr: String,
    val taglineEn: String,
    val tier: CarTier,
    val price: Int,
    val unlockLevel: Int,
    val paint: Long,
    val paintDark: Long,
    val accent: Long,
    val silhouette: CarSilhouette,
)

enum class CarTier { STARTER, SPORT, DRIFT, SUPER }

enum class CarSilhouette { HATCH, COUPE, MUSCLE, SUPERCAR }

object CarMetaCatalog {

    /** Order here is the order of the car select pager and the garage list. */
    val all: List<CarMeta> = listOf(
        CarMeta(
            specId = "starter",
            nameAr = "نمر",
            nameEn = "Nimr",
            taglineAr = "خفيفة، صادقة، وبتعرف طريقها",
            taglineEn = "Light, honest, and it knows the road",
            tier = CarTier.STARTER,
            price = 0,
            unlockLevel = 1,
            paint = 0xFFE7EDF6,
            paintDark = 0xFF7C8698,
            accent = 0xFF35DEFF,
            silhouette = CarSilhouette.HATCH,
        ),
        CarMeta(
            specId = "sport",
            nameAr = "برق",
            nameEn = "Barq",
            taglineAr = "أسرع من إنك تلحق تلاحظ",
            taglineEn = "Quicker than you expect",
            tier = CarTier.SPORT,
            price = 4200,
            unlockLevel = 3,
            paint = 0xFFFF4A2B,
            paintDark = 0xFF8E1B08,
            accent = 0xFFFFC24B,
            silhouette = CarSilhouette.COUPE,
        ),
        CarMeta(
            specId = "drift",
            nameAr = "شبح",
            nameEn = "Shabah",
            taglineAr = "اتعملت للدريفت، مش للخط المستقيم",
            taglineEn = "Built to slide, not to go straight",
            tier = CarTier.DRIFT,
            price = 8600,
            unlockLevel = 5,
            paint = 0xFF8A5CFF,
            paintDark = 0xFF3A1F7A,
            accent = 0xFF35DEFF,
            silhouette = CarSilhouette.MUSCLE,
        ),
        CarMeta(
            specId = "supercar",
            nameAr = "عاصفة",
            nameEn = "Asifa",
            taglineAr = "قوة مش محتاجة تعريف",
            taglineEn = "Power that needs no introduction",
            tier = CarTier.SUPER,
            price = 19000,
            unlockLevel = 8,
            paint = 0xFFC9FF3D,
            paintDark = 0xFF5F8A00,
            accent = 0xFFFF4A2B,
            silhouette = CarSilhouette.SUPERCAR,
        ),
    )

    private val byId: Map<String, CarMeta> = all.associateBy { it.specId }

    fun of(specId: String): CarMeta = byId[specId] ?: all.first()

    fun has(specId: String): Boolean = byId.containsKey(specId)

    /** The engine's own spec for this car, untouched. */
    fun spec(specId: String): CarSpec =
        CarCatalog.ALL.firstOrNull { it.id == specId } ?: CarCatalog.STARTER

    val starterId: String = all.first().specId
}
