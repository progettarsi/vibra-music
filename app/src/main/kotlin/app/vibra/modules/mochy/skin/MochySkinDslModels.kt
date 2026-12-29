/*
 * Vibra (2026) — Immutable IR models and shared security bounds for the sandboxed Mochy player DSL.
 * GPL-3.0 License. Derived from ArchiveTune © Rukamori (github.com/rukamori).
 */

package app.vibra.modules.mochy.skin

import androidx.compose.runtime.Immutable

/**
 * Shared hard security limits enforced consistently by both `MochyPlayerSkinParser` (policy gate)
 * and `MochySkinDslParser` (full DSL tree parser).
 */
object MochySkinLimits {
    const val MAX_MANIFEST_BYTES = 1024 * 1024
    const val MAX_SKINS_PER_MODULE = 12
    const val MAX_BLOCK_DEPTH = 12
    const val MAX_NODES_PER_PLAYER = 8_192
    const val MAX_TOTAL_NODES = 16_384
    const val MAX_PATH_LENGTH = 8_000
    const val MAX_PATH_COMMANDS = 512
    const val MAX_TEXT_LENGTH = 512
    const val MAX_SHADER_BYTES = 32 * 1024
    const val MAX_FOR_LOOP_ITERATIONS = 64
    const val MAX_NESTED_FOR_PRODUCT = 256
    const val MAX_ZIP_ENTRIES = 256
    const val MAX_TOTAL_EXTRACTED_BYTES = 32L * 1024 * 1024
    const val MAX_FONT_BYTES = 4L * 1024 * 1024
    const val MAX_IMAGE_BYTES = 8L * 1024 * 1024
    const val MAX_STYLES = 64
    const val MAX_CLASSES_PER_BLOCK = 16
    const val MAX_MENU_ITEMS = 24
    const val MAX_SHEETS = 12
    const val MIN_SCALE = 0.5f
    const val MAX_SCALE = 2.0f
    const val MIN_FIT = 0.6f
    const val MAX_FIT = 1.8f
}

/** Complete 58-kind button/control catalog aligned 1:1 with Mochy-Music `ButtonKind`. */
enum class MochyButtonKind {
    PlayPause,
    Play,
    Pause,
    Previous,
    Next,
    Like,
    Shuffle,
    Repeat,
    Lyrics,
    Queue,
    Forward,
    Rewind,
    Forward30,
    Rewind30,
    Restart,
    OtherMenu,
    Artist,
    Album,
    Menu,
    Customise,
    Close,
    Editor,
    Equalizer,
    AudioLab,
    FloatingLyrics,
    Library,
    Download,
    Pin,
    Radio,
    Share,
    SleepTimer,
    Output,
    Speed,
    SongDetails,
    StreamInfo,
    AddToPlaylist,
    CreatePlaylist,
    LyricsProvider,
    LyricsOffset,
    LyricsTranslation,
    LyricsEditor,
    SongEdit,
    VideoQuality,
    CanvasQuality,
    VideoPicker,
    Devices,
    EditPlayer,
    VolumeUp,
    VolumeDown,
    Mute,
    OpenPlayer,
    Rotate,
    FullVideo,
    Settings,
    Search,
    Home,
    Back,
    Unlock,
}

/** Complete 24-kind sheet catalog aligned 1:1 with Mochy-Music `SheetKind`. */
enum class MochySheetKind {
    PlayerMenu,
    SleepTimer,
    Output,
    Speed,
    SongDetails,
    StreamInfo,
    Share,
    AddToPlaylist,
    LyricsProvider,
    LyricsOffset,
    LyricsTranslation,
    LyricsEditor,
    Customise,
    CreatePlaylist,
    SongMenu,
    PlaylistMenu,
    ArtistMenu,
    SongEdit,
    VideoQuality,
    CanvasQuality,
    VideoPicker,
    Devices,
    EditPlayer,
    ModulePage,
}

