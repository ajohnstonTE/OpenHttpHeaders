@file:Suppress("MemberVisibilityCanBePrivate", "ObjectPropertyName")

package com.techempower.openhttpheaders.wip

import com.techempower.openhttpheaders.parse.Grammar
import com.techempower.openhttpheaders.parse.charMatcher
import com.techempower.openhttpheaders.parse.div
import com.techempower.openhttpheaders.parse.group
import com.techempower.openhttpheaders.parse.optional
import com.techempower.openhttpheaders.parse.orMore
import com.techempower.openhttpheaders.parse.plus

internal class Rfc7230 {
  companion object {
    // https://www.rfc-editor.org/rfc/rfc7230#section-1.2
    val DIGIT = Rfc5234.DIGIT
    val ALPHA = Rfc5234.ALPHA
    val V_CHAR = Rfc5234.V_CHAR

    // https://www.rfc-editor.org/rfc/rfc7230#section-3.2.3
    val OWS = 0.orMore(' ' / '\t')

    // https://www.rfc-editor.org/rfc/rfc7230#section-3.2.6
    // The CharMatcher below matches any non-ascii character, see https://stackoverflow.com/a/25988226
    // Note that the original definition in the RFC is \x80-\xFF, however I
    // think it should be \uFFFF as the end of the range here, not \u00FF, so
    // that it truly captures all non-ascii characters. Corrections welcomed.
    // Also of note, apparently grammar rules prefixed by "obs-" are
    // obsolete, but I don't know if that means they shouldn't be included.
    val OBS_TEXT = charMatcher { range('\u0080'..'\uFFFF') }
    val QD_TEXT = charMatcher {
      char('\t')
      char(' ')
      char('\u0021')
      range('\u0023'..'\u005B')
      range('\u005D'..'\u007E')
      group(OBS_TEXT)
    }
    val QUOTED_PAIR =
        ('\\' + ('\t' / ' ' / V_CHAR / OBS_TEXT).group("escaped_char"))
            // Instead of returning the whole match as its value, only return
            // the escaped character. For example, instead of returning \",
            // it would just return "
            .transform { it["escaped_char"]!! }
    val QUOTED_STRING =
        ('\"' + 0.orMore(QUOTED_PAIR / QD_TEXT).group("quoted_value") + '\"')
            // Only include the content inside the quotes for the value
            .transform { it["quoted_value"]!! }
    val T_CHAR = '!' / '#' / '$' / '%' / '&' / '\'' / '*' / '+' / '-' /
        '.' / '^' / '_' / '`' / '|' / '~' / DIGIT / ALPHA
    val TOKEN = 1.orMore(T_CHAR)

    // https://www.rfc-editor.org/rfc/rfc7230#section-7
    // Recipient/legacy list rules allow and ignore empty list elements
    // (leading, trailing, or consecutive commas with optional whitespace).
    // Leading and trailing OWS are also accepted to match the RFC examples,
    // and each whitespace run belongs to a single OWS so adjacent OWS rules
    // cannot split spaces ambiguously during backtracking.
    // Note: IntelliJ thinks this is unused, but it's not. Must be a bug.
    @Suppress("unused")
    val `#`: (Grammar<*>) -> Grammar<String> = { grammar ->
      OWS + optional(grammar + OWS) + 0.orMore(',' + OWS + optional(grammar + OWS))
    }

    // https://www.rfc-editor.org/rfc/rfc7230#section-7
    @Suppress("unused")
    val `1#`: (Grammar<*>) -> Grammar<String> = { grammar ->
      OWS + 0.orMore(',' + OWS) + grammar + OWS +
          0.orMore(',' + OWS + optional(grammar + OWS))
    }
  }
}
