package com.techempower.openhttpheaders.bench

import com.techempower.openhttpheaders.AcceptHeader
import com.techempower.openhttpheaders.parse.Tokenizer
import com.techempower.openhttpheaders.parse.TokenizerState
import com.techempower.openhttpheaders.wip.Rfc7231
import org.openjdk.jmh.annotations.Benchmark
import org.openjdk.jmh.annotations.Level
import org.openjdk.jmh.annotations.Param
import org.openjdk.jmh.annotations.Scope
import org.openjdk.jmh.annotations.Setup
import org.openjdk.jmh.annotations.State

@State(Scope.Benchmark)
open class AcceptHeaderBenchmark {

  @Param("SIMPLE", "REALISTIC", "QUOTED_AND_ESCAPED")
  lateinit var scenario: String

  private lateinit var header: String

  @Setup(Level.Trial)
  open fun setup() {
    header = when (scenario) {
      "SIMPLE" -> "text/html"
      "REALISTIC" ->
        "text/html, application/xhtml+xml, application/xml;q=0.9, image/avif, image/webp, */*;q=0.8"
      "QUOTED_AND_ESCAPED" ->
        "application/xml; abc=\"def=xyz\"; escaped=\"x\\\"y\\\\z\"; q=0.2, application/json; q=0.7"
      else -> error("Unknown scenario: $scenario")
    }

    val regexResult = AcceptHeader.parse(header)
    val dslResult = Rfc7231.parseAcceptHeader(header)
    check(regexResult == dslResult) {
      "Parser mismatch for scenario $scenario:\nregex=$regexResult\ndsl=$dslResult"
    }
  }

  @Benchmark
  open fun regexParse(): AcceptHeader = AcceptHeader.parse(header)

  @Benchmark
  open fun dslParse(): AcceptHeader = Rfc7231.parseAcceptHeader(header)

  @Benchmark
  open fun dslMatchOnly(): Int {
    val tokenizer = Tokenizer(header)
    return Rfc7231.ACCEPT.match(
        nodeIndex = TokenizerState.NONE,
        previousSiblingIndex = TokenizerState.NONE,
        tokenizer = tokenizer
    )
  }
}
