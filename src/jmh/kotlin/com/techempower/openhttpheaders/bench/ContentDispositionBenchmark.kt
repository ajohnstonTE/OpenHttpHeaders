package com.techempower.openhttpheaders.bench

import com.techempower.openhttpheaders.ContentDispositionHeader
import com.techempower.openhttpheaders.parse.Tokenizer
import com.techempower.openhttpheaders.parse.TokenizerState
import com.techempower.openhttpheaders.wip.Rfc6266
import org.openjdk.jmh.annotations.Benchmark
import org.openjdk.jmh.annotations.Level
import org.openjdk.jmh.annotations.Param
import org.openjdk.jmh.annotations.Scope
import org.openjdk.jmh.annotations.Setup
import org.openjdk.jmh.annotations.State

@State(Scope.Benchmark)
open class ContentDispositionBenchmark {

  @Param("BASIC", "QUOTED_AND_ESCAPED", "RFC5987_EXT")
  lateinit var scenario: String

  private lateinit var header: String

  @Setup(Level.Trial)
  open fun setup() {
    header = when (scenario) {
      "BASIC" -> "attachment; filename=example.html"
      "QUOTED_AND_ESCAPED" ->
        "attachment; filename=\"EURO\\\"\\n\\\\rates\"; abc=\";def=xyz\""
      "RFC5987_EXT" ->
        "attachment; filename=\"EURO rates\"; filename*=UTF-8'en-US'%e2%82%ac%20rates"
      else -> error("Unknown scenario: $scenario")
    }

    val regexResult = ContentDispositionHeader.parse(header)
    val dslResult = Rfc6266.parseContentDispositionHeader(header)
    check(regexResult == dslResult) {
      "Parser mismatch for scenario $scenario:\nregex=$regexResult\ndsl=$dslResult"
    }
  }

  @Benchmark
  open fun regexParse(): ContentDispositionHeader =
      ContentDispositionHeader.parse(header)

  @Benchmark
  open fun dslParse(): ContentDispositionHeader =
      Rfc6266.parseContentDispositionHeader(header)

  @Benchmark
  open fun dslMatchOnly(): Int {
    val tokenizer = Tokenizer(header)
    return Rfc6266.CONTENT_DISPOSITION.match(
        nodeIndex = TokenizerState.NONE,
        previousSiblingIndex = TokenizerState.NONE,
        tokenizer = tokenizer
    )
  }
}
