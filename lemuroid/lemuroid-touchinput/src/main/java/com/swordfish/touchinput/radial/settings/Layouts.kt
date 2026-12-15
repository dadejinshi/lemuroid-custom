package com.swordfish.touchinput.radial.settings

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * One named set of virtual pad settings (a "layout profile").
 *
 * Every field is stored per profile, so editing one profile can never change another one.
 * Being a data class with immutable collections, copying a profile produces independent values.
 *
 * All fields have defaults so payloads written by older versions keep decoding.
 */
@Serializable
data class LayoutProfile(
    val id: String,
    val name: String,
    val offsets: Map<String, TouchControllerSettingsManager.KeyOffset> = emptyMap(),
    val extraButtons: List<TouchControllerSettingsManager.ExtraButton> = emptyList(),
    val turboKeys: Set<Int> = emptySet(),
    val scale: Float = TouchControllerSettingsManager.DEFAULT_SCALE,
    val rotation: Float = TouchControllerSettingsManager.DEFAULT_ROTATION,
    val marginX: Float = TouchControllerSettingsManager.DEFAULT_MARGIN_X,
    val marginY: Float = TouchControllerSettingsManager.DEFAULT_MARGIN_Y,
    val schemaVersion: Int = LAYOUTS_SCHEMA_VERSION,
    val isDefault: Boolean = false,
)

/** All the layout profiles of a single emulated system, plus which one is currently in use. */
@Serializable
data class SystemLayoutSettings(
    val profiles: Map<String, LayoutProfile> = emptyMap(),
    val activeLayoutId: String = DEFAULT_LAYOUT_ID,
    val schemaVersion: Int = LAYOUTS_SCHEMA_VERSION,
)

/** Result of a layout management operation, shaped so it can be unit tested without Android. */
sealed interface LayoutOpResult {
    data class Success(
        val settings: SystemLayoutSettings,
    ) : LayoutOpResult

    data class Failure(
        val reason: LayoutOpFailure,
    ) : LayoutOpResult
}

enum class LayoutOpFailure {
    NOT_FOUND,

    /** A system must always keep at least one layout. */
    CANNOT_DELETE_LAST,

    /** Names may not be blank once trimmed. */
    BLANK_NAME,

    /** Two layouts of the same system may not share a name (case insensitive, trimmed). */
    DUPLICATE_NAME,
}

const val DEFAULT_LAYOUT_ID = "default"
const val LAYOUTS_SCHEMA_VERSION = 1

/** Hard limits used when sanitizing persisted values. */
private const val MAX_ABS_OFFSET_DP = 2000f
private const val MIN_MARGIN_RATIO = 0f
private const val MAX_MARGIN_RATIO = 1f
private const val MIN_EXTRA_POSITION = 0.05f
private const val MAX_EXTRA_POSITION = 0.95f

/**
 * `scale`, `rotation`, `marginX` and `marginY` are 0..1 interpolation factors, not absolute
 * values: BaseLayout computes `lerp(MIN_SCALE, MAX_SCALE, settings.scale)` and
 * `settings.rotation * MAX_ROTATION`. Clamping them to the absolute ranges would silently destroy
 * the default value (DEFAULT_SCALE is 0.5, well below MIN_SCALE).
 */
private const val MIN_NORMALIZED = 0f
private const val MAX_NORMALIZED = 1f

/**
 * Pure encode/decode/sanitize/migration logic for the multi layout feature.
 *
 * Kept free of Android APIs on purpose: it is the part that decides whether a stored payload is
 * usable, and it must be unit testable on the JVM.
 */
object LayoutsCodec {
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

    /** The profile a freshly migrated or newly created system starts from. */
    fun defaultProfile(source: TouchControllerSettingsManager.Settings = TouchControllerSettingsManager.Settings()): LayoutProfile =
        LayoutProfile(
            id = DEFAULT_LAYOUT_ID,
            name = DEFAULT_LAYOUT_NAME,
            offsets = source.offsets,
            extraButtons = source.extraButtons,
            turboKeys = source.turboKeys,
            scale = source.scale,
            rotation = source.rotation,
            marginX = source.marginX,
            marginY = source.marginY,
            isDefault = true,
        )

    /**
     * Wraps the single profile configuration of older versions into a layout set.
     * Idempotent by construction: the result always has exactly one default profile.
     */
    fun migrate(
        legacy: TouchControllerSettingsManager.Settings?,
    ): SystemLayoutSettings = sanitize(SystemLayoutSettings(profiles = mapOf(DEFAULT_LAYOUT_ID to defaultProfile(legacy ?: TouchControllerSettingsManager.Settings()))))

    fun decode(raw: String?): SystemLayoutSettings? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            json.decodeFromString(SystemLayoutSettings.serializer(), raw)
        }.getOrNull()
    }

    fun encode(settings: SystemLayoutSettings): String =
        json.encodeToString(SystemLayoutSettings.serializer(), settings)

    /**
     * Restores every invariant the rest of the app relies on. Never throws: broken input always
     * degrades to a valid configuration instead of crashing the game.
     */
    fun sanitize(settings: SystemLayoutSettings): SystemLayoutSettings {
        val cleaned =
            settings.profiles.values
                .filter { it.id.isNotBlank() }
                .map { sanitizeProfile(it) }
                .sortedBy { it.name.lowercase() }

        val byId = LinkedHashMap<String, LayoutProfile>()
        val usedNames = mutableSetOf<String>()
        for (profile in cleaned) {
            if (!usedNames.add(profile.name.trim().lowercase())) {
                // Keep the payload usable instead of rejecting it: suffix the duplicate name.
                var index = 2
                while (!usedNames.add("${profile.name} $index".trim().lowercase())) {
                    index++
                }
                byId[profile.id] = profile.copy(name = "${profile.name} $index")
            } else {
                byId[profile.id] = profile
            }
        }

        if (byId.isEmpty()) {
            byId[DEFAULT_LAYOUT_ID] = defaultProfile()
        }

        // A system always has a default layout to fall back to.
        if (!byId.containsKey(DEFAULT_LAYOUT_ID)) {
            val first = byId.values.first()
            byId[DEFAULT_LAYOUT_ID] =
                first.copy(
                    id = DEFAULT_LAYOUT_ID,
                    name = DEFAULT_LAYOUT_NAME,
                    isDefault = true,
                )
        }

        val activeId =
            when {
                settings.activeLayoutId in byId -> settings.activeLayoutId
                else -> DEFAULT_LAYOUT_ID
            }

        return SystemLayoutSettings(
            profiles = byId,
            activeLayoutId = activeId,
            schemaVersion = LAYOUTS_SCHEMA_VERSION,
        )
    }

    private fun sanitizeProfile(profile: LayoutProfile): LayoutProfile =
        profile.copy(
            name = profile.name.trim().ifBlank { DEFAULT_LAYOUT_NAME },
            offsets =
                profile.offsets
                    .filterKeys { it.isNotBlank() }
                    .mapValues { (_, offset) ->
                        TouchControllerSettingsManager.KeyOffset(
                            x = offset.x.sanitizeOffset(),
                            y = offset.y.sanitizeOffset(),
                        )
                    },
            extraButtons =
                profile.extraButtons
                    .filter { it.key != 0 }
                    .distinctBy { it.key }
                    .map {
                        it.copy(
                            x = it.x.sanitizeRatio(),
                            y = it.y.sanitizeRatio(),
                        )
                    },
            turboKeys = profile.turboKeys.filter { it != 0 }.toSet(),
            scale = profile.scale.sanitizeTo(MIN_NORMALIZED, MAX_NORMALIZED, TouchControllerSettingsManager.DEFAULT_SCALE),
            rotation =
                profile.rotation.sanitizeTo(
                    -MAX_NORMALIZED,
                    MAX_NORMALIZED,
                    TouchControllerSettingsManager.DEFAULT_ROTATION,
                ),
            marginX = profile.marginX.sanitizeTo(MIN_MARGIN_RATIO, MAX_MARGIN_RATIO, 0f),
            marginY = profile.marginY.sanitizeTo(MIN_MARGIN_RATIO, MAX_MARGIN_RATIO, 0f),
            schemaVersion = LAYOUTS_SCHEMA_VERSION,
        )

    private fun Float.sanitizeTo(
        min: Float,
        max: Float,
        fallback: Float,
    ): Float = if (isFinite()) coerceIn(min, max) else fallback

    private fun Float.sanitizeOffset(): Float = sanitizeTo(-MAX_ABS_OFFSET_DP, MAX_ABS_OFFSET_DP, 0f)

    private fun Float.sanitizeRatio(): Float = sanitizeTo(MIN_EXTRA_POSITION, MAX_EXTRA_POSITION, 0.5f)
}

/**
 * Layout management operations. All of them are pure: they take a valid configuration and return
 * either the next valid configuration or a typed failure, which makes the business rules testable
 * without a device.
 */
object LayoutsManager {
    fun create(
        settings: SystemLayoutSettings,
        name: String,
        id: String,
    ): LayoutOpResult {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return LayoutOpResult.Failure(LayoutOpFailure.BLANK_NAME)
        if (settings.profiles.containsKey(id)) {
            return LayoutOpResult.Failure(LayoutOpFailure.DUPLICATE_NAME)
        }
        if (nameExists(settings, trimmed, exceptId = null)) {
            return LayoutOpResult.Failure(LayoutOpFailure.DUPLICATE_NAME)
        }

        // A new layout starts from the default geometry, not from the currently edited one.
        val base = settings.profiles[DEFAULT_LAYOUT_ID] ?: LayoutsCodec.defaultProfile()
        val created =
            base.copy(
                id = id,
                name = trimmed,
                isDefault = false,
            )
        return LayoutOpResult.Success(
            LayoutsCodec.sanitize(
                settings.copy(
                    profiles = settings.profiles + (id to created),
                    activeLayoutId = id,
                ),
            ),
        )
    }

    fun duplicate(
        settings: SystemLayoutSettings,
        sourceId: String,
        newId: String,
        newName: String,
    ): LayoutOpResult {
        val source = settings.profiles[sourceId] ?: return LayoutOpResult.Failure(LayoutOpFailure.NOT_FOUND)
        val trimmed = newName.trim()
        if (trimmed.isBlank()) return LayoutOpResult.Failure(LayoutOpFailure.BLANK_NAME)
        if (nameExists(settings, trimmed, exceptId = null)) {
            return LayoutOpResult.Failure(LayoutOpFailure.DUPLICATE_NAME)
        }
        val copy =
            source.copy(
                id = newId,
                name = trimmed,
                isDefault = false,
            )
        return LayoutOpResult.Success(
            LayoutsCodec.sanitize(
                settings.copy(
                    profiles = settings.profiles + (newId to copy),
                    activeLayoutId = newId,
                ),
            ),
        )
    }

    fun rename(
        settings: SystemLayoutSettings,
        id: String,
        newName: String,
    ): LayoutOpResult {
        val target = settings.profiles[id] ?: return LayoutOpResult.Failure(LayoutOpFailure.NOT_FOUND)
        val trimmed = newName.trim()
        if (trimmed.isBlank()) return LayoutOpResult.Failure(LayoutOpFailure.BLANK_NAME)
        if (nameExists(settings, trimmed, exceptId = id)) {
            return LayoutOpResult.Failure(LayoutOpFailure.DUPLICATE_NAME)
        }
        return LayoutOpResult.Success(
            LayoutsCodec.sanitize(
                settings.copy(profiles = settings.profiles + (id to target.copy(name = trimmed))),
            ),
        )
    }

    fun delete(
        settings: SystemLayoutSettings,
        id: String,
    ): LayoutOpResult {
        if (!settings.profiles.containsKey(id)) return LayoutOpResult.Failure(LayoutOpFailure.NOT_FOUND)
        if (settings.profiles.size <= 1) return LayoutOpResult.Failure(LayoutOpFailure.CANNOT_DELETE_LAST)

        val remaining = settings.profiles - id
        // Deleting the active layout always falls back to the default one.
        val nextActive =
            if (settings.activeLayoutId == id) {
                DEFAULT_LAYOUT_ID
            } else {
                settings.activeLayoutId
            }
        return LayoutOpResult.Success(
            LayoutsCodec.sanitize(
                settings.copy(
                    profiles = remaining,
                    activeLayoutId = nextActive,
                ),
            ),
        )
    }

    fun setActive(
        settings: SystemLayoutSettings,
        id: String,
    ): LayoutOpResult {
        if (!settings.profiles.containsKey(id)) return LayoutOpResult.Failure(LayoutOpFailure.NOT_FOUND)
        return LayoutOpResult.Success(settings.copy(activeLayoutId = id))
    }

    /** Restores the geometry of a single profile to the shipped default. */
    fun resetProfile(
        settings: SystemLayoutSettings,
        id: String,
    ): LayoutOpResult {
        val target = settings.profiles[id] ?: return LayoutOpResult.Failure(LayoutOpFailure.NOT_FOUND)
        val fresh = LayoutsCodec.defaultProfile().copy(id = id, name = target.name, isDefault = target.isDefault)
        return LayoutOpResult.Success(
            LayoutsCodec.sanitize(settings.copy(profiles = settings.profiles + (id to fresh))),
        )
    }

    /** The profile currently in use, falling back to the default one. */
    fun activeProfile(settings: SystemLayoutSettings): LayoutProfile =
        settings.profiles[settings.activeLayoutId]
            ?: settings.profiles[DEFAULT_LAYOUT_ID]
            ?: LayoutsCodec.defaultProfile()

    private fun nameExists(
        settings: SystemLayoutSettings,
        name: String,
        exceptId: String?,
    ): Boolean {
        val needle = name.trim().lowercase()
        return settings.profiles.values.any { it.id != exceptId && it.name.trim().lowercase() == needle }
    }
}

const val DEFAULT_LAYOUT_NAME = "Default"