package io.github.nuke.oss.query.defs

import org.luckypray.dexkit.query.enums.StringMatchType
import org.luckypray.dexkit.query.matchers.AnnotationElementMatcher
import org.luckypray.dexkit.query.matchers.AnnotationMatcher
import org.luckypray.dexkit.query.matchers.AnnotationsMatcher
import org.luckypray.dexkit.query.matchers.ClassMatcher
import org.luckypray.dexkit.query.matchers.FieldMatcher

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