/** Animatable pose properties matching Mochy-Music `PoseProp`. */
enum class MochyPoseProp(val neutral: Float) {
    X(0f),
    Y(0f),
    Scale(1f),
    ScaleX(1f),
    ScaleY(1f),
    Rotate(0f),
    RotateX(0f),
    RotateY(0f),
    Opacity(1f),
    Blur(0f),
    ;

    val multiplies: Boolean
        get() = this == Scale || this == ScaleX || this == ScaleY || this == Opacity
}

/** Complete parsed Mochy player skin document for a single installed module. */
@Immutable
data class MochySkinDocument(
    val moduleId: String,
    val name: String,
    val version: String,
    val author: String?,
    val bundleDirPath: String?,
    val fontRegularPath: String?,
    val fontBoldPath: String?,
    val settings: List<MochySkinSetting>,
    val players: List<MochySkinPlayer>,
    val ignoredFeatures: Set<String> = emptySet(),
    val rejectedSurfaceCount: Int = 0,
    val sheets: Map<String, MochyCustomSheet> = emptyMap(),
) {
    fun playerForSkinId(skinId: String): MochySkinPlayer? =
        players.firstOrNull { it.skinId == skinId }
}

/** Module-defined custom bottom sheet (`manifest.sheets[id]`, opened via `openSheet`). */
@Immutable
data class MochyCustomSheet(
    val id: String,
    val ownLook: Boolean = false,
    val heightFraction: Float? = null,
    val corner: Float = 28f,
    val dim: Float = 0.45f,
    val handle: Boolean = true,
    val layout: MochySubPage,
)

enum class MochySkinSettingKind {
    SELECT,
    TOGGLE,
    SLIDER,
    COLOR,
    TEXT,
}

@Immutable
data class MochySkinSettingOption(
    val value: String,
    val label: String,
)

@Immutable
data class MochySkinSetting(
    val key: String,
    val label: String,
    val description: String,
    val kind: MochySkinSettingKind,
    val defaultValue: String,
    val options: List<MochySkinSettingOption> = emptyList(),
    val minValue: Float? = null,
    val maxValue: Float? = null,
    val step: Float? = null,
    val rawType: String = "",
)

@Immutable
data class MochyGlassSpec(
    val blur: Float = 0f,
    val tintArgb: Long? = null,
    val outline: Boolean = false,
    val bleed: Boolean = false,
    val shaderPath: String? = null,
    val direction: String? = null,
    val ramp: Float = 1f,
)

@Immutable
data class MochyCustomiseSpec(
    val title: String,
    val settingKeys: List<String>,
)

@Immutable
data class MochyMenuButtonSpec(
    val side: String = "end",
    val size: Float? = null,
    val corner: Float? = null,
    val colorArgb: Long? = null,
    val colorToken: String? = null,
    val fillArgb: Long? = null,
    val fillToken: String? = null,
    val imagePath: String? = null,
    val imageOpenPath: String? = null,
    val imageScale: Float = 0.5f,
    val turns: Boolean = true,
    val stroke: Float? = null,
    val strokeColorArgb: Long? = null,
    val strokeColorToken: String? = null,
)

@Immutable
data class MochyMenuStyle(
    val layout: String = "stack",
    val fillArgb: Long? = null,
    val fillColorsArgb: List<Long> = emptyList(),
    val fillTokens: List<String> = emptyList(),
    val activeFillArgb: Long? = null,
    val activeFillToken: String? = null,
    val inkArgb: Long? = null,
    val inkToken: String? = null,
    val labelColorArgb: Long? = null,
    val labelColorToken: String? = null,
    val labelFillArgb: Long? = null,
    val labelFillToken: String? = null,
    val stroke: Float? = null,
    val strokeColorArgb: Long? = null,
    val strokeColorToken: String? = null,
    val corner: Float? = null,
    val itemSize: Float? = null,
    val gap: Float = 10f,
    val dim: Float = 0.72f,
    val showDefaults: Boolean = true,
    val atBottom: Boolean = false,
    val columns: Int = 2,
    val backdropBlur: Float = 0f,
    val glass: Float = 0f,
    val triggerIconPath: String? = null,
)

