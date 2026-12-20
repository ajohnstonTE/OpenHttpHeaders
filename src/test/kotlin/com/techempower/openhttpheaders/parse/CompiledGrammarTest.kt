package com.techempower.openhttpheaders.parse

import com.techempower.openhttpheaders.ProcessingException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class CompiledGrammarTest : FunSpec({
  context("backtracking") {
    test("orMore char matcher gives back characters to satisfy suffix") {
      val grammar = (1.orMore('a') + -"aaa").capture { it.value }
      grammar.parse("aaaa") shouldBe "aaaa"
      grammar.parse("aaaaaaaa") shouldBe "aaaaaaaa"
      shouldThrow<ProcessingException> { grammar.parse("aaa") }
    }

    test("range char matcher respects min and max bounds while backtracking") {
      val grammar = ((2..4).of('a') + -"aa").capture { it.value }
      grammar.parse("aaaa") shouldBe "aaaa"
      grammar.parse("aaaaa") shouldBe "aaaaa"
      grammar.parse("aaaaaa") shouldBe "aaaaaa"
      shouldThrow<ProcessingException> { grammar.parse("aaa") }
      shouldThrow<ProcessingException> { grammar.parse("aaaaaaa") }
    }

    test("non-contiguous orCount char matcher backtracks across allowed counts") {
      val grammar = ((1.orElse(3)).of('a') + -"aa").capture { it.value }
      // 3 + 2 = 5 -> matches count 3
      grammar.parse("aaaaa") shouldBe "aaaaa"
      // 1 + 2 = 3 -> tries 3, fails suffix, backtracks to count 1
      grammar.parse("aaa") shouldBe "aaa"
      // 2 + 2 = 4 -> count 2 is not allowed, count 3 leaves 1 'a', count 1 leaves 3 'a's
      shouldThrow<ProcessingException> { grammar.parse("aaaa") }
    }

    test("non-contiguous orCount grammar backtracks across allowed counts") {
      val ab = -("ab")
      val grammar = ((0.orElse(2, 4)).of(ab) + -"ab").capture { it.value }
      grammar.parse("ab") shouldBe "ab"
      grammar.parse("ababab") shouldBe "ababab"
      grammar.parse("ababababab") shouldBe "ababababab"
      shouldThrow<ProcessingException> { grammar.parse("abab") }
      shouldThrow<ProcessingException> { grammar.parse("abababab") }
    }

    test("ordered choice backtracks to second branch when subsequent rule fails") {
      val grammar = ((-"a" / -"ab") + -"c").capture { it.value }
      grammar.parse("ac") shouldBe "ac"
      grammar.parse("abc") shouldBe "abc"
    }

    test("non-guard scan loop backtracks into scanned run and handles guard fallback") {
      val escaped = ('\\' + charMatcher { anyOf("ab\\") }.group("ch"))
          .transform { it["ch"]!! }
      val plain = charMatcher { anyOf("abc\\") }
      val grammar = (0.orMore(escaped / plain).group("body") + -"bc")
          .capture { it["body"]!! }

      // Must give back "bc" from the fast-scanned non-guard run "aaabc"
      grammar.parse("aaabc") shouldBe "aaa"
      // Guard char '\\' followed by 'a' transforms to 'a', then gives back "bc"
      grammar.parse("a\\abc") shouldBe "aa"
      // Guard char '\\' followed by 'c' fails escaped, falls back to plain '\\', then "bc"
      grammar.parse("a\\bc") shouldBe "a\\"
    }

    test("zero-length child inside 0.orMore terminates cleanly") {
      val grammar = (0.orMore(optional('a')) + 'b').capture { it.value }
      grammar.parse("b") shouldBe "b"
      grammar.parse("aaab") shouldBe "aaab"
    }
  }

  context("captures, transforms, and scoping") {
    test("nested transforms apply to both group lookups and scope value") {
      val esc = ('\\' + charMatcher { anyOf("\"\\a") }.group("c")).transform { it["c"]!! }
      val ch = charMatcher {
        range('a'..'z')
      }
      val quoted = ('"' + 0.orMore(esc / ch).group("inner") + '"').transform { it["inner"]!! }
      val outer = (quoted.group("q") + '=' + 1.orMore(ch).group("k"))
          .capture { "${it["q"]}|${it["k"]}|${it.value}" }

      outer.parse("\"a\\ab\"=xyz") shouldBe "aab|xyz|aab=xyz"
      outer.parse("\"plain\"=xyz") shouldBe "plain|xyz|plain=xyz"
    }

    test("group wrapping capture grammar resolves both typed capture and text") {
      val num = 1.orMore(CharMatcher.NUMBERS).capture { it.value.toInt() }
      val pair = (num.group("left") + ':' + num.group("right"))
          .capture { (it["left", num]!! + it["right", num]!!) to "${it["left"]}-${it["right"]}" }

      pair.parse("12:30") shouldBe (42 to "12-30")
    }

    test("reentrant parse calls inside capture lambda do not corrupt pooled scratch") {
      val inner = (1.orMore(CharMatcher.NUMBERS)).capture { it.value.toInt() }
      val outer = (1.orMore(CharMatcher.LETTERS).group("k") + '=' + 1.orMore(CharMatcher.NUMBERS).group("v"))
          .capture {
            val parsedNum = inner.parse(it["v"]!!)
            it["k"]!! to parsedNum
          }

      outer.parse("count=12345") shouldBe ("count" to 12345)
    }

    test("case sensitive vs case insensitive string matching") {
      val ci = (-"hello").capture { it.value }
      val cs = (-"hello").caseSensitive().capture { it.value }

      ci.parse("HeLLo") shouldBe "HeLLo"
      cs.parse("hello") shouldBe "hello"
      shouldThrow<ProcessingException> { cs.parse("Hello") }
    }
  }
})
