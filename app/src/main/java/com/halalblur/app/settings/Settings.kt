package com.halalblur.app.settings

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class BlurTarget(val label: String) {
    WOMEN("Women"),
    MEN("Men"),
    EVERYONE("Everyone"),
}

/** How the body detector covers a tall screen with its square input. */
enum class TileMode {
    /** Whole screen only. */
    NONE,
    /** Whole screen plus one square tile per frame, cycling through the tiles. */
    ROUND_ROBIN,
    /** Whole screen plus every tile, every frame. */
    ALL,
}

/**
 * Performance presets.
 *
 * [sampleStep] is the spacing of the capture grid: the analyser sees one real screen pixel
 * out of every step x step block, and the overlay leaves exactly those pixels uncovered.
 */
enum class Performance(
    val label: String,
    val sampleStep: Int,
    val minFrameIntervalMs: Long,
    val tiles: TileMode,
    val maxFaceInputSide: Int,
) {
    BATTERY("Battery", 4, 250, TileMode.NONE, 480),
    BALANCED("Balanced", 4, 0, TileMode.ROUND_ROBIN, 640),
    MAXIMUM("Accuracy", 3, 0, TileMode.ALL, 800),
}

/** Explicit-content blurring. Thresholds were picked on 600 ordinary COCO phone frames (see README). */
enum class NsfwMode(val label: String, val minScore: Float) {
    OFF("Off", 1f),
    STANDARD("Standard", 0.45f),
    STRICT("Strict", 0.35f),
}

/**
 * How sure the app must be before acting.
 *
 * [unblurAt]: average log-odds the gender model must reach before someone of the other gender is left
 * unblurred (2.0 = 88%, 3.0 = 95%, 4.0 = 98% sure). Everyone else stays blurred. Blurring is always the
 * safe default, so this threshold only gates unblurring.
 * [newPersonScore] / [tileScore]: detector confidence needed to start tracking someone, on the whole
 * screen and on a zoomed tile. Lower values find more people and more things that are not people.
 */
enum class Strictness(val label: String, val unblurAt: Float, val newPersonScore: Float, val tileScore: Float) {
    RELAXED("Relaxed", 2.0f, 0.55f, 0.70f),
    BALANCED("Balanced", 3.0f, 0.45f, 0.60f),
    STRICT("Strict", 4.0f, 0.35f, 0.50f),
}

enum class BlurShape(val label: String) {
    OUTLINE("Body outline"),
    BOX("Box"),
}

enum class BlurStyle(val label: String) {
    BLUR("Blur"),
    MOSAIC("Mosaic"),
    SOLID("Solid"),
}

enum class ThemeMode(val label: String) {
    LIGHT("Light"),
    SYSTEM("System"),
    DARK("Dark"),
}

data class Settings(
    val target: BlurTarget = BlurTarget.WOMEN,
    val blurUncertain: Boolean = true,
    val performance: Performance = Performance.BALANCED,
    val style: BlurStyle = BlurStyle.BLUR,
    val shape: BlurShape = BlurShape.OUTLINE,
    val nsfw: NsfwMode = NsfwMode.STANDARD,
    val strictness: Strictness = Strictness.BALANCED,
    /** 0 = lightest allowed blur, 1 = heaviest. */
    val blurStrength: Float = 0.6f,
    val showDebug: Boolean = false,
    /** First-run setup has been completed or skipped. */
    val onboarded: Boolean = false,
    val theme: ThemeMode = ThemeMode.LIGHT,
)

/** Process-wide settings, persisted in SharedPreferences and observed live by the capture service. */
object SettingsStore {
    private lateinit var prefs: SharedPreferences
    private val _state = MutableStateFlow(Settings())
    val state: StateFlow<Settings> = _state.asStateFlow()

    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.getSharedPreferences("halalblur", Context.MODE_PRIVATE)
        val d = Settings()
        _state.value = Settings(
            target = enumOr(prefs.getString("target", null), d.target),
            blurUncertain = prefs.getBoolean("blurUncertain", d.blurUncertain),
            performance = enumOr(prefs.getString("performance", null), d.performance),
            // "style2": Blur became the default style; older saved choices (Mosaic) are not carried over.
            style = enumOr(prefs.getString("style2", null), d.style),
            shape = enumOr(prefs.getString("shape", null), d.shape),
            nsfw = enumOr(prefs.getString("nsfw", null), d.nsfw),
            strictness = enumOr(prefs.getString("strictness", null), d.strictness),
            blurStrength = prefs.getFloat("blurStrength", d.blurStrength).coerceIn(0f, 1f),
            showDebug = prefs.getBoolean("showDebug", d.showDebug),
            onboarded = prefs.getBoolean("onboarded", d.onboarded),
            theme = enumOr(prefs.getString("theme", null), d.theme),
        )
    }

    fun update(transform: (Settings) -> Settings) {
        val s = transform(_state.value)
        _state.value = s
        prefs.edit()
            .putString("target", s.target.name)
            .putBoolean("blurUncertain", s.blurUncertain)
            .putString("performance", s.performance.name)
            .putString("style2", s.style.name)
            .putString("shape", s.shape.name)
            .putString("nsfw", s.nsfw.name)
            .putString("strictness", s.strictness.name)
            .putFloat("blurStrength", s.blurStrength)
            .putBoolean("showDebug", s.showDebug)
            .putBoolean("onboarded", s.onboarded)
            .putString("theme", s.theme.name)
            .apply()
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
        enumValues<E>().firstOrNull { it.name == name } ?: default
}
