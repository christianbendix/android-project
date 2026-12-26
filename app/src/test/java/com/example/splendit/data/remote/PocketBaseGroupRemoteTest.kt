package com.example.splendit.data.remote

import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** The PocketBase client against a scripted server; never the real backend. */
class PocketBaseGroupRemoteTest {
    private val server = MockWebServer()
    private lateinit var remote: PocketBaseGroupRemote

    @Before
    fun setUp() {
        server.start()
        val client = OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build()
        val api = PocketBaseDataApi(client, server.url("/"))
        remote = PocketBaseGroupRemote(api, PocketBaseRealtime(client, api))
    }

    @After
    fun tearDown() = server.shutdown()

    private fun json(code: Int, body: String) = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private fun page(vararg items: String, page: Int = 1, totalPages: Int = 1) = json(
        200,
        """{"page":$page,"perPage":200,"totalPages":$totalPages,"items":[${items.joinToString()}]}"""
    )

    @Test
    fun fetchAll_followsPagesAndLoadsTheMembers() = runBlocking {
        server.enqueue(
            page(
                """{"collectionName":"groups","id":"g1","name":"Trip","admin":"u1",
                "members":["u1","u2"],"created":"2026-11-20 10:00:00.000Z"}""",
                totalPages = 2
            )
        )
        server.enqueue(
            page(
                """{"collectionName":"groups","id":"g2","name":"Flat","admin":"u2",
                "members":["u2"],"created":"2026-11-21 10:00:00.000Z"}""",
                page = 2,
                totalPages = 2
            )
        )
        server.enqueue(page()) // expenses
        server.enqueue(page()) // payments
        server.enqueue(page()) // messages
        server.enqueue(
            page(
                """{"collectionName":"group_changes","id":"c1","group":"g1","by":"u2",
                "kind":"name","text":"Lisbon","member":"","created":"2026-11-22 10:00:00.000Z"}"""
            )
        )
        server.enqueue(page()) // reminders
        server.enqueue(page()) // profile changes
        server.enqueue(
            page(
                """{"collectionName":"expense_changes","id":"x1","group":"g1","expense":"e1",
                "by":"u2","kind":"edit","title":"Wine","amount_ore":36000,"payer":"u2",
                "date":"2026-12-24 00:00:00.000Z","participants":["u1","u2"],"shares":{},
                "created":"2026-12-25 10:00:00.000Z"}"""
            )
        )
        server.enqueue(
            page(
                """{"collectionName":"profile_photos","id":"ph1","user":"u2","photo":"me_x1.jpg",
                "created":"2026-12-25 11:00:00.000Z"}"""
            )
        )
        server.enqueue(
            page(
                """{"collectionName":"spins","id":"sp1","group":"g1","creator":"u2",
                "title":"Firewood","amount_ore":30000,"date":"2026-12-24 00:00:00.000Z",
                "participants":["u1","u2"],"shares":{"u1":10000,"u2":20000},"status":"drawn",
                "winner":"u1","expense":"sp1","reason":"","decliner":"",
                "created":"2026-12-25 12:00:00.000Z"}"""
            )
        )
        server.enqueue(
            page(
                """{"collectionName":"spin_responses","id":"an1","group":"g1","spin":"sp1",
                "user":"u1","accept":true,"created":"2026-12-25 12:05:00.000Z"}"""
            )
        )
        server.enqueue(
            page(
                """{"collectionName":"jackpot_ready","id":"jr1","group":"g1","user":"u2",
                "round":1,"created":"2026-12-25 12:06:00.000Z"}"""
            )
        )
        server.enqueue(
            page(
                """{"collectionName":"users","id":"u1","name":"Peter","phone":"+4511111111"}""",
                """{"collectionName":"users","id":"u2","name":"Sofie","phone":"+4520000002"}"""
            )
        )

        val snapshot = remote.fetchAll()

        assertEquals(listOf("g1", "g2"), snapshot.groups.map { it.id })
        assertEquals(setOf("Peter", "Sofie"), snapshot.users.map { it.name }.toSet())
        assertEquals("Lisbon", snapshot.groupChanges.single().text)
        val change = snapshot.expenseChanges.single()
        assertEquals(ExpenseChangeRecord.KIND_EDIT to 36_000L, change.kind to change.amountOre)
        assertEquals(listOf("u1", "u2"), change.participants)
        assertNull("{} is an equal split", change.shares)
        assertEquals(1_798_070_400_000L, change.date)
        val photo = snapshot.profilePhotos.single()
        assertEquals("u2" to "me_x1.jpg", photo.user to photo.file)
        assertEquals(
            server.url("/api/files/profile_photos/ph1/me_x1.jpg?thumb=200x200").toString(),
            remote.photoUrl(photo)
        )
        val spin = snapshot.spins.single()
        assertEquals(SpinRecord.STATUS_DRAWN to "u1", spin.status to spin.winner)
        assertEquals(mapOf("u1" to 10_000L, "u2" to 20_000L), spin.shares)
        assertEquals(1_798_070_400_000L, spin.date)
        val answer = snapshot.spinResponses.single()
        assertEquals(Triple("sp1", "u1", true), Triple(answer.spin, answer.user, answer.accept))
        val ready = snapshot.jackpotReady.single()
        assertEquals(Triple("g1", "u2", 1), Triple(ready.group, ready.user, ready.round))
        val first = server.takeRequest()
        assertEquals("/api/collections/groups/records", first.requestUrl!!.encodedPath)
        assertEquals("created", first.requestUrl!!.queryParameter("sort"))
        assertEquals("2", server.takeRequest().requestUrl!!.queryParameter("page"))
        repeat(11) { server.takeRequest() }
        val users = server.takeRequest().requestUrl!!.queryParameter("filter")!!
        assertTrue(users, "id='u1'" in users && "id='u2'" in users)
    }