@Immutable
data class MochyMenuItem(
    val title: String,
    val action: String? = null,
    val sheet: String? = null,
    val whenExpr: String? = null,
    val iconPath: String? = null,
    val accentArgb: Long? = null,
    val accentToken: String? = null,
    val page: String? = null,
    val openSheet: String? = null,
    val toggleSetting: String? = null,
    val setFieldKey: String? = null,
    val setFieldValue: String? = null,
)

@Immutable
data class MochyBackgroundLayer(
    val type: String = "color",
    val colorArgb: Long = 0xFF141414L,
    val colorsArgb: List<Long> = emptyList(),
    val colorTokens: List<String> = emptyList(),
    val gradientDirection: String = "vertical",
    val imageRef: String? = null,
    val opacity: Float = 1f,
    val driftSpeed: Float = 0f,
    val shaderPath: String? = null,
    val uniforms: Map<String, Float> = emptyMap(),
    val colorUniforms: Map<String, Long> = emptyMap(),
    val colorUniformTokens: Map<String, String> = emptyMap(),
    val blurRadius: Float = 0f,
    val dim: Float = 0f,
    val media: List<String> = emptyList(),
    val fallbackType: String? = null,
    val fallbackBlurRadius: Float = 0f,
    val fallbackDim: Float = 0f,
    val fallbackColorArgb: Long? = null,
    val fallbackColorsArgb: List<Long> = emptyList(),
    val fallbackColorTokens: List<String> = emptyList(),
    val fallbackShaderPath: String? = null,
)

@Immutable
data class MochyBackground(
    val type: String = "color",
    val colorArgb: Long = 0xFF141414L,
    val colorsArgb: List<Long> = emptyList(),
    val gradientDirection: String = "vertical",
    val shaderPath: String? = null,
    val blurRadius: Float = 0f,
    val dim: Float = 0f,
    val layers: List<MochyBackgroundLayer> = emptyList(),
)

@Immutable
data class MochyStyleClass(
    val padding: Float? = null,
    val gap: Float? = null,
    val corner: Float? = null,
    val fillArgb: Long? = null,
    val stroke: Float? = null,
    val strokeColorArgb: Long? = null,
    val colorArgb: Long? = null,
)

@Immutable
data class MochyKeyframeStop(
    val fraction: Float,
    val x: Float? = null,
    val y: Float? = null,
    val scale: Float? = null,
    val scaleX: Float? = null,
    val scaleY: Float? = null,
    val rotate: Float? = null,
    val rotateX: Float? = null,
    val rotateY: Float? = null,
    val opacity: Float? = null,
    val blur: Float? = null,
    val easing: String? = null,
)

/** Per-property keyframe track with neutral endpoints auto-completed (1:1 with `SkinTrack`). */
@Immutable
data class MochyKeyframeTrack(
    val prop: MochyPoseProp,
    val fractions: List<Float>,
    val values: List<Float>,
    val easings: List<String?>,
)

@Immutable
data class MochyKeyframeSpec(
    val name: String,
    val stops: List<MochyKeyframeStop>,
    val tracks: List<MochyKeyframeTrack> = emptyList(),
)

@Immutable
data class MochyAnimateSpec(
    val keyframesName: String,
    val clock: String = "time",
    val durationMs: Int = 1000,
    val delayMs: Int = 0,
    val repeat: String = "loop",
    val easing: String = "linear",
    val run: String = "playing",
    val inlineKeyframes: MochyKeyframeSpec? = null,
)

@Immutable
data class MochyMotionSpec(
    val kind: String,
    val speed: Float = 1f,
    val amount: Float = 1f,
)

