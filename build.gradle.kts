import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

plugins {
  kotlin("jvm") version "1.9.25"
  id("org.jetbrains.dokka") version "1.9.20"
  `maven-publish`
  signing
  id("com.adarshr.test-logger") version "3.2.0"
  id("me.champeau.jmh") version "0.7.2"
}

repositories {
  mavenCentral()
}

val kotestVersion = "5.5.1"

dependencies {
  testImplementation(kotlin("test"))
  testImplementation("io.kotest:kotest-runner-junit5:$kotestVersion")
  testImplementation("io.kotest:kotest-assertions-core-jvm:$kotestVersion")
  testImplementation("io.kotest:kotest-framework-datatest:$kotestVersion")
}

tasks.withType<KotlinCompile> {
  kotlinOptions.jvmTarget = JavaVersion.VERSION_1_8.toString()
}

tasks.withType<Test>().configureEach {
  useJUnitPlatform()
}

kotlin {
  target.compilations.getByName("jmh")
      .associateWith(target.compilations.getByName("main"))
}

jmh {
  jmhVersion.set("1.37")
  benchmarkMode.set(listOf("avgt"))
  timeUnit.set("us")
  warmupIterations.set((findProperty("jmhWarmupIterations") as String?)?.toInt() ?: 3)
  iterations.set((findProperty("jmhIterations") as String?)?.toInt() ?: 5)
  warmup.set((findProperty("jmhWarmup") as String?) ?: "500ms")
  timeOnIteration.set((findProperty("jmhTime") as String?) ?: "500ms")
  fork.set((findProperty("jmhForks") as String?)?.toInt() ?: 2)
  profilers.set(listOf("gc"))
  resultFormat.set("JSON")
  resultsFile.set(project.file("${project.buildDir}/results/jmh/results.json"))
  includeTests.set(false)
  duplicateClassesStrategy.set(DuplicatesStrategy.WARN)
  val includesProp = findProperty("jmhIncludes") as String?
  if (!includesProp.isNullOrBlank()) {
    includes.set(includesProp.split(",").map { it.trim() })
  }
}

java {
  withJavadocJar()
  withSourcesJar()
}

group = "com.techempower"
version = "0.2-SNAPSHOT"

publishing {
  publications {
    create<MavenPublication>("maven") {
      pom {
        name.set(rootProject.name)
        description.set("This library provides first-party support to Kotlin and Java for HTTP header parsing and creation.")
        url.set("https://github.com/TechEmpower/OpenHttpHeaders")
        licenses {
          license {
            name.set("Revised BSD License, 3-clause")
            url.set("https://opensource.org/licenses/BSD-3-Clause")
            distribution.set("repo")
          }
        }
        developers {
          developer {
            id.set("ajohnstonte")
            name.set("Albert Johnston")
            email.set("ajohnston@techempower.com")
            organization {
              name.set("Techempower")
              url.set("https://www.techempower.com")
            }
            roles.add("Senior Developer")
            timezone.set("America/Los_Angeles")
          }
        }
        scm {
          connection.set("scm:git:https://github.com/TechEmpower/OpenHttpHeaders.git")
          developerConnection.set("scm:git:git@github.com:TechEmpower/OpenHttpHeaders.git")
          url.set("https://github.com/TechEmpower/OpenHttpHeaders.git")
        }
      }
      from(components["java"])
    }
  }

  repositories {
    maven {
      val releasesRepoUrl =
          uri("https://oss.sonatype.org/service/local/staging/deploy/maven2/")
      val snapshotsRepoUrl =
          uri("https://oss.sonatype.org/content/repositories/snapshots")
      url = if (version.toString()
              .endsWith("SNAPSHOT")
      ) snapshotsRepoUrl else releasesRepoUrl

      name = project.name
      credentials(PasswordCredentials::class)
    }
  }
}

signing {
  // TODO: useGpgCmd() is necessary because it isn't happy with my
  //  pubring.kbx file, and I can't seem to figure out how to produce a
  //  secring.gpg file that it's happy with (in GPG 2.1 they moved away from
  //  that file, which the docs cover but it didn't work for me:
  //  https://docs.gradle.org/current/userguide/signing_plugin.html#sec:signatory_credentials)
  useGpgCmd()
  sign(publishing.publications)
}

fun runGitCommand(vararg args: String): String? {
  return try {
    val process = ProcessBuilder("git", *args)
        .directory(rootProject.projectDir)
        .redirectErrorStream(true)
        .start()
    val output = process.inputStream.bufferedReader().readText().trim()
    if (process.waitFor() == 0) output else null
  } catch (_: Exception) {
    null
  }
}

fun toFiniteDouble(value: Any?): Double? {
  val d = when (value) {
    is Number -> value.toDouble()
    is String -> value.toDoubleOrNull()
    else -> null
  }
  return if (d != null && d.isFinite()) d else null
}

