package com.techempower.openhttpheaders.parse

import com.techempower.openhttpheaders.ProcessingException
import com.techempower.openhttpheaders.wip.Rfc6266
import com.techempower.openhttpheaders.wip.Rfc7231
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class CompiledGrammarTest : FunSpec({

  fun <T> ParsingGrammar<T>.parseBoth(
      input: String,
      parseParameters: Map<String, Any> = emptyMap()
  ): T {
    val compiledResult = this.parse(input, parseParameters)
    val treeResult = (this as CaptureGrammar<*, T>).parseTree(input, parseParameters)
    treeResult shouldBe compiledResult
    return compiledResult
  }

  fun <T> ParsingGrammar<T>.shouldFailBoth(
      input: String,
      parseParameters: Map<String, Any> = emptyMap()
  ) {
    shouldThrow<ProcessingException> { this.parse(input, parseParameters) }
    shouldThrow<ProcessingException> {
      (this as CaptureGrammar<*, T>).parseTree(input, parseParameters)
    }
  }

  context("backtracking") {
    test("orMore char matcher gives back characters to satisfy suffix") {
      val grammar = (1.orMore('a') + -"aaa").capture { it.value }
      grammar.parseBoth("aaaa") shouldBe "aaaa"
      grammar.parseBoth("aaaaaaaa") shouldBe "aaaaaaaa"
      grammar.shouldFailBoth("aaa")
    }

    test("range char matcher respects min and max bounds while backtracking") {
      val grammar = ((2..4).of('a') + -"aa").capture { it.value }
      grammar.parseBoth("aaaa") shouldBe "aaaa"
      grammar.parseBoth("aaaaa") shouldBe "aaaaa"
      grammar.parseBoth("aaaaaa") shouldBe "aaaaaa"
      grammar.shouldFailBoth("aaa")
      grammar.shouldFailBoth("aaaaaaa")
    }

    test("non-contiguous orCount char matcher backtracks across allowed counts") {
      val grammar = ((1.orElse(3)).of('a') + -"aa").capture { it.value }
      // 3 + 2 = 5 -> matches count 3
      grammar.parseBoth("aaaaa") shouldBe "aaaaa"
      // 1 + 2 = 3 -> tries 3, fails suffix, backtracks to count 1
      grammar.parseBoth("aaa") shouldBe "aaa"
      // 2 + 2 = 4 -> count 2 is not allowed, count 3 leaves 1 'a', count 1 leaves 3 'a's
      grammar.shouldFailBoth("aaaa")
    }

    test("non-contiguous orCount grammar backtracks across allowed counts") {
      val ab = -("ab")
      val grammar = ((0.orElse(2, 4)).of(ab) + -"ab").capture { it.value }
      grammar.parseBoth("ab") shouldBe "ab"
      grammar.parseBoth("ababab") shouldBe "ababab"
      grammar.parseBoth("ababababab") shouldBe "ababababab"
      grammar.shouldFailBoth("abab")
      grammar.shouldFailBoth("abababab")
    }

    test("repetitions backtrack into shorter child variations") {
      val xorGrammar = (1.orMore(-"aa" / -"a").group("rep") + -"ab")
          .capture { "${it["rep"]}|${it.value}" }
      xorGrammar.parseBoth("aaab") shouldBe "aa|aaab"
      xorGrammar.parseBoth("aaaab") shouldBe "aaa|aaaab"

      val exactRangeGrammar = ((2..2).of(-"aa" / -"a").group("rep") + -"ab")
          .capture { "${it["rep"]}|${it.value}" }
      // Requires backtracking into child 0 ("aa" -> "a") and child 1 ("aa" -> "a")
      exactRangeGrammar.parseBoth("aaab") shouldBe "aa|aaab"

      val minSatisfiedByBacktrack = (3..3).of(-"aa" / -"a").capture { it.value }
      minSatisfiedByBacktrack.parseBoth("aaa") shouldBe "aaa"
      minSatisfiedByBacktrack.shouldFailBoth("aa")

      val orCountChildBacktrack = ((1.orElse(3)).of(-"aa" / -"a").group("rep") + -"aab")
          .capture { "${it["rep"]}|${it.value}" }
      orCountChildBacktrack.parseBoth("aaab") shouldBe "a|aaab"
      orCountChildBacktrack.parseBoth("aaaaab") shouldBe "aaa|aaaaab"
    }

    test("nested repetitions backtrack across both outer and inner loops") {
      val grammar = (1.orMore(1.orMore('a') + optional(-"ab")).group("body") + -"c")
          .capture { "${it["body"]}|${it.value}" }
      grammar.parseBoth("aaabc") shouldBe "aaab|aaabc"
      grammar.parseBoth("aaabaac") shouldBe "aaabaa|aaabaac"
      grammar.shouldFailBoth("bc")

      val splitLetters = (1.orMore(1.orMore('a') + 'a').group("body") + -"aa")
          .capture { "${it["body"]}|${it.value}" }
      splitLetters.parseBoth("aaaa") shouldBe "aa|aaaa"
      splitLetters.parseBoth("aaaaa") shouldBe "aaa|aaaaa"
      splitLetters.shouldFailBoth("aaa")
    }

    test("ordered choice backtracks to second branch when subsequent rule fails") {
      val grammar = ((-"a" / -"ab") + -"c").capture { it.value }
      grammar.parseBoth("ac") shouldBe "ac"
      grammar.parseBoth("abc") shouldBe "abc"
    }

    test("root-level choice retries until full input is consumed") {
      val grammar = (-"a" / -"ab").capture { it.value }
      grammar.parseBoth("a") shouldBe "a"
      grammar.parseBoth("ab") shouldBe "ab"
      grammar.shouldFailBoth("abc")
    }

    test("choice with char matcher branches backtracks cleanly") {
      val charLeft = ((CharMatcherGrammar('a') / -"ab").group("c") + -"bc")
          .capture { it["c"]!! }
      charLeft.parseBoth("abc") shouldBe "a"
      charLeft.parseBoth("abbc") shouldBe "ab"

      val charRight = ((-"ab" / CharMatcherGrammar('a')).group("c") + -"bc")
          .capture { it["c"]!! }
      charRight.parseBoth("abc") shouldBe "a"
      charRight.parseBoth("abbc") shouldBe "ab"
    }

    test("sequence retries across all char and non-char combinations") {
      val charFirst = ('a' + (-"bb" / -"b") + -"bc").capture { it.value }
      charFirst.parseBoth("abbc") shouldBe "abbc"
      charFirst.parseBoth("abbbc") shouldBe "abbbc"

      val charSecond = ((-"aa" / -"a") + 'b' + -"bc").capture { it.value }
      charSecond.parseBoth("abbc") shouldBe "abbc"
      charSecond.parseBoth("aabbc") shouldBe "aabbc"
    }

    test("non-guard scan loop backtracks into scanned run and handles guard fallback") {
      val escaped = ('\\' + charMatcher { anyOf("ab\\") }.group("ch"))
          .transform { it["ch"]!! }
      val plain = charMatcher { anyOf("abc\\") }
      val grammar = (0.orMore(escaped / plain).group("body") + -"bc")
          .capture { it["body"]!! }

      // Must give back "bc" from the fast-scanned non-guard run "aaabc"
      grammar.parseBoth("aaabc") shouldBe "aaa"
      // Guard char '\\' followed by 'a' transforms to 'a', then gives back "bc"
      grammar.parseBoth("a\\abc") shouldBe "aa"
      // Guard char '\\' followed by 'c' fails escaped, falls back to plain '\\', then "bc"
      grammar.parseBoth("a\\bc") shouldBe "a\\"
    }

    test("zero-length child inside 0.orMore terminates cleanly and supports backtracking") {
      val grammar = (0.orMore(optional('a')) + 'b').capture { it.value }
      grammar.parseBoth("b") shouldBe "b"
      grammar.parseBoth("aaab") shouldBe "aaab"

      // Must backtrack into optional('a') inside the zero-length-guarded loop
      val backtrackZeroLen = (0.orMore(optional('a')).group("xs") + -"ab")
          .capture { "${it["xs"]}|${it.value}" }
      backtrackZeroLen.parseBoth("ab") shouldBe "|ab"
      backtrackZeroLen.parseBoth("aaab") shouldBe "aa|aaab"
      backtrackZeroLen.shouldFailBoth("b")

      val choiceWithEmpty = (0.orMore(-"aa" / -"a" / -"").group("xs") + -"ab")
          .capture { "${it["xs"]}|${it.value}" }
      choiceWithEmpty.parseBoth("ab") shouldBe "|ab"
      choiceWithEmpty.parseBoth("aaab") shouldBe "aa|aaab"

      val nestedZeroLen = (0.orMore(0.orMore(optional('b')) + optional('a')).group("xs") + -"ab")
          .capture { "${it["xs"]}|${it.value}" }
      nestedZeroLen.parseBoth("ab") shouldBe "|ab"
      nestedZeroLen.parseBoth("bbab") shouldBe "bb|bbab"
      nestedZeroLen.parseBoth("bbaab") shouldBe "bba|bbaab"

      val emptyStringLoop = (0.orMore(-"") + -"a").capture { it.value }
      emptyStringLoop.parseBoth("a") shouldBe "a"
    }
  }

  context("captures, transforms, and scoping") {
    test("nested transforms apply to both group lookups and scope value") {
      val esc = ('\\' + charMatcher { anyOf("\"\\a") }.group("c")).transform { it["c"]!! }
      val ch = charMatcher { range('a'..'z') }
      val quoted = ('"' + 0.orMore(esc / ch).group("inner") + '"').transform { it["inner"]!! }
      val outer = (quoted.group("q") + '=' + 1.orMore(ch).group("k"))
          .capture { "${it["q"]}|${it["k"]}|${it.value}" }

      outer.parseBoth("\"a\\ab\"=xyz") shouldBe "aab|xyz|aab=xyz"
      outer.parseBoth("\"plain\"=xyz") shouldBe "plain|xyz|plain=xyz"
    }

    test("capture and transform wrappers update range when backtracking into shorter match") {
      val innerCap = 0.orMore('a').capture { it.value }
      val withCap = (!innerCap + -"aa").capture { "${it[innerCap]}|${it.value}" }
      withCap.parseBoth("aaaa") shouldBe "aa|aaaa"
      withCap.parseBoth("aa") shouldBe "|aa"

      val innerTr = 0.orMore('a').transform { "[${it.value}]" }
      val withTr = (innerTr.group("t") + -"aa").capture { "${it["t"]}|${it.value}" }
      withTr.parseBoth("aaaa") shouldBe "[aa]|[aa]aa"
      withTr.parseBoth("aa") shouldBe "[]|[]aa"
    }

    test("capture and transform wrapping CharMatcherGrammar work directly") {
      val charCap = CharMatcherGrammar('a').capture { it.value.uppercase() }
      val seqCap = (!charCap + 'b').capture { "${it[charCap]}|${it.value}" }
      seqCap.parseBoth("ab") shouldBe "A|ab"

      val charTr = CharMatcherGrammar('a').transform { "X" }
      val seqTr = (charTr.group("t") + 'b').capture { "${it["t"]}|${it.value}" }
      seqTr.parseBoth("ab") shouldBe "X|Xb"
    }

    test("rolled-back branches do not leak groups, refs, captures, or transforms") {
      val tag = 1.orMore(CharMatcher.LETTERS).capture { it.value.uppercase() }
      val badBranch = (!tag + '=' + 1.orMore(CharMatcher.LETTERS).transform { "BAD" }.group("bad") + '!')
      val goodBranch = (!tag + ':' + 1.orMore(CharMatcher.NUMBERS).group("num"))
      val grammar = (badBranch / goodBranch).capture {
        "${it.values(tag)}|bad=${it["bad"]}|num=${it["num"]}|val=${it.value}"
      }

      grammar.parseBoth("foo:123") shouldBe "[FOO]|bad=null|num=123|val=foo:123"
    }

    test("child capture with internal transforms preserves transformed text alongside sibling transform") {
      val esc = ('\\' + charMatcher { anyOf("a\"") }.group("c")).transform { it["c"]!! }
      val ch = charMatcher { range('a'..'z') }
      val innerCap = ('"' + 0.orMore(esc / ch).group("v") + '"')
          .capture { it["v"]!! }
      val siblingTr = (-"raw").transform { "NORM" }
      val outer = (innerCap.group("q") + '=' + siblingTr.group("s"))
          .capture { "${it["q", innerCap]}|${it["q"]}|${it["s"]}|${it.value}" }

      outer.parseBoth("\"a\\a\"=raw") shouldBe "aa|\"aa\"|NORM|\"a\\a\"=NORM"
    }

    test("group wrapping capture grammar resolves both typed capture and text") {
      val num = 1.orMore(CharMatcher.NUMBERS).capture { it.value.toInt() }
      val pair = (num.group("left") + ':' + num.group("right"))
          .capture { (it["left", num]!! + it["right", num]!!) to "${it["left"]}-${it["right"]}" }

      pair.parseBoth("12:30") shouldBe (42 to "12-30")
    }

    test("debug grammar preserves inner groups and char matchers across both engines") {
      val dbgGroup = 1.orMore('a').group("xs").debug {}
      val grammar = (dbgGroup + ':' + CharMatcherGrammar('b').debug {}).capture {
        "${it["xs"]}|${it.value}"
      }
      grammar.parseBoth("aaa:b") shouldBe "aaa|aaa:b"
    }

    test("reentrant parse calls inside capture lambda do not corrupt pooled scratch") {
      val inner = (1.orMore(CharMatcher.NUMBERS)).capture { it.value.toInt() }
      val outer = (1.orMore(CharMatcher.LETTERS).group("k") + '=' + 1.orMore(CharMatcher.NUMBERS).group("v"))
          .capture {
            val parsedNum = inner.parse(it["v"]!!)
            it["k"]!! to parsedNum
          }

      outer.parseBoth("count=12345") shouldBe ("count" to 12345)
    }

    test("case sensitive vs case insensitive string matching") {
      val ci = (-"hello").capture { it.value }
      val cs = (-"hello").caseSensitive().capture { it.value }

      ci.parseBoth("HeLLo") shouldBe "HeLLo"
      cs.parseBoth("hello") shouldBe "hello"
      cs.shouldFailBoth("Hello")
    }
  }

  context("RFC grammar parity between compiled and tree engines") {
    test("Rfc7231 Accept and MediaType headers match across both engines") {
      val params = mapOf("Q_VALUE_KEY" to "q")
      val headers = listOf(
          "text/html",
          "text/html;q=0.9",
          "text/html;f=\"d,o\";q=0.8,text/xml;q=0.9",
          "application/xml; abc=\"x\\\"yz\"; q=0.2, application/json; q=0.7"
      )
      for (h in headers) {
        Rfc7231.ACCEPT.parseBoth(h, params)
      }
      Rfc7231.MEDIA_TYPE.parseBoth("text/html;charset=utf-8;q=0.5", params)
    }

    test("Rfc6266 Content-Disposition headers match across both engines") {
      val headers = listOf(
          "inline",
          "attachment; filename=\"an example.html\"",
          "attachment; filename=\"EURO\\\"\n\\\\rates\"",
          "attachment; filename*=UTF-8'en-US'%e2%82%ac%20rates",
          "inline; abc=\";def=xyz\"; test=case"
      )
      for (h in headers) {
        Rfc6266.CONTENT_DISPOSITION.parseBoth(h)
      }
      Rfc6266.CONTENT_DISPOSITION.shouldFailBoth("")
      Rfc6266.CONTENT_DISPOSITION.shouldFailBoth("inline ; abc=\"foo bar")
    }
  }
})