@Immutable
data class MochyEnterSpec(
    val kind: String,
    val delayMs: Int = 0,
    val durationMs: Int = 450,
    val eachSong: Boolean = false,
    val keyframesName: String? = null,
    val inlineKeyframes: MochyKeyframeSpec? = null,
)

@Immutable
data class MochyTransitionSpec(
    val durationMs: Int = 350,
    val easing: String = "smooth",
    val spring: Boolean = false,
)

@Immutable
data class MochyOnTriggerSpec(
    val event: String,
    val keyframesName: String,
    val durationMs: Int = 600,
    val delayMs: Int = 0,
    val repeat: String = "once",
    val easing: String = "smooth",
    val inlineKeyframes: MochyKeyframeSpec? = null,
)

@Immutable
data class MochyStateOverride(
    val condition: String,
    val opacity: Float? = null,
    val scale: Float? = null,
    val scaleX: Float? = null,
    val scaleY: Float? = null,
    val x: Float? = null,
    val y: Float? = null,
    val rotate: Float? = null,
    val rotateX: Float? = null,
    val rotateY: Float? = null,
    val blur: Float? = null,
    val fillArgb: Long? = null,
    val colorArgb: Long? = null,
    val strokeColorArgb: Long? = null,
)

/** Declarative sub-page layout for custom Mochy `lyricsPage` and `queuePage` screens. */
@Immutable
data class MochySubPage(
    val designWidth: Float? = null,
    val padding: Float = 24f,
    val align: String = "center",
    val dim: Float = 0f,
    val showHeader: Boolean = true,
    val background: MochyBackground = MochyBackground(),
    val blocks: List<MochyBlock> = emptyList(),
    val gap: Float = 0f,
    val scale: Float = 1f,
    val scaleSettingKey: String? = null,
    val headerBlocks: List<MochyBlock> = emptyList(),
    val scrollable: Boolean = false,
    val keyframes: Map<String, MochyKeyframeSpec> = emptyMap(),
)

/** One renderable player layout (primary or variant) inside a [MochySkinDocument]. */
@Immutable
data class MochySkinPlayer(
    val skinId: String,
    val id: String,
    val name: String,
    val designWidth: Float? = null,
    val padding: Float = 24f,
    val align: String = "center",
    val scrollable: Boolean = false,
    val handle: Boolean = true,
    val menuButton: String = "visible",
    val menuButtonSpec: MochyMenuButtonSpec = MochyMenuButtonSpec(),
    val dim: Float = 0f,
    val background: MochyBackground = MochyBackground(),
    val styles: Map<String, MochyStyleClass> = emptyMap(),
    val keyframes: Map<String, MochyKeyframeSpec> = emptyMap(),
    val customise: MochyCustomiseSpec? = null,
    val menuStyle: MochyMenuStyle? = null,
    val menu: List<MochyMenuItem> = emptyList(),
    val headerBlocks: List<MochyBlock> = emptyList(),
    val blocks: List<MochyBlock> = emptyList(),
    val lyricsPage: MochySubPage? = null,
    val queuePage: MochySubPage? = null,
    val usesLyricsTokens: Boolean = false,
    val usesVolumeOrDevice: Boolean = false,
    val usesUpcomingCovers: Boolean = false,
    val gap: Float = 0f,
    val scale: Float = 1f,
    val scaleSettingKey: String? = null,
    val defaultSettingOverrides: Map<String, String> = emptyMap(),
)