@Suppress("UNCHECKED_CAST")
fun parseJmhResultsFile(jmhResultsFile: File): Pair<List<Map<String, Any?>>, Map<String, Map<String, Any?>>> {
  if (!jmhResultsFile.exists()) {
    throw GradleException(
        "No JMH results found at ${jmhResultsFile.path}. Run .\\gradlew.bat jmh first."
    )
  }
  val rawEntries = JsonSlurper().parse(jmhResultsFile) as List<Map<String, Any?>>
  if (rawEntries.isEmpty()) {
    throw GradleException("JMH results file ${jmhResultsFile.path} contains no benchmark entries.")
  }
  val benchmarksMap = linkedMapOf<String, Map<String, Any?>>()
  for (entry in rawEntries) {
    val fullName = entry["benchmark"] as String
    val parts = fullName.split('.')
    val shortName = if (parts.size >= 2) "${parts[parts.size - 2]}.${parts.last()}" else fullName

    val params = (entry["params"] as? Map<String, Any?>).orEmpty()
    val paramSuffix = if (params.isEmpty()) {
      ""
    } else {
      params.entries
          .sortedBy { it.key }
          .joinToString(prefix = "[", postfix = "]", separator = ",") { "${it.key}=${it.value}" }
    }
    val key = "$shortName$paramSuffix"

    val primary = entry["primaryMetric"] as Map<String, Any?>
    val secondary = (entry["secondaryMetrics"] as? Map<String, Any?>).orEmpty()
    val allocMetric = secondary["gc.alloc.rate.norm"] as? Map<String, Any?>

    val metricRecord = linkedMapOf<String, Any?>(
        "score" to toFiniteDouble(primary["score"]),
        "scoreError" to toFiniteDouble(primary["scoreError"]),
        "unit" to primary["scoreUnit"],
    )
    if (allocMetric != null) {
      metricRecord["allocBytes"] = toFiniteDouble(allocMetric["score"])
      metricRecord["allocError"] = toFiniteDouble(allocMetric["scoreError"])
    }
    benchmarksMap[key] = metricRecord
  }
  return rawEntries to benchmarksMap
}

@Suppress("UNCHECKED_CAST")
fun loadHistoryRuns(historyFile: File): List<Map<String, Any?>> {
  if (!historyFile.exists()) return emptyList()
  return historyFile.readLines()
      .map { it.trim() }
      .filter { it.isNotEmpty() }
      .mapNotNull { line -> JsonSlurper().parseText(line) as? Map<String, Any?> }
}

fun findHistoryRun(runs: List<Map<String, Any?>>, selector: String): Map<String, Any?> {
  val runNum = selector.toIntOrNull()
  val match = if (runNum != null) {
    runs.find { (it["run"] as? Number)?.toInt() == runNum }
  } else {
    runs.findLast { (it["name"] as? String).equals(selector, ignoreCase = true) }
  }
  if (match == null) {
    val available = runs.joinToString(", ") { "#${it["run"]} \"${it["name"]}\"" }
    throw GradleException("No recorded benchmark run matching \"$selector\". Available: $available")
  }
  return match
}

tasks.register("recordBenchmark") {
  group = "benchmarking"
  description = "Appends the latest JMH results.json as a named run to benchmarks/history.jsonl (-Pname=\"...\" required)"

  doLast {
    val cliProps = gradle.startParameter.projectProperties
    val runName = cliProps["name"]?.trim()
    if (runName.isNullOrEmpty()) {
      throw GradleException(
          "Missing required property -Pname=\"...\". " +
              "Example: .\\gradlew.bat recordBenchmark -Pname=\"baseline\""
      )
    }
    val runNotes = cliProps["notes"]?.trim()?.takeIf { it.isNotEmpty() }

    val jmhResultsFile = project.file("${project.buildDir}/results/jmh/results.json")
    val (rawEntries, benchmarksMap) = parseJmhResultsFile(jmhResultsFile)

    val benchmarksDir = rootProject.file("benchmarks")
    benchmarksDir.mkdirs()
    val historyFile = File(benchmarksDir, "history.jsonl")

    val existingRuns = loadHistoryRuns(historyFile)
        .mapNotNull { (it["run"] as? Number)?.toInt() }
    val nextRun = (existingRuns.maxOrNull() ?: 0) + 1

    val first = rawEntries.first()
    val gitCommit = runGitCommand("rev-parse", "--short", "HEAD")
    val gitBranch = runGitCommand("rev-parse", "--abbrev-ref", "HEAD")
    val gitStatus = runGitCommand("status", "--porcelain")
    val gitDirty = gitStatus != null && gitStatus.isNotEmpty()

    val record = linkedMapOf<String, Any?>(
        "run" to nextRun,
        "name" to runName,
        "timestamp" to OffsetDateTime.now().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
        "gitCommit" to gitCommit,
        "gitBranch" to gitBranch,
        "gitDirty" to gitDirty,
        "jdkVersion" to first["jdkVersion"],
        "jmhVersion" to first["jmhVersion"],
        "forks" to first["forks"],
        "warmupIterations" to first["warmupIterations"],
        "measurementIterations" to first["measurementIterations"],
        "benchmarks" to benchmarksMap,
    )
    if (runNotes != null) {
      record["notes"] = runNotes
    }

    historyFile.appendText(JsonOutput.toJson(record) + "\n")
    println("Recorded run #$nextRun (\"$runName\") with ${benchmarksMap.size} benchmarks -> ${historyFile.relativeTo(rootProject.projectDir)}")
  }
}

