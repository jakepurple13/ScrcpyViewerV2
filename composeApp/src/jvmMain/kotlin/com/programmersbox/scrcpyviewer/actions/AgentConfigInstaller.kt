package com.programmersbox.scrcpyviewer.actions

import com.programmersbox.scrcpyviewer.agent.AgentConfigStatus
import com.programmersbox.scrcpyviewer.agent.AgentToolConfigs
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions

/**
 * Adds this app's MCP server to each AI tool's user settings (Settings › AI › Connect a tool).
 *
 * - Claude Code: `~/.claude.json`, top-level `mcpServers` (user scope), `{ "type": "http", "url", "headers" }`.
 * - Gemini CLI: `~/.gemini/settings.json`, `mcpServers`, `{ "httpUrl", "headers" }` (Streamable HTTP).
 * - Codex: `~/.codex/config.toml`, `[mcp_servers.<name>]` with `url` and `http_headers`.
 * - Grok CLI: `~/.grok/config.toml`, `[mcp_servers.<name>]` with `url` and `headers`.
 *
 * Edits change only the [ENTRY] entry and leave every other byte as it was. A file that doesn't parse is never
 * written. The first write backs the file up to `<file>.bak`; writes go through a temp file and a move, keep the
 * file's permissions, and make new files owner-only (they hold the key).
 */
class AgentConfigInstaller(private val home: Path) : AgentToolConfigs {
    fun configFile(tool: AiTool): Path = when (tool) {
        AiTool.Claude -> home.resolve(".claude.json")
        AiTool.Gemini -> home.resolve(".gemini").resolve("settings.json")
        AiTool.Codex -> home.resolve(".codex").resolve("config.toml")
        AiTool.Grok -> home.resolve(".grok").resolve("config.toml")
    }

    override fun status(tool: AiTool, url: String, key: String): AgentConfigStatus {
        val text = read(configFile(tool)) ?: return AgentConfigStatus.NotAdded
        val entry = runCatching { format(tool).read(text) }.getOrNull() ?: return AgentConfigStatus.NotAdded
        return if (entry.url == url && entry.auth == bearer(key) && entry.valid) AgentConfigStatus.Added else AgentConfigStatus.NeedsUpdate
    }

    override fun add(tool: AiTool, url: String, key: String): Result<Unit> = runCatching {
        val file = configFile(tool)
        val text = read(file) ?: ""
        val updated = edit(file) { format(tool).upsert(text, url, bearer(key)) }
        // Never write text that doesn't read back as the entry we meant.
        val check = runCatching { format(tool).read(updated) }.getOrNull()
        check(check != null && check.url == url && check.auth == bearer(key)) { "Couldn't update ${file.fileName}. It wasn't changed." }
        if (updated != text || !Files.exists(file)) write(file, updated)
    }

    override fun remove(tool: AiTool): Result<Unit> = runCatching {
        val file = configFile(tool)
        val text = read(file) ?: return@runCatching
        val updated = edit(file) { format(tool).remove(text) }
        if (updated != text) write(file, updated)
    }

    override fun snippet(url: String, key: String): String =
        "{\n" + "  \"mcpServers\": {\n    ${jsonQuote(ENTRY)}: " +
            renderJson(claudeEntry(url, bearer(key)), "    ", "  ", "\n") + "\n  }\n}"

    private fun format(tool: AiTool): ConfigFormat = when (tool) {
        AiTool.Claude -> JsonFormat(urlKey = "url", withType = true)
        AiTool.Gemini -> JsonFormat(urlKey = "httpUrl", withType = false)
        AiTool.Codex -> TomlFormat(headersKey = "http_headers")
        AiTool.Grok -> TomlFormat(headersKey = "headers")
    }

    private fun bearer(key: String) = "Bearer $key"

    private fun read(file: Path): String? = if (Files.isRegularFile(file)) Files.readString(file) else null

    private inline fun edit(file: Path, change: () -> String): String = try {
        change()
    } catch (e: ConfigParseException) {
        throw IllegalStateException("${file.fileName} couldn't be read (${e.message}). It wasn't changed.", e)
    }

