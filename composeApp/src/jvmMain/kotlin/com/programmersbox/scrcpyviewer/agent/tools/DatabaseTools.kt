package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.int
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.schema
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.serialProp
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.str
import com.programmersbox.scrcpyviewer.agent.BadArgs
import com.programmersbox.scrcpyviewer.database.AppDataAccess
import com.programmersbox.scrcpyviewer.database.DeviceDatabase
import com.programmersbox.scrcpyviewer.database.DeviceDatabases
import com.programmersbox.scrcpyviewer.database.RootState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.sqlite.ProgressHandler
import org.sqlite.SQLiteConfig
import org.sqlite.SQLiteConnection
import org.sqlite.SQLiteLimits
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.sql.DriverManager
import java.sql.SQLException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively
import kotlin.io.path.isDirectory
import kotlin.io.path.listDirectoryEntries

@Serializable
data class DatabaseDto(val name: String, val size: Long, val walSize: Long? = null)

@Serializable
data class DatabaseListDto(val access: String, val databases: List<DatabaseDto>)

@Serializable
data class DbQueryDto(val columns: List<String>, val rows: List<List<JsonElement>>, val truncated: Boolean, val note: String? = null)

private const val DEFAULT_ROWS = 100
private const val MAX_ROWS = 200
private const val MAX_CELL_CHARS = 2048
private const val MAX_VALUE_BYTES = 8 * 1024 * 1024

/** SQLite VM steps between deadline checks: often enough to stop within a few milliseconds. */
private const val PROGRESS_STEPS = 10_000
private const val PULL_ATTEMPTS = 3
private const val MAX_SQL_CHARS = 20_000
private const val READS_ONLY = "db_query only reads: use one SELECT (or WITH, EXPLAIN, a read-only PRAGMA)."
private const val TIMED_OUT = "The query took over 10 s and was stopped."
private const val TOO_BIG = "A value in the answer is over 8 MB; select a part of it (substr) or its length instead."

/** One lock per cached database: a pull, the swap to the newest copy and the queries on it don't overlap. */
private val cacheLocks = ConcurrentHashMap<Path, Mutex>()

/** `list_databases` and `db_query`: an app's SQLite databases, read from a copy on this computer. */
internal fun AgentToolsImpl.databaseTools(reg: AgentToolsImpl.Registrar) {
    reg.tool(
        "list_databases",
        "Lists an app's SQLite databases: name, size and WAL size in bytes. Works for debuggable apps, or any app " +
            "on a rooted phone (adb root, or root granted in the mirror window's Data tab).",
        schema(
            AgentToolsImpl.SERIAL to serialProp,
            "package" to str("The app's package name, e.g. com.example.app."),
            required = listOf("package"),
        ),
        readOnly = true, switch = AgentSwitch.AppDatabases,
    ) {
        val pkg = packageArg()
        val serial = phoneSerial()
        val access = dataAccess(serial, pkg) ?: return@tool AgentToolsImpl.Reply.Refused(locked(pkg))
        val list = phone.databases(serial).list(access).map { DatabaseDto(it.name, it.size, it.walSize) }
        ok(DatabaseListDto(access.label, list), "$serial · $pkg · ${list.size} databases")
    }
    reg.tool(
        "db_query",
        "Runs one read-only SQL statement (SELECT, WITH, EXPLAIN, or a PRAGMA without =) on a copy of an app's " +
            "database, pulled to this computer and pulled again only when the app changed it. Returns columns and " +
            "rows: at most limit rows (default $DEFAULT_ROWS, max $MAX_ROWS), cells cut at $MAX_CELL_CHARS characters, " +
            "blobs shown as their size. The phone's database is never changed.",
        schema(
            AgentToolsImpl.SERIAL to serialProp,
            "package" to str("The app's package name, e.g. com.example.app."),
            "db" to str("The database's name from list_databases, e.g. notes.db."),
            "sql" to str("One SELECT, WITH, EXPLAIN or read-only PRAGMA statement."),
            "limit" to int("Most rows to return, 1 to $MAX_ROWS (default $DEFAULT_ROWS).", min = 1, max = MAX_ROWS),
            required = listOf("package", "db", "sql"),
        ),
        readOnly = true, switch = AgentSwitch.AppDatabases,
    ) {
        val pkg = packageArg()
        val name = string("db") ?: throw BadArgs("Pass db: a database name from list_databases.")
        val sql = string("sql")?.takeIf { it.length <= MAX_SQL_CHARS }
            ?: throw BadArgs("Pass sql: one SELECT statement of at most $MAX_SQL_CHARS characters.")
        val limit = (int("limit") ?: DEFAULT_ROWS).coerceIn(1, MAX_ROWS)
        val serial = phoneSerial()
        // Refused before anything is pulled.
        val statement = readOnlyStatement(sql) ?: return@tool AgentToolsImpl.Reply.Refused(READS_ONLY)
        val access = dataAccess(serial, pkg) ?: return@tool AgentToolsImpl.Reply.Refused(locked(pkg))
        val devices = phone.databases(serial)
        val entry = devices.list(access).firstOrNull { it.name == name }
            ?: throw BadArgs("$name isn't one of $pkg's databases. Call list_databases for the names.")
        val dbDir = phone.dbCacheDir().resolve(DeviceDatabases.localFileName(serial)).resolve(pkg)
            .resolve(DeviceDatabases.localFileName(name))
        val lock = cacheLocks.computeIfAbsent(dbDir) { Mutex() }
        lock.withLock {
            try {
                val file = cachedCopy(devices, access, entry, dbDir)
                    ?: return@tool AgentToolsImpl.Reply.Error("$pkg is writing to $name; try again.", "$serial · $pkg/$name · busy")
                val result = withContext(Dispatchers.IO) { query(file, statement, limit, phone.dbQueryTimeoutMs) }
                ok(result, "$serial · $pkg/$name · ${result.rows.size} rows")
            } catch (_: QueryTimedOut) {
                AgentToolsImpl.Reply.Error(TIMED_OUT, "$serial · $pkg/$name · timed out")
            } catch (e: SQLException) {
                val message = if (e.message.orEmpty().contains("too big", ignoreCase = true)) TOO_BIG else "SQLite: ${e.message}"
                AgentToolsImpl.Reply.Error(message, "$serial · $pkg/$name · SQL error")
            }
        }
    }
}

