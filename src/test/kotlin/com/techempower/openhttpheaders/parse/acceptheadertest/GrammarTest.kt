package com.techempower.openhttpheaders.parse.acceptheadertest

import com.techempower.openhttpheaders.parse.AndThenGrammar
import com.techempower.openhttpheaders.parse.CharMatcherGrammar
import com.techempower.openhttpheaders.parse.Grammar
import com.techempower.openhttpheaders.parse.OrCountGrammar
import com.techempower.openhttpheaders.parse.OrGrammar
import com.techempower.openhttpheaders.parse.RangeGrammar
import com.techempower.openhttpheaders.parse.StringGrammar
import com.techempower.openhttpheaders.parse.Tokenizer
import com.techempower.openhttpheaders.parse.TokenizerState
import com.techempower.openhttpheaders.parse.XOrMoreGrammar
import com.techempower.openhttpheaders.parse.charMatcher
import com.techempower.openhttpheaders.parse.div
import com.techempower.openhttpheaders.parse.of
import com.techempower.openhttpheaders.parse.optional
import com.techempower.openhttpheaders.parse.orElse
import com.techempower.openhttpheaders.parse.orMore
import com.techempower.openhttpheaders.parse.plus
import com.techempower.openhttpheaders.parse.unaryMinus
import io.kotest.core.spec.style.FunSpec
import io.kotest.core.spec.style.scopes.FunSpecContainerScope
import io.kotest.datatest.withData
import io.kotest.matchers.shouldBe

