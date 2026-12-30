package io.github.nuke.oss.feature.danmaku

import io.github.nuke.oss.feature.FakeScope
import io.github.nuke.oss.query.defs.DanmakuQueries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

@Suppress("unused", "UNUSED_PARAMETER", "PropertyName")
class DanmakuTest {
    private class Settings(@JvmField var blocking_word_list: String?)
    private class Host { fun apply(settings: Settings?) = Unit; fun other(text: String?) = Unit }

    @Test fun wordsJoinTheOwnOnes() {
        val apply = Host::class.java.getDeclaredMethod("apply", Settings::class.java)
        val scope = FakeScope(mapOf(DanmakuQueries.Settings to Settings::class.java, DanmakuQueries.ApplySettings to Host::class.java.getDeclaredMethod("other", String::class.java)))
        scope.values[BlockWords.words] = listOf("b", "\"c\"")
        scope.install(BlockWords)
        val settings = Settings("""["a","b"]""")
        scope.call(apply, settings)
        assertEquals("""["a","b","\"c\""]""", settings.blocking_word_list)
        val none = Settings(null)
        scope.call(apply, none)
        assertEquals("""["b","\"c\""]""", none.blocking_word_list)
        scope.call(apply, null)
    }

    @Test fun anUnknownListStays() {
        for (list in listOf("{}", "x", "[1]", """["a"""", """[["a"]]""")) assertNull(list, BlockWords.withWords(list, listOf("b")))
        assertNull("nothing new", BlockWords.withWords("""["a"]""", listOf("a")))
        assertNull(BlockWords.withWords(null, emptyList()))
    }

    @Test fun theSenderOfADanmaku() {
        assertEquals("12", MoreInfo.userOf("DanmakuStruct(danmakuId=3, userId=12, text=userId=5)"))
        assertNull(MoreInfo.userOf("DanmakuStruct(danmakuId=3, otheruserId=12)"))
    }

    private class Description(private val names: List<String>) { fun getElementsCount() = names.size; fun getElementName(index: Int) = names[index] }
    private class Serializer(private val names: List<String>) { fun getDescriptor() = Description(names) }
    private class Danmaku(private vararg val values: Any?) {
        fun getObjects(): Array<Any?> = arrayOf("DanmakuStruct", *values)
        override fun toString() = "DanmakuStruct:" + values.joinToString(",")
        companion object { fun serializer() = Serializer(listOf("danmaku_id", "user_id", "text")) }
    }

    @Test fun valuesGetTheirNamesBack() {
        val text = MoreInfo.textOf(Danmaku("3", "12", "user_id=5"))
        assertEquals("DanmakuStruct(danmaku_id=3, user_id=12, text=user_id=5)", text)
        assertEquals("12", MoreInfo.userOf(text))
        assertEquals("names that do not fit are worse than none", "DanmakuStruct:3,12", MoreInfo.textOf(Danmaku("3", "12")))
        assertEquals("older versions print them", "DDanmakuConfig(alpha=1, textColor=2)", MoreInfo.textOf(Style(1, 2, 3)))
    }

    private class Shared private constructor() {
        @JvmField var color = 0
        @JvmField var stroke = 0
        @JvmField var width = 0f
        override fun toString() = "DyDDanmakuConfig(textColor=$color, textStrokeColor=$stroke)"
        companion object { fun of(stroke: Int) = Shared().also { it.stroke = stroke; it.width = 1.5f } }
    }
    private class Drawing { fun style(): Shared? = null }

    @Test fun aSharedStyleIsCopiedForEachDanmaku() {
        val get = Drawing::class.java.getDeclaredMethod("style")
        val scope = FakeScope(mapOf(DanmakuQueries.Style to Shared::class.java, DanmakuQueries.StyleOfOne to get)).install(Colorful)
        val shared = Shared.of(7)
        val drawings = List(40) { Drawing() }
        fun styles(from: Shared?) = drawings.map { scope.call(get, receiver = it) { from } as Shared? }
        val first = styles(shared)
        assertTrue(first.none { it === shared } && first.map { it!!.color }.toSet().size > 1)
        assertEquals(setOf(7 to 1.5f), first.map { it!!.stroke to it.width }.toSet())
        assertEquals("Douyin's own stays", 0, shared.color)
        assertTrue("the colour lasts", styles(shared).zip(first).all { (now, before) -> now === before })
        assertTrue("until the style is another one", styles(Shared.of(8)).all { it!!.stroke == 8 })
        assertEquals(listOf<Shared?>(null), styles(null).distinct())
    }

    private open class Style(private val a: Int, private val b: Int, private val c: Int) { override fun toString() = "DDanmakuConfig(alpha=$a, textColor=$b)"; fun numbers() = listOf(a, c) }
    private class Child : Style(1, 2, 3)

    @Test fun onlyTheColourOfAStyleChanges() {
        val scope = FakeScope(mapOf(DanmakuQueries.Style to Style::class.java)).install(Colorful)
        val make = Style::class.java.declaredConstructors.single()
        val styles = List(40) { Style(7, 7, 7) }
        for (style in styles) scope.call(make, 7, 7, 7, receiver = style)
        assertEquals(setOf(listOf(7, 7)), styles.map { it.numbers() }.toSet())
        assertTrue(styles.none { "textColor=7)" in it.toString() })
        val child = Child()
        scope.call(make, 1, 2, 3, receiver = child)
        assertTrue("not a style of a danmaku", "textColor=2)" in child.toString())
    }

    @Test fun coloursAreLight() {
        val colors = List(400) { Colorful.lightColor(Random(it)) }
        assertTrue(colors.count { it == -1 } in 60..140)
        for (color in colors) {
            assertEquals(0xFF, color ushr 24)
            assertTrue((color shr 16 and 0xFF) * 0.299 + (color shr 8 and 0xFF) * 0.587 + (color and 0xFF) * 0.114 >= 150)
        }
    }
}
