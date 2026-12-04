package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.ShellRunner
import com.programmersbox.scrcpyviewer.agent.AgentHarness
import com.programmersbox.scrcpyviewer.agent.AgentSettings
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.call
import com.programmersbox.scrcpyviewer.agent.error
import com.programmersbox.scrcpyviewer.agent.obj
import com.programmersbox.scrcpyviewer.agent.ok
import com.programmersbox.scrcpyviewer.agent.withSwitch
import com.programmersbox.scrcpyviewer.database.AppDataAccess
import com.programmersbox.scrcpyviewer.database.DeviceDatabase
import com.programmersbox.scrcpyviewer.database.DeviceDatabases
import com.programmersbox.scrcpyviewer.database.RootProbe
import com.programmersbox.scrcpyviewer.database.RootState
import com.programmersbox.scrcpyviewer.database.SuStyle
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.sql.DriverManager
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.readBytes
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val noAdb = object : AdbClient(adbPath = { error("no adb") }) {}

/** An app's databases folder: [source] (and its `-wal`, when there is one) is what each pull copies. */
internal class FakeDatabases(private val source: Path, var prints: () -> String = { "4096:1" }) :
    DeviceDatabases(noAdb, ShellRunner(noAdb, "serial"), "serial") {
    var pulls = 0
    val accesses = mutableListOf<AppDataAccess>()

    override suspend fun list(access: AppDataAccess): List<DeviceDatabase> {
        accesses += access
        val wal = source.resolveSibling(source.name + "-wal")
        return listOf(
            DeviceDatabase("notes.db", Files.size(source), if (Files.exists(wal)) Files.size(wal) else null, false),
            DeviceDatabase("cache.db", 0, null, false),
        )
    }

    override suspend fun pull(access: AppDataAccess, db: DeviceDatabase, into: Path): Path {
        pulls++
        Files.createDirectories(into)
        val target = into.resolve(localFileName(db.name))
        Files.copy(source, target)
        val wal = source.resolveSibling(source.name + "-wal")
        if (Files.exists(wal)) Files.copy(wal, into.resolve(localFileName(db.name) + "-wal"))
        return target
    }

    override suspend fun fingerprint(access: AppDataAccess, db: String): String = prints()
}

private class FakeProbe(private val state: RootState) : RootProbe(ShellRunner(noAdb, "serial")) {
    var detects = 0

    override suspend fun detect(): RootState = state.also { detects++ }

    override suspend fun ask(): Pair<RootState, SuStyle?> = error("never ask: it prompts on the phone")
}

class DatabaseToolsTest {
    private var harness: AgentHarness? = null
    private val tmp: Path = Files.createTempDirectory("agent-db")
    private val cache: Path = tmp.resolve("cache")

    /** Where db_query keeps its copies: beside the bug report cache, out of its pruning. */
    private val dbCache: Path = tmp.resolve("agent-db-cache")

    @AfterTest
    fun tearDown() {
        harness?.close()
        tmp.toFile().deleteRecursively()
    }

    private val device = Device("serial", DeviceState.Device, "device", "Pixel", "p", 1, false)

    private fun dump(pkg: String, debuggable: Boolean) =
        "Packages:\n  Package [$pkg] (1a2b3c):\n    versionCode=3 minSdk=24 targetSdk=34\n" +
            "    flags=[ ${if (debuggable) "DEBUGGABLE " else ""}HAS_CODE ALLOW_BACKUP ]\n"

    private fun harness(
        dbs: FakeDatabases,
        probe: FakeProbe = FakeProbe(RootState.None),
        debuggable: Boolean = true,
        settings: AgentSettings? = null,
        granted: SuStyle? = null,
        queryTimeoutMs: Long = 10_000,
    ) = AgentHarness(
        PhoneDeps(
            FakeAgentAdb("dumpsys package com.example.notes" to dump("com.example.notes", debuggable)),
            { listOf(device) }, null, { Path.of("") }, { cache }, { emptyList() }, LogcatBuffers { null },
            databases = { dbs }, rootProbe = { probe }, grantedRoot = { granted }, dbQueryTimeoutMs = queryTimeoutMs,
        ),
        settings,
    ).also { harness = it }

