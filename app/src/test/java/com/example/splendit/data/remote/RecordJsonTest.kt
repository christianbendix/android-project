package com.example.splendit.data.remote

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordJsonTest {
    @Test
    fun parsesAnExpenseWithCustomShares() {
        val json = JSONObject(
            """{"collectionName":"expenses","id":"e1","group":"g1","creator":"u1",
            "title":"Pizza","amount_ore":45000,"payer":"u1","method":"even",
            "date":"2026-11-20 18:30:00.000Z","participants":["u1","u2","u3"],
            "shares":{"u1":15000,"u2":20000,"u3":10000},"created":"2026-11-20 18:31:02.500Z"}"""
        )

        val e = RecordJson.record(json) as ExpenseRecord

        assertEquals(45_000L, e.amountOre)
        assertEquals(listOf("u1", "u2", "u3"), e.participants)
        assertEquals(20_000L, e.shares!!.getValue("u2"))
        assertEquals(1_795_199_462_500L, e.created)
    }

    @Test
    fun evenSplitHasNoShares() {
        val json = JSONObject(
            """{"collectionName":"expenses","id":"e1","amount_ore":100,"shares":null,
            "participants":[]}"""
        )
        assertNull((RecordJson.record(json) as ExpenseRecord).shares)
    }

    @Test
    fun bodyRoundTripsThroughTheParser() {
        val payment = PaymentRecord("p1", "g1", "e1", "u2", "u1", 15_000, created = 0)
        val body = RecordJson.body(payment).put("collectionName", PAYMENTS)

        assertEquals(payment, RecordJson.record(body))
        assertTrue("server sets created", !RecordJson.body(payment).has("created"))
    }

    @Test
    fun unknownCollectionIsIgnored() {
        assertNull(RecordJson.record(JSONObject("""{"collectionName":"users","id":"u1"}""")))
    }

    @Test
    fun newIdsLookLikePocketBaseIds() {
        val ids = (1..100).map { RecordJson.newId() }
        assertTrue(ids.all { it.matches(Regex("^[a-z0-9]{15}$")) })
        assertEquals(100, ids.toSet().size)
    }

    @Test
    fun storedCopy_readsBackAsTheSameRecord() {
        val records = listOf(
            GroupRecord("g1", "Trip", "Tent", "u1", listOf("u1", "u2"), 1_795_199_462_500),
            ExpenseRecord(
                "e1", "g1", "u1", "Pizza", 45_000, "u1", "even", 1_795_199_400_000,
                listOf("u1", "u2"), mapOf("u1" to 20_000L, "u2" to 25_000L), 1_795_199_462_500
            ),
            ExpenseRecord(
                "e2", "g1", "u1", "Taxi", 100, "u2", "wheel", 1_795_199_400_000,
                listOf("u1", "u2"), null, 1_795_199_462_500
            ),
            PaymentRecord("p1", "g1", "e1", "u2", "u1", 25_000, 1_795_199_462_500),
            MessageRecord("m1", "g1", "u2", "Hi", 1_795_199_462_500),
            GroupChangeRecord(
                "c1",
                "g1",
                "u1",
                GroupChangeRecord.KIND_REMOVE,
                "Sofie Lund",
                "u2",
                1_795_199_462_500
            ),
            ReminderRecord("r1", "g1", "u1", "u2", 15_000, 1_795_199_462_500),
            ProfileChangeRecord("pc1", "u1", "Peter Hansen", "+4511111111", 1_795_199_462_500),
            ExpenseRecord(
                "e3", "g1", "u1", "Gone", 100, "u1", "even", 1_795_199_400_000,
                listOf("u1", "u2"), null, 1_795_199_462_500, deleted = true
            ),
            ExpenseChangeRecord(
                id = "x1",
                group = "g1",
                expense = "e1",
                by = "u1",
                kind = ExpenseChangeRecord.KIND_EDIT,
                title = "Pizza and cola",
                amountOre = 48_000,
                date = 1_795_132_800_000,
                payer = "u2",
                participants = listOf("u1", "u2"),
                shares = mapOf("u1" to 18_000L, "u2" to 30_000L),
                created = 1_795_199_462_500
            ),
            ProfilePhotoRecord(
                "ph1",
                "u1",
                localPath = "/data/photos/ph1.jpg",
                created = 1_795_199_462_500
            ),
            ProfilePhotoRecord("ph2", "u2", file = "me_abc.jpg", created = 1_795_199_462_500),
            ExpenseChangeRecord(
                id = "x2",
                group = "g1",
                expense = "e2",
                by = "u1",
                kind = ExpenseChangeRecord.KIND_DELETE,
                created = 1_795_199_462_500
            )
        )

        records.forEach { assertEquals(it, RecordJson.stored(RecordJson.stored(it))) }
        assertNull(RecordJson.stored("{not json"))
    }

    @Test
    fun aGroupsJackpot_andAReady_roundTripThroughTheCache() {
        val group = GroupRecord(
            id = "g1",
            name = "Trip",
            description = "",
            admin = "u1",
            members = listOf("u1", "u2"),
            created = 1_000,
            jackpotMaxOre = 50_000,
            jackpotPotOre = 12_000,
            jackpotShares = mapOf("u1" to 7_000L, "u2" to 5_000L),
            jackpotRound = 2
        )
        val ready = JackpotReadyRecord("r1", "g1", "u2", round = 2, created = 2_000)
        val change = GroupChangeRecord(
            id = "c1",
            group = "g1",
            by = "u1",
            kind = GroupChangeRecord.KIND_JACKPOT,
            created = 3_000,
            amountOre = 50_000
        )

        assertEquals(group, RecordJson.stored(RecordJson.stored(group)))
        assertEquals(ready, RecordJson.stored(RecordJson.stored(ready)))
        assertEquals(change, RecordJson.stored(RecordJson.stored(change)))
    }

    @Test
    fun aGroupFromAServerWithoutTheJackpot_hasNone() {
        val json = JSONObject(
            """{"collectionName":"groups","id":"g1","name":"Trip","admin":"u1",
            "members":["u1"],"created":"2026-11-20 18:31:02.500Z"}"""
        )
        val g = RecordJson.record(json) as GroupRecord
        assertEquals(Triple(0L, 0L, 0), Triple(g.jackpotMaxOre, g.jackpotPotOre, g.jackpotRound))
        assertTrue(g.jackpotShares.isEmpty())
    }
}