// Certain infix functions, namely `/`, will implicitly optimize down to
// CharMatchers for example. As these tests are not only about ensuring
// grammars work generally, but also about ensuring they work with all
// variations of each other, the specific types should be exactly as expected,
// and for that reason most grammars in this file will be cast to a specific
// grammar class.
class GrammarTest : FunSpec({
  val charMatcherGrammar = CharMatcherGrammar('1')
  val stringGrammar = -"ab"

  data class TestCase(val str: String)
  data class PartialMatchTestCase(val str: String, val index: Int)

  suspend fun FunSpecContainerScope.testMatchOutcomes(
      grammar: Grammar<*>,
      fullMatches: List<String>,
      partialMatches: List<PartialMatchTestCase>,
      nonMatches: List<String>
  ) {
    context("should fully parse valid strings") {
      withData(nameFn = { "\"${it.str}\"" }, fullMatches.map { TestCase(it) }) {
        grammar.shouldFullyMatch(it.str)
      }
    }
    context("should partially match partially valid strings") {
      withData(nameFn = { "\"${it.str}\" -> ${it.index}" }, partialMatches) {
        grammar.shouldOnlyMatchUpTo(it.str, index = it.index)
      }
    }
    context("should not match invalid strings") {
      withData(nameFn = { "\"${it.str}\"" }, nonMatches.map { TestCase(it) }) {
        grammar.shouldNotMatchAtAll(it.str)
      }
    }
  }

  context("xOrMore") {
    context("child - CharMatcherGrammar") {
      val grammar = 1.orMore(charMatcherGrammar) as XOrMoreGrammar<String>
      testMatchOutcomes(
          grammar = grammar,
          fullMatches = listOf("1", "111"),
          partialMatches = listOf(
              PartialMatchTestCase("12", index = 1),
              PartialMatchTestCase("1112", index = 3)
          ),
          nonMatches = listOf("", "21", "2111")
      )

      test("enumerates variations down to lowerLimit and stops") {
        val twoOrMore = 2.orMore(charMatcherGrammar) as XOrMoreGrammar<String>
        twoOrMore.allVariationEnds("1111") shouldBe listOf(4, 3, 2)
      }
    }

    context("child - StringGrammar") {
      val grammar = 1.orMore(stringGrammar) as XOrMoreGrammar<String>
      testMatchOutcomes(
          grammar = grammar,
          fullMatches = listOf("ab", "abab", "ABab"),
          partialMatches = listOf(
              PartialMatchTestCase("abc", index = 2),
              PartialMatchTestCase("aba", index = 2),
              PartialMatchTestCase("ababa", index = 4)
          ),
          nonMatches = listOf("", "a", "ba", "cab")
      )

      test("enumerates variations down to lowerLimit including zero") {
        val zeroOrMore = 0.orMore(stringGrammar) as XOrMoreGrammar<String>
        zeroOrMore.allVariationEnds("abab") shouldBe listOf(4, 2, 0)

        val twoOrMore = 2.orMore(stringGrammar) as XOrMoreGrammar<String>
        twoOrMore.allVariationEnds("ababab") shouldBe listOf(6, 4)
      }
    }

    context("child - OrGrammar yielding shorter variations") {
      test("explores child variations and re-extends greedily") {
        val grammar = 1.orMore(-"aa" / -"a") as XOrMoreGrammar<String>
        // Derivations in greedy DFS order:
        // ["aa","a"] (3), ["aa"] (2), ["a","aa"] (3), ["a","a","a"] (3), ["a","a"] (2), ["a"] (1)
        grammar.allVariationEnds("aaa") shouldBe listOf(3, 2, 3, 3, 2, 1)
      }
    }

    context("child - zero-length matchable") {
      test("terminates cleanly without infinite loop") {
        val grammar = 0.orMore(optional('a')) as XOrMoreGrammar<String>
        grammar.allVariationEnds("aab") shouldBe listOf(2, 2, 1, 1, 0, 0)
      }
    }
  }

  context("string") {
    test("case insensitive by default and supports caseSensitive()") {
      val ci: StringGrammar = -"Hello"
      ci.shouldFullyMatch("hElLo")
      ci.shouldOnlyMatchUpTo("hello!", index = 5)
      ci.shouldNotMatchAtAll("hell")

      val cs = (-"Hello").caseSensitive() as StringGrammar
      cs.shouldFullyMatch("Hello")
      cs.shouldNotMatchAtAll("hello")
    }

    test("empty string matches zero characters once") {
      val empty: StringGrammar = -""
      empty.allVariationEnds("abc") shouldBe listOf(0)
    }
  }

  context("range") {
    test("CharMatcherGrammar respects min and max bounds") {
      val token = (2..3).of('1' / '2') as RangeGrammar<String>
      token.allVariationEnds("1212") shouldBe listOf(3, 2)
      token.shouldNotMatchAtAll("1")
    }

    test("StringGrammar respects min and max bounds") {
      val grammar = (1..2).of(-"ab") as RangeGrammar<String>
      grammar.allVariationEnds("ababab") shouldBe listOf(4, 2)
      grammar.shouldNotMatchAtAll("a")
    }

    test("backtracks into earlier child during initial match to satisfy minCount") {
      val grammar = (3..3).of(-"aa" / -"a") as RangeGrammar<String>
      grammar.allVariationEnds("aaa") shouldBe listOf(3)
    }

    test("zero-to-zero range matches empty string once") {
      val grammar = (0..0).of(-"ab") as RangeGrammar<String>
      grammar.allVariationEnds("abab") shouldBe listOf(0)
    }
  }

  context("orCount") {
    test("non-contiguous CharMatcherGrammar enumerates only allowed counts") {
      val grammar = (1.orElse(3)).of('a') as OrCountGrammar<String>
      grammar.allVariationEnds("aaaa") shouldBe listOf(3, 1)
      grammar.allVariationEnds("aa") shouldBe listOf(1)
      grammar.shouldNotMatchAtAll("b")
    }

    test("non-contiguous non-CharMatcherGrammar explores child variations across gaps") {
      val grammar = (1.orElse(3)).of(-"aa" / -"a") as OrCountGrammar<String>
      // First finds ["aa"] (count=1, end=2), then retries c[0]->"a" and reaches
      // ["a","a","a"] (count=3, end=3), then falls back to ["a"] (count=1, end=1).
      grammar.allVariationEnds("aaa") shouldBe listOf(2, 3, 1)
    }
  }

  context("andThen") {
    test("CharMatcher and non-CharMatcher combinations enumerate variations accurately") {
      val nonCharBoth = ((-"aa" / -"a") + (-"aa" / -"a")) as AndThenGrammar
      nonCharBoth.allVariationEnds("aaa") shouldBe listOf(3, 3, 2)

      val charFirst = ('a' + (-"bb" / -"b")) as AndThenGrammar
      charFirst.allVariationEnds("abb") shouldBe listOf(3, 2)

      val charSecond = ((-"aa" / -"a") + 'b') as AndThenGrammar
      charSecond.allVariationEnds("aab") shouldBe listOf(3)
      charSecond.allVariationEnds("ab") shouldBe listOf(2)

      val charBoth = ('a' + 'b') as AndThenGrammar
      charBoth.allVariationEnds("ab") shouldBe listOf(2)
    }

    test("simple parse") {
      val token = 1.orMore('1' / '2')
      val token2 = 1.orMore('3' / '4')
      val grammar = (token + token2).capture { it.value.toInt() }
      grammar.parse("122344") shouldBe 122344
    }
  }

  context("or") {
    test("retries first branch before falling over to second across char and non-char branches") {
      val nonCharBoth = ((-"ab" / -"a") / -"abc") as OrGrammar
      nonCharBoth.allVariationEnds("abc") shouldBe listOf(2, 1, 3)

      val charFirst = (CharMatcherGrammar('a') / -"ab") as OrGrammar
      charFirst.allVariationEnds("ab") shouldBe listOf(1, 2)

      val charSecond = (-"ab" / CharMatcherGrammar('a')) as OrGrammar
      charSecond.allVariationEnds("ab") shouldBe listOf(2, 1)

      val charBoth = (CharMatcherGrammar('a') / CharMatcherGrammar('a')) as OrGrammar
      charBoth.allVariationEnds("a") shouldBe listOf(1, 1)
    }
  }

  context("capture and transform wrappers") {
    val numGrammar = 1.orMore(charMatcher { range('0'..'9') })
        .capture { it.value.toInt() }

    test("match found") {
      numGrammar.shouldFullyMatch("1009")
    }
    test("no match found") {
      numGrammar.shouldNotMatchAtAll("yyyyy")
    }
    test("parse") {
      numGrammar.parse("109") shouldBe 109
    }

    test("capture updates rangeEndExclusive when child yields shorter variations") {
      val grammar = 0.orMore('a').capture { it.value }
      grammar.allVariationEnds("aaa") shouldBe listOf(3, 2, 1, 0)
    }

    test("transform updates rangeEndExclusive when child yields shorter variations") {
      val grammar = 0.orMore('a').transform { it.value }
      grammar.allVariationEnds("aaa") shouldBe listOf(3, 2, 1, 0)
    }

    test("capture and transform wrapping CharMatcherGrammar match once and stop") {
      val capChar = CharMatcherGrammar('a').capture { it.value }
      capChar.allVariationEnds("aa") shouldBe listOf(1)

      val trChar = CharMatcherGrammar('a').transform { it.value.uppercase() }
      trChar.allVariationEnds("aa") shouldBe listOf(1)
    }
  }

  context("debug passthrough") {
    test("skipsNode passes through DebugGrammar wrapping CharMatcherGrammar") {
      var calls = 0
      val dbgChar = CharMatcherGrammar('a').debug { calls += 1 }
      dbgChar.skipsNode shouldBe true
      (dbgChar.group("g")).skipsNode shouldBe false
      (!dbgChar).skipsNode shouldBe false

      val seq = dbgChar + 'b'
      seq.allVariationEnds("ab") shouldBe listOf(2)
      calls shouldBe 1

      calls = 0
      val rep = 1.orMore(dbgChar)
      rep.allVariationEnds("aaa") shouldBe listOf(3, 2, 1)
      calls shouldBe 4 // 3 successful matches + 1 failed end-of-input check
    }
  }

  context("back-off/retry") {
    test("simple") {
      val grammar = (0.orMore('1') + '1')
          .capture { it.value.toInt() }
      grammar.parse("1111") shouldBe 1111
    }
  }

  context("optional") {
    test("simple").config(timeout = null) {
      val token = 1.orMore('1' / '2')
      val token2 = 1.orMore('3' / '4')
      val ows = optional(1.orMore(' '))
      val grammar = token + ows + token2
      grammar.shouldFullyMatch("1234")
      grammar.shouldFullyMatch("12 34")
      // It does match, just not the whole string. It will go as far as it
      // can then give up, as a parent might be able to complete the rest.
      grammar.shouldOnlyMatchUpTo("1324", index = 2)
    }
  }
})