    /** A notes database with [rows] rows; with [walOnly] its rows are still in the `-wal` beside it. */
    private fun fixture(rows: Int = 3, walOnly: Boolean = false, extra: (java.sql.Statement) -> Unit = {}): Path {
        val dir = Files.createDirectories(tmp.resolve("device"))
        val file = dir.resolve("notes.db")
        val c = DriverManager.getConnection("jdbc:sqlite:$file")
        c.createStatement().use { s ->
            if (walOnly) {
                s.execute("PRAGMA journal_mode=WAL")
                s.execute("PRAGMA wal_autocheckpoint=0")
            }
            s.execute("CREATE TABLE notes (id INTEGER PRIMARY KEY, title TEXT, body BLOB)")
            for (i in 1..rows) s.execute("INSERT INTO notes (title, body) VALUES ('note $i', x'0102')")
            extra(s)
        }
        if (walOnly) {
            // Copy while the connection is open: closing it would fold the WAL into the file.
            val copy = Files.createDirectories(tmp.resolve("device-wal")).resolve("notes.db")
            Files.copy(file, copy)
            Files.copy(dir.resolve("notes.db-wal"), copy.resolveSibling("notes.db-wal"))
            c.close()
            return copy
        }
        c.close()
        return file
    }

    private fun cachedCopies(): List<Path> =
        if (!Files.exists(dbCache)) emptyList() else Files.walk(dbCache).use { s -> s.filter { it.isRegularFile() && it.name == "notes.db" }.toList() }

