package com.programmersbox.scrcpyviewer.skins

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

internal fun skin(text: String): SkinFile = assertIs<SkinParse.Ok>(SkinParser.parse(text)).file

internal fun sample(slug: String): SkinFile = skin(sampleText(slug))

class SkinResolverTest {
    private fun resolve(file: SkinFile, dark: Boolean = false, vararg others: SkinFile): ResolvedSkinSpec {
        val byName = others.associateBy { it.name }
        return assertIs<SkinResolve.Ok>(SkinResolver.resolve(file, dark) { byName[it] }).spec
    }

    @Test
    fun `extends chain lays child over parent over Material`() {
        val parent = skin(
            """{"format":1,"name":"P","colors":{"primary":"#112233"},"components":{"button":{"corner":0}}}""",
        )
        val child = skin("""{"format":1,"name":"C","extends":"P","components":{"button":{"text":"${'$'}onSurface"}}}""")
        val spec = resolve(child, false, parent)
        assertEquals(Recipe(text = SkinColor.Token("onSurface"), corner = 0f), spec.recipes[SkinSlot.Button])
        assertEquals(0xFF112233, spec.colors["primary"])
        assertEquals(MaterialBase.light["error"], spec.colors["error"])
        assertEquals("C", spec.name)
    }

    @Test
    fun `own palette without dark keeps one look`() {
        val spec = resolve(skin("""{"format":1,"name":"X","colors":{"background":"#101010"}}"""), dark = true)
        assertTrue(spec.oneLook)
        assertEquals(0xFF101010, spec.colors["background"])
        assertEquals(MaterialBase.light["surface"], spec.colors["surface"])
    }

    @Test
    fun `dark block wins in dark`() {
        assertEquals(0xFFFF8AB8, resolve(sample("candy"), dark = true).colors["primary"])
        assertEquals(0xFFC81D63, resolve(sample("candy"), dark = false).colors["primary"])
        assertFalse(resolve(sample("candy"), dark = true).oneLook)
    }

    @Test
    fun `tweak-only skin rides Material dark`() {
        val spec = resolve(skin("""{"format":1,"name":"X","extends":"Material","colors":{"onSurface":"#9aa4a3"}}"""), true)
        assertEquals(MaterialBase.dark["surface"], spec.colors["surface"])
        assertEquals(0xFF9AA4A3, spec.colors["onSurface"])
        assertFalse(spec.oneLook)
    }

    @Test
    fun `missing parent, cycle, too deep`() {
        val lookupNone: (String) -> SkinFile? = { null }
        assertEquals(
            SkinResolve.MissingParent("Nope"),
            SkinResolver.resolve(skin("""{"format":1,"name":"X","extends":"Nope"}"""), false, lookupNone),
        )
        val a = skin("""{"format":1,"name":"A","extends":"B"}""")
        val b = skin("""{"format":1,"name":"B","extends":"A"}""")
        val ab = mapOf("A" to a, "B" to b)
        assertEquals(SkinResolve.Cycle(listOf("A", "B", "A")), SkinResolver.resolve(a, false) { ab[it] })
        val chain = (1..5).associate { i ->
            "S$i" to skin("""{"format":1,"name":"S$i"${if (i < 5) ",\"extends\":\"S${i + 1}\"" else ""}}""")
        }
        assertEquals(SkinResolve.TooDeep, SkinResolver.resolve(chain["S1"]!!, false) { chain[it] })
        assertIs<SkinResolve.Ok>(SkinResolver.resolve(chain["S2"]!!, false) { chain[it] })
    }

    @Test
    fun `cycle check ignores case like the lookup does`() {
        val foo = skin("""{"format":1,"name":"Foo","extends":"foo"}""")
        assertEquals(SkinResolve.Cycle(listOf("Foo", "foo")), SkinResolver.resolve(foo, false) { foo })
    }

    @Test
    fun `setRoles names what the chain set for the mode`() {
        val parent = skin("""{"format":1,"name":"P","colors":{"primary":"#112233"}}""")
        val child = skin("""{"format":1,"name":"C","extends":"P","colors":{"lcd":"#000000"},"dark":{"colors":{"surface":"#101010"}}}""")
        assertEquals(setOf("primary", "lcd"), resolve(child, false, parent).setRoles)
        assertEquals(setOf("primary", "lcd", "surface"), resolve(child, true, parent).setRoles)
        assertEquals(emptySet(), resolve(skin("""{"format":1,"name":"X"}""")).setRoles)
    }

    @Test
    fun `argb applies token alpha`() {
        val spec = resolve(skin("""{"format":1,"name":"X","colors":{"primary":"#006a6a"}}"""))
        assertEquals(0x80006A6A, spec.argb(SkinColor.Token("primary", 50)))
        assertEquals(0xFF006A6A, spec.argb(SkinColor.Token("primary")))
        assertEquals(0L, spec.argb(SkinColor.Transparent))
        assertEquals(null, spec.argb(SkinColor.Token("nope")))
    }

    @Test
    fun `type and corner defaults`() {
        val spec = resolve(sample("equalizer"))
        assertEquals(SkinType("Chakra Petch", "VT323", 400, 1f), spec.type)
        assertEquals(0f, spec.corner)
        val plain = resolve(skin("""{"format":1,"name":"X"}"""))
        assertEquals(SkinType(null, null, 600, 1f), plain.type)
        assertEquals(12f, plain.corner)
    }
}
