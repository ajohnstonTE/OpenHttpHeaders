package com.techempower.openhttpheaders.bench

import com.techempower.openhttpheaders.MediaTypeParser
import com.techempower.openhttpheaders.parse.Tokenizer
import com.techempower.openhttpheaders.parse.TokenizerState
import com.techempower.openhttpheaders.parse.div
import com.techempower.openhttpheaders.parse.orMore
import com.techempower.openhttpheaders.parse.plus
import com.techempower.openhttpheaders.parse.unaryMinus
import com.techempower.openhttpheaders.wip.Rfc7230
import org.openjdk.jmh.annotations.Benchmark
import org.openjdk.jmh.annotations.Level
import org.openjdk.jmh.annotations.Scope
import org.openjdk.jmh.annotations.Setup
import org.openjdk.jmh.annotations.State

@State(Scope.Benchmark)
open class ParserEngineMicroBenchmark {

  private val tokenInput = "a".repeat(16) + "0123456789" + "ABCDEFGHIJKLMNOPQRSTUVWXYZ-._~+!" + "z".repeat(6)
  private val quotedNoEscapesInput = "\"abcdefghijklmnopqrstuvwxyz0123456789\""
  private val quotedWithEscapesInput = "\"abc\\\"def\\\\ghi\\\"jkl\\\\mno\\\"pqr\""
  private val backtrackRepetitionInput = "a".repeat(32)
  private val backtrackChoiceInput = "a".repeat(32) + "c"

  private val quotedStringGrammar = Rfc7230.QUOTED_STRING.capture { it.value }
  private val backtrackRepetitionGrammar =
      (0.orMore('a') + -"aaaa").capture { it.value }
  private val backtrackChoiceGrammar =
      ((1.orMore('a') + 'b') / (1.orMore('a') + 'c')).capture { it.value }

  @Setup(Level.Trial)
  open fun setup() {
    check(MediaTypeParser.FULL_TOKEN_REGEX.matches(tokenInput))
    val tokenTokenizer = Tokenizer(tokenInput)
    val tokenMatch = Rfc7230.TOKEN.match(
        nodeIndex = TokenizerState.NONE,
        previousSiblingIndex = TokenizerState.NONE,
        tokenizer = tokenTokenizer
    )
    check(tokenMatch != TokenizerState.NONE && !tokenTokenizer.hasNext())

    check(quotedStringGrammar.parse(quotedNoEscapesInput) == "abcdefghijklmnopqrstuvwxyz0123456789")
    check(quotedStringGrammar.parse(quotedWithEscapesInput) == "abc\"def\\ghi\"jkl\\mno\"pqr")
    check(backtrackRepetitionGrammar.parse(backtrackRepetitionInput) == backtrackRepetitionInput)
    check(backtrackChoiceGrammar.parse(backtrackChoiceInput) == backtrackChoiceInput)
  }

  @Benchmark
  open fun longTokenRegex(): Boolean =
      MediaTypeParser.FULL_TOKEN_REGEX.matches(tokenInput)

  @Benchmark
  open fun longTokenDslMatch(): Int {
    val tokenizer = Tokenizer(tokenInput)
    return Rfc7230.TOKEN.match(
        nodeIndex = TokenizerState.NONE,
        previousSiblingIndex = TokenizerState.NONE,
        tokenizer = tokenizer
    )
  }

  @Benchmark
  open fun quotedStringNoEscapesParse(): String =
      quotedStringGrammar.parse(quotedNoEscapesInput)

  @Benchmark
  open fun quotedStringWithEscapesParse(): String =
      quotedStringGrammar.parse(quotedWithEscapesInput)

  @Benchmark
  open fun backtrackRepetitionParse(): String =
      backtrackRepetitionGrammar.parse(backtrackRepetitionInput)

  @Benchmark
  open fun backtrackChoiceParse(): String =
      backtrackChoiceGrammar.parse(backtrackChoiceInput)
}
