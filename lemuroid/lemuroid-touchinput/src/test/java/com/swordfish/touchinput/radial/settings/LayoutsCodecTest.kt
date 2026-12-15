package com.swordfish.touchinput.radial.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Business rules of the multi layout feature (spec §4.4, §4.5, acceptance E2-06..E2-11).
 *
 * These tests run on the JVM and do not need a device: the rules live in pure functions on
 * purpose.
 */
class LayoutsCodecTest {
    private fun settings(vararg profiles: LayoutProfile): SystemLayoutSettings =
        SystemLayoutSettings(profiles.associateBy { it.id }, profiles.first().id)

    // --- migration -------------------------------------------------------------------------

    @Test
    fun `migrate wraps legacy settings into a single default profile`() {
        val legacy =
            TouchControllerSettingsManager.Settings(
                scale = 0.8f,
                rotation = 0.25f,
                marginX = 0.2f,
                marginY = 0.3f,
                offsets = mapOf("k1" to TouchControllerSettingsManager.KeyOffset(4f, 5f)),
                extraButtons = listOf(TouchControllerSettingsManager.ExtraButton(1, 0.4f, 0.6f)),
                turboKeys = setOf(2),
            )

        val migrated = LayoutsCodec.migrate(legacy)

        assertEquals(1, migrated.profiles.size)
        assertEquals(DEFAULT_LAYOUT_ID, migrated.activeLayoutId)
        val profile = migrated.profiles.getValue(DEFAULT_LAYOUT_ID)
        assertTrue(profile.isDefault)
        assertEquals(0.8f, profile.scale, 0.001f)
        assertEquals(0.25f, profile.rotation, 0.001f)
        assertEquals(4f, profile.offsets.getValue("k1").x, 0.001f)
        assertEquals(0.4f, profile.extraButtons.single().x, 0.001f)
        assertEquals(setOf(2), profile.turboKeys)
    }

    @Test
    fun `migrate is idempotent`() {
        val once = LayoutsCodec.migrate(null)
        val twice = LayoutsCodec.migrate(null)
        assertEquals(once, twice)
        assertEquals(1, once.profiles.size)
    }

    @Test
    fun `migrate of null produces a usable default layout`() {
        val migrated = LayoutsCodec.migrate(null)
        assertEquals(DEFAULT_LAYOUT_ID, migrated.activeLayoutId)
        assertTrue(migrated.profiles.getValue(DEFAULT_LAYOUT_ID).isDefault)
    }

    // --- sanitize --------------------------------------------------------------------------

    @Test
    fun `sanitize clamps out of range and non finite values`() {
        val broken =
            LayoutProfile(
                id = "p1",
                name = "  Broken  ",
                scale = Float.NaN,
                rotation = 9999f,
                marginX = Float.POSITIVE_INFINITY,
                marginY = -5f,
                offsets =
                    mapOf(
                        "k1" to
                            TouchControllerSettingsManager.KeyOffset(
                                Float.NaN,
                                999999f,
                            ),
                        " " to TouchControllerSettingsManager.KeyOffset(1f, 1f),
                    ),
                extraButtons =
                    listOf(
                        TouchControllerSettingsManager.ExtraButton(1, 5f, -5f),
                        TouchControllerSettingsManager.ExtraButton(1, 0.5f, 0.5f),
                        TouchControllerSettingsManager.ExtraButton(0, 0.5f, 0.5f),
                    ),
            )

        val sanitized = LayoutsCodec.sanitize(settings(broken))
        val profile = sanitized.profiles.getValue("p1")

        assertEquals("Broken", profile.name)
        // scale and rotation are normalized interpolation factors (0..1), not absolute values.
        assertEquals(TouchControllerSettingsManager.DEFAULT_SCALE, profile.scale, 0.001f)
        assertEquals(1f, profile.rotation, 0.001f)
        assertEquals(0f, profile.marginX, 0.001f)
        assertEquals(0f, profile.marginY, 0.001f)
        assertFalse(profile.offsets.containsKey(" "))
        assertEquals(0f, profile.offsets.getValue("k1").x, 0.001f)
        assertEquals(2000f, profile.offsets.getValue("k1").y, 0.001f)
        // key 0 is not a real button, and duplicate keys collapse to a single button.
        assertEquals(1, profile.extraButtons.size)
        assertEquals(0.95f, profile.extraButtons.single().x, 0.001f)
        assertEquals(0.05f, profile.extraButtons.single().y, 0.001f)
    }

