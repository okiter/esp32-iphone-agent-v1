package ai.manina.agent

import ai.manina.agent.data.KeyValues
import ai.manina.agent.run.LearnedCoordStore
import ai.manina.agent.run.ListVisitTracker.Spot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LearnedCoordStoreTest {

    private class MemoryKV : KeyValues {
        private val booleans = mutableMapOf<String, Boolean>()
        private val strings = mutableMapOf<String, String?>()

        override fun bool(key: String, default: Boolean): Boolean = booleans[key] ?: default
        override fun putBool(key: String, value: Boolean) { booleans[key] = value }
        override fun string(key: String): String? = strings[key]
        override fun putString(key: String, value: String?) {
            if (value == null) strings.remove(key) else strings[key] = value
        }
    }

    @Test fun coldStartAndRequiresThreeClusteredCompletedRunsBeforeTrusting() {
        val kv = MemoryKV()
        var now = 1000L
        val store = LearnedCoordStore(kv, deviceKey = "Xiaomi_2304FPN6DC", clock = { now })
        val scope = store.scopeKey("xhs_search_comment", 1200, 2600)

        assertNull(store.trusted(scope, LearnedCoordStore.Slots.ALBUM_ICON))

        // Run 1: not trusted yet
        store.commitRun(scope, mapOf(LearnedCoordStore.Slots.ALBUM_ICON to listOf(Spot(230, 780))))
        assertNull(store.trusted(scope, LearnedCoordStore.Slots.ALBUM_ICON))
        assertEquals(1, store.entry(scope, LearnedCoordStore.Slots.ALBUM_ICON)?.trustedRuns)

        // Run 2: clustered within ±40‰, still not trusted
        now += 1000L
        store.commitRun(scope, mapOf(LearnedCoordStore.Slots.ALBUM_ICON to listOf(Spot(240, 790), Spot(250, 792))))
        assertNull(store.trusted(scope, LearnedCoordStore.Slots.ALBUM_ICON))
        assertEquals(2, store.entry(scope, LearnedCoordStore.Slots.ALBUM_ICON)?.trustedRuns)

        // Run 3: reaches MIN_TRUSTED_RUNS=3 and persists across store re-instantiation
        now += 1000L
        store.commitRun(scope, mapOf(LearnedCoordStore.Slots.ALBUM_ICON to listOf(Spot(245, 788))))
        val reloaded = LearnedCoordStore(kv, deviceKey = "Xiaomi_2304FPN6DC")
        val trusted = reloaded.trusted(scope, LearnedCoordStore.Slots.ALBUM_ICON)
        assertNotNull(trusted)
        assertTrue(trusted!!.x in 230..250)
        assertTrue(trusted.y in 780..792)
    }

    @Test fun dropsWideSpreadWithinRunAndResetsOnLayoutDrift() {
        val kv = MemoryKV()
        val store = LearnedCoordStore(kv, deviceKey = "OPPO_FindX7")
        val scope = store.scopeKey("xhs_search_comment", 1440, 3168)

        // Single-run spread > 40‰ (200 vs 350) is rejected completely
        store.commitRun(
            scope,
            mapOf(LearnedCoordStore.Slots.SEND_ATTACHED to listOf(Spot(200, 500), Spot(350, 500))),
        )
        assertNull(store.entry(scope, LearnedCoordStore.Slots.SEND_ATTACHED))

        // Build 3 consistent runs at ~(850, 720)
        repeat(3) {
            store.commitRun(scope, mapOf(LearnedCoordStore.Slots.SEND_ATTACHED to listOf(Spot(850, 720))))
        }
        assertEquals(Spot(850, 720), store.trusted(scope, LearnedCoordStore.Slots.SEND_ATTACHED))

        // Layout drift (> 40‰ jump to 780, 620) resets trustedRuns back to 1 instead of blindly trusting or mixing
        store.commitRun(scope, mapOf(LearnedCoordStore.Slots.SEND_ATTACHED to listOf(Spot(780, 620))))
        assertNull(store.trusted(scope, LearnedCoordStore.Slots.SEND_ATTACHED))
        val entry = store.entry(scope, LearnedCoordStore.Slots.SEND_ATTACHED)!!
        assertEquals(1, entry.trustedRuns)
        assertEquals(Spot(780, 620), Spot(entry.x, entry.y))
    }

    @Test fun demotesAfterTwoConsecutiveScriptFailuresAndRecoversAfterThreeNewRuns() {
        val kv = MemoryKV()
        val store = LearnedCoordStore(kv, deviceKey = "Redmi_M2102J2SC")
        val scope = store.scopeKey("xhs_search_comment", 1080, 2400)
        val slot = LearnedCoordStore.Slots.FILTER_COLLAPSE

        repeat(3) {
            store.commitRun(scope, mapOf(slot to listOf(Spot(746, 704))))
        }
        assertEquals(Spot(746, 704), store.trusted(scope, slot))

        // 1st failure leaves trust intact; subsequent success resets streak to 0
        assertFalse(store.recordScriptFailure(scope, slot))
        assertNotNull(store.trusted(scope, slot))
        store.recordScriptSuccess(scope, slot)
        assertEquals(0, store.entry(scope, slot)?.consecutiveFails)

        // Two consecutive failures demote immediately
        assertFalse(store.recordScriptFailure(scope, slot))
        assertTrue(store.recordScriptFailure(scope, slot))
        assertNull(store.trusted(scope, slot))

        // Re-learning on new coordinate (790, 620) requires 3 full runs again
        store.commitRun(scope, mapOf(slot to listOf(Spot(790, 620))))
        assertNull(store.trusted(scope, slot))
        store.commitRun(scope, mapOf(slot to listOf(Spot(792, 618))))
        assertNull(store.trusted(scope, slot))
        store.commitRun(scope, mapOf(slot to listOf(Spot(788, 622))))
        assertEquals(Spot(790, 620), store.trusted(scope, slot))
    }

    @Test fun isolatesScopesByDeviceResolutionAndIntent() {
        val kv = MemoryKV()
        val devA = LearnedCoordStore(kv, deviceKey = "DeviceA")
        val devB = LearnedCoordStore(kv, deviceKey = "DeviceB")
        val scopeA1080 = devA.scopeKey("xhs_search_comment", 1080, 2400)
        val scopeA1440 = devA.scopeKey("xhs_search_comment", 1440, 3200)
        val scopeOtherIntent = devA.scopeKey("other_intent", 1080, 2400)
        val scopeB1080 = devB.scopeKey("xhs_search_comment", 1080, 2400)

        repeat(3) {
            devA.commitRun(scopeA1080, mapOf(LearnedCoordStore.Slots.DETAIL_BACK to listOf(Spot(55, 72))))
        }
        assertNotNull(devA.trusted(scopeA1080, LearnedCoordStore.Slots.DETAIL_BACK))
        assertNull(devA.trusted(scopeA1440, LearnedCoordStore.Slots.DETAIL_BACK))
        assertNull(devA.trusted(scopeOtherIntent, LearnedCoordStore.Slots.DETAIL_BACK))
        assertNull(devB.trusted(scopeB1080, LearnedCoordStore.Slots.DETAIL_BACK))

        devA.clear(scopeA1080)
        assertNull(devA.trusted(scopeA1080, LearnedCoordStore.Slots.DETAIL_BACK))
    }
}