    private fun write(file: Path, text: String) {
        val target = if (Files.isSymbolicLink(file)) file.toRealPath() else file
        Files.createDirectories(target.toAbsolutePath().parent)
        val exists = Files.exists(target)
        if (exists) {
            val bak = target.resolveSibling("${target.fileName}.bak")
            if (!Files.exists(bak)) Files.copy(target, bak, StandardCopyOption.COPY_ATTRIBUTES)
        }
        val posix = "posix" in target.fileSystem.supportedFileAttributeViews()
        val perms: Set<PosixFilePermission>? = when {
            !posix -> null
            exists -> Files.getPosixFilePermissions(target)
            else -> PosixFilePermissions.fromString("rw-------")
        }
        val tmp = if (perms != null) {
            Files.createTempFile(target.parent, ".${target.fileName}.", ".tmp", PosixFilePermissions.asFileAttribute(perms))
        } else {
            Files.createTempFile(target.parent, ".${target.fileName}.", ".tmp")
        }
        try {
            Files.writeString(tmp, text)
            if (perms != null) Files.setPosixFilePermissions(tmp, perms)
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    companion object {
        /** The server's name in every tool's settings. */
        const val ENTRY = "scrcpy-vwr"
    }
}

internal class ConfigParseException(message: String) : Exception(message)

/** Our entry as a tool's settings have it. [valid] is false when its shape is off (e.g. not an HTTP server). */
private data class EntryValues(val url: String?, val auth: String?, val valid: Boolean = true)

private interface ConfigFormat {
    /** Our entry, or null when there is none. Throws [ConfigParseException]. */
    fun read(text: String): EntryValues?

    fun upsert(text: String, url: String, auth: String): String

    fun remove(text: String): String
}

private fun claudeEntry(url: String, auth: String): Map<String, Any> =
    linkedMapOf("type" to "http", "url" to url, "headers" to linkedMapOf("Authorization" to auth))

private fun newline(text: String) = if (text.contains("\r\n")) "\r\n" else "\n"

// ---------------------------------------------------------------- JSON (comments and trailing commas allowed)

private class JsonFormat(private val urlKey: String, private val withType: Boolean) : ConfigFormat {
    private fun entry(url: String, auth: String): Map<String, Any> =
        if (withType) claudeEntry(url, auth) else linkedMapOf(urlKey to url, "headers" to linkedMapOf("Authorization" to auth))

    private fun root(text: String): JObject {
        if (text.isBlank()) return JObject(0, 0, emptyList())
        return JsonSpanParser(text).parse() as? JObject ?: throw ConfigParseException("the settings aren't a JSON object")
    }

    private fun servers(root: JObject): JObject? {
        val member = root.member(SERVERS) ?: return null
        return member.value as? JObject ?: throw ConfigParseException("$SERVERS isn't an object")
    }

    override fun read(text: String): EntryValues? {
        val ours = servers(root(text))?.member(AgentConfigInstaller.ENTRY)?.value ?: return null
        if (ours !is JObject) return EntryValues(null, null, valid = false)
        val url = (ours.member(urlKey)?.value as? JString)?.value
        val headers = ours.member("headers")?.value as? JObject
        val auth = headers?.members?.lastOrNull { it.key.equals("Authorization", ignoreCase = true) }?.value as? JString
        val type = (ours.member("type")?.value as? JString)?.value
        val valid = !withType || type == "http" || type == "streamable-http"
        return EntryValues(url, auth?.value, valid)
    }

    override fun upsert(text: String, url: String, auth: String): String {
        if (text.isBlank()) {
            val value = mapOf(SERVERS to mapOf(AgentConfigInstaller.ENTRY to entry(url, auth)))
            return renderJson(value, "", "  ", "\n") + "\n"
        }
        val root = root(text)
        val nl = newline(text)
        val unit = indentUnit(text, root)
        val servers = servers(root)
            ?: return insertMember(text, root, SERVERS, mapOf(AgentConfigInstaller.ENTRY to entry(url, auth)), unit, nl)
        val ours = servers.member(AgentConfigInstaller.ENTRY)
            ?: return insertMember(text, servers, AgentConfigInstaller.ENTRY, entry(url, auth), unit, nl)
        val multiline = text.substring(servers.start, servers.end).contains('\n')
        val rendered = if (multiline) renderJson(entry(url, auth), lineIndent(text, ours.keyStart), unit, nl) else renderJson(entry(url, auth), "", "", "")
        return text.replaceRange(ours.value.start, ours.value.end, rendered)
    }

    override fun remove(text: String): String {
        if (text.isBlank()) return text
        val servers = servers(root(text)) ?: return text
        val ours = servers.member(AgentConfigInstaller.ENTRY) ?: return text
        val members = servers.members
        val index = members.lastIndexOf(ours)
        return when {
            members.size == 1 -> text.replaceRange(servers.start + 1, servers.end - 1, "")
            index > 0 -> text.removeRange(members[index - 1].value.end, ours.value.end)
            else -> text.removeRange(ours.keyStart, members[1].keyStart)
        }
    }

    private fun insertMember(text: String, obj: JObject, key: String, value: Any, unit: String, nl: String): String {
        val parentIndent = lineIndent(text, obj.start)
        if (obj.members.isEmpty()) {
            val mi = parentIndent + unit
            return text.replaceRange(obj.start + 1, obj.end - 1, nl + mi + jsonQuote(key) + ": " + renderJson(value, mi, unit, nl) + nl + parentIndent)
        }
        val first = obj.members.first()
        val last = obj.members.last()
        val insert = if (text.substring(obj.start, first.keyStart).contains('\n')) {
            val mi = lineIndent(text, first.keyStart)
            "," + nl + mi + jsonQuote(key) + ": " + renderJson(value, mi, unit, nl)
        } else {
            ", " + jsonQuote(key) + ": " + renderJson(value, "", "", "")
        }
        return text.substring(0, last.value.end) + insert + text.substring(last.value.end)
    }

    /** The root's member indent when it's spread over lines; two spaces otherwise. */
    private fun indentUnit(text: String, root: JObject): String {
        val first = root.members.firstOrNull() ?: return "  "
        if (!text.substring(root.start, first.keyStart).contains('\n')) return "  "
        return lineIndent(text, first.keyStart).ifEmpty { "  " }
    }

    private companion object {
        const val SERVERS = "mcpServers"
    }
}

/** The spaces and tabs that start the line holding [pos]. */
private fun lineIndent(text: String, pos: Int): String {
    val lineStart = text.lastIndexOf('\n', pos - 1) + 1
    return text.substring(lineStart).takeWhile { it == ' ' || it == '\t' }
}

internal fun jsonQuote(s: String): String = buildString {
    append('"')
    s.forEach { c ->
        when (c) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
        }
    }
    append('"')
}

/** [value] (maps and strings) as JSON; nested lines start with [indent] plus [unit] per level. Empty [nl] = one line. */
internal fun renderJson(value: Any?, indent: String, unit: String, nl: String): String = when (value) {
    is Map<*, *> -> if (value.isEmpty()) "{}" else {
        val sep = if (nl.isEmpty()) ", " else ","
        val inner = indent + unit
        "{" + value.entries.joinToString(sep) { (k, v) -> nl + inner + jsonQuote(k.toString()) + ": " + renderJson(v, inner, unit, nl) } +
            nl + (if (nl.isEmpty()) "" else indent) + "}"
    }
    is String -> jsonQuote(value)
    else -> value.toString()
}

private sealed class JValue(val start: Int, val end: Int)

private class JObject(start: Int, end: Int, val members: List<JMember>) : JValue(start, end) {
    fun member(key: String): JMember? = members.lastOrNull { it.key == key }
}

private class JMember(val keyStart: Int, val key: String, val value: JValue)

private class JArray(start: Int, end: Int) : JValue(start, end)

private class JString(start: Int, end: Int, val value: String) : JValue(start, end)

private class JLiteral(start: Int, end: Int) : JValue(start, end)

/** JSON with `//` and `/* */` comments and trailing commas, keeping where each value sits in the text. */
private class JsonSpanParser(private val s: String) {
    private var i = 0

    fun parse(): JValue {
        if (s.startsWith('﻿')) i = 1
        skip()
        val v = value()
        skip()
        if (i < s.length) fail("unexpected text")
        return v
    }

    private fun fail(msg: String): Nothing = throw ConfigParseException("$msg on line ${s.substring(0, i.coerceAtMost(s.length)).count { it == '\n' } + 1}")

    private fun skip() {
        while (i < s.length) {
            val c = s[i]
            when {
                c.isWhitespace() -> i++
                s.startsWith("//", i) -> i = s.indexOf('\n', i).let { if (it < 0) s.length else it }
                s.startsWith("/*", i) -> {
                    val end = s.indexOf("*/", i + 2)
                    if (end < 0) fail("unclosed comment")
                    i = end + 2
                }
                else -> return
            }
        }
    }

    private fun value(): JValue {
        if (i >= s.length) fail("unexpected end")
        return when (s[i]) {
            '{' -> obj()
            '[' -> array()
            '"' -> string()
            else -> literal()
        }
    }

    private fun obj(): JObject {
        val start = i++
        val members = mutableListOf<JMember>()
        skip()
        if (i < s.length && s[i] == '}') return JObject(start, ++i, members)
        while (true) {
            if (i >= s.length || s[i] != '"') fail("expected a name")
            val keyStart = i
            val key = string().value
            skip()
            if (i >= s.length || s[i] != ':') fail("expected ':'")
            i++
            skip()
            members += JMember(keyStart, key, value())
            skip()
            when {
                i < s.length && s[i] == ',' -> {
                    i++
                    skip()
                    if (i < s.length && s[i] == '}') return JObject(start, ++i, members)
                }
                i < s.length && s[i] == '}' -> return JObject(start, ++i, members)
                else -> fail("expected ',' or '}'")
            }
        }
    }

    private fun array(): JArray {
        val start = i++
        skip()
        if (i < s.length && s[i] == ']') return JArray(start, ++i)
        while (true) {
            value()
            skip()
            when {
                i < s.length && s[i] == ',' -> {
                    i++
                    skip()
                    if (i < s.length && s[i] == ']') return JArray(start, ++i)
                }
                i < s.length && s[i] == ']' -> return JArray(start, ++i)
                else -> fail("expected ',' or ']'")
            }
        }
    }

    private fun string(): JString {
        val start = i++
        val out = StringBuilder()
        while (true) {
            if (i >= s.length) fail("unclosed string")
            val c = s[i++]
            when {
                c == '"' -> return JString(start, i, out.toString())
                c == '\\' -> {
                    if (i >= s.length) fail("unclosed string")
                    when (val e = s[i++]) {
                        '"', '\\', '/' -> out.append(e)
                        'b' -> out.append('\b')
                        'f' -> out.append('\u000C')
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        'u' -> {
                            val hex = s.substring(i, (i + 4).coerceAtMost(s.length))
                            out.append(hex.toIntOrNull(16)?.toChar() ?: fail("bad \\u escape"))
                            i += 4
                        }
                        else -> fail("bad escape")
                    }
                }
                c < ' ' -> fail("line break inside a string")
                else -> out.append(c)
            }
        }
    }

    private fun literal(): JLiteral {
        val start = i
        while (i < s.length && (s[i].isLetterOrDigit() || s[i] in "+-.")) i++
        val token = s.substring(start, i)
        if (token !in setOf("true", "false", "null") && !number.matches(token)) {
            if (token.isEmpty()) i++
            fail("unexpected '${token.ifEmpty { s[start].toString() }}'")
        }
        return JLiteral(start, i)
    }

    private companion object {
        val number = Regex("""-?(0|[1-9]\d*)(\.\d+)?([eE][+-]?\d+)?""")
    }
}

// ---------------------------------------------------------------- TOML

private class TomlFormat(private val headersKey: String) : ConfigFormat {
    private val prefix = listOf(SERVERS, AgentConfigInstaller.ENTRY)

    override fun read(text: String): EntryValues? {
        val doc = TomlScanner(text).parse()
        val values = doc.kvs.flatMap { kv -> flatten(kv.table + kv.key, kv.value) }
        val exists = doc.headers.any { it.path.startsWith(prefix) } || values.any { it.first.startsWith(prefix) }
        if (!exists) return null
        fun string(path: List<String>) = values.lastOrNull { it.first == path }?.second as? TString
        val url = string(prefix + "url")?.value
        val auth = values.lastOrNull {
            it.first.size == prefix.size + 2 && it.first.startsWith(prefix + headersKey) && it.first.last().equals("Authorization", ignoreCase = true)
        }?.second as? TString
        return EntryValues(url, auth?.value)
    }

    override fun upsert(text: String, url: String, auth: String): String {
        val nl = newline(text)
        val block = "[$SERVERS.${AgentConfigInstaller.ENTRY}]$nl" +
            "url = ${tomlQuote(url)}$nl" +
            "$headersKey = { \"Authorization\" = ${tomlQuote(auth)} }$nl"
        val ranges = ranges(text)
        val firstBlock = ranges.firstOrNull { it.isBlock }
        if (firstBlock != null) {
            var out = text
            ranges.sortedByDescending { it.start }.forEach { r ->
                val replacement = if (r === firstBlock) block + (if (r.ateBlankLines && r.end < text.length) nl else "") else ""
                out = out.replaceRange(r.start, r.end, replacement)
            }
            return out
        }
        var out = text
        ranges.sortedByDescending { it.start }.forEach { r -> out = out.removeRange(r.start, r.end) }
        if (out.isNotEmpty() && !out.endsWith("\n")) out += nl
        if (out.isNotEmpty() && !out.endsWith("\n\n") && !out.endsWith("\n\r\n")) out += nl
        return out + block
    }

    override fun remove(text: String): String {
        val ranges = ranges(text)
        if (ranges.isEmpty()) return text
        var out = text
        ranges.sortedByDescending { it.start }.forEach { r -> out = out.removeRange(r.start, r.end) }
        if (ranges.any { it.end == text.length }) {
            out = out.trimEnd('\r', '\n')
            if (out.isNotEmpty()) out += newline(text)
        }
        return out
    }

    private class Cut(val start: Int, val end: Int, val isBlock: Boolean, val ateBlankLines: Boolean = false)

    /** The text that holds our entry: our tables, and dotted or inline keys elsewhere. */
    private fun ranges(text: String): List<Cut> {
        val doc = TomlScanner(text).parse()
        if (doc.kvs.any { (it.table + it.key) == listOf(SERVERS) }) {
            throw ConfigParseException("$SERVERS is written as one inline table; add the server by hand")
        }
        val cuts = mutableListOf<Cut>()
        doc.headers.forEachIndexed { index, h ->
            if (!h.path.startsWith(prefix)) return@forEachIndexed
            val next = doc.headers.getOrNull(index + 1)?.lineStart ?: text.length
            var end = maxOf(h.lineEnd, doc.kvs.filter { it.lineStart in h.lineStart until next }.maxOfOrNull { it.lineEnd } ?: 0)
            val contentEnd = end
            while (end < next) {
                val lineEnd = text.indexOf('\n', end).let { if (it < 0) text.length else it + 1 }
                if (text.substring(end, lineEnd).isNotBlank()) break
                end = lineEnd
            }
            cuts += Cut(h.lineStart, end, isBlock = true, ateBlankLines = end > contentEnd)
        }
        doc.kvs.forEach { kv ->
            if (kv.table.size < prefix.size && (kv.table + kv.key).startsWith(prefix)) cuts += Cut(kv.lineStart, kv.lineEnd, isBlock = false)
        }
        return cuts
    }

    private fun flatten(path: List<String>, value: TValue): List<Pair<List<String>, TValue>> =
        if (value is TTable) value.entries.flatMap { (k, v) -> flatten(path + k, v) } else listOf(path to value)

    private companion object {
        const val SERVERS = "mcp_servers"
    }
}

private fun List<String>.startsWith(other: List<String>) = size >= other.size && subList(0, other.size) == other

private fun tomlQuote(s: String): String = buildString {
    append('"')
    s.forEach { c ->
        when (c) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            '\r' -> append("\\r")
            '\t' -> append("\\t")
            else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
        }
    }
    append('"')
}

private sealed interface TValue

private class TString(val value: String) : TValue

private class TTable(val entries: List<Pair<List<String>, TValue>>) : TValue

private object TOther : TValue

private class THeader(val lineStart: Int, val lineEnd: Int, val path: List<String>)

private class TKv(val lineStart: Int, val lineEnd: Int, val table: List<String>, val key: List<String>, val value: TValue)

private class TomlDoc(val headers: List<THeader>, val kvs: List<TKv>)

/** Enough of TOML 1.0 to find tables and keys and to refuse a file that isn't TOML. */
private class TomlScanner(private val s: String) {
    private var i = 0

    fun parse(): TomlDoc {
        val headers = mutableListOf<THeader>()
        val kvs = mutableListOf<TKv>()
        if (s.startsWith('﻿')) i = 1
        var table = emptyList<String>()
        while (true) {
            skipBlank()
            if (i >= s.length) break
            val lineStart = s.lastIndexOf('\n', i - 1) + 1
            if (s[i] == '[') {
                val array = s.startsWith("[[", i)
                i += if (array) 2 else 1
                val path = keyPath()
                expect(if (array) "]]" else "]")
                table = path
                headers += THeader(lineStart, endOfLine(), path)
            } else {
                val key = keyPath()
                expect("=")
                skipInline()
                val value = value()
                kvs += TKv(lineStart, endOfLine(), table, key, value)
            }
        }
        return TomlDoc(headers, kvs)
    }

    private fun fail(msg: String): Nothing = throw ConfigParseException("$msg on line ${s.substring(0, i.coerceAtMost(s.length)).count { it == '\n' } + 1}")

    private fun skipInline() {
        while (i < s.length && (s[i] == ' ' || s[i] == '\t')) i++
    }

    /** Spaces, line breaks and comments. */
    private fun skipBlank() {
        while (i < s.length) {
            when {
                s[i] == ' ' || s[i] == '\t' || s[i] == '\n' || s[i] == '\r' -> i++
                s[i] == '#' -> i = s.indexOf('\n', i).let { if (it < 0) s.length else it }
                else -> return
            }
        }
    }

    private fun expect(token: String) {
        skipInline()
        if (!s.startsWith(token, i)) fail("expected '$token'")
        i += token.length
    }

    /** Past the line's end; only spaces and a comment may follow a value. */
    private fun endOfLine(): Int {
        skipInline()
        if (i < s.length && s[i] == '#') i = s.indexOf('\n', i).let { if (it < 0) s.length else it }
        when {
            i >= s.length -> return i
            s[i] == '\n' -> i++
            s.startsWith("\r\n", i) -> i += 2
            else -> fail("unexpected text after a value")
        }
        return i
    }

    private fun keyPath(): List<String> {
        val parts = mutableListOf<String>()
        while (true) {
            skipInline()
            parts += when {
                i < s.length && s[i] == '"' -> basicString()
                i < s.length && s[i] == '\'' -> literalString()
                else -> {
                    val start = i
                    while (i < s.length && (s[i].isLetterOrDigit() && s[i].code < 128 || s[i] == '_' || s[i] == '-')) i++
                    if (start == i) fail("expected a key")
                    s.substring(start, i)
                }
            }
            skipInline()
            if (i < s.length && s[i] == '.') i++ else return parts
        }
    }

    private fun value(): TValue {
        if (i >= s.length) fail("expected a value")
        return when {
            s.startsWith("\"\"\"", i) -> multiline("\"\"\"", escapes = true)
            s.startsWith("'''", i) -> multiline("'''", escapes = false)
            s[i] == '"' -> TString(basicString())
            s[i] == '\'' -> TString(literalString())
            s[i] == '[' -> array()
            s[i] == '{' -> inlineTable()
            else -> token()
        }
    }

    private fun basicString(): String {
        i++
        val out = StringBuilder()
        while (true) {
            if (i >= s.length || s[i] == '\n') fail("unclosed string")
            val c = s[i++]
            when {
                c == '"' -> return out.toString()
                c == '\\' -> {
                    if (i >= s.length) fail("unclosed string")
                    when (val e = s[i++]) {
                        '"', '\\' -> out.append(e)
                        'b' -> out.append('\b')
                        't' -> out.append('\t')
                        'n' -> out.append('\n')
                        'f' -> out.append('\u000C')
                        'r' -> out.append('\r')
                        'e' -> out.append('\u001B')
                        'u', 'U' -> {
                            val n = if (e == 'u') 4 else 8
                            val code = s.substring(i, (i + n).coerceAtMost(s.length)).takeIf { it.length == n }?.toIntOrNull(16)
                                ?: fail("bad unicode escape")
                            out.appendCodePoint(code)
                            i += n
                        }
                        else -> fail("bad escape")
                    }
                }
                else -> out.append(c)
            }
        }
    }

    private fun literalString(): String {
        val end = s.indexOf('\'', i + 1)
        val nl = s.indexOf('\n', i + 1)
        if (end < 0 || (nl in 0 until end)) fail("unclosed string")
        return s.substring(i + 1, end).also { i = end + 1 }
    }

    private fun multiline(quote: String, escapes: Boolean): TValue {
        i += quote.length
        while (true) {
            if (i >= s.length) fail("unclosed string")
            if (escapes && s[i] == '\\') {
                i += 2
                continue
            }
            if (s.startsWith(quote, i)) {
                i += quote.length
                while (i < s.length && s[i] == quote[0]) i++ // up to two quotes may end the content
                return TOther
            }
            i++
        }
    }

    private fun array(): TValue {
        i++
        while (true) {
            skipBlank()
            if (i >= s.length) fail("unclosed array")
            if (s[i] == ']') {
                i++
                return TOther
            }
            value()
            skipBlank()
            when {
                i < s.length && s[i] == ',' -> i++
                i < s.length && s[i] == ']' -> {
                    i++
                    return TOther
                }
                else -> fail("expected ',' or ']'")
            }
        }
    }

    private fun inlineTable(): TValue {
        i++
        val entries = mutableListOf<Pair<List<String>, TValue>>()
        skipBlank()
        if (i < s.length && s[i] == '}') {
            i++
            return TTable(entries)
        }
        while (true) {
            val key = keyPath()
            expect("=")
            skipInline()
            entries += key to value()
            skipBlank()
            when {
                i < s.length && s[i] == ',' -> {
                    i++
                    skipBlank()
                    if (i < s.length && s[i] == '}') {
                        i++
                        return TTable(entries)
                    }
                }
                i < s.length && s[i] == '}' -> {
                    i++
                    return TTable(entries)
                }
                else -> fail("expected ',' or '}'")
            }
        }
    }

    /** Numbers, booleans, dates and times. */
    private fun token(): TValue {
        val start = i
        while (i < s.length && s[i] !in " \t\r\n,]}#") i++
        // A date and a time may be split by one space: 1979-05-27 07:32:00
        if (date.matches(s.substring(start, i)) && i + 1 < s.length && s[i] == ' ' && s[i + 1].isDigit()) {
            i++
            while (i < s.length && s[i] !in " \t\r\n,]}#") i++
        }
        val token = s.substring(start, i)
        if (token.isEmpty() || !(token in words || bare.matches(token))) fail("unexpected '${token.ifEmpty { s[start].toString() }}'")
        return TOther
    }

    private companion object {
        val words = setOf("true", "false", "inf", "+inf", "-inf", "nan", "+nan", "-nan")
        val date = Regex("""\d{4}-\d{2}-\d{2}""")
        val bare = Regex("""[+-]?[0-9][0-9A-Za-z_:.+\- ]*""")
    }
}