    @Test
    fun `sanitize creates a default layout when payload is empty`() {
        val sanitized = LayoutsCodec.sanitize(SystemLayoutSettings(emptyMap(), activeLayoutId = "missing"))
        assertEquals(1, sanitized.profiles.size)
        assertEquals(DEFAULT_LAYOUT_ID, sanitized.activeLayoutId)
    }

    @Test
    fun `sanitize falls back to default when active id is unknown`() {
        val custom = LayoutProfile(id = "p1", name = "Custom")
        val sanitized =
            LayoutsCodec.sanitize(
                SystemLayoutSettings(
                    profiles = mapOf("p1" to custom),
                    activeLayoutId = "nope",
                ),
            )
        assertEquals(DEFAULT_LAYOUT_ID, sanitized.activeLayoutId)
        assertEquals(2, sanitized.profiles.size)
    }

    @Test
    fun `sanitize makes duplicate names unique instead of dropping data`() {
        val a = LayoutProfile(id = "a", name = "Same")
        val b = LayoutProfile(id = "b", name = " same ")
        val sanitized = LayoutsCodec.sanitize(settings(a, b))
        val names = sanitized.profiles.values.map { it.name.lowercase() }
        assertEquals(names.size, names.distinct().size)
    }

    // --- encode / decode -------------------------------------------------------------------

    @Test
    fun `encode decode round trip keeps every field`() {
        val profile =
            LayoutProfile(
                id = "p1",
                name = "Thumb",
                offsets = mapOf("k1" to TouchControllerSettingsManager.KeyOffset(1f, 2f)),
                extraButtons = listOf(TouchControllerSettingsManager.ExtraButton(3, 0.2f, 0.7f)),
                turboKeys = setOf(4),
            )
        val original = settings(profile)

        val decoded = LayoutsCodec.decode(LayoutsCodec.encode(original))

        assertEquals(original, decoded)
    }

    @Test
    fun `decode of junk returns null instead of throwing`() {
        assertNull(LayoutsCodec.decode(null))
        assertNull(LayoutsCodec.decode(""))
        assertNull(LayoutsCodec.decode("{not json"))
        assertNull(LayoutsCodec.decode("""{"profiles": 42}"""))
    }

    @Test
    fun `decode tolerates unknown fields from other versions`() {
        val raw = """{"profiles":{"p1":{"id":"p1","name":"X","futureField":true}},"activeLayoutId":"p1"}"""
        val decoded = LayoutsCodec.decode(raw)
        assertNotNull(decoded)
        assertEquals("X", decoded!!.profiles.getValue("p1").name)
    }

    // --- create ----------------------------------------------------------------------------

    @Test
    fun `create adds independent profiles up to three`() {
        var current = LayoutsCodec.migrate(null)
        current = (LayoutsManager.create(current, "One Hand", "l1") as LayoutOpResult.Success).settings
        current = (LayoutsManager.create(current, "Big Buttons", "l2") as LayoutOpResult.Success).settings

        assertEquals(3, current.profiles.size)
        assertEquals("l2", current.activeLayoutId)
    }

    @Test
    fun `create rejects blank and duplicate names`() {
        val base = LayoutsCodec.migrate(null)
        assertEquals(
            LayoutOpFailure.BLANK_NAME,
            (LayoutsManager.create(base, "   ", "l1") as LayoutOpResult.Failure).reason,
        )
        assertEquals(
            LayoutOpFailure.DUPLICATE_NAME,
            (LayoutsManager.create(base, "  Default ", "l2") as LayoutOpResult.Failure).reason,
        )
    }

    @Test
    fun `editing one profile does not change another`() {
        var current = LayoutsCodec.migrate(null)
        current = (LayoutsManager.create(current, "Second", "l1") as LayoutOpResult.Success).settings

        val second = current.profiles.getValue("l1")
        val edited =
            current.copy(
                profiles =
                    current.profiles +
                        (
                            "l1" to
                                second.copy(
                                    offsets = mapOf("k1" to TouchControllerSettingsManager.KeyOffset(30f, 40f)),
                                )
                        ),
            )

        assertEquals(0f, edited.profiles.getValue(DEFAULT_LAYOUT_ID).offsets.size.toFloat(), 0f)
        assertEquals(30f, edited.profiles.getValue("l1").offsets.getValue("k1").x, 0.001f)
        // The original object is untouched, so profiles can never alias each other.
        assertEquals(emptyMap<String, TouchControllerSettingsManager.KeyOffset>(), second.offsets)
    }