private fun <T> Grammar<T>.allVariationEnds(str: String): List<Int> {
  val tokenizer = Tokenizer(str)
  val ends = mutableListOf<Int>()
  var nodeIndex = TokenizerState.NONE
  while (true) {
    nodeIndex = this.match(
        nodeIndex = nodeIndex,
        previousSiblingIndex = TokenizerState.NONE,
        tokenizer = tokenizer
    )
    if (nodeIndex == TokenizerState.NONE) {
      break
    }
    val end = if (nodeIndex >= 0) {
      tokenizer.state.getRangeEndExclusive(nodeIndex)
    } else {
      tokenizer.state.getInputIndex()
    }
    tokenizer.state.getInputIndex() shouldBe end
    ends += end
  }
  return ends
}

private fun <T> Grammar<T>.shouldFullyMatch(str: String) {
  val firstNodeIndex = 0
  Tokenizer(str).also { tokenizer ->
    this.match(
        nodeIndex = TokenizerState.NONE,
        previousSiblingIndex = TokenizerState.NONE,
        tokenizer = tokenizer
    ) shouldBe firstNodeIndex
    tokenizer.hasNext() shouldBe false
  }
}

private fun <T> Grammar<T>.shouldOnlyMatchUpTo(str: String, index: Int) {
  val firstNodeIndex = 0
  Tokenizer(str).also { tokenizer ->
    this.match(
        nodeIndex = TokenizerState.NONE,
        previousSiblingIndex = TokenizerState.NONE,
        tokenizer = tokenizer
    ) shouldBe firstNodeIndex
    tokenizer.state.getInputIndex() shouldBe index
  }
}

private fun <T> Grammar<T>.shouldNotMatchAtAll(str: String) {
  Tokenizer(str).also { tokenizer ->
    this.match(
        nodeIndex = TokenizerState.NONE,
        previousSiblingIndex = TokenizerState.NONE,
        tokenizer = tokenizer
    ) shouldBe TokenizerState.NONE
    tokenizer.state.getInputIndex() shouldBe 0
  }
}