    private fun checksum(): String {
        val digest = MessageDigest.getInstance("SHA-256")
        Files.walk(dbCache).use { s -> s.filter { it.isRegularFile() }.sorted().toList() }.forEach { digest.update(it.readBytes()) }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    @Test
    fun listsDebuggableAppDatabases(): Unit = runBlocking {
        val dbs = FakeDatabases(fixture())
        val probe = FakeProbe(RootState.None)
        val h = harness(dbs, probe)
        val client = h.connect(h.start(), "claude-code")
        val r = client.call("list_databases", "serial" to "serial", "package" to "com.example.notes").ok().obj
        val list = r["databases"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("notes.db", "cache.db"), list.map { it["name"]!!.jsonPrimitive.content })
        assertEquals(0L, list[1]["size"]!!.jsonPrimitive.long)
        assertNull(list[1]["walSize"])
        assertEquals(listOf<AppDataAccess>(AppDataAccess.RunAs("com.example.notes")), dbs.accesses)
        assertEquals(0, probe.detects, "a debuggable app needs no root check")
        assertEquals("serial · com.example.notes · 2 databases", h.activity.events.value.last().summary)
    }

    @Test
    fun adbRootReadsAnAppThatIsNotDebuggable(): Unit = runBlocking {
        val dbs = FakeDatabases(fixture())
        val h = harness(dbs, FakeProbe(RootState.AdbRoot), debuggable = false)
        val client = h.connect(h.start(), "claude-code")
        client.call("list_databases", "serial" to "serial", "package" to "com.example.notes").ok()
        assertEquals(listOf<AppDataAccess>(AppDataAccess.AdbRoot("com.example.notes")), dbs.accesses)
    }

    @Test
    fun notDebuggableNotRootedIsRefused(): Unit = runBlocking {
        // An su binary that hasn't been granted would prompt on the phone: not used.
        for (state in listOf(RootState.None, RootState.Available)) {
            val dbs = FakeDatabases(fixture())
            val h = harness(dbs, FakeProbe(state), debuggable = false)
            val client = h.connect(h.start(), "claude-code")
            for (tool in listOf("list_databases", "db_query")) {
                val text = client.call(
                    tool, "serial" to "serial", "package" to "com.example.notes", "db" to "notes.db", "sql" to "SELECT 1",
                ).error()
                assertEquals("com.example.notes isn't debuggable and root isn't available. On a rooted phone, grant root in the " +
                        "mirror window's Data tab first.", text)
            }
            assertTrue(dbs.accesses.isEmpty())
            assertEquals(0, dbs.pulls)
            h.close()
            harness = null
            tmp.resolve("device").toFile().deleteRecursively()
        }
    }

    @Test
    fun queryReturnsRowsAndCaps(): Unit = runBlocking {
        val dbs = FakeDatabases(fixture(rows = 250, walOnly = true))
        val h = harness(dbs)
        val client = h.connect(h.start(), "claude-code")
        val r = client.call(
            "db_query", "serial" to "serial", "package" to "com.example.notes", "db" to "notes.db",
            "sql" to "SELECT id, title FROM notes ORDER BY id LIMIT 2",
        ).ok().obj
        assertEquals(listOf("id", "title"), r["columns"]!!.jsonArray.map { it.jsonPrimitive.content })
        val rows = r["rows"]!!.jsonArray.map { row -> row.jsonArray.map { it.jsonPrimitive.content } }
        assertEquals(listOf(listOf("1", "note 1"), listOf("2", "note 2")), rows, "rows in the pulled WAL are read")
        assertEquals("false", r["truncated"]!!.jsonPrimitive.content)
        assertEquals("serial · com.example.notes/notes.db · 2 rows", h.activity.events.value.last().summary)

        val byDefault = client.call(
            "db_query", "serial" to "serial", "package" to "com.example.notes", "db" to "notes.db", "sql" to "SELECT id FROM notes",
        ).ok().obj
        assertEquals(100, byDefault["rows"]!!.jsonArray.size)
        assertEquals("true", byDefault["truncated"]!!.jsonPrimitive.content)
        assertTrue("100" in byDefault["note"]!!.jsonPrimitive.content, byDefault.toString())

        val capped = client.call(
            "db_query", "serial" to "serial", "package" to "com.example.notes", "db" to "notes.db",
            "sql" to "SELECT id FROM notes", "limit" to 1000,
        ).ok().obj
        assertEquals(200, capped["rows"]!!.jsonArray.size)
        assertEquals("true", capped["truncated"]!!.jsonPrimitive.content)

        val unknown = client.call(
            "db_query", "serial" to "serial", "package" to "com.example.notes", "db" to "other.db", "sql" to "SELECT 1",
        ).error()
        assertTrue("list_databases" in unknown, unknown)
    }

    @Test
    fun writesAreRefused(): Unit = runBlocking {
        val dbs = FakeDatabases(fixture())
        val h = harness(dbs)
        val client = h.connect(h.start(), "claude-code")
        suspend fun query(sql: String) = client.call(
            "db_query", "serial" to "serial", "package" to "com.example.notes", "db" to "notes.db", "sql" to sql,
        )
        query("SELECT count(*) FROM notes").ok()
        val before = checksum()
        val refusal = "db_query only reads: use one SELECT (or WITH, EXPLAIN, a read-only PRAGMA)."
        for (sql in listOf(
            "DELETE FROM notes",
            "UPDATE notes SET title = 'x'",
            "ATTACH DATABASE 'other.db' AS other",
            "PRAGMA journal_mode=WAL",
            "SELECT 1; DELETE FROM notes",
            "/* x */ DELETE FROM notes",
            "-- c\nDELETE FROM notes",
            "  \n\tdelete from notes",
            "WITH old AS (SELECT id FROM notes) DELETE FROM notes WHERE id IN old",
            "INSERT INTO notes (title) VALUES ('x')",
            "DROP TABLE notes",
            "VACUUM",
            "VACUUM INTO '/tmp/x.db'",
            "PRAGMA hard_heap_limit(1)",
        )) {
            assertEquals(refusal, query(sql).error(), sql)
        }
        // The second guard: a PRAGMA that writes without '=' passes the keyword check, but the copy is read-only.
        val second = query("PRAGMA user_version(7)").error()
        assertTrue(second.startsWith("SQLite:"), second)
        assertEquals("3", query("SELECT count(*) FROM notes").ok().obj["rows"]!!.jsonArray[0].jsonArray[0].jsonPrimitive.content)
        assertEquals(before, checksum(), "the cached copy is unchanged")
        assertEquals(1, dbs.pulls)
    }

    @Test
    fun readOnlyStatementRules() {
        assertEquals("SELECT ';'", readOnlyStatement("SELECT ';'"), "a semicolon in a string is one statement")
        assertEquals("SELECT 1", readOnlyStatement("  SELECT 1;  -- done\n"))
        assertEquals("SELECT \"a;b\" FROM t", readOnlyStatement("/* lead */ SELECT \"a;b\" FROM t"))
        assertNotNull(readOnlyStatement("WITH x AS (SELECT 1) SELECT * FROM x"))
        assertNotNull(readOnlyStatement("EXPLAIN QUERY PLAN SELECT * FROM notes"))
        assertNotNull(readOnlyStatement("PRAGMA table_info(notes)"))
        assertNotNull(readOnlyStatement("select 'it''s; fine'"))
        assertNull(readOnlyStatement("SELECT 'a'; SELECT 'b'"))
        assertNull(readOnlyStatement("PRAGMA user_version = 3"))
        assertNull(readOnlyStatement("/* x */ DELETE FROM notes"))
        assertNull(readOnlyStatement("-- c\nDELETE FROM notes"))
        assertNull(readOnlyStatement(";;"))
        assertNull(readOnlyStatement("REPLACE INTO notes VALUES (1)"))
        assertNull(readOnlyStatement("WITH x AS (SELECT 1) UPDATE notes SET title = 'a'"))
        // Only read-only pragma names: these change process-wide state.
        assertNull(readOnlyStatement("PRAGMA hard_heap_limit(1)"))
        assertNull(readOnlyStatement("PRAGMA soft_heap_limit"))
        assertNull(readOnlyStatement("PRAGMA temp_store_directory('/tmp')"))
        assertNull(readOnlyStatement("PRAGMA"))
        assertNotNull(readOnlyStatement("PRAGMA table_info(x)"))
        assertNotNull(readOnlyStatement("pragma main.index_list(notes)"))
        assertNotNull(readOnlyStatement("PRAGMA user_version"))
    }

    @Test
    fun cachedCopyIsReusedByFingerprint(): Unit = runBlocking {
        var print = "4096:100"
        val dbs = FakeDatabases(fixture()) { print }
        val h = harness(dbs)
        val client = h.connect(h.start(), "claude-code")
        suspend fun query() = client.call(
            "db_query", "serial" to "serial", "package" to "com.example.notes", "db" to "notes.db", "sql" to "SELECT 1",
        ).ok()
        query()
        query()
        assertEquals(1, dbs.pulls, "an unchanged database is not pulled again")
        val first = cachedCopies().single()
        assertTrue(first.startsWith(dbCache.resolve("serial").resolve("com.example.notes").resolve("notes.db")), first.toString())
        print = "8192:200"
        query()
        assertEquals(2, dbs.pulls)
        val second = cachedCopies().single()
        assertFalse(Files.exists(first), "only the newest copy is kept")
        assertTrue(second != first)
    }

    @Test
    fun busyDatabaseSaysTryAgain(): Unit = runBlocking {
        var n = 0
        val dbs = FakeDatabases(fixture()) { "4096:${n++}" }
        val h = harness(dbs)
        val client = h.connect(h.start(), "claude-code")
        val text = client.call(
            "db_query", "serial" to "serial", "package" to "com.example.notes", "db" to "notes.db", "sql" to "SELECT 1",
        ).error()
        assertEquals("com.example.notes is writing to notes.db; try again.", text)
        assertEquals(3, dbs.pulls)
        assertTrue(cachedCopies().isEmpty(), "torn copies are not kept")
    }

    @Test
    fun longCellsAndBlobs(): Unit = runBlocking {
        val long = "x".repeat(3000)
        val dbs = FakeDatabases(fixture(rows = 1) { it.execute("UPDATE notes SET title = '$long'") })
        val h = harness(dbs)
        val client = h.connect(h.start(), "claude-code")
        val r = client.call(
            "db_query", "serial" to "serial", "package" to "com.example.notes", "db" to "notes.db",
            "sql" to "SELECT title, body, NULL AS blank FROM notes",
        ).ok().obj
        val row = r["rows"]!!.jsonArray.single().jsonArray
        assertEquals("x".repeat(2048) + "…", row[0].jsonPrimitive.content)
        assertEquals("<blob 2 bytes>", row[1].jsonPrimitive.content)
        assertEquals("null", row[2].toString())
        assertTrue("2048" in r["note"]!!.jsonPrimitive.content, r.toString())
    }

    @Test
    fun grantedRootInTheDatabaseTabUsesSu(): Unit = runBlocking {
        val dbs = FakeDatabases(fixture())
        val probe = FakeProbe(RootState.Available)
        val h = harness(dbs, probe, debuggable = false, granted = SuStyle.Zero)
        val client = h.connect(h.start(), "claude-code")
        client.call("list_databases", "serial" to "serial", "package" to "com.example.notes").ok()
        assertEquals(listOf<AppDataAccess>(AppDataAccess.Su("com.example.notes", SuStyle.Zero)), dbs.accesses)
    }

    @Test
    fun runawayQueryIsStopped(): Unit = runBlocking {
        val h = harness(FakeDatabases(fixture()), queryTimeoutMs = 300)
        val client = h.connect(h.start(), "claude-code")
        suspend fun query(sql: String) = client.call(
            "db_query", "serial" to "serial", "package" to "com.example.notes", "db" to "notes.db", "sql" to sql,
        )
        val text = query("WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x+1 FROM c) SELECT count(*) FROM c").error()
        assertEquals("The query took over 10 s and was stopped.", text)
        // The database's lock was let go: the next query runs.
        assertEquals("3", query("SELECT count(*) FROM notes").ok().obj["rows"]!!.jsonArray[0].jsonArray[0].jsonPrimitive.content)
    }

    @Test
    fun valueOver8MbIsAnError(): Unit = runBlocking {
        val h = harness(FakeDatabases(fixture()))
        val client = h.connect(h.start(), "claude-code")
        val text = client.call(
            "db_query", "serial" to "serial", "package" to "com.example.notes", "db" to "notes.db",
            "sql" to "SELECT randomblob(9000000)",
        ).error()
        assertTrue("8 MB" in text, text)
    }

    @Test
    fun notADatabaseIsAnSqliteError(): Unit = runBlocking {
        val junk = Files.createDirectories(tmp.resolve("junk")).resolve("notes.db")
        Files.write(junk, ByteArray(4096) { 7 })
        val h = harness(FakeDatabases(junk))
        val client = h.connect(h.start(), "claude-code")
        val text = client.call(
            "db_query", "serial" to "serial", "package" to "com.example.notes", "db" to "notes.db", "sql" to "SELECT 1",
        ).error()
        assertTrue(text.startsWith("SQLite:"), text)
    }

    @Test
    fun switchOffRefusesBoth(): Unit = runBlocking {
        val off = AgentSettings(enabled = true, key = "k").withSwitch(AgentSwitch.AppDatabases, false)
        val h = harness(FakeDatabases(fixture()), settings = off)
        val client = h.connect(h.start(), "claude-code")
        for (tool in listOf("list_databases", "db_query")) {
            val text = client.call(tool, "serial" to "serial", "package" to "com.example.notes", "db" to "notes.db", "sql" to "SELECT 1").error()
            assertTrue("\"App databases\" is off" in text, text)
        }
    }

    @Test
    fun serverStopSweepsTheDatabaseCache(): Unit = runBlocking {
        val h = harness(FakeDatabases(fixture()))
        val client = h.connect(h.start(), "claude-code")
        client.call("db_query", "serial" to "serial", "package" to "com.example.notes", "db" to "notes.db", "sql" to "SELECT 1").ok()
        assertEquals(1, cachedCopies().size)
        h.agentServer.stop()
        assertFalse(Files.exists(dbCache), "the private copies go when the server stops")
    }

    @Test
    fun sweepDeletesTheDatabaseCache() {
        val copy = Files.createDirectories(dbCache.resolve("serial").resolve("com.example.notes")).resolve("notes.db")
        Files.writeString(copy, "private")
        sweepAgentDbCache(dbCache)
        assertFalse(Files.exists(dbCache))
        // Nothing to sweep: no error.
        sweepAgentDbCache(dbCache)
    }
}
