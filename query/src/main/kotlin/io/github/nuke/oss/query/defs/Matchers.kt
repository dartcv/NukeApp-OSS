package io.github.nuke.oss.query.defs

import org.luckypray.dexkit.query.enums.StringMatchType
import org.luckypray.dexkit.query.matchers.AnnotationElementMatcher
import org.luckypray.dexkit.query.matchers.AnnotationMatcher
import org.luckypray.dexkit.query.matchers.AnnotationsMatcher
import org.luckypray.dexkit.query.matchers.ClassMatcher
import org.luckypray.dexkit.query.matchers.FieldMatcher
import org.luckypray.dexkit.query.matchers.MethodMatcher

internal const val AWEME = "com.ss.android.ugc.aweme.feed.model.Aweme"

/** Classes with an annotation that has [value] in [element], or in any element. */
internal fun ClassMatcher.annotatedWith(value: String, element: String? = null): ClassMatcher = annotations(annotation(value, element))

/** The same for a field. With [exact] the annotation has [value] and nothing around it. */
internal fun FieldMatcher.annotatedWith(value: String, element: String? = null, exact: Boolean = false): FieldMatcher =
    annotations(annotation(value, element, if (exact) StringMatchType.Equals else StringMatchType.Contains))

private fun annotation(value: String, element: String?, match: StringMatchType = StringMatchType.Contains): AnnotationsMatcher {
    val matcher = AnnotationElementMatcher.create()
    if (element != null) matcher.name(element)
    return AnnotationsMatcher.create().add(AnnotationMatcher.create().addElement(matcher.stringValue(value, match)))
}

/**
 * The method that prints a data class: its toString with [texts], or since Douyin 41.7.0, where toString is inherited, the
 * one that lists the class's simple [name] and its values.
 */
internal fun MethodMatcher.printsAs(name: String, vararg texts: String): MethodMatcher = apply {
    addAnyOf { usingStrings(*texts) }
    addAnyOf {
        this.name = "getObjects"
        paramCount = 0
        usingEqStrings(name)
    }
}
