package io.github.nuke.oss.host.reflect

import com.google.gson.annotations.SerializedName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class MembersTest {
    interface Named {
        fun label(): Any = "default"
    }

    open class Base {
        private var hidden = 7
        private fun secret() = "base"
        open fun id(): Any = "base"
    }

    class Child : Base(), Named {
        @JvmField val open: String? = null
        override fun id(): String = "child"
        fun id(prefix: String) = prefix
        fun add(a: Long, b: Int) = a + b
        fun add(a: String, b: Int?) = "$a$b"
        fun fails(): Unit = throw IllegalStateException("host")
    }

    private val child = Child()

    @Test fun findsPrivateInheritedAndOverriddenMembers() {
        assertEquals("base", Members.call(child, "secret"))
        assertEquals("child", Members.call(child, "id"))
        assertEquals("default", Members.call(child, "label"))
        assertEquals(7, Members.fieldOrNull(child, "hidden"))
        repeat(2) { assertEquals("remembered", "child", Members.call(child, "id")) }
    }

    @Test fun argumentsChooseTheMethod() {
        assertEquals("x", Members.call(child, "id", "x"))
        assertEquals(3L, Members.call(child, "add", 1L, 2))
        assertEquals("anull", Members.call(child, "add", "a", null))
        assertThrows(NoSuchMethodException::class.java) { Members.call(child, "add", 1L, null) }
    }

    @Test fun fieldsCanBeSet() {
        Members.set(child, "hidden", 8)
        assertEquals(8, Members.fieldOrNull(child, "hidden"))
        assertThrows(NoSuchFieldException::class.java) { Members.set(child, "none", 1) }
    }

    private class Model {
        @JvmField @field:SerializedName("room_id") var a = 5L
        @JvmField @field:SerializedName("other", alternate = ["old_name"]) var b: String? = "b"
        @JvmField @field:SerializedName("b") var c: String? = "c"
    }

    @Test fun namesInJsonCountWhereJavaHasNone() {
        val model = Model()
        Members.set(model, "room_id", 0L)
        assertEquals(0L, Members.fieldOrNull(model, "room_id"))
        assertEquals(Long::class.javaPrimitiveType, Members.typeOrNull(model, "room_id"))
        assertEquals("b", Members.fieldOrNull(model, "old_name"))
        assertEquals("the field's own name comes first", "b", Members.fieldOrNull(model, "b"))
        assertEquals("here the one in JSON does", "c", Members.serializedOrNull(model, "b"))
    }

    private class NoWayIn private constructor(@JvmField val number: Int, private val text: String) {
        init { made++ }
        fun text() = text
        companion object { var made = 0; fun make() = NoWayIn(3, "x") }
    }

    @Test fun aCopyNeedsNoConstructor() {
        val first = NoWayIn.make()
        val copy = Members.copyOf(first) as NoWayIn
        assertNotSame(first, copy)
        assertEquals(listOf(3, "x", 1), listOf(copy.number, copy.text(), NoWayIn.made))
    }

    @Test fun missingMembers() {
        assertEquals("${Child::class.java.name}.none with 0 arguments", assertThrows(NoSuchMethodException::class.java) { Members.call(child, "none") }.message)
        assertNull(Members.callOrNull(child, "none"))
        assertEquals("child", Members.callOrNull(child, "id"))
        assertNull(Members.fieldOrNull(child, "none"))
        assertNull(Members.fieldOrNull(child, "open"))
    }

    @Test fun theHostsOwnErrorComesThrough() {
        assertEquals("host", assertThrows(IllegalStateException::class.java) { Members.call(child, "fails") }.message)
    }
}
