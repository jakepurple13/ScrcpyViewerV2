package com.programmersbox.scrcpyviewer.actions

import com.programmersbox.scrcpyviewer.agent.AgentConfigStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import kotlin.io.path.createTempDirectory
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AgentConfigInstallerTest {
    private val home: Path = createTempDirectory("agent-config-home")
    private val installer = AgentConfigInstaller(home)
    private val url = "http://127.0.0.1:47321/mcp"
    private val key = "sv_testKey123"

    @AfterTest
    fun cleanUp() {
        home.toFile().deleteRecursively()
    }

    private fun file(tool: AiTool): Path = installer.configFile(tool)

    private fun write(tool: AiTool, text: String): Path = file(tool).also {
        Files.createDirectories(it.parent)
        it.writeText(text)
    }

    private fun json(path: Path): JsonObject = Json.parseToJsonElement(path.readText()).jsonObject

    // --- where each tool reads its user settings ---

    @Test
    fun configFilesLiveInTheTempHome() {
        assertEquals(home.resolve(".claude.json"), file(AiTool.Claude))
        assertEquals(home.resolve(".gemini/settings.json"), file(AiTool.Gemini))
        assertEquals(home.resolve(".codex/config.toml"), file(AiTool.Codex))
        assertEquals(home.resolve(".grok/config.toml"), file(AiTool.Grok))
    }

    // --- Claude Code: ~/.claude.json, top-level mcpServers ---

    private val claudeFixture = """
        {
          "numStartups": 12,
          "mcpServers": {
            "other": {
              "type": "stdio",
              "command": "npx",
              "args": ["other-server"]
            }
          },
          "projects": {}
        }
    """.trimIndent() + "\n"

    @Test
    fun claudeAddKeepsOtherServersAndRoundTrips() {
        val path = write(AiTool.Claude, claudeFixture)
        assertEquals(AgentConfigStatus.NotAdded, installer.status(AiTool.Claude, url, key))
        installer.add(AiTool.Claude, url, key).getOrThrow()
        val servers = json(path)["mcpServers"]!!.jsonObject
        assertEquals("npx", servers["other"]!!.jsonObject["command"]!!.jsonPrimitive.content)
        val ours = servers["scrcpy-vwr"]!!.jsonObject
        assertEquals("http", ours["type"]!!.jsonPrimitive.content)
        assertEquals(url, ours["url"]!!.jsonPrimitive.content)
        assertEquals("Bearer $key", ours["headers"]!!.jsonObject["Authorization"]!!.jsonPrimitive.content)
        assertEquals(12, json(path)["numStartups"]!!.jsonPrimitive.content.toInt())
        assertEquals(AgentConfigStatus.Added, installer.status(AiTool.Claude, url, key))
        installer.remove(AiTool.Claude).getOrThrow()
        assertEquals(claudeFixture, path.readText())
        assertEquals(AgentConfigStatus.NotAdded, installer.status(AiTool.Claude, url, key))
    }

    @Test
    fun claudeWithoutMcpServersGetsOne() {
        val path = write(AiTool.Claude, "{\n  \"numStartups\": 1\n}\n")
        installer.add(AiTool.Claude, url, key).getOrThrow()
        assertEquals(url, json(path)["mcpServers"]!!.jsonObject["scrcpy-vwr"]!!.jsonObject["url"]!!.jsonPrimitive.content)
        assertEquals(AgentConfigStatus.Added, installer.status(AiTool.Claude, url, key))
    }

    @Test
    fun missingFileIsCreatedPrivate() {
        installer.add(AiTool.Claude, url, key).getOrThrow()
        assertEquals(AgentConfigStatus.Added, installer.status(AiTool.Claude, url, key))
        assertPrivate(file(AiTool.Claude))
        assertFalse(home.resolve(".claude.json.bak").exists(), "no backup of a file that didn't exist")
        installer.add(AiTool.Codex, url, key).getOrThrow()
        assertEquals(AgentConfigStatus.Added, installer.status(AiTool.Codex, url, key))
        assertPrivate(file(AiTool.Codex))
    }

    private fun assertPrivate(path: Path) {
        if (!isPosix()) return
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(path)))
    }

    private fun isPosix() = "posix" in home.fileSystem.supportedFileAttributeViews()

    @Test
    fun existingPermissionsAreKept() {
        if (!isPosix()) return
        AiTool.entries.forEach { tool ->
            val path = write(tool, if (tool.isToml()) "" else "{}\n")
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-r-----"))
            installer.add(tool, url, key).getOrThrow()
            assertEquals("rw-r-----", PosixFilePermissions.toString(Files.getPosixFilePermissions(path)), tool.name)
        }
    }

    private fun AiTool.isToml() = this == AiTool.Codex || this == AiTool.Grok

    @Test
    fun backupIsMadeOnceBeforeTheFirstWrite() {
        val path = write(AiTool.Claude, claudeFixture)
        installer.add(AiTool.Claude, url, key).getOrThrow()
        val bak = path.resolveSibling(".claude.json.bak")
        assertEquals(claudeFixture, bak.readText())
        installer.add(AiTool.Claude, "http://127.0.0.1:50000/mcp", key).getOrThrow()
        assertEquals(claudeFixture, bak.readText(), "the backup keeps the file as it was before the first write")
    }

    @Test
    fun portOrKeyChangeNeedsUpdateAndAddReplacesInPlace() {
        AiTool.entries.forEach { tool ->
            installer.add(tool, url, key).getOrThrow()
            assertEquals(AgentConfigStatus.NeedsUpdate, installer.status(tool, "http://127.0.0.1:50000/mcp", key), tool.name)
            assertEquals(AgentConfigStatus.NeedsUpdate, installer.status(tool, url, "sv_other"), tool.name)
            installer.add(tool, "http://127.0.0.1:50000/mcp", key).getOrThrow()
            assertEquals(AgentConfigStatus.Added, installer.status(tool, "http://127.0.0.1:50000/mcp", key), tool.name)
            val text = file(tool).readText()
            assertEquals(1, Regex("scrcpy-vwr").findAll(text).count(), "$tool has one entry:\n$text")
            assertFalse(text.contains("47321"), tool.name)
        }
    }

    @Test
    fun malformedFilesFailAndStayUntouched() {
        val broken = mapOf(
            AiTool.Claude to "{\n  \"mcpServers\": {\n    \"other\": { \"command\": \"x\" \n  }\n",
            AiTool.Gemini to "{ \"theme\": \"Dark\", }}",
            AiTool.Codex to "[mcp_servers.other\ncommand = \"x\"\n",
            AiTool.Grok to "model = \"grok\nurl = 1\n",
        )
        broken.forEach { (tool, text) ->
            val path = write(tool, text)
            val result = installer.add(tool, url, key)
            assertTrue(result.isFailure, tool.name)
            assertTrue(result.exceptionOrNull()!!.message!!.isNotBlank(), tool.name)
            assertEquals(text, path.readText(), tool.name)
            assertTrue(installer.remove(tool).isFailure, tool.name)
            assertEquals(text, path.readText(), tool.name)
            assertFalse(path.resolveSibling("${path.fileName}.bak").exists(), tool.name)
            assertEquals(AgentConfigStatus.NotAdded, installer.status(tool, url, key), tool.name)
        }
    }

    @Test
    fun removeWithoutAFileOrEntryChangesNothing() {
        AiTool.entries.forEach { tool ->
            assertTrue(installer.remove(tool).isSuccess, tool.name)
            assertFalse(file(tool).exists(), tool.name)
        }
        val path = write(AiTool.Gemini, "{ \"theme\": \"Dark\" }")
        installer.remove(AiTool.Gemini).getOrThrow()
        assertEquals("{ \"theme\": \"Dark\" }", path.readText())
    }

    // --- Gemini CLI: ~/.gemini/settings.json, mcpServers with httpUrl ---

    private val geminiFixture = """
        {
          // Gemini allows comments in settings.json
          "theme": "Dracula",
          "mcpServers": {
            "github": {
              "httpUrl": "https://api.githubcopilot.com/mcp/",
              "headers": { "Authorization": "Bearer other" }
            }
          }
        }
    """.trimIndent()

    @Test
    fun geminiUsesHttpUrlAndKeepsCommentsAndOthers() {
        val path = write(AiTool.Gemini, geminiFixture)
        installer.add(AiTool.Gemini, url, key).getOrThrow()
        val text = path.readText()
        assertTrue(text.contains("// Gemini allows comments in settings.json"))
        assertTrue(text.contains("\"httpUrl\": \"https://api.githubcopilot.com/mcp/\""))
        assertTrue(text.contains("\"httpUrl\": \"$url\""))
        assertTrue(text.contains("\"Authorization\": \"Bearer $key\""))
        assertFalse(text.contains("\"type\""))
        assertEquals(AgentConfigStatus.Added, installer.status(AiTool.Gemini, url, key))
        installer.remove(AiTool.Gemini).getOrThrow()
        assertEquals(geminiFixture, path.readText())
    }

    @Test
    fun geminiEmptyServersObject() {
        val path = write(AiTool.Gemini, "{\n  \"mcpServers\": {}\n}")
        installer.add(AiTool.Gemini, url, key).getOrThrow()
        assertEquals(AgentConfigStatus.Added, installer.status(AiTool.Gemini, url, key))
        installer.remove(AiTool.Gemini).getOrThrow()
        assertEquals("{\n  \"mcpServers\": {}\n}", path.readText())
    }

    // --- Codex: ~/.codex/config.toml, [mcp_servers.<name>] url + http_headers ---

    private val codexFixture = """
        # my codex settings
        model = "gpt-5-codex"

        [mcp_servers.figma]
        url = "https://mcp.figma.com/mcp"
        bearer_token_env_var = "FIGMA_OAUTH_TOKEN"
        http_headers = { "X-Figma-Region" = "us-east-1" }

        # comment about the next table
        [profiles.fast]
        model = "o4-mini"
    """.trimIndent() + "\n"

    @Test
    fun codexAddKeepsTheRestAndRemoveRestoresIt() {
        val path = write(AiTool.Codex, codexFixture)
        installer.add(AiTool.Codex, url, key).getOrThrow()
        val text = path.readText()
        assertTrue(text.startsWith(codexFixture), text)
        assertTrue(text.contains("[mcp_servers.scrcpy-vwr]\nurl = \"$url\"\nhttp_headers = { \"Authorization\" = \"Bearer $key\" }\n"), text)
        assertEquals(AgentConfigStatus.Added, installer.status(AiTool.Codex, url, key))
        installer.remove(AiTool.Codex).getOrThrow()
        assertEquals(codexFixture, path.readText())
    }

    @Test
    fun codexReplacesOurTableInPlaceWithSubTables() {
        val fixture = """
            [mcp_servers.scrcpy-vwr]
            url = "http://127.0.0.1:1111/mcp"

            [mcp_servers.scrcpy-vwr.http_headers]
            Authorization = "Bearer old"

            # keep me
            [mcp_servers.other]
            command = "npx"
        """.trimIndent() + "\n"
        val path = write(AiTool.Codex, fixture)
        assertEquals(AgentConfigStatus.NeedsUpdate, installer.status(AiTool.Codex, url, key))
        assertEquals(AgentConfigStatus.Added, installer.status(AiTool.Codex, "http://127.0.0.1:1111/mcp", "old"))
        installer.add(AiTool.Codex, url, key).getOrThrow()
        val text = path.readText()
        assertTrue(text.startsWith("[mcp_servers.scrcpy-vwr]\nurl = \"$url\""), text)
        assertTrue(text.contains("# keep me\n[mcp_servers.other]\ncommand = \"npx\"\n"), text)
        assertFalse(text.contains("1111"))
        installer.remove(AiTool.Codex).getOrThrow()
        assertEquals("# keep me\n[mcp_servers.other]\ncommand = \"npx\"\n", path.readText())
    }

    @Test
    fun codexDottedEntryUnderServersTableIsReplaced() {
        val path = write(AiTool.Codex, "[mcp_servers]\nscrcpy-vwr = { url = \"http://x/mcp\" }\nother = { command = \"npx\" }\n")
        assertEquals(AgentConfigStatus.NeedsUpdate, installer.status(AiTool.Codex, url, key))
        installer.add(AiTool.Codex, url, key).getOrThrow()
        val text = path.readText()
        assertTrue(text.contains("other = { command = \"npx\" }"), text)
        assertFalse(text.contains("http://x/mcp"), text)
        assertEquals(AgentConfigStatus.Added, installer.status(AiTool.Codex, url, key))
    }

    @Test
    fun codexInlineServersTableIsRefused() {
        val text = "mcp_servers = { other = { command = \"npx\" } }\n"
        val path = write(AiTool.Codex, text)
        assertTrue(installer.add(AiTool.Codex, url, key).isFailure)
        assertEquals(text, path.readText())
    }

    // --- Grok CLI: ~/.grok/config.toml, [mcp_servers.<name>] url + headers ---

    @Test
    fun grokUsesHeaders() {
        val fixture = "[mcp_servers.linear]\nurl = \"https://mcp.linear.app/mcp\"\nenabled = true\n"
        val path = write(AiTool.Grok, fixture)
        installer.add(AiTool.Grok, url, key).getOrThrow()
        val text = path.readText()
        assertTrue(text.startsWith(fixture))
        assertTrue(text.contains("[mcp_servers.scrcpy-vwr]\nurl = \"$url\"\nheaders = { \"Authorization\" = \"Bearer $key\" }\n"), text)
        assertEquals(AgentConfigStatus.Added, installer.status(AiTool.Grok, url, key))
        installer.remove(AiTool.Grok).getOrThrow()
        assertEquals(fixture, path.readText())
    }

    @Test
    fun crlfFilesStayCrlf() {
        val path = write(AiTool.Codex, "model = \"x\"\r\n")
        installer.add(AiTool.Codex, url, key).getOrThrow()
        assertFalse(Regex("(?<!\r)\n").containsMatchIn(path.readText()))
        val claude = write(AiTool.Claude, "{\r\n  \"a\": 1\r\n}\r\n")
        installer.add(AiTool.Claude, url, key).getOrThrow()
        assertFalse(Regex("(?<!\r)\n").containsMatchIn(claude.readText()))
    }

    @Test
    fun snippetHoldsUrlAndKey() {
        val snippet = installer.snippet(url, key)
        val ours = Json.parseToJsonElement(snippet).jsonObject["mcpServers"]!!.jsonObject["scrcpy-vwr"]!!.jsonObject
        assertEquals(url, ours["url"]!!.jsonPrimitive.content)
        assertEquals("Bearer $key", ours["headers"]!!.jsonObject["Authorization"]!!.jsonPrimitive.content)
    }
}
