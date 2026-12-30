package io.github.nuke.oss.feature.comments

import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import io.github.nuke.oss.feature.api.FeatureEntry
import io.github.nuke.oss.feature.api.FeatureScope
import io.github.nuke.oss.feature.api.after
import io.github.nuke.oss.feature.api.boolOption
import io.github.nuke.oss.feature.common.Looks
import io.github.nuke.oss.feature.common.tree
import io.github.nuke.oss.host.reflect.Members
import io.github.nuke.oss.query.defs.CommentQueries
import io.github.nuke.oss.runtime.annotation.Category
import io.github.nuke.oss.runtime.annotation.Feature
import io.github.nuke.oss.runtime.annotation.Optional
import io.github.nuke.oss.runtime.hook.Outcome
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.util.concurrent.atomic.AtomicReference

/** Takes the buttons for or against a comment away. */
@Feature(id = "comments.hide_buttons", category = Category.COMMENTS, hotToggle = true)
@Optional(queries = [CommentQueries.Buttons::class, CommentQueries.NewButtons::class, CommentQueries.ListAdapter::class])
object HideButtons : FeatureEntry {

    val like = boolOption()
    val dislike = boolOption()

    // Among the nine values.
    private const val LIKE_FLAG = 5
    private const val DISLIKE_FLAG = 7
    private const val VALUES = 9
    private const val HOLDER = "androidx.recyclerview.widget.RecyclerView\$ViewHolder"
    private const val LIKE = "赞" // i18n-ignore: the host's own text
    private const val DISLIKE = "踩" // i18n-ignore: the host's own text

    override fun FeatureScope.install() {
        val parts = listOf(changeState(), changeRows())
        check(parts.any { it }) { "Neither screen has the buttons" }
    }

    /** The new screen draws what an object of nine values says: eight flags and a number. */
    private fun FeatureScope.changeState(): Boolean {
        if (!isAvailable(CommentQueries.Buttons)) return false
        val state = queries.clazz(CommentQueries.Buttons)
        val flag = Boolean::class.javaPrimitiveType
        val shape = List(VALUES) { if (it == 4) Int::class.javaPrimitiveType else flag }
        val made = state.declaredConstructors.singleOrNull { it.parameterTypes.toList() == shape } ?: return changeMade()
        val fields = state.declaredFields.filter { !Modifier.isStatic(it.modifiers) }.onEach { it.isAccessible = true }
        if (fields.map { it.type } != shape) return false
        after(made) {
            if (config[like]) fields[LIKE_FLAG].setBoolean(receiver, false)
            if (config[dislike]) fields[DISLIKE_FLAG].setBoolean(receiver, false)
        }
        return true
    }

    /** Without a constructor, what makes the object is what returns it. */
    private fun FeatureScope.changeMade(): Boolean {
        if (!isAvailable(CommentQueries.NewButtons)) return false
        val flags = AtomicReference<List<Field?>?>()
        after(*queries.methods(CommentQueries.NewButtons).toTypedArray()) {
            val state = (outcome as? Outcome.Returned)?.value ?: return@after
            val fields = flags.get() ?: flagsOf(state).also(flags::set)
            if (config[like]) fields[LIKE_FLAG]!!.setBoolean(state, false)
            if (config[dislike]) fields[DISLIKE_FLAG]!!.setBoolean(state, false)
        }
        return true
    }

    /**
     * The fields of the flags at their places among the values that [state] lists, null for the number. Nothing else tells
     * the order: the fields themselves are sorted by their obfuscated names.
     */
    internal fun flagsOf(state: Any): List<Field?> {
        val probe = Members.copyOf(state)
        val fields = state.javaClass.declaredFields.filter { !Modifier.isStatic(it.modifiers) && it.type == Boolean::class.javaPrimitiveType }
        for (field in fields) field.apply { isAccessible = true }.setBoolean(probe, false)
        val places = arrayOfNulls<Field>(VALUES)
        for (field in fields) {
            field.setBoolean(probe, true)
            // The first one is the name of the class.
            val values = (Members.call(probe, "getObjects") as Array<*>).drop(1)
            check(values.size == VALUES && values.count { it == true } == 1) { "${state.javaClass.name} lists other values" }
            places[values.indexOf(true)] = field
            field.setBoolean(probe, false)
        }
        check(places[LIKE_FLAG] != null && places[DISLIKE_FLAG] != null) { "${state.javaClass.name} has other flags" }
        return places.toList()
    }

    /** The old one has a view for each. */
    private fun FeatureScope.changeRows(): Boolean {
        if (!isAvailable(CommentQueries.ListAdapter)) return false
        val fill = queries.clazz(CommentQueries.ListAdapter).declaredMethods.filter { it.parameterTypes.singleOrNull()?.name == HOLDER && !it.isSynthetic }
        val looks = Looks(this)
        for (step in fill) {
            after(step) {
                val row = args[0]?.let { Members.fieldOrNull(it, "itemView") } as? View ?: return@after
                for (view in row.tree().toList()) {
                    if (!isButton(view, true, true)) continue
                    val place = view.parent as? View ?: continue
                    if (isButton(view, config[like], config[dislike])) looks.hide(place) else looks.restore(place)
                }
            }
        }
        return fill.isNotEmpty()
    }

    private fun isButton(view: View, like: Boolean, dislike: Boolean): Boolean {
        val name = view.contentDescription ?: return false
        if (view.parent?.javaClass?.simpleName == "CommentRecyclerView") return false
        return like && view is LinearLayout && LIKE in name || dislike && view is FrameLayout && DISLIKE in name
    }
}