private fun AgentToolsImpl.Call.packageArg(): String =
    string("package")?.takeIf { AgentToolsImpl.PACKAGE.matches(it) }
        ?: throw BadArgs("package must be an Android package name like com.example.app.")

private fun locked(pkg: String) =
    "$pkg isn't debuggable and root isn't available. On a rooted phone, grant root in the mirror window's Data tab first."

/** A statement that ran past its deadline and was interrupted. */
private class QueryTimedOut : Exception()

/**
 * How the shell reaches [pkg]'s data: run-as for a debuggable app, else adb root, else `su` when the user already
 * granted root in the phone's mirror window ([PhoneDeps.grantedRoot]). Null otherwise: `su` is never run untried,
 * since that can show the root manager's prompt on the phone ([com.programmersbox.scrcpyviewer.database.RootProbe.detect] only).
 */
private suspend fun AgentToolsImpl.dataAccess(serial: String, pkg: String): AppDataAccess? {
    val info = parseAppInfo(phone.adb.shell(serial, "dumpsys package $pkg"), pkg)
        ?: throw BadArgs("$pkg isn't installed on $serial.")
    if (info.debuggable) return AppDataAccess.RunAs(pkg)
    if (phone.rootProbe(serial).detect() == RootState.AdbRoot) return AppDataAccess.AdbRoot(pkg)
    return phone.grantedRoot(serial)?.let { AppDataAccess.Su(pkg, it) }
}

/**
 * The local copy of [db] in `[dbDir]/<fingerprint>/`: reused while the device's fingerprint matches, else pulled
 * again (kept only when the fingerprint was the same before and after, up to [PULL_ATTEMPTS] tries), with its WAL
 * folded in. Only the newest copy is kept. Null when the app kept writing during every try.
 */
@OptIn(ExperimentalPathApi::class)
private suspend fun cachedCopy(devices: DeviceDatabases, access: AppDataAccess, db: DeviceDatabase, dbDir: Path): Path? {
    val local = DeviceDatabases.localFileName(db.name)
    var before = devices.fingerprint(access, db.name)
    val cached = dbDir.resolve(folder(before)).resolve(local)
    if (Files.isRegularFile(cached)) return cached
    repeat(PULL_ATTEMPTS) {
        val tmp = dbDir.resolve(".pulling-${UUID.randomUUID()}")
        try {
            val file = devices.pull(access, db, tmp)
            val after = devices.fingerprint(access, db.name)
            if (after == before) {
                withContext(Dispatchers.IO) { foldWal(file) }
                val target = dbDir.resolve(folder(after))
                withContext(Dispatchers.IO) {
                    // A folder left without its file (a copy deleted by hand, or a crash mid-move) is replaced.
                    if (Files.isDirectory(target) && !Files.isRegularFile(target.resolve(local))) target.deleteRecursively()
                    if (!Files.isDirectory(target)) Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE)
                    dbDir.listDirectoryEntries().filter { it != target && it.isDirectory() }.forEach { it.deleteRecursively() }
                }
                return target.resolve(local)
            }
            before = after
        } finally {
            withContext(Dispatchers.IO) { tmp.deleteRecursively() }
        }
    }
    return null
}

