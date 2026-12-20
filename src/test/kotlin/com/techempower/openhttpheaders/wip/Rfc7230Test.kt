package com.techempower.openhttpheaders.wip

import com.techempower.openhttpheaders.ProcessingException
import com.techempower.openhttpheaders.parse.CaptureGrammar
import com.techempower.openhttpheaders.parse.ParsingGrammar
import com.techempower.openhttpheaders.parse.Tokenizer
import com.techempower.openhttpheaders.parse.TokenizerState
import com.techempower.openhttpheaders.parse.div
import com.techempower.openhttpheaders.parse.orMore
import com.techempower.openhttpheaders.parse.plus
import com.techempower.openhttpheaders.parse.unaryMinus
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.datatest.withData
import io.kotest.matchers.shouldBe

class Rfc7230Test : FunSpec({
  fun <T> ParsingGrammar<T>.parseBoth(input: String): T {
    val compiledResult = this.parse(input)
    val treeResult = (this as CaptureGrammar<*, T>).parseTree(input)
    treeResult shouldBe compiledResult
    return compiledResult
  }

  fun <T> ParsingGrammar<T>.shouldFailBoth(input: String) {
    shouldThrow<ProcessingException> { this.parse(input) }
    shouldThrow<ProcessingException> {
      (this as CaptureGrammar<*, T>).parseTree(input)
    }
  }

  context("1#") {
    test("should require that ignorable elements are not considered by xOrMore grammars") {
      val binary = 1.orMore('0' / '1')
      val grammar = Rfc7230.`1#`(binary)
      Tokenizer("01").also { tokenizer ->
        grammar.match(
            nodeIndex = TokenizerState.NONE,
            previousSiblingIndex = TokenizerState.NONE,
            tokenizer = tokenizer
        ) shouldBe 0
        tokenizer.hasNext() shouldBe false
      }
      // Note that per the RFC grammar, OWS must be followed by a comma or
      // element, but the examples provided suggest that OWS can be followed by
      // the end of the match value. For that reason, the spec here will assume
      // that OWS can be followed by the end of the match value, even if the
      // RFC grammar/notation indicates otherwise.
      Tokenizer("01    ").also { tokenizer ->
        grammar.match(
            nodeIndex = TokenizerState.NONE,
            previousSiblingIndex = TokenizerState.NONE,
            tokenizer = tokenizer
        ) shouldBe 0
        tokenizer.hasNext() shouldBe false
      }
      Tokenizer("    01").also { tokenizer ->
        grammar.match(
            nodeIndex = TokenizerState.NONE,
            previousSiblingIndex = TokenizerState.NONE,
            tokenizer = tokenizer
        ) shouldBe 0
        tokenizer.hasNext() shouldBe false
      }
      Tokenizer(",").also { tokenizer ->
        grammar.match(
            nodeIndex = TokenizerState.NONE,
            previousSiblingIndex = TokenizerState.NONE,
            tokenizer = tokenizer
        ) shouldBe TokenizerState.NONE
      }
      Tokenizer(",    ").also { tokenizer ->
        grammar.match(
            nodeIndex = TokenizerState.NONE,
            previousSiblingIndex = TokenizerState.NONE,
            tokenizer = tokenizer
        ) shouldBe TokenizerState.NONE
      }
      Tokenizer("    ,    ").also { tokenizer ->
        grammar.match(
            nodeIndex = TokenizerState.NONE,
            previousSiblingIndex = TokenizerState.NONE,
            tokenizer = tokenizer
        ) shouldBe TokenizerState.NONE
      }
      Tokenizer("    ,").also { tokenizer ->
        grammar.match(
            nodeIndex = TokenizerState.NONE,
            previousSiblingIndex = TokenizerState.NONE,
            tokenizer = tokenizer
        ) shouldBe TokenizerState.NONE
      }
      Tokenizer("").also { tokenizer ->
        grammar.match(
            nodeIndex = TokenizerState.NONE,
            previousSiblingIndex = TokenizerState.NONE,
            tokenizer = tokenizer
        ) shouldBe TokenizerState.NONE
      }
      Tokenizer("     ").also { tokenizer ->
        grammar.match(
            nodeIndex = TokenizerState.NONE,
            previousSiblingIndex = TokenizerState.NONE,
            tokenizer = tokenizer
        ) shouldBe TokenizerState.NONE
      }
      Tokenizer(",1").also { tokenizer ->
        grammar.match(
            nodeIndex = TokenizerState.NONE,
            previousSiblingIndex = TokenizerState.NONE,
            tokenizer = tokenizer
        ) shouldBe 0
        tokenizer.hasNext() shouldBe false
      }
      Tokenizer(",    1").also { tokenizer ->
        grammar.match(
            nodeIndex = TokenizerState.NONE,
            previousSiblingIndex = TokenizerState.NONE,
            tokenizer = tokenizer
        ) shouldBe 0
        tokenizer.hasNext() shouldBe false
      }
      Tokenizer("    ,1").also { tokenizer ->
        grammar.match(
            nodeIndex = TokenizerState.NONE,
            previousSiblingIndex = TokenizerState.NONE,
            tokenizer = tokenizer
        ) shouldBe 0
        tokenizer.hasNext() shouldBe false
      }
      Tokenizer(",1     ").also { tokenizer ->
        grammar.match(
            nodeIndex = TokenizerState.NONE,
            previousSiblingIndex = TokenizerState.NONE,
            tokenizer = tokenizer
        ) shouldBe 0
        tokenizer.hasNext() shouldBe false
      }
      Tokenizer(",      1     ").also { tokenizer ->
        grammar.match(
            nodeIndex = TokenizerState.NONE,
            previousSiblingIndex = TokenizerState.NONE,
            tokenizer = tokenizer
        ) shouldBe 0
        tokenizer.hasNext() shouldBe false
      }
      Tokenizer("     ,      1     ").also { tokenizer ->
        grammar.match(
            nodeIndex = TokenizerState.NONE,
            previousSiblingIndex = TokenizerState.NONE,
            tokenizer = tokenizer
        ) shouldBe 0
        tokenizer.hasNext() shouldBe false
      }
    }

    val item = 1.orMore(Rfc7230.ALPHA)
    val listGrammar = Rfc7230.`1#`(!item).capture { it.values(item) }

    context("should capture non-empty elements and ignore empty ones across both engines") {
      data class TestCase(val input: String, val expected: List<String>)
      withData(
          nameFn = { "\"${it.input}\" -> ${it.expected}" },
          listOf(
              // Examples from RFC 7230 Section 7
              TestCase("foo,bar", listOf("foo", "bar")),
              TestCase("foo ,bar,", listOf("foo", "bar")),
              TestCase("foo , ,bar,charlie   ", listOf("foo", "bar", "charlie")),
              // Leading, middle, and trailing empty elements with tabs/spaces
              TestCase(",foo", listOf("foo")),
              TestCase(" , , foo , , bar , ", listOf("foo", "bar")),
              TestCase("\t,\tfoo\t,\t,\tbar\t,\t", listOf("foo", "bar")),
              TestCase("   foo   ", listOf("foo"))
          )
      ) {
        listGrammar.parseBoth(it.input) shouldBe it.expected
      }
    }

    context("should reject empty, comma-only, or malformed lists across both engines") {
      withData(
          nameFn = { "\"$it\"" },
          listOf(
              "",
              "   ",
              ",",
              ",   ,",
              " , , , ",
              "foo bar",
              "foo, , 123",
              ", , , , , , , , , , 123"
          )
      ) {
        listGrammar.shouldFailBoth(it)
      }
    }

    test("should backtrack cleanly when followed by another grammar") {
      val word = 1.orMore('a')
      val grammar = (Rfc7230.`1#`(!word) + -"a;").capture { it.values(word) }
      grammar.parseBoth("aa,aaa;") shouldBe listOf("aa", "aa")
      grammar.parseBoth(" , aaa;") shouldBe listOf("aa")
      grammar.shouldFailBoth(" , a;")
    }
  }

  context("#") {
    val item = 1.orMore(Rfc7230.ALPHA)
    val listGrammar = Rfc7230.`#`(!item).capture { it.values(item) }

    context("should accept empty, comma-only, and populated legacy lists across both engines") {
      data class TestCase(val input: String, val expected: List<String>)
      withData(
          nameFn = { "\"${it.input}\" -> ${it.expected}" },
          listOf(
              // Examples from RFC 7230 Section 7
              TestCase("", emptyList()),
              TestCase(",", emptyList()),
              TestCase(",   ,", emptyList()),
              TestCase("foo,bar", listOf("foo", "bar")),
              TestCase("foo ,bar,", listOf("foo", "bar")),
              TestCase("foo , ,bar,charlie   ", listOf("foo", "bar", "charlie")),
              // Whitespace-only and leading/trailing empty elements
              TestCase("   \t  ", emptyList()),
              TestCase("  ,  ,  ", emptyList()),
              TestCase(",foo", listOf("foo")),
              TestCase(" , , foo , , bar , ", listOf("foo", "bar")),
              TestCase("   foo   ", listOf("foo"))
          )
      ) {
        listGrammar.parseBoth(it.input) shouldBe it.expected
      }
    }

    context("should reject malformed lists across both engines") {
      withData(
          nameFn = { "\"$it\"" },
          listOf(
              "123",
              "foo bar",
              "foo, , 123",
              ", , , , , , , , , , 123"
          )
      ) {
        listGrammar.shouldFailBoth(it)
      }
    }

    test("should backtrack cleanly when followed by another grammar") {
      val word = 1.orMore('a')
      val grammar = (Rfc7230.`#`(!word) + -"a;").capture { it.values(word) }
      grammar.parseBoth("a;") shouldBe emptyList()
      grammar.parseBoth("aa,aaa;") shouldBe listOf("aa", "aa")
      grammar.parseBoth(", a;") shouldBe emptyList()
    }
  }
})