tasks.register("compareBenchmark") {
  group = "benchmarking"
  description = "Compares latest results.json (or -Prun=<num|name>) against a recorded run in benchmarks/history.jsonl (-Pagainst=<num|name>, defaults to latest)"

  doLast {
    val cliProps = gradle.startParameter.projectProperties
    val historyFile = rootProject.file("benchmarks/history.jsonl")
    val runs = loadHistoryRuns(historyFile)
    if (runs.isEmpty()) {
      throw GradleException("No recorded runs found in ${historyFile.path}. Run recordBenchmark first.")
    }

    val againstProp = cliProps["against"]?.trim()?.takeIf { it.isNotEmpty() }
    val runProp = cliProps["run"]?.trim()?.takeIf { it.isNotEmpty() }

    val baseRun = if (againstProp != null) {
      findHistoryRun(runs, againstProp)
    } else {
      runs.last()
    }
    @Suppress("UNCHECKED_CAST")
    val baseBenchmarks = (baseRun["benchmarks"] as? Map<String, Map<String, Any?>>).orEmpty()
    val baseLabel = "#${baseRun["run"]} \"${baseRun["name"]}\""

    val (currentLabel, currentBenchmarks) = if (runProp != null) {
      val curRun = findHistoryRun(runs, runProp)
      @Suppress("UNCHECKED_CAST")
      val map = (curRun["benchmarks"] as? Map<String, Map<String, Any?>>).orEmpty()
      "#${curRun["run"]} \"${curRun["name"]}\"" to map
    } else {
      val jmhResultsFile = project.file("${project.buildDir}/results/jmh/results.json")
      val (_, map) = parseJmhResultsFile(jmhResultsFile)
      "results.json" to map
    }

    val nameWidth = (currentBenchmarks.keys.maxOfOrNull { it.length } ?: 20).coerceAtLeast(20)
    println("Comparing $currentLabel against $baseLabel")
    println("-".repeat(nameWidth + 56))
    for ((key, curMetric) in currentBenchmarks) {
      val baseMetric = baseBenchmarks[key]
      val curScore = toFiniteDouble(curMetric["score"])
      val curAlloc = toFiniteDouble(curMetric["allocBytes"])
      val unit = (curMetric["unit"] as? String) ?: "us/op"
      if (baseMetric == null || curScore == null) {
        val scoreStr = curScore?.let { String.format("%.3f", it) } ?: "n/a"
        val allocStr = curAlloc?.let { String.format("%.0f B", it) } ?: "n/a"
        println(String.format("%-${nameWidth}s  %7s %-5s (new)   | %s", key, scoreStr, unit.removeSuffix("/op"), allocStr))
        continue
      }
      val baseScore = toFiniteDouble(baseMetric["score"])
      val baseAlloc = toFiniteDouble(baseMetric["allocBytes"])
      val speedup = if (baseScore != null && curScore > 0.0) {
        String.format("%5.2fx", baseScore / curScore)
      } else {
        "  n/a"
      }
      val allocPart = if (baseAlloc != null && curAlloc != null) {
        String.format("%6.0f -> %6.0f B", baseAlloc, curAlloc)
      } else {
        "n/a"
      }
      println(
          String.format(
              "%-${nameWidth}s  %7.3f -> %7.3f %-2s (%s) | %s",
              key,
              baseScore ?: 0.0,
              curScore,
              unit.removeSuffix("/op"),
              speedup,
              allocPart
          )
      )
    }
  }
}

tasks.register<JavaExec>("serveBenchmarks") {
  group = "benchmarking"
  description = "Serves the benchmarks/ dashboard locally (default port 8765, override with -Pport=8080)"
  dependsOn("jmhClasses")
  classpath = sourceSets["jmh"].runtimeClasspath
  mainClass.set("com.techempower.openhttpheaders.bench.BenchmarkServerKt")
  standardInput = System.`in`
  val port = gradle.startParameter.projectProperties["port"] ?: "8765"
  args = listOf(rootProject.file("benchmarks").absolutePath, port)
}
