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
 * - Codex: `$CODEX_HOME/config.toml` (default `~/.codex`), `[mcp_servers.<name>]` with `url` and `http_headers`; a new
 *   entry also gets `tool_timeout_sec = 180` (Ask me prompts and waits run past Codex's 60 s default).
 * - Grok CLI: `~/.grok/config.toml`, `[mcp_servers.<name>]` with `url` and `headers`.
 *
 * Edits change only the [ENTRY] entry and leave every other byte as it was. A file that doesn't parse is never
 * written. The first write backs the file up to `<file>.bak`; writes go through a temp file and a move, keep the
 * file's permissions, and make new files owner-only (they hold the key).
 */
class AgentConfigInstaller(
    private val home: Path,
    /** Codex's `CODEX_HOME`, when set: its config lives there instead of `~/.codex`. */
    private val codexHome: Path? = null,
    /** Runs just before the final check and move; tests use it to write the file meanwhile. */
    private val beforeMove: () -> Unit = {},
) : AgentToolConfigs {
    fun configFile(tool: AiTool): Path = when (tool) {
        AiTool.Claude -> home.resolve(".claude.json")
        AiTool.Gemini -> home.resolve(".gemini").resolve("settings.json")
        AiTool.Codex -> (codexHome ?: home.resolve(".codex")).resolve("config.toml")
        AiTool.Grok -> home.resolve(".grok").resolve("config.toml")
    }

    override fun status(tool: AiTool, url: String, key: String): AgentConfigStatus {
        val text = read(configFile(tool)) ?: return AgentConfigStatus.NotAdded
        val entry = runCatching { format(tool).read(text) }.getOrNull() ?: return AgentConfigStatus.NotAdded
        return if (entry.url == url && entry.auth == bearer(key) && entry.valid) AgentConfigStatus.Added else AgentConfigStatus.NeedsUpdate
    }

    override fun add(tool: AiTool, url: String, key: String): Result<String?> = runCatching {
        val file = configFile(tool)
        val original = read(file)
        val text = original ?: ""
        val updated = edit(file) { keepingBom(text) { format(tool).upsert(it, url, bearer(key)) } }
        // Never write text that doesn't read back as the entry we meant.
        val check = runCatching { format(tool).read(updated) }.getOrNull()
        check(check != null && check.url == url && check.auth == bearer(key)) { "Couldn't update ${file.fileName}. It wasn't changed." }
        if (updated == text && original != null) return@runCatching null
        val tightened = write(file, updated, original, ownerOnly = true)
        if (tightened) "Made ${file.fileName} readable only by you, since it holds the key." else null
    }

    override fun remove(tool: AiTool): Result<Unit> = runCatching {
        val file = configFile(tool)
        val text = read(file) ?: return@runCatching
        val updated = edit(file) { keepingBom(text) { format(tool).remove(it) } }
        if (updated != text) write(file, updated, text, ownerOnly = false)
    }

    override fun snippet(url: String, key: String): String =
        "{\n" + "  \"mcpServers\": {\n    ${jsonQuote(ENTRY)}: " +
            renderJson(claudeEntry(url, bearer(key)), "    ", "  ", "\n") + "\n  }\n}"

    private fun format(tool: AiTool): ConfigFormat = when (tool) {
        AiTool.Claude -> JsonFormat(urlKey = "url", withType = true)
        AiTool.Gemini -> JsonFormat(urlKey = "httpUrl", withType = false)
        AiTool.Codex -> TomlFormat(headersKey = "http_headers", newLines = listOf("tool_timeout_sec = 180"))
        AiTool.Grok -> TomlFormat(headersKey = "headers")
    }

    private fun bearer(key: String) = "Bearer $key"

    private fun read(file: Path): String? = if (Files.isRegularFile(file)) Files.readString(file) else null

    /**
     * [change] on [text] without its leading UTF-8 BOM, which goes back in front of the result: an edit at the very
     * start (our table first in the file, or a file that is only a BOM) never drops or moves it.
     */
    private inline fun keepingBom(text: String, change: (String) -> String): String =
        if (text.startsWith(BOM)) BOM + change(text.substring(1)) else change(text)

    private inline fun edit(file: Path, change: () -> String): String = try {
        change()
    } catch (e: ConfigParseException) {
        throw IllegalStateException("${file.fileName} couldn't be read (${e.message}). It wasn't changed.", e)
    }

    /**
     * Writes [text] over [file], which held [original] (null: didn't exist) when it was read. Refuses when the file
     * changed since (a tool wrote it meanwhile). With [ownerOnly], a file others can read loses those bits (it holds
     * the key); returns true when that happened.
     */
    // On Windows the move replaces an explicit ACL on the file with the one its folder passes down.
    private fun write(file: Path, text: String, original: String?, ownerOnly: Boolean): Boolean {
        val target = if (Files.isSymbolicLink(file)) file.toRealPath() else file
        Files.createDirectories(target.toAbsolutePath().parent)
        val exists = Files.exists(target)
        if (exists) {
            val bak = target.resolveSibling("${target.fileName}.bak")
            if (!Files.exists(bak)) Files.copy(target, bak, StandardCopyOption.COPY_ATTRIBUTES)
        }
        val posix = "posix" in target.fileSystem.supportedFileAttributeViews()
        val existing = if (posix && exists) Files.getPosixFilePermissions(target) else null
        val others = setOf(
            PosixFilePermission.GROUP_READ, PosixFilePermission.GROUP_WRITE, PosixFilePermission.GROUP_EXECUTE,
            PosixFilePermission.OTHERS_READ, PosixFilePermission.OTHERS_WRITE, PosixFilePermission.OTHERS_EXECUTE,
        )
        val tighten = ownerOnly && existing != null && existing.any { it in others }
        val perms: Set<PosixFilePermission>? = when {
            !posix -> null
            existing != null -> if (tighten) existing - others else existing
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
            beforeMove()
            val now = if (Files.isRegularFile(target)) Files.readString(target) else null
            if (now != original) throw IllegalStateException("The file changed while saving; try again.")
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(tmp)
        }
        return tighten
    }

    companion object {
        /** The server's name in every tool's settings. */
        const val ENTRY = "scrcpy-vwr"

        private const val BOM = "﻿"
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
        val oursValue = ours.value
        if (oursValue !is JObject) {
            val multiline = text.substring(servers.start, servers.end).contains('\n')
            val rendered = if (multiline) renderJson(entry(url, auth), lineIndent(text, ours.keyStart), unit, nl) else renderJson(entry(url, auth), "", "", "")
            return text.replaceRange(oursValue.start, oursValue.end, rendered)
        }
        // Change only our fields; the user's own (trust, timeout, includeTools…) stay as they are.
        var out = text
        if (withType) {
            val type = (oursValue.member("type")?.value as? JString)?.value
            if (type != "http" && type != "streamable-http") out = setField(out, "type", "http", inHeaders = false, unit, nl)
        }
        out = setField(out, urlKey, url, inHeaders = false, unit, nl)
        return setField(out, "Authorization", auth, inHeaders = true, unit, nl)
    }

    private fun ourObject(text: String): JObject = servers(root(text))!!.member(AgentConfigInstaller.ENTRY)!!.value as JObject

    /** [key] = [value] in our entry (or its `headers`), inserted when missing; nothing else changes. */
    private fun setField(text: String, key: String, value: String, inHeaders: Boolean, unit: String, nl: String): String {
        val ours = ourObject(text)
        val target = if (inHeaders) {
            val headers = ours.member("headers")
            val headersValue = headers?.value
            when {
                headers == null -> return insertMember(text, ours, "headers", linkedMapOf(key to value), unit, nl)
                headersValue !is JObject -> return text.replaceRange(
                    headers.value.start, headers.value.end, renderJson(linkedMapOf(key to value), lineIndent(text, headers.keyStart), unit, nl),
                )
                else -> headersValue
            }
        } else {
            ours
        }
        val member = target.members.lastOrNull { if (inHeaders) it.key.equals(key, ignoreCase = true) else it.key == key }
        return when {
            member == null -> insertMember(text, target, key, value, unit, nl)
            (member.value as? JString)?.value == value -> text
            else -> text.replaceRange(member.value.start, member.value.end, jsonQuote(value))
        }
    }

    /** Removes every `scrcpy-vwr` member: with duplicates, an earlier copy would become the live one. */
    override fun remove(text: String): String {
        if (text.isBlank()) return text
        var out = text
        while (true) {
            val servers = servers(root(out)) ?: return out
            val ours = servers.member(AgentConfigInstaller.ENTRY) ?: return out
            val members = servers.members
            val index = members.lastIndexOf(ours)
            out = when {
                members.size == 1 -> out.replaceRange(servers.start + 1, servers.end - 1, "")
                index > 0 -> out.removeRange(members[index - 1].value.end, ours.value.end)
                else -> out.removeRange(ours.keyStart, members[1].keyStart)
            }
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

/** [newLines]: extra lines a new table gets (an existing table keeps the user's own). */
private class TomlFormat(private val headersKey: String, private val newLines: List<String> = emptyList()) : ConfigFormat {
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
            "$headersKey = { \"Authorization\" = ${tomlQuote(auth)} }$nl" +
            newLines.joinToString("") { it + nl }
        val ranges = ranges(text)
        // Our table is there: change only url and the Authorization header; the user's keys
        // (enabled, startup_timeout_sec, enabled_tools, other headers…) stay as they are.
        if (TomlScanner(text).parse().headers.any { it.path == prefix }) return setAuth(setUrl(text, url, nl), auth, nl)
        var out = text
        ranges.sortedByDescending { it.start }.forEach { r -> out = out.removeRange(r.start, r.end) }
        if (out.isNotEmpty() && !out.endsWith("\n")) out += nl
        if (out.isNotEmpty() && !out.endsWith("\n\n") && !out.endsWith("\n\r\n")) out += nl
        return out + block
    }

    private fun values(doc: TomlDoc) = doc.kvs.flatMap { kv -> flatten(kv.table + kv.key, kv.value) }

    /** Puts [line] right after our table's header line. */
    private fun insertAfterHeader(text: String, doc: TomlDoc, line: String, nl: String): String {
        val at = doc.headers.last { it.path == prefix }.lineEnd
        val lead = if (at == text.length && text.isNotEmpty() && !text.endsWith("\n")) nl else ""
        return text.substring(0, at) + lead + line + nl + text.substring(at)
    }

    private fun setUrl(text: String, url: String, nl: String): String {
        val doc = TomlScanner(text).parse()
        val current = values(doc).lastOrNull { it.first == prefix + "url" }?.second
            ?: return insertAfterHeader(text, doc, "url = ${tomlQuote(url)}", nl)
        return if ((current as? TString)?.value == url) text else text.replaceRange(current.start, current.end, tomlQuote(url))
    }

    private fun setAuth(text: String, auth: String, nl: String): String {
        val doc = TomlScanner(text).parse()
        val current = values(doc).lastOrNull {
            it.first.size == prefix.size + 2 && it.first.startsWith(prefix + headersKey) && it.first.last().equals("Authorization", ignoreCase = true)
        }?.second
        if (current != null) {
            return if ((current as? TString)?.value == auth) text else text.replaceRange(current.start, current.end, tomlQuote(auth))
        }
        val pair = "\"Authorization\" = ${tomlQuote(auth)}"
        // headers = { … } in our table: add the pair inside it.
        val inline = doc.kvs.lastOrNull { it.table + it.key == prefix + headersKey }?.value
        if (inline is TTable) {
            val last = inline.entries.lastOrNull()?.second
                ?: return text.replaceRange(inline.start, inline.end, "{ $pair }")
            return text.substring(0, last.end) + ", " + pair + text.substring(last.end)
        }
        // headers.X = "…" dotted keys in our table: add one more in the same style, after the last.
        val dotted = doc.kvs.lastOrNull { it.table == prefix && it.key.size >= 2 && it.key.first() == headersKey }
        if (dotted != null) {
            val lead = if (dotted.lineEnd == text.length && !text.endsWith("\n")) nl else ""
            return text.substring(0, dotted.lineEnd) + lead + "$headersKey.$pair" + nl + text.substring(dotted.lineEnd)
        }
        // [mcp_servers.scrcpy-vwr.headers] table: add a line under its header.
        val table = doc.headers.lastOrNull { it.path == prefix + headersKey }
        if (table != null) {
            val lead = if (table.lineEnd == text.length && !text.endsWith("\n")) nl else ""
            return text.substring(0, table.lineEnd) + lead + pair + nl + text.substring(table.lineEnd)
        }
        return insertAfterHeader(text, doc, "$headersKey = { $pair }", nl)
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
            else -> if (c < ' ' || c == '\u007F') append("\\u%04x".format(c.code)) else append(c)
        }
    }
    append('"')
}

/** A value and where it sits in the text ([start] until [end]). */
private sealed class TValue {
    var start = 0
    var end = 0
}

private class TString(val value: String) : TValue()

private class TTable(val entries: List<Pair<List<String>, TValue>>) : TValue()

private class TOther : TValue()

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
        var inArrayTable = false
        // Duplicate checks (outside array tables): a key set twice, a table header twice, or a key reused as a table.
        val values = HashSet<List<String>>()
        val tables = HashSet<List<String>>()
        val implicit = HashSet<List<String>>()
        val arrayTables = HashSet<List<String>>()
        fun valueAbove(path: List<String>) = (1 until path.size).any { path.subList(0, it) in values }
        while (true) {
            skipBlank()
            if (i >= s.length) break
            val lineStart = s.lastIndexOf('\n', i - 1) + 1
            if (s[i] == '[') {
                val start = i
                val array = s.startsWith("[[", i)
                i += if (array) 2 else 1
                val path = keyPath()
                expect(if (array) "]]" else "]")
                table = path
                if (array) arrayTables += path
                // Tables under an array of tables repeat per element; they aren't checked.
                inArrayTable = arrayTables.any { path.size >= it.size && path.subList(0, it.size) == it }
                if (!inArrayTable) {
                    if (path in tables || path in values || valueAbove(path)) {
                        i = start
                        fail("[${path.joinToString(".")}] is defined twice")
                    }
                    tables += path
                    for (n in 1 until path.size) implicit += path.subList(0, n)
                }
                headers += THeader(lineStart, endOfLine(), path)
            } else {
                val start = i
                val key = keyPath()
                expect("=")
                skipInline()
                val value = value()
                if (!inArrayTable) {
                    val full = table + key
                    if (full in values || full in tables || full in implicit || valueAbove(full)) {
                        i = start
                        fail("${key.joinToString(".")} is set twice")
                    }
                    values += full
                    for (n in table.size + 1 until full.size) implicit += full.subList(0, n)
                }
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
        val start = i
        return valueAt().also {
            it.start = start
            it.end = i
        }
    }

    private fun valueAt(): TValue {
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
                return TOther()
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
                return TOther()
            }
            value()
            skipBlank()
            when {
                i < s.length && s[i] == ',' -> i++
                i < s.length && s[i] == ']' -> {
                    i++
                    return TOther()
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
        return TOther()
    }

    private companion object {
        val words = setOf("true", "false", "inf", "+inf", "-inf", "nan", "+nan", "-nan")
        val date = Regex("""\d{4}-\d{2}-\d{2}""")
        val bare = Regex("""[+-]?[0-9][0-9A-Za-z_:.+\- ]*""")
    }
}
