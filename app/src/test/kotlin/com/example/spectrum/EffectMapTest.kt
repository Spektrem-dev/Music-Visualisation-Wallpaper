package com.example.spectrum

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EffectMapTest {

    @Test
    fun emptyAndBlankReturnEmpty() {
        assertTrue(EffectMap.parse("").isEmpty)
        assertTrue(EffectMap.parse("   ").isEmpty)
        assertTrue(EffectMap.parse(null).isEmpty)
        assertTrue(EffectMap.parse(EffectMap.DEFAULT_STRING).isEmpty)
    }

    @Test
    fun trialStringParsesCleanly() {
        val m = EffectMap.parse(EffectMap.TRIAL_STRING)
        assertEquals(2, m.entries.size)
        assertEquals(EffectMap.Effect.JUMP, m.forSource(EffectMap.Source.KICK)?.effect)
        assertEquals(EffectMap.Strength.MEDIUM, m.forSource(EffectMap.Source.KICK)?.strength)
        assertEquals(EffectMap.Effect.ZOOM, m.forSource(EffectMap.Source.BASS)?.effect)
        assertEquals(EffectMap.Strength.MEDIUM, m.forSource(EffectMap.Source.BASS)?.strength)
        assertEquals(EffectMap.TRIAL_STRING, m.encode())
    }

    @Test
    fun roundTripAllValidMappings() {
        val raw = "kick=jump:3;snare=flash:1;hats=tilt:2;drop=shake:2;bass=zoom:2;mids=glow:1;highs=color_shift:2;energy=speed:1;build_up=brightness:3"
        val m = EffectMap.parse(raw)
        assertEquals(9, m.entries.size)
        assertEquals(raw, m.encode())
        assertEquals(EffectMap.Source.SNARE, m.ownerOf(EffectMap.Effect.FLASH))
    }

    @Test
    fun ignoresJunkUnknownsNoneAndOff() {
        val raw = "bogus=zoom:2;kick=nope:2;kick=none:2;bass=glow:0;badtoken;=zoom:1;kick=:1;snare=flash:99;snare=flash:abc;mids=bright:1;highs=warm_cool:1"
        val m = EffectMap.parse(raw)
        assertEquals(1, m.entries.size)
        assertEquals(EffectMap.Source.HIGHS, m.entries[0].source)
        assertEquals(EffectMap.Effect.WARM_COOL, m.entries[0].effect)
    }

    @Test
    fun enforcesTakenRuleFirstWins() {
        val m = EffectMap.parse("kick=flash:2;snare=flash:3;hats=zoom:1")
        assertEquals(2, m.entries.size)
        assertEquals(EffectMap.Source.KICK, m.ownerOf(EffectMap.Effect.FLASH))
        assertNull(m.forSource(EffectMap.Source.SNARE))
        assertEquals(EffectMap.Effect.ZOOM, m.forSource(EffectMap.Source.HATS)?.effect)
    }

    @Test
    fun enforcesOneEntryPerSourceFirstWins() {
        val m = EffectMap.parse("kick=jump:1;kick=flash:3")
        assertEquals(1, m.entries.size)
        assertEquals(EffectMap.Effect.JUMP, m.forSource(EffectMap.Source.KICK)?.effect)
        assertEquals(EffectMap.Strength.SUBTLE, m.forSource(EffectMap.Source.KICK)?.strength)
    }

    @Test
    fun rejectsHitOnlyEffectsForLevelSources() {
        val m = EffectMap.parse("bass=jump:2;mids=flash:2;highs=shake:2;energy=tilt:2;build_up=left_right:2;drop=jump:2")
        assertEquals(1, m.entries.size)
        assertEquals(EffectMap.Source.DROP, m.entries[0].source)
        assertEquals(EffectMap.Effect.JUMP, m.entries[0].effect)
    }

    @Test
    fun allStarterSetsRoundTripCleanly() {
        for (set in EffectMap.STARTER_SETS) {
            val parsed = EffectMap.parse(set.mapping)
            assertTrue("starter set ${set.key} should not be empty", parsed.isNotEmpty)
            assertEquals("starter set ${set.key} should round-trip identically", set.mapping, parsed.encode())
            assertNull("starter set ${set.key} should not enable Warp by default", parsed.ownerOf(EffectMap.Effect.WARP))
        }
    }

    @Test
    fun withChangeEnforcesRulesAndOrdering() {
        var m = EffectMap.Mapping.EMPTY
        // Assign bass then kick -> output stays in Source ordinal order (kick before bass)
        m = m.withChange(EffectMap.Source.BASS, EffectMap.Effect.ZOOM, EffectMap.Strength.MEDIUM)
        m = m.withChange(EffectMap.Source.KICK, EffectMap.Effect.JUMP, EffectMap.Strength.SUBTLE)
        assertEquals("kick=jump:1;bass=zoom:2", m.encode())

        // Cannot steal Zoom from Bass for Mids
        val blockedSteal = m.withChange(EffectMap.Source.MIDS, EffectMap.Effect.ZOOM, EffectMap.Strength.STRONG)
        assertEquals("kick=jump:1;bass=zoom:2", blockedSteal.encode())

        // Cannot assign hit-only Flash to Bass
        val blockedHitOnly = m.withChange(EffectMap.Source.BASS, EffectMap.Effect.FLASH, EffectMap.Strength.SUBTLE)
        assertEquals("kick=jump:1;bass=zoom:2", blockedHitOnly.encode())

        // Updating same source's own effect strength works
        m = m.withChange(EffectMap.Source.KICK, EffectMap.Effect.JUMP, EffectMap.Strength.STRONG)
        assertEquals("kick=jump:3;bass=zoom:2", m.encode())

        // OFF or NONE removes the source cleanly
        m = m.withChange(EffectMap.Source.KICK, EffectMap.Effect.JUMP, EffectMap.Strength.OFF)
        assertEquals("bass=zoom:2", m.encode())
        m = m.withChange(EffectMap.Source.BASS, EffectMap.Effect.NONE, EffectMap.Strength.MEDIUM)
        assertTrue(m.isEmpty)
    }

    @Test
    fun effectsForFiltersHitOnlyForLevelSources() {
        val bassFx = EffectMap.effectsFor(EffectMap.Source.BASS)
        assertTrue(bassFx.none { it.hitOnly })
        assertTrue(bassFx.none { it == EffectMap.Effect.NONE })
        val kickFx = EffectMap.effectsFor(EffectMap.Source.KICK)
        assertTrue(kickFx.contains(EffectMap.Effect.JUMP))
        assertTrue(kickFx.contains(EffectMap.Effect.FLASH))
        assertTrue(kickFx.none { it == EffectMap.Effect.NONE })
    }
}