    // --- duplicate / rename / delete -------------------------------------------------------

    @Test
    fun `duplicate copies content but uses a new id`() {
        var current = LayoutsCodec.migrate(null)
        current =
            (
                LayoutsManager.create(current, "Source", "l1") as LayoutOpResult.Success
            ).settings.copy(
                profiles =
                    (
                        LayoutsManager.create(current, "Source", "l1") as LayoutOpResult.Success
                    ).settings.profiles +
                        (
                            "l1" to
                                LayoutProfile(
                                    id = "l1",
                                    name = "Source",
                                    offsets = mapOf("k1" to TouchControllerSettingsManager.KeyOffset(7f, 8f)),
                                )
                        ),
            )

        val duplicated = (LayoutsManager.duplicate(current, "l1", "l2", "Source Copy") as LayoutOpResult.Success).settings

        assertEquals(7f, duplicated.profiles.getValue("l2").offsets.getValue("k1").x, 0.001f)
        assertNotEquals("l1", duplicated.profiles.getValue("l2").id)
        assertFalse(duplicated.profiles.getValue("l2").isDefault)
    }

    @Test
    fun `rename rejects blank, duplicate and unknown`() {
        val base = LayoutsCodec.migrate(null)
        assertEquals(
            LayoutOpFailure.BLANK_NAME,
            (LayoutsManager.rename(base, DEFAULT_LAYOUT_ID, " ") as LayoutOpResult.Failure).reason,
        )
        assertEquals(
            LayoutOpFailure.NOT_FOUND,
            (LayoutsManager.rename(base, "nope", "X") as LayoutOpResult.Failure).reason,
        )

        val withSecond = (LayoutsManager.create(base, "Second", "l1") as LayoutOpResult.Success).settings
        assertEquals(
            LayoutOpFailure.DUPLICATE_NAME,
            (LayoutsManager.rename(withSecond, "l1", "default") as LayoutOpResult.Failure).reason,
        )
        val renamed = (LayoutsManager.rename(withSecond, "l1", " Renamed ") as LayoutOpResult.Success).settings
        assertEquals("Renamed", renamed.profiles.getValue("l1").name)
    }

    @Test
    fun `delete of the active layout falls back to default`() {
        var current = LayoutsCodec.migrate(null)
        current = (LayoutsManager.create(current, "Temp", "l1") as LayoutOpResult.Success).settings
        assertEquals("l1", current.activeLayoutId)

        val deleted = (LayoutsManager.delete(current, "l1") as LayoutOpResult.Success).settings

        assertEquals(1, deleted.profiles.size)
        assertEquals(DEFAULT_LAYOUT_ID, deleted.activeLayoutId)
    }

    @Test
    fun `delete of the last layout is refused`() {
        val base = LayoutsCodec.migrate(null)
        assertEquals(
            LayoutOpFailure.CANNOT_DELETE_LAST,
            (LayoutsManager.delete(base, DEFAULT_LAYOUT_ID) as LayoutOpResult.Failure).reason,
        )
    }

    @Test
    fun `reset profile restores default geometry but keeps identity`() {
        val dirty =
            LayoutProfile(
                id = "p1",
                name = "Messy",
                scale = 1.4f,
                offsets = mapOf("k1" to TouchControllerSettingsManager.KeyOffset(50f, 50f)),
            )
        val state = SystemLayoutSettings(mapOf("p1" to dirty), "p1")

        val reset = (LayoutsManager.resetProfile(state, "p1") as LayoutOpResult.Success).settings
        val profile = reset.profiles.getValue("p1")

        assertEquals("Messy", profile.name)
        assertEquals(TouchControllerSettingsManager.DEFAULT_SCALE, profile.scale, 0.001f)
        assertTrue(profile.offsets.isEmpty())
    }

    @Test
    fun `setActive rejects unknown ids`() {
        val base = LayoutsCodec.migrate(null)
        assertEquals(
            LayoutOpFailure.NOT_FOUND,
            (LayoutsManager.setActive(base, "missing") as LayoutOpResult.Failure).reason,
        )
    }
}