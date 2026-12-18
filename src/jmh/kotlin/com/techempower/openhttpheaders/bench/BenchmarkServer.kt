package com.techempower.openhttpheaders.bench

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch

fun main(args: Array<String>) {
  val dirPath = args.getOrNull(0) ?: "benchmarks"
  val port = args.getOrNull(1)?.toIntOrNull() ?: 8765
  val benchmarksDir = File(dirPath).canonicalFile
  require(benchmarksDir.isDirectory) {
    "Benchmarks directory not found at ${benchmarksDir.path}"
  }

  val mimeTypes = mapOf(
      "html" to "text/html; charset=utf-8",
      "js" to "application/javascript; charset=utf-8",
      "css" to "text/css; charset=utf-8",
      "jsonl" to "application/x-ndjson; charset=utf-8",
      "json" to "application/json; charset=utf-8",
      "svg" to "image/svg+xml",
      "png" to "image/png",
      "ico" to "image/x-icon",
  )

  val server = HttpServer.create(InetSocketAddress("127.0.0.1", port), 0)
  server.createContext("/") { exchange ->
    try {
      if (exchange.requestMethod != "GET" && exchange.requestMethod != "HEAD") {
        exchange.sendResponseHeaders(405, -1)
        return@createContext
      }
      val rawPath = exchange.requestURI.path.removePrefix("/")
      val relativePath = if (rawPath.isEmpty()) "index.html" else rawPath
      val targetFile = File(benchmarksDir, relativePath).canonicalFile

      if (!targetFile.path.startsWith(benchmarksDir.path) || !targetFile.isFile) {
        val notFound = "404 Not Found: $relativePath".toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "text/plain; charset=utf-8")
        exchange.sendResponseHeaders(404, notFound.size.toLong())
        if (exchange.requestMethod == "GET") {
          exchange.responseBody.use { it.write(notFound) }
        }
        return@createContext
      }

      val bytes = targetFile.readBytes()
      val contentType = mimeTypes[targetFile.extension.lowercase()] ?: "application/octet-stream"
      exchange.responseHeaders.add("Content-Type", contentType)
      exchange.responseHeaders.add("Cache-Control", "no-store")
      if (exchange.requestMethod == "HEAD") {
        exchange.sendResponseHeaders(200, -1)
      } else {
        exchange.sendResponseHeaders(200, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
      }
    } finally {
      exchange.close()
    }
  }

  val stopLatch = CountDownLatch(1)
  Runtime.getRuntime().addShutdownHook(Thread {
    server.stop(0)
    stopLatch.countDown()
  })

  // Also allow stopping cleanly with Enter (avoids PowerShell's "Terminate batch job (Y/N)?")
  Thread {
    try {
      if (System.`in`.read() != -1) {
        server.stop(0)
        stopLatch.countDown()
      }
    } catch (_: Exception) {
      // ignore
    }
  }.apply {
    isDaemon = true
    start()
  }

  server.start()
  println("Serving benchmarks dashboard at http://localhost:$port/")
  println("Press Enter or Ctrl+C to stop.")
  stopLatch.await()
  println("Stopped.")
}
