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
    fun ownerOnlyPermissionsAreKept() {
        if (!isPosix()) return
        AiTool.entries.forEach { tool ->
            val path = write(tool, if (tool.isToml()) "" else "{}\n")
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"))
            assertEquals(null, installer.add(tool, url, key).getOrThrow(), tool.name)
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(path)), tool.name)
        }
    }

    @Test
    fun addingTheKeyMakesAReadableFileOwnerOnlyAndSaysSo() {
        if (!isPosix()) return
        AiTool.entries.forEach { tool ->
            val path = write(tool, if (tool.isToml()) "" else "{}\n")
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-r--r--"))
            val note = installer.add(tool, url, key).getOrThrow()
            assertTrue(note!!.contains("readable only by you"), tool.name)
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(path)), tool.name)
        }
    }

    @Test
    fun removeKeepsTheModeOfAReadableFile() {
        if (!isPosix()) return
        val path = write(AiTool.Codex, "[mcp_servers.scrcpy-vwr]\nurl = \"x\"\n\n[other]\na = 1\n")
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-r--r--"))
        installer.remove(AiTool.Codex).getOrThrow()
        assertEquals("rw-r--r--", PosixFilePermissions.toString(Files.getPosixFilePermissions(path)))
        assertEquals("[other]\na = 1\n", path.readText())
    }

    @Test
    fun aFileChangedWhileSavingIsNotOverwritten() {
        val path = write(AiTool.Claude, claudeFixture)
        val racing = AgentConfigInstaller(home) { path.writeText("{ \"written\": \"by the tool\" }\n") }
        val result = racing.add(AiTool.Claude, url, key)
        assertEquals("The file changed while saving; try again.", result.exceptionOrNull()?.message)
        assertEquals("{ \"written\": \"by the tool\" }\n", path.readText())
        assertTrue(home.toFile().walk().none { it.name.endsWith(".tmp") }, "temp file cleaned up")
    }

    @Test
    fun aSymlinkedConfigIsWrittenThroughToItsTarget() {
        val real = home.resolve("dotfiles/claude.json")
        Files.createDirectories(real.parent)
        real.writeText(claudeFixture)
        Files.createSymbolicLink(file(AiTool.Claude), real)
        installer.add(AiTool.Claude, url, key).getOrThrow()
        assertTrue(Files.isSymbolicLink(file(AiTool.Claude)))
        assertTrue(real.readText().contains("scrcpy-vwr"))
    }

    @Test
    fun removeDropsEveryDuplicateOfOurEntry() {
        val text = "{\n  \"mcpServers\": {\n    \"scrcpy-vwr\": { \"url\": \"a\" },\n    \"other\": {},\n    \"scrcpy-vwr\": { \"url\": \"b\" }\n  }\n}\n"
        val path = write(AiTool.Gemini, text)
        installer.remove(AiTool.Gemini).getOrThrow()
        assertFalse(path.readText().contains("scrcpy-vwr"), path.readText())
        assertTrue(path.readText().contains("\"other\": {}"))
        assertEquals(AgentConfigStatus.NotAdded, installer.status(AiTool.Gemini, url, key))
    }

    // --- Update changes only our fields ---

    @Test
    fun claudeUpdateKeepsTheUsersOtherFields() {
        val text = """
            {
              "mcpServers": {
                "scrcpy-vwr": {
                  "type": "http",
                  "url": "http://127.0.0.1:1111/mcp",
                  "headers": { "Authorization": "Bearer old", "X-Extra": "1" },
                  "timeout": 9000
                }
              }
            }
        """.trimIndent()
        val path = write(AiTool.Claude, text)
        installer.add(AiTool.Claude, url, key).getOrThrow()
        assertEquals(text.replace("http://127.0.0.1:1111/mcp", url).replace("Bearer old", "Bearer $key"), path.readText())
        assertEquals(AgentConfigStatus.Added, installer.status(AiTool.Claude, url, key))
    }

    @Test
    fun claudeUpdateFixesTheTypeAndAddsMissingHeaders() {
        val path = write(AiTool.Claude, "{\n  \"mcpServers\": {\n    \"scrcpy-vwr\": {\n      \"type\": \"sse\",\n      \"url\": \"x\",\n      \"env\": {}\n    }\n  }\n}\n")
        installer.add(AiTool.Claude, url, key).getOrThrow()
        val ours = json(path)["mcpServers"]!!.jsonObject["scrcpy-vwr"]!!.jsonObject
        assertEquals("http", ours["type"]!!.jsonPrimitive.content)
        assertEquals("Bearer $key", ours["headers"]!!.jsonObject["Authorization"]!!.jsonPrimitive.content)
        assertTrue("env" in ours)
        assertEquals(AgentConfigStatus.Added, installer.status(AiTool.Claude, url, key))
    }

    @Test
    fun geminiUpdateKeepsTrustTimeoutAndIncludeTools() {
        val text = """
            {
              "mcpServers": {
                "scrcpy-vwr": {
                  // the user's own settings
                  "httpUrl": "http://127.0.0.1:1111/mcp",
                  "headers": { "authorization": "Bearer old" },
                  "trust": true,
                  "timeout": 5000,
                  "includeTools": ["list_requests"]
                }
              }
            }
        """.trimIndent()
        val path = write(AiTool.Gemini, text)
        installer.add(AiTool.Gemini, url, key).getOrThrow()
        assertEquals(text.replace("http://127.0.0.1:1111/mcp", url).replace("Bearer old", "Bearer $key"), path.readText())
        assertEquals(AgentConfigStatus.Added, installer.status(AiTool.Gemini, url, key))
    }

    @Test
    fun codexHomeMovesCodexsConfig() {
        val codexHome = home.resolve("elsewhere")
        val moved = AgentConfigInstaller(home, codexHome = codexHome)
        assertEquals(codexHome.resolve("config.toml"), moved.configFile(AiTool.Codex))
        assertEquals(home.resolve(".grok/config.toml"), moved.configFile(AiTool.Grok))
    }

    @Test
    fun aNewCodexEntryAllowsLongToolCalls() {
        // Ask me prompts wait up to 60 s and wait_for_request up to 120 s: past Codex's 60 s default.
        installer.add(AiTool.Codex, url, key).getOrThrow()
        assertTrue("tool_timeout_sec = 180" in file(AiTool.Codex).readText())
        installer.add(AiTool.Grok, url, key).getOrThrow()
        assertFalse("tool_timeout_sec" in file(AiTool.Grok).readText())
    }

    @Test
    fun codexUpdateKeepsEnabledTimeoutsToolsAndOtherHeaders() {
        val text = """
            [mcp_servers.scrcpy-vwr]
            url = "http://127.0.0.1:1111/mcp" # ours
            enabled = false
            startup_timeout_sec = 20
            enabled_tools = ["list_requests", "get_request"]
            http_headers = { "X-Extra" = "1", "Authorization" = "Bearer old" }

            [profiles.fast]
            model = "o4-mini"
        """.trimIndent() + "\n"
        val path = write(AiTool.Codex, text)
        installer.add(AiTool.Codex, url, key).getOrThrow()
        assertEquals(text.replace("http://127.0.0.1:1111/mcp", url).replace("Bearer old", "Bearer $key"), path.readText())
        assertEquals(AgentConfigStatus.Added, installer.status(AiTool.Codex, url, key))
    }

    @Test
    fun codexUpdateAddsAMissingAuthorizationIntoTheUsersHeaders() {
        val path = write(AiTool.Codex, "[mcp_servers.scrcpy-vwr]\nurl = \"x\"\nenabled = false\nhttp_headers = { \"X-Extra\" = \"1\" }\n")
        installer.add(AiTool.Codex, url, key).getOrThrow()
        assertEquals(
            "[mcp_servers.scrcpy-vwr]\nurl = \"$url\"\nenabled = false\nhttp_headers = { \"X-Extra\" = \"1\", \"Authorization\" = \"Bearer $key\" }\n",
            path.readText(),
        )
    }

    /** Authorization goes in the style the user's headers already use, so the TOML stays valid. */
    @Test
    fun missingAuthorizationFollowsEachHeaderStyle() {
        listOf(AiTool.Codex to "http_headers", AiTool.Grok to "headers").forEach { (tool, h) ->
            val auth = "\"Authorization\" = \"Bearer $key\""
            val cases = listOf(
                // dotted keys
                "[mcp_servers.scrcpy-vwr]\nurl = \"$url\"\n$h.X-Other = \"a\"\nenabled = true\n" to
                    "[mcp_servers.scrcpy-vwr]\nurl = \"$url\"\n$h.X-Other = \"a\"\n$h.$auth\nenabled = true\n",
                // inline table
                "[mcp_servers.scrcpy-vwr]\nurl = \"$url\"\n$h = { \"X-Other\" = \"a\" }\n" to
                    "[mcp_servers.scrcpy-vwr]\nurl = \"$url\"\n$h = { \"X-Other\" = \"a\", $auth }\n",
                // sub-table
                "[mcp_servers.scrcpy-vwr]\nurl = \"$url\"\n\n[mcp_servers.scrcpy-vwr.$h]\nX-Other = \"a\"\n" to
                    "[mcp_servers.scrcpy-vwr]\nurl = \"$url\"\n\n[mcp_servers.scrcpy-vwr.$h]\n$auth\nX-Other = \"a\"\n",
                // none
                "[mcp_servers.scrcpy-vwr]\nurl = \"$url\"\n" to
                    "[mcp_servers.scrcpy-vwr]\n$h = { $auth }\nurl = \"$url\"\n",
            )
            cases.forEach { (before, after) ->
                val path = write(tool, before)
                installer.add(tool, url, key).getOrThrow()
                assertEquals(after, path.readText(), "$tool:\n$before")
                assertEquals(AgentConfigStatus.Added, installer.status(tool, url, key), "$tool:\n$before")
            }
        }
    }

    @Test
    fun duplicateTomlKeysAreRefused() {
        listOf(
            "a = 1\na = 2\n",
            "[t]\nx = 1\n[t]\ny = 2\n",
            "[s]\nh.X = \"a\"\nh = { Y = \"b\" }\n",
            "[s]\nh = { Y = \"b\" }\nh.X = \"a\"\n",
            "[s.h]\nX = 1\n[s]\nh = 2\n",
        ).forEach { text ->
            val path = write(AiTool.Codex, text)
            assertTrue(installer.add(AiTool.Codex, url, key).isFailure, text)
            assertEquals(text, path.readText(), text)
        }
        // Arrays of tables repeat their sub-tables; that's fine.
        val ok = "[[p]]\nname = \"a\"\n[p.sub]\nx = 1\n[[p]]\nname = \"b\"\n[p.sub]\nx = 2\n"
        write(AiTool.Codex, ok)
        installer.add(AiTool.Codex, url, key).getOrThrow()
    }

    @Test
    fun grokUpdateKeepsEnabledAndTheHeadersSubTable() {
        val text = "[mcp_servers.scrcpy-vwr]\nurl = \"http://127.0.0.1:1111/mcp\"\nenabled = false\n\n" +
            "[mcp_servers.scrcpy-vwr.headers]\nX-Extra = \"1\"\nAuthorization = \"Bearer old\"\n"
        val path = write(AiTool.Grok, text)
        installer.add(AiTool.Grok, url, key).getOrThrow()
        assertEquals(text.replace("http://127.0.0.1:1111/mcp", url).replace("Bearer old", "Bearer $key"), path.readText())
        val noAuth = "[mcp_servers.scrcpy-vwr]\nenabled = false\n\n[mcp_servers.scrcpy-vwr.headers]\nX-Extra = \"1\"\n"
        path.writeText(noAuth)
        installer.add(AiTool.Grok, url, key).getOrThrow()
        assertEquals(
            "[mcp_servers.scrcpy-vwr]\nurl = \"$url\"\nenabled = false\n\n[mcp_servers.scrcpy-vwr.headers]\n\"Authorization\" = \"Bearer $key\"\nX-Extra = \"1\"\n",
            path.readText(),
        )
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

    // --- a leading UTF-8 BOM survives every edit ---

    @Test
    fun tomlBomSurvivesAddUpdateAndRemove() {
        for (tool in listOf(AiTool.Codex, AiTool.Grok)) {
            for (nl in listOf("\n", "\r\n")) {
                // Our table first, right after the BOM: removing it must not take the BOM along.
                val headers = if (tool == AiTool.Codex) "http_headers" else "headers"
                val fixture = "﻿[mcp_servers.scrcpy-vwr]${nl}url = \"http://old/mcp\"$nl" +
                    "$headers = { \"Authorization\" = \"Bearer old\" }$nl$nl[other]${nl}a = 1$nl"
                val path = write(tool, fixture)
                installer.add(tool, url, key).getOrThrow()
                val updated = path.readText()
                assertTrue(updated.startsWith("﻿[mcp_servers.scrcpy-vwr]$nl"), "$tool: $updated")
                assertTrue(updated.contains("\"$url\"") && updated.contains("Bearer $key"), updated)
                assertEquals(AgentConfigStatus.Added, installer.status(tool, url, key))
                installer.remove(tool).getOrThrow()
                assertEquals("﻿[other]${nl}a = 1$nl", path.readText(), "$tool remove")
                // A BOM-only file gets our table after the BOM.
                write(tool, "﻿")
                installer.add(tool, url, key).getOrThrow()
                assertTrue(path.readText().startsWith("﻿[mcp_servers.scrcpy-vwr]"), path.readText())
                assertEquals(AgentConfigStatus.Added, installer.status(tool, url, key))
                installer.remove(tool).getOrThrow()
                assertEquals('﻿', path.readText().first())
                assertEquals(1, path.readText().count { it == '﻿' })
            }
        }
    }

    @Test
    fun jsonBomSurvivesAddAndRemove() {
        val path = write(AiTool.Claude, "﻿{\r\n  \"a\": 1\r\n}\r\n")
        installer.add(AiTool.Claude, url, key).getOrThrow()
        assertTrue(path.readText().startsWith("﻿{"))
        assertEquals(AgentConfigStatus.Added, installer.status(AiTool.Claude, url, key))
        installer.remove(AiTool.Claude).getOrThrow()
        assertTrue(path.readText().startsWith("﻿{"))
        val gemini = write(AiTool.Gemini, "﻿")
        installer.add(AiTool.Gemini, url, key).getOrThrow()
        assertTrue(gemini.readText().startsWith("﻿{"), gemini.readText())
        assertEquals(AgentConfigStatus.Added, installer.status(AiTool.Gemini, url, key))
    }

    // --- updating our JSON entry edits values in place: the user's comments inside it stay ---

    @Test
    fun jsonUpdateKeepsCommentsInsideOurEntry() {
        for (tool in listOf(AiTool.Claude, AiTool.Gemini)) {
            for (nl in listOf("\n", "\r\n")) {
                val urlKey = if (tool == AiTool.Claude) "url" else "httpUrl"
                val type = if (tool == AiTool.Claude) "      \"type\": \"sse\", // streamable$nl" else ""
                val fixture = "{$nl  \"mcpServers\": {$nl    \"scrcpy-vwr\": {$nl" +
                    "      // added by Scrcpy Vwr; keep$nl" + type +
                    "      \"$urlKey\": \"http://127.0.0.1:1/mcp\", /* old port */$nl" +
                    "      \"timeout\": 30000, // mine$nl" +
                    "      \"headers\": {$nl        // the key$nl        \"Authorization\": \"Bearer old\"$nl      }$nl" +
                    "    }$nl  }$nl}$nl"
                val path = write(tool, fixture)
                installer.add(tool, url, key).getOrThrow()
                val expected = fixture.replace("http://127.0.0.1:1/mcp", url).replace("Bearer old", "Bearer $key")
                    .replace("\"sse\"", "\"http\"")
                assertEquals(expected, path.readText(), "$tool ${nl.length}")
                assertEquals(AgentConfigStatus.Added, installer.status(tool, url, key))
            }
        }
    }

    @Test
    fun snippetHoldsUrlAndKey() {
        val snippet = installer.snippet(url, key)
        val ours = Json.parseToJsonElement(snippet).jsonObject["mcpServers"]!!.jsonObject["scrcpy-vwr"]!!.jsonObject
        assertEquals(url, ours["url"]!!.jsonPrimitive.content)
        assertEquals("Bearer $key", ours["headers"]!!.jsonObject["Authorization"]!!.jsonPrimitive.content)
    }
}
