package com.programmersbox.scrcpyviewer.actions

import com.programmersbox.scrcpyviewer.actions.macros.Type
import com.programmersbox.scrcpyviewer.actions.macros.clamped
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** An inbox file: the actions plus who wrote them, when the writer said. */
data class InboxFile(val author: String?, val actions: List<CustomAction>)

class ActionFileException(message: String) : IllegalArgumentException(message)

/**
 * A decoded file: its [actions], and [needsNewer] ("1 macro needs a newer Scrcpy Vwr") when it held kinds this app
 * doesn't know, which were left out.
 */
data class DecodedActions(val actions: List<CustomAction>, val needsNewer: String?)

/** How many Type steps in [actions] hold their text (export can leave it out). */
fun typedTextSteps(actions: List<CustomAction>): Int =
    actions.filterIsInstance<StepsAction>().sumOf { a -> a.steps.count { it is Type && it.text != null } }

object ActionCodec {
    const val FORMAT = "scrcpy-viewer.actions"
    const val VERSION = 1

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    /** With [leaveTypedTextOut], every Type step's text is left out (it's asked for when the macro plays). */
    fun encode(actions: List<CustomAction>, leaveTypedTextOut: Boolean = false): String {
        val written = if (!leaveTypedTextOut) {
            actions
        } else {
            actions.map { a ->
                if (a is StepsAction) a.copy(steps = a.steps.map { if (it is Type) it.copy(text = null) else it }) else a
            }
        }
        val root = buildJsonObject {
            put("format", FORMAT)
            put("version", VERSION)
            put("actions", json.encodeToJsonElement(ListSerializer(CustomAction.serializer()), written))
        }
        return json.encodeToString(JsonObject.serializer(), root)
    }

    fun decode(text: String): List<CustomAction> = decodeAll(text).actions

    /** Like [decode], also saying what was left out for needing a newer app. */
    fun decodeAll(text: String): DecodedActions = decodeActions(parseRoot(text))

    /** Like [decode] for a file an AI dropped in the inbox, which may also name its [InboxFile.author]. */
    fun decodeInbox(text: String): InboxFile {
        val root = parseRoot(text)
        val author = (root["author"] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
        return InboxFile(author, decodeActions(root).actions)
    }

    private fun parseRoot(text: String): JsonObject {
        val root = try {
            json.parseToJsonElement(text) as? JsonObject
        } catch (e: Exception) {
            null
        } ?: throw notActionsFile()
        if ((root["format"] as? JsonPrimitive)?.contentOrNull != FORMAT) throw notActionsFile()
        val version = (root["version"] as? JsonPrimitive)?.intOrNull ?: throw notActionsFile()
        if (version > VERSION) throw ActionFileException("This file is from a newer version of Scrcpy Vwr")
        if (version < 1) throw notActionsFile()
        return root
    }

    private fun decodeActions(root: JsonObject): DecodedActions {
        val list = root["actions"] as? JsonArray ?: throw notActionsFile()
        var macros = 0
        var others = 0
        val actions = list.mapIndexedNotNull { i, el ->
            // A missing "type" is a broken file, not a newer app's kind: say where.
            val obj = el as? JsonObject
            if ((obj?.get("type") as? JsonPrimitive)?.isString != true) throw ActionFileException("Action ${i + 1}: missing \"type\"")
            (obj["steps"] as? JsonArray)?.forEachIndexed { j, step ->
                if (((step as? JsonObject)?.get("type") as? JsonPrimitive)?.isString != true) {
                    throw ActionFileException("Action ${i + 1}, step ${j + 1}: missing \"type\"")
                }
            }
            try {
                when (val a = json.decodeFromJsonElement(CustomAction.serializer(), el)) {
                    is StepsAction -> a.copy(steps = a.steps.map { it.clamped() })
                    else -> a
                }
            } catch (e: SerializationException) {
                // A kind (or a macro's step kind) from a newer app: leave it out and say so, not fail the file.
                if (e.message?.contains("polymorphic scope") != true) throw ActionFileException("Action ${i + 1}: ${e.message}")
                if (((el as? JsonObject)?.get("type") as? JsonPrimitive)?.contentOrNull == "steps") macros++ else others++
                null
            } catch (e: Exception) {
                throw ActionFileException("Action ${i + 1}: ${e.message}")
            }
        }
        return DecodedActions(actions, needsNewer(others, macros))
    }

    private fun needsNewer(actions: Int, macros: Int): String? {
        val parts = listOfNotNull(
            actions.takeIf { it > 0 }?.let { if (it == 1) "1 action" else "$it actions" },
            macros.takeIf { it > 0 }?.let { if (it == 1) "1 macro" else "$it macros" },
        )
        if (parts.isEmpty()) return null
        return parts.joinToString(" and ") + (if (actions + macros == 1) " needs" else " need") + " a newer Scrcpy Vwr"
    }

    private fun notActionsFile() = ActionFileException("Not a Scrcpy Vwr actions file")
}