/** Common layout, conditional, transform, and interaction fields shared by all DSL blocks. */
@Immutable
data class MochyBlockCommon(
    val whenExpr: String? = null,
    val width: Float? = null,
    val height: Float? = null,
    val x: Float = 0f,
    val y: Float = 0f,
    val grow: Boolean = false,
    val align: String? = null,
    val rotate: Float = 0f,
    val scale: Float = 1f,
    val opacity: Float = 1f,
    val blur: Float = 0f,
    val originX: Float = 0.5f,
    val originY: Float = 0.5f,
    val action: String? = null,
    val sheet: String? = null,
    val page: String? = null,
    val openSheet: String? = null,
    val toggleSetting: String? = null,
    val setFieldKey: String? = null,
    val setFieldValue: String? = null,
    val states: List<MochyStateOverride> = emptyList(),
    val transition: MochyTransitionSpec? = null,
    val onTriggers: List<MochyOnTriggerSpec> = emptyList(),
    val animate: MochyAnimateSpec? = null,
    val fillWidth: Boolean = false,
    val fillHeight: Boolean = false,
    val offTriggers: List<MochyOnTriggerSpec> = emptyList(),
    val animations: List<MochyAnimateSpec> = emptyList(),
    val motions: List<MochyMotionSpec> = emptyList(),
    val enter: MochyEnterSpec? = null,
)

/** Closed hierarchy of safe, declarative Mochy DSL UI blocks. */
@Immutable
sealed interface MochyBlock {
    val common: MochyBlockCommon

    @Immutable
    data class StackBlock(
        override val common: MochyBlockCommon,
        val blocks: List<MochyBlock>,
    ) : MochyBlock

    @Immutable
    data class ColumnBlock(
        override val common: MochyBlockCommon,
        val gap: Float = 12f,
        val blocks: List<MochyBlock>,
        val padding: Float = 0f,
    ) : MochyBlock

    @Immutable
    data class RowBlock(
        override val common: MochyBlockCommon,
        val gap: Float = 12f,
        val blocks: List<MochyBlock>,
        val padding: Float = 0f,
    ) : MochyBlock

    @Immutable
    data class BoxBlock(
        override val common: MochyBlockCommon,
        val direction: String = "column",
        val padding: Float = 16f,
        val gap: Float = 8f,
        val corner: Float = 22f,
        val fillArgb: Long? = null,
        val gradientDirection: String? = null,
        val gradientColorsArgb: List<Long> = emptyList(),
        val gradientColorTokens: List<String> = emptyList(),
        val stroke: Float = 0f,
        val strokeColorArgb: Long? = null,
        val strokeColorToken: String? = null,
        val blocks: List<MochyBlock>,
        val fillToken: String? = null,
        val glass: MochyGlassSpec? = null,
        val shadow: Boolean = false,
    ) : MochyBlock

    @Immutable
    data class ScrollBlock(
        override val common: MochyBlockCommon,
        val direction: String = "column",
        val gap: Float = 12f,
        val blocks: List<MochyBlock>,
    ) : MochyBlock

    @Immutable
    data class SpaceBlock(
        override val common: MochyBlockCommon,
        val size: Float = 16f,
    ) : MochyBlock

    @Immutable
    data class CoverBlock(
        override val common: MochyBlockCommon,
        val corner: Float = 18f,
        val shape: String = "rounded",
        val fit: String = "crop",
        val media: List<String> = emptyList(),
        val shadow: Boolean = false,
        val size: Float? = null,
        val aspect: Float? = null,
        val blur: Float = 0f,
        val spin: Boolean = false,
        val spinSpeed: Float = 1f,
        val bleed: Boolean = false,
    ) : MochyBlock

    @Immutable
    data class TextBlock(
        override val common: MochyBlockCommon,
        val text: String,
        val sizeSp: Float = 14f,
        val weight: String = "regular",
        val colorArgb: Long = 0xFFD8D8D8L,
        val lines: Int = 1,
        val letterSpacingEm: Float = 0f,
        val lineHeightEm: Float = 0f,
        val textAlign: String? = null,
        val uppercase: Boolean = false,
        val wrap: Boolean = false,
        val colorToken: String? = null,
    ) : MochyBlock