    @Test
    fun create_sendsTheClientChosenId() = runBlocking {
        server.enqueue(json(200, "{}"))

        remote.create(MessageRecord("m1", "g1", "u1", "Hi", created = 0))

        val request = server.takeRequest()
        assertEquals("/api/collections/messages/records", request.path)
        assertEquals("m1", JSONObject(request.body.readUtf8()).getString("id"))
    }

    @Test
    fun aPhoto_isUploadedAsMultipart_fromThePhonesCopy() = runBlocking {
        server.enqueue(json(200, "{}"))
        val file = File.createTempFile("ph1", ".jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }

        remote.create(ProfilePhotoRecord("ph1", "u1", localPath = file.path, created = 0))

        val request = server.takeRequest()
        assertEquals("/api/collections/profile_photos/records", request.path)
        assertTrue(request.getHeader("Content-Type")!!.startsWith("multipart/form-data"))
        val body = request.body.readUtf8()
        assertTrue(body, "name=\"id\"" in body && "ph1" in body)
        assertTrue(body, "name=\"user\"" in body && "u1" in body)
        assertTrue(body, "name=\"photo\"; filename=\"${file.name}\"" in body)
        assertTrue(file.delete())
    }

    @Test
    fun aPhotoWhoseFileIsGone_isRefusedForGood_withoutAsking() = runBlocking {
        val gone = ProfilePhotoRecord("ph1", "u1", localPath = "/nowhere/ph1.jpg", created = 0)

        val error = runCatching { remote.create(gone) }.exceptionOrNull() as HttpException

        assertEquals(HttpException.GONE, error.code)
        assertFalse("never worth retrying", error.isTransient)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun create_retryOfARecordTheServerAlreadyHas_isSuccess() = runBlocking {
        // The first attempt reached the server but its response was lost.
        server.enqueue(json(400, """{"data":{"id":{"code":"validation_invalid_id"}}}"""))
        server.enqueue(json(200, """{"id":"m1"}"""))

        remote.create(MessageRecord("m1", "g1", "u1", "Hi", created = 0))

        server.takeRequest()
        assertEquals("/api/collections/messages/records/m1", server.takeRequest().path)
    }

    @Test
    fun create_rejected_throwsANonTransientError() = runBlocking {
        server.enqueue(json(403, "{}"))
        try {
            remote.create(PaymentRecord("p1", "g1", "e1", "u2", "u1", 100, created = 0))
            fail("expected HttpException")
        } catch (e: HttpException) {
            assertEquals(403, e.code)
            assertTrue(!e.isTransient)
        }
    }

    @Test
    fun create_offline_throwsIOException() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        try {
            remote.create(MessageRecord("m1", "g1", "u1", "Hi", created = 0))
            fail("expected IOException")
        } catch (e: IOException) {
            // expected
        }
    }

    @Test
    fun findUser_returnsNullWhenNobodyHasIt() = runBlocking {
        server.enqueue(json(200, """{"id":"u2","name":"Sofie","phone":"+4520000002"}"""))
        server.enqueue(json(404, """{"message":"Not found"}"""))

        assertEquals("Sofie", remote.findUser("+4520000002")!!.name)
        assertNull(remote.findUser("nobody@example.com"))
        assertEquals(
            "+4520000002",
            server.takeRequest().requestUrl!!.queryParameter("q")
        )
    }

    @Test
    fun changes_subscribesThenEmitsRecords() = runBlocking {
        val stream = buildString {
            append("id:c1\nevent:PB_CONNECT\ndata:{\"clientId\":\"c1\"}\n\n")
            append("event:expenses\n")
            append(
                "data:{\"action\":\"create\",\"record\":{\"collectionName\":\"expenses\"," +
                    "\"id\":\"e1\",\"group\":\"g1\",\"amount_ore\":45000}}\n\n"
            )
            // Keep the stream open while the subscription request goes out.
            repeat(200) { append(": keep-alive\n") }
        }
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody(stream)
                .throttleBody(512, 200, TimeUnit.MILLISECONDS)
        )
        server.enqueue(MockResponse().setResponseCode(204))

        val changes = withTimeout(5_000) { remote.changes().take(2).toList() }

        assertTrue(RemoteChange.Connected in changes)
        val upsert = changes.filterIsInstance<RemoteChange.Upsert>().single()
        assertEquals(45_000L, (upsert.record as ExpenseRecord).amountOre)
        assertEquals("/api/realtime", server.takeRequest().path)
        val subscribe = server.takeRequest()
        assertEquals("POST", subscribe.method)
        val body = JSONObject(subscribe.body.readUtf8())
        assertEquals("c1", body.getString("clientId"))
        val topics = body.getJSONArray("subscriptions").let { a -> List(a.length(), a::getString) }
        assertEquals(
            listOf(
                "groups",
                "expenses",
                "payments",
                "messages",
                "group_changes",
                "reminders",
                "profile_changes",
                "expense_changes",
                "profile_photos",
                "spins",
                "spin_responses",
                "jackpot_ready"
            ),
            topics
        )
    }
}
