package com.coltstreamdeck.deck

import com.coltstreamdeck.deck.core.model.Action
import com.coltstreamdeck.deck.core.model.ButtonDef
import com.coltstreamdeck.deck.core.model.Page
import com.coltstreamdeck.deck.core.model.Profile
import com.coltstreamdeck.deck.core.proto.DeckJson
import com.coltstreamdeck.deck.defaults.DefaultProfiles
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Contract tests between the Kotlin client model and the host's wire format.
 *
 * These are plain functions rather than JUnit cases so the same file can be run
 * on a bare JVM (see tools/verify-kotlin-core.sh) in environments without the
 * Android SDK, while still being picked up by `./gradlew test` through
 * [ProtocolContractJUnitTest].
 */
object ProtocolContract {

    private val failures = mutableListOf<String>()

    private fun check(name: String, ok: Boolean, detail: String = "") {
        if (ok) {
            println("  PASS  $name${if (detail.isNotEmpty()) " - $detail" else ""}")
        } else {
            println("  FAIL  $name${if (detail.isNotEmpty()) " - $detail" else ""}")
            failures += name
        }
    }

    /** Every action kind must survive encode -> decode unchanged. */
    fun actionRoundTrip() {
        val samples: List<Action> = listOf(
            Action.Hotkey(keys = "mod+shift+p", repeat = 2),
            Action.Text(text = "hello world", mode = "paste", submit = true),
            Action.Shell(command = "npm test", cwd = "/work", toast = true),
            Action.ClaudePrompt(prompt = "continue", submit = true),
            Action.ClaudeSlash(command = "code-review", args = "--fix"),
            Action.ClaudeControl(control = "interrupt"),
            Action.ClaudeHeadless(prompt = "fix lint", permissionMode = "acceptEdits"),
            Action.ClaudeCancel(jobId = "abc123"),
            Action.Tmux(session = "claude", keys = listOf("Escape"), enter = true),
            Action.Git(op = "commit", message = "wip"),
            Action.OpenUrl(url = "https://example.test"),
            Action.OpenApp(app = "Terminal", args = listOf("-n")),
            Action.Media(key = "volup"),
            Action.Delay(ms = 250),
            Action.Macro(steps = listOf(Action.Delay(ms = 10), Action.Git(op = "status"))),
            Action.Toggle(on = listOf(Action.Media(key = "mute")), off = listOf(Action.Media(key = "mute"))),
            Action.SwitchPage(pageId = "git"),
            Action.SwitchProfile(profileId = "claude-code"),
            Action.SwitchHost(hostId = "mac"),
            Action.Noop(),
        )

        for (sample in samples) {
            val json = DeckJson.encodeToString(Action.serializer(), sample)
            val back = DeckJson.decodeFromString(Action.serializer(), json)
            check("round-trips ${sample.type}", back == sample, json.take(90))
        }
    }

    /** The discriminator must be written literally, since the host matches on it. */
    fun discriminatorIsWritten() {
        val json = DeckJson.encodeToString(Action.serializer(), Action.ClaudePrompt(prompt = "x"))
        val obj = DeckJson.parseToJsonElement(json) as JsonObject
        check(
            "encodes a literal type field",
            obj["type"]?.jsonPrimitive?.content == "claude.prompt",
            json,
        )
    }

    /** An action from a newer host must degrade, not crash. */
    fun unknownActionDegrades() {
        val json = """{"type":"hologram.project","intensity":11}"""
        val decoded = DeckJson.decodeFromString(Action.serializer(), json)
        check("unknown action decodes to Unknown", decoded is Action.Unknown, decoded.type)
        check("unknown action is treated as local", decoded.isLocal)
    }

    /** Unknown fields on a known action must be ignored, not fatal. */
    fun unknownFieldsIgnored() {
        val json = """{"type":"hotkey","keys":"ctrl+c","futureField":true}"""
        val decoded = DeckJson.decodeFromString(Action.serializer(), json)
        check("unknown fields are ignored", decoded is Action.Hotkey && decoded.keys == "ctrl+c")
    }