    @Immutable
    data class TimeBlock(
        override val common: MochyBlockCommon,
        val show: String = "elapsed",
        val sizeSp: Float = 13f,
        val weight: String = "semibold",
        val colorArgb: Long = 0xB3FFFFFFL,
        val lines: Int = 1,
        val letterSpacingEm: Float = 0f,
        val lineHeightEm: Float = 0f,
        val textAlign: String? = null,
        val uppercase: Boolean = false,
        val wrap: Boolean = false,
        val colorToken: String? = "inksoft",
    ) : MochyBlock

    @Immutable
    data class BlurBlock(
        override val common: MochyBlockCommon,
        val radius: Float = 24f,
        val direction: String? = null,
        val ramp: Float = 1f,
        val colorsArgb: List<Long> = emptyList(),
        val colorTokens: List<String> = emptyList(),
        val corner: Float = 0f,
        val bleed: Boolean = true,
        val steps: Int = 5,
    ) : MochyBlock

    @Immutable
    data class ProgressBlock(
        override val common: MochyBlockCommon,
        val style: String = "line",
        val colorArgb: Long = 0xFFFFFFFFL,
        val trackArgb: Long = 0x38FFFFFFL,
        val showTimes: Boolean = true,
        val seekable: Boolean = true,
        val colorToken: String? = null,
        val trackToken: String? = null,
        val showThumb: Boolean = false,
    ) : MochyBlock

    @Immutable
    data class VolumeBlock(
        override val common: MochyBlockCommon,
        val style: String = "line",
        val colorArgb: Long = 0xFFFFFFFFL,
        val trackArgb: Long = 0x38FFFFFFL,
        val showIcons: Boolean = true,
        val colorToken: String? = null,
        val trackToken: String? = null,
    ) : MochyBlock

    @Immutable
    data class ShapeBlock(
        override val common: MochyBlockCommon,
        val shape: String = "rect",
        val colorArgb: Long = 0x38FFFFFFL,
        val colorsArgb: List<Long> = emptyList(),
        val colorTokens: List<String> = emptyList(),
        val corner: Float = 0f,
        val stroke: Float = 0f,
        val strokeColorArgb: Long? = null,
        val strokeColorToken: String? = null,
        val fillToken: String? = null,
        val glass: MochyGlassSpec? = null,
    ) : MochyBlock

    @Immutable
    data class PathBlock(
        override val common: MochyBlockCommon,
        val pathData: String,
        val size: Float = 48f,
        val fillArgb: Long? = null,
        val stroke: Float = 0f,
        val strokeColorArgb: Long? = null,
        val viewBoxMinX: Float = 0f,
        val viewBoxMinY: Float = 0f,
        val viewBoxWidth: Float = 24f,
        val viewBoxHeight: Float = 24f,
        val hasExplicitSize: Boolean = false,
    ) : MochyBlock

    @Immutable
    data class ImageBlock(
        override val common: MochyBlockCommon,
        val imageRef: String,
        val corner: Float = 12f,
        val fit: String = "crop",
        val tintArgb: Long? = null,
        val tintToken: String? = null,
        val blur: Float = 0f,
    ) : MochyBlock

    @Immutable
    data class ShaderBlock(
        override val common: MochyBlockCommon,
        val shaderPath: String,
        val uniforms: Map<String, Float> = emptyMap(),
        val colorUniforms: Map<String, Long> = emptyMap(),
        val colorUniformTokens: Map<String, String> = emptyMap(),
        val corner: Float = 0f,
        val fallbackColorArgb: Long = 0x00000000L,
    ) : MochyBlock

    @Immutable
    data class ButtonBlock(
        override val common: MochyBlockCommon,
        val size: Float = 44f,
        val corner: Float? = null,
        val fillArgb: Long? = null,
        val colorArgb: Long? = null,
        val imageRef: String? = null,
        val imageOnRef: String? = null,
        val label: String? = null,
        val padding: Float = 0f,
        val fillToken: String? = null,
        val colorToken: String? = null,
        val tintArgb: Long? = null,
        val tintToken: String? = null,
    ) : MochyBlock