/**
 * Deletes [dir], `db_query`'s private copies of app databases ([PhoneDeps.dbCacheDir]), as the Data tab deletes its
 * pulled copies: at app start and when the agent server stops. Never throws.
 */
@OptIn(ExperimentalPathApi::class)
fun sweepAgentDbCache(dir: Path) {
    runCatching { dir.deleteRecursively() }
}

/** A fingerprint (`size:mtime|…`) as a folder name every desktop OS accepts. */
private fun folder(fingerprint: String) = DeviceDatabases.localFileName(fingerprint).ifEmpty { "none" }

/** Folds a pulled WAL into the file and leaves it in rollback mode, so a read-only connection needs no `-shm`. */
private fun foldWal(file: Path) {
    DriverManager.getConnection("jdbc:sqlite:$file").use { c ->
        c.createStatement().use {
            it.execute("PRAGMA wal_checkpoint(TRUNCATE)")
            it.execute("PRAGMA journal_mode=DELETE")
        }
    }
}

/**
 * Runs [sql] on a read-only connection to [file]: at most [limit] rows, long cells cut, blobs as their size, values
 * capped at [MAX_VALUE_BYTES] so a huge one can't be read whole. Throws [QueryTimedOut] after [timeoutMs].
 */
private fun query(file: Path, sql: String, limit: Int, timeoutMs: Long): DbQueryDto {
    val config = SQLiteConfig().apply { setReadOnly(true) }
    (config.createConnection("jdbc:sqlite:$file") as SQLiteConnection).use { c ->
        c.setLimit(SQLiteLimits.SQLITE_LIMIT_LENGTH, MAX_VALUE_BYTES)
        // Statement.queryTimeout only sets SQLite's busy timeout; this interrupts a statement that keeps running.
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        var timedOut = false
        ProgressHandler.setHandler(c, PROGRESS_STEPS, object : ProgressHandler() {
            override fun progress(): Int = if (System.nanoTime() > deadline) 1.also { timedOut = true } else 0
        })
        try {
            return readRows(c, sql, limit)
        } catch (e: SQLException) {
            if (timedOut) throw QueryTimedOut()
            throw e
        }
    }
}

/** Runs [sql] on [c]: at most [limit] rows, long cells cut, blobs as their size. */
private fun readRows(c: SQLiteConnection, sql: String, limit: Int): DbQueryDto {
    c.createStatement().use { st ->
        st.maxRows = limit + 1
        if (!st.execute(sql)) return DbQueryDto(emptyList(), emptyList(), truncated = false)
        st.resultSet.use { rs ->
            val meta = rs.metaData
            val columns = (1..meta.columnCount).map { meta.getColumnLabel(it) }
            val rows = mutableListOf<List<JsonElement>>()
            var cut = false
            var truncated = false
            while (rs.next()) {
                if (rows.size == limit) {
                    truncated = true
                    break
                }
                rows += columns.indices.map { i ->
                    when (val v = rs.getObject(i + 1)) {
                        null -> JsonNull
                        is ByteArray -> JsonPrimitive("<blob ${v.size} bytes>")
                        is Number -> JsonPrimitive(v)
                        else -> v.toString().let { s ->
                            if (s.length > MAX_CELL_CHARS) {
                                cut = true
                                JsonPrimitive(s.take(MAX_CELL_CHARS) + "…")
                            } else {
                                JsonPrimitive(s)
                            }
                        }
                    }
                }
            }
            val note = listOfNotNull(
                if (truncated) "Showing the first $limit rows; more matched. Narrow the query with WHERE or LIMIT." else null,
                if (cut) "Cells over $MAX_CELL_CHARS characters were cut (ending in …)." else null,
            ).joinToString(" ").ifEmpty { null }
            return DbQueryDto(columns, rows, truncated, note)
        }
    }
}