    /** The profile the host ships must decode with this client's model. */
    fun hostProfileDecodes(hostProfileJson: String) {
        val profile = DeckJson.decodeFromString(Profile.serializer(), hostProfileJson)
        check("host profile decodes", profile.id == "claude-code", profile.name)
        check("host profile has pages", profile.pages.size >= 3, "${profile.pages.size} pages")

        val allButtons = profile.pages.flatMap { it.buttons }
        check("host profile has buttons", allButtons.size > 20, "${allButtons.size} buttons")

        val unknown = allButtons.mapNotNull { it.tap }.filterIsInstance<Action.Unknown>()
        check(
            "no host action is unrecognised by the client",
            unknown.isEmpty(),
            unknown.joinToString { it.type },
        )

        // Every button must land in a real slot on its page.
        val outOfRange = profile.pages.flatMap { page ->
            page.buttons.filter { it.index < 0 || it.index >= page.slotCount }
                .map { "${page.id}#${it.index}" }
        }
        check("every button is inside its page grid", outOfRange.isEmpty(), outOfRange.joinToString())

        val duplicates = profile.pages.flatMap { page ->
            page.buttons.groupBy { it.index }.filterValues { it.size > 1 }.keys.map { "${page.id}#$it" }
        }
        check("no two buttons share a slot", duplicates.isEmpty(), duplicates.joinToString())
    }

    /** The built-in defaults must match the same invariants. */
    fun builtInDefaultsAreValid() {
        val profiles = DefaultProfiles.all()
        check("defaults are non-empty", profiles.isNotEmpty())
        for (profile in profiles) {
            for (page in profile.pages) {
                val bad = page.buttons.filter { it.index < 0 || it.index >= page.slotCount }
                check("${profile.id}/${page.id} buttons fit the grid", bad.isEmpty(), bad.joinToString { it.id })
                val dupes = page.buttons.groupBy { it.index }.filterValues { it.size > 1 }
                check("${profile.id}/${page.id} has no duplicate slots", dupes.isEmpty(), dupes.keys.joinToString())
            }
            val ids = profile.pages.flatMap { it.buttons }.map { it.id }
            check("${profile.id} button ids are unique", ids.size == ids.toSet().size)
        }

        // A round trip through JSON must preserve the whole profile.
        val encoded = DeckJson.encodeToString(Profile.serializer(), profiles.first())
        val decoded = DeckJson.decodeFromString(Profile.serializer(), encoded)
        check("default profile survives a JSON round trip", decoded == profiles.first())
    }

    /** Page edit helpers must not corrupt neighbouring slots. */
    fun pageEditingKeepsSlots() {
        val page = Page(
            id = "p", name = "P", rows = 2, cols = 2,
            buttons = listOf(ButtonDef(id = "a", index = 0), ButtonDef(id = "b", index = 3)),
        )
        val swapped = page.swap(0, 3)
        check("swap moves both buttons", swapped.buttonAt(0)?.id == "b" && swapped.buttonAt(3)?.id == "a")
        check("swap keeps the button count", swapped.buttons.size == 2)

        val halfSwapped = page.swap(0, 1)
        check("swap into an empty slot moves the button", halfSwapped.buttonAt(1)?.id == "a")
        check("swap into an empty slot vacates the source", halfSwapped.buttonAt(0) == null)

        val replaced = page.withButton(ButtonDef(id = "c", index = 0))
        check("withButton replaces in place", replaced.buttonAt(0)?.id == "c" && replaced.buttons.size == 2)

        val removed = page.withoutButtonAt(0)
        check("withoutButtonAt clears only its slot", removed.buttonAt(0) == null && removed.buttonAt(3)?.id == "b")
    }

    fun runAll(hostProfileJson: String?): Int {
        failures.clear()
        println("\nColt Deck protocol contract\n")
        actionRoundTrip()
        discriminatorIsWritten()
        unknownActionDegrades()
        unknownFieldsIgnored()
        builtInDefaultsAreValid()
        pageEditingKeepsSlots()
        if (hostProfileJson != null) hostProfileDecodes(hostProfileJson)
        println(
            "\n${if (failures.isEmpty()) "all checks passed" else "${failures.size} check(s) failed: $failures"}\n",
        )
        return failures.size
    }
}

fun main(args: Array<String>) {
    val hostProfile = args.firstOrNull()?.let { java.io.File(it).takeIf(java.io.File::exists)?.readText() }
    kotlin.system.exitProcess(if (ProtocolContract.runAll(hostProfile) == 0) 0 else 1)
}