    @Immutable
    data class LyricsBlock(
        override val common: MochyBlockCommon,
        val sizeSp: Float = 18f,
        val weight: String = "bold",
        val colorArgb: Long = 0x73FFFFFFL,
        val sungColorArgb: Long = 0xFFFFFFFFL,
        val lines: Int = 3,
        val gap: Float = 8f,
        val textAlign: String? = null,
        val wrap: Boolean = true,
        val style: String = "default",
        val showHeader: Boolean = false,
        val scale: Float = 1f,
        val colorToken: String? = null,
        val sungColorToken: String? = null,
        val textScaleSettingKey: String? = null,
        val anchor: Float = 0.3f,
        val activeScale: Float = 1.06f,
        val pastOpacity: Float = 0.35f,
        val nextOpacity: Float = 0.6f,
        val edgeFade: Boolean = true,
        val seekable: Boolean = false,
        val sweep: Boolean = true,
        val prefix: String = "",
        val linesAbove: Int = 1,
        val translation: Boolean = false,
        val timestamps: Boolean = false,
        val cursor: Boolean = false,
        val activeFillArgb: Long? = null,
        val activeFillToken: String? = null,
        val activeInkArgb: Long? = null,
        val activeInkToken: String? = null,
        val currentPose: Map<MochyPoseProp, Float> = emptyMap(),
        val pastPose: Map<MochyPoseProp, Float> = DEFAULT_PAST_POSE,
        val nextPose: Map<MochyPoseProp, Float> = DEFAULT_NEXT_POSE,
        val lyricTransition: MochyTransitionSpec = DEFAULT_LYRIC_TRANSITION,
        val lineEnter: MochyAnimateSpec? = null,
    ) : MochyBlock {
        companion object {
            val DEFAULT_PAST_POSE: Map<MochyPoseProp, Float> =
                mapOf(MochyPoseProp.Opacity to 0.35f, MochyPoseProp.Scale to 0.94f)
            val DEFAULT_NEXT_POSE: Map<MochyPoseProp, Float> =
                mapOf(MochyPoseProp.Opacity to 0.55f, MochyPoseProp.Scale to 0.94f)
            val DEFAULT_LYRIC_TRANSITION = MochyTransitionSpec(durationMs = 450, easing = "smooth", spring = true)
        }
    }

    @Immutable
    data class QueueBlock(
        override val common: MochyBlockCommon,
        val style: String = "default",
        val limit: Int = 0,
        val scale: Float = 1f,
        val colorArgb: Long = 0xFFFFFFFFL,
        val accentArgb: Long? = null,
        val rowFillArgb: Long? = null,
        val corner: Float = 12f,
        val showHeader: Boolean = false,
    ) : MochyBlock

    @Immutable
    data class VisualizerBlock(
        override val common: MochyBlockCommon,
        val style: String = "bars",
        val count: Int = 24,
        val colorArgb: Long = 0xFFFFFFFFL,
        val round: Boolean = true,
        val fillRatio: Float = 0.6f,
    ) : MochyBlock

    @Immutable
    data class BottomBarBlock(
        override val common: MochyBlockCommon,
        val style: String = "cards",
        val fillArgb: Long = 0x26FFFFFFL,
        val colorArgb: Long = 0xFFFFFFFFL,
        val corner: Float = 22f,
        val gap: Float = 10f,
    ) : MochyBlock

    @Immutable
    data class PlayBlock(
        override val common: MochyBlockCommon,
        val shape: String = "circle",
        val colorArgb: Long? = null,
        val size: Float = 64f,
    ) : MochyBlock

    @Immutable
    data class ControlsBlock(
        override val common: MochyBlockCommon,
        val style: String = "glass",
        val size: Float = 48f,
        val colorArgb: Long? = null,
        val colorToken: String? = null,
        val iconColorArgb: Long? = null,
        val iconColorToken: String? = null,
    ) : MochyBlock
}
