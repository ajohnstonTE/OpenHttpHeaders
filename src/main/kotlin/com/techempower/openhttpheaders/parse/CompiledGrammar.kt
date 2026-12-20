package com.techempower.openhttpheaders.parse

import com.techempower.openhttpheaders.ProcessingException

/**
 * Compiles a [CaptureGrammar] AST into a flat bytecode program with specialized
 * ASCII bitmask / single-char loops and a capture-only event log.
 *
 * Non-observable combinators (`AndThenGrammar`, `OrGrammar`, `XOrMoreGrammar`,
 * `RangeGrammar`, `OrCountGrammar`, `StringGrammar`, `CharMatcherGrammar`) emit
 * no parse-tree nodes at all; only `CaptureGrammar`, `TransformGrammar`,
 * `RefGrammar`, and `GroupGrammar` write lightweight 2-int span events into a
 * pooled buffer that is materialized linearly once the full match succeeds.
 */
internal class CompiledGrammar<T> private constructor(
    private val code: IntArray,
    private val asciiLows: LongArray,
    private val asciiHighs: LongArray,
    private val charMatchers: Array<CharMatcher>,
    private val strings: Array<String>,
    private val allowedCountTables: Array<BooleanArray>,
    private val captures: Array<CaptureGrammar<*, *>>,
    private val transforms: Array<TransformGrammar>,
    private val groupNames: Array<String>,
    private val refGrammarIds: IntArray,
    private val debugFns: Array<() -> Unit>
) {

  fun parse(input: String, parseParameters: Map<String, Any>): T {
    val slot = scratchPool.get()
    val scratch = if (!slot.inUse) {
      slot.inUse = true
      slot.scratch
    } else {
      VmScratch()
    }
    try {
      val eventTop = executeMatch(input, scratch)
      if (eventTop < 0) {
        val failedAt = -eventTop - 1
        throw ProcessingException(
            "Could not fully parse \"$input\", parsed up to position $failedAt."
        )
      }
      @Suppress("UNCHECKED_CAST")
      return evaluateEvents(input, parseParameters, scratch, eventTop) as T
    } finally {
      if (scratch === slot.scratch) {
        scratch.clearScopeRefs()
        slot.inUse = false
      }
    }
  }

  /**
   * Executes the compiled bytecode against [input].
   * Returns the final `eventTop` (>= 0) on full match, or `-(maxPos + 1)` (< 0) on failure.
   */
  private fun executeMatch(input: String, scratch: VmScratch): Int {
    val code = this.code
    val asciiLows = this.asciiLows
    val asciiHighs = this.asciiHighs
    val charMatchers = this.charMatchers
    val strings = this.strings
    val allowedTables = this.allowedCountTables
    val debugFns = this.debugFns
    val len = input.length

    var stack = scratch.stack
    var events = scratch.events
    var loopPos = scratch.loopPos

    var pc = 0
    var pos = 0
    var sp = 0
    var eventTop = 0
    var loopPosTop = 0
    var maxPos = 0

    while (true) {
      var failed = false
      when (code[pc]) {
        OP_SUCCESS -> {
          scratch.stack = stack
          scratch.events = events
          scratch.loopPos = loopPos
          return eventTop
        }

        OP_END_OF_INPUT -> {
          if (pos == len) {
            pc += 1
          } else {
            failed = true
          }
        }

        OP_CHAR_SINGLE -> {
          if (pos < len && input[pos].code == code[pc + 1]) {
            pos += 1
            pc += 2
          } else {
            failed = true
          }
        }

        OP_ASCII_CHAR -> {
          if (pos < len) {
            val c = input[pos].code
            val idx = code[pc + 1]
            val matched = if (c < 64) {
              (asciiLows[idx] and (1L shl c)) != 0L
            } else if (c < 128) {
              (asciiHighs[idx] and (1L shl (c - 64))) != 0L
            } else {
              false
            }
            if (matched) {
              pos += 1
              pc += 2
            } else {
              failed = true
            }
          } else {
            failed = true
          }
        }

        OP_CHAR -> {
          if (pos < len && charMatchers[code[pc + 1]].matches(input[pos])) {
            pos += 1
            pc += 2
          } else {
            failed = true
          }
        }

        OP_STRING_CI -> {
          val str = strings[code[pc + 1]]
          val strLen = str.length
          if (pos + strLen <= len && input.regionMatches(pos, str, 0, strLen, ignoreCase = true)) {
            pos += strLen
            pc += 2
          } else {
            failed = true
          }
        }

        OP_STRING_CS -> {
          val str = strings[code[pc + 1]]
          val strLen = str.length
          if (pos + strLen <= len && input.regionMatches(pos, str, 0, strLen, ignoreCase = false)) {
            pos += strLen
            pc += 2
          } else {
            failed = true
          }
        }

        OP_CHAR_SINGLE_REPEAT -> {
          val targetCode = code[pc + 1]
          val min = code[pc + 2]
          val max = code[pc + 3]
          val start = pos
          val limit = if (max == Int.MAX_VALUE) len else {
            val end = start + max
            if (end < 0 || end > len) len else end
          }
          var p = start
          while (p < limit && input[p].code == targetCode) {
            p += 1
          }
          val count = p - start
          if (count < min) {
            if (p > maxPos) maxPos = p
            failed = true
          } else {
            pos = p
            val nextPc = pc + 4
            if (count > min) {
              if (sp + FRAME_SIZE > stack.size) {
                stack = stack.copyOf(stack.size * 2)
              }
              stack[sp] = FRAME_CHAR_REPEAT_TAG or nextPc
              stack[sp + 1] = p - 1
              stack[sp + 2] = eventTop
              stack[sp + 3] = start + min
              sp += FRAME_SIZE
            }
            pc = nextPc
          }
        }

        OP_ASCII_REPEAT -> {
          val idx = code[pc + 1]
          val min = code[pc + 2]
          val max = code[pc + 3]
          val low = asciiLows[idx]
          val high = asciiHighs[idx]
          val start = pos
          val limit = if (max == Int.MAX_VALUE) len else {
            val end = start + max
            if (end < 0 || end > len) len else end
          }
          var p = start
          while (p < limit) {
            val c = input[p].code
            if (c < 64) {
              if ((low and (1L shl c)) == 0L) break
            } else if (c < 128) {
              if ((high and (1L shl (c - 64))) == 0L) break
            } else {
              break
            }
            p += 1
          }
          val count = p - start
          if (count < min) {
            if (p > maxPos) maxPos = p
            failed = true
          } else {
            pos = p
            val nextPc = pc + 4
            if (count > min) {
              if (sp + FRAME_SIZE > stack.size) {
                stack = stack.copyOf(stack.size * 2)
              }
              stack[sp] = FRAME_CHAR_REPEAT_TAG or nextPc
              stack[sp + 1] = p - 1
              stack[sp + 2] = eventTop
              stack[sp + 3] = start + min
              sp += FRAME_SIZE
            }
            pc = nextPc
          }
        }

        OP_CHAR_REPEAT -> {
          val matcher = charMatchers[code[pc + 1]]
          val min = code[pc + 2]
          val max = code[pc + 3]
          val start = pos
          val limit = if (max == Int.MAX_VALUE) len else {
            val end = start + max
            if (end < 0 || end > len) len else end
          }
          var p = start
          while (p < limit && matcher.matches(input[p])) {
            p += 1
          }
          val count = p - start
          if (count < min) {
            if (p > maxPos) maxPos = p
            failed = true
          } else {
            pos = p
            val nextPc = pc + 4
            if (count > min) {
              if (sp + FRAME_SIZE > stack.size) {
                stack = stack.copyOf(stack.size * 2)
              }
              stack[sp] = FRAME_CHAR_REPEAT_TAG or nextPc
              stack[sp + 1] = p - 1
              stack[sp + 2] = eventTop
              stack[sp + 3] = start + min
              sp += FRAME_SIZE
            }
            pc = nextPc
          }
        }

        OP_CHAR_OR_COUNT -> {
          val matcher = charMatchers[code[pc + 1]]
          val allowed = allowedTables[code[pc + 2]]
          val min = code[pc + 3]
          val max = code[pc + 4]
          val start = pos
          val limit = if (start + max > len || start + max < 0) len else start + max
          var p = start
          var bestCount = if (allowed[0]) 0 else -1
          while (p < limit && matcher.matches(input[p])) {
            p += 1
            val c = p - start
            if (allowed[c]) {
              bestCount = c
            }
          }
          if (bestCount < 0) {
            if (p > maxPos) maxPos = p
            failed = true
          } else {
            pos = start + bestCount
            if (bestCount > min) {
              if (sp + FRAME_SIZE > stack.size) {
                stack = stack.copyOf(stack.size * 2)
              }
              stack[sp] = FRAME_CHAR_OR_COUNT_TAG or pc
              stack[sp + 1] = bestCount
              stack[sp + 2] = eventTop
              stack[sp + 3] = start
              sp += FRAME_SIZE
            }
            pc += 5
          }
        }

        OP_CHOICE -> {
          if (sp + FRAME_SIZE > stack.size) {
            stack = stack.copyOf(stack.size * 2)
          }
          stack[sp] = code[pc + 1] // FRAME_CHOICE_TAG is 0
          stack[sp + 1] = pos
          stack[sp + 2] = eventTop
          stack[sp + 3] = loopPosTop
          sp += FRAME_SIZE
          pc += 2
        }

        OP_JUMP -> {
          pc = code[pc + 1]
        }

        OP_JUMP_IF_NOT_CHAR -> {
          if (pos < len && input[pos].code == code[pc + 1]) {
            pc += 3
          } else {
            pc = code[pc + 2]
          }
        }

        OP_SCAN_NON_GUARD_CHARS -> {
          val guardCode = code[pc + 1]
          val matcher = charMatchers[code[pc + 2]]
          val donePc = code[pc + 3]
          val start = pos
          var p = start
          while (p < len) {
            val ch = input[p]
            if (ch.code == guardCode || !matcher.matches(ch)) break
            p += 1
          }
          if (p > start) {
            pos = p
            if (sp + FRAME_SIZE > stack.size) {
              stack = stack.copyOf(stack.size * 2)
            }
            stack[sp] = FRAME_CHAR_REPEAT_TAG or donePc
            stack[sp + 1] = p - 1
            stack[sp + 2] = eventTop
            stack[sp + 3] = start
            sp += FRAME_SIZE
          }
          pc += 4
        }

        OP_SCAN_NON_GUARD_ASCII -> {
          val guardCode = code[pc + 1]
          val idx = code[pc + 2]
          val donePc = code[pc + 3]
          val low = asciiLows[idx]
          val high = asciiHighs[idx]
          val start = pos
          var p = start
          while (p < len) {
            val c = input[p].code
            if (c == guardCode) break
            if (c < 64) {
              if ((low and (1L shl c)) == 0L) break
            } else if (c < 128) {
              if ((high and (1L shl (c - 64))) == 0L) break
            } else {
              break
            }
            p += 1
          }
          if (p > start) {
            pos = p
            if (sp + FRAME_SIZE > stack.size) {
              stack = stack.copyOf(stack.size * 2)
            }
            stack[sp] = FRAME_CHAR_REPEAT_TAG or donePc
            stack[sp + 1] = p - 1
            stack[sp + 2] = eventTop
            stack[sp + 3] = start
            sp += FRAME_SIZE
          }
          pc += 4
        }

        OP_LOOP_GUARD_BEGIN -> {
          if (sp + FRAME_SIZE > stack.size) {
            stack = stack.copyOf(stack.size * 2)
          }
          stack[sp] = code[pc + 1] // FRAME_CHOICE to donePc
          stack[sp + 1] = pos
          stack[sp + 2] = eventTop
          stack[sp + 3] = loopPosTop
          sp += FRAME_SIZE
          if (loopPosTop == loopPos.size) {
            loopPos = loopPos.copyOf(loopPos.size * 2)
          }
          loopPos[loopPosTop] = pos
          loopPosTop += 1
          pc += 2
        }

        OP_LOOP_GUARD_NEXT -> {
          loopPosTop -= 1
          val prevPos = loopPos[loopPosTop]
          if (pos > prevPos) {
            pc = code[pc + 1]
          } else {
            // Zero-length match; exit loop cleanly
            pc += 2
          }
        }

        OP_EVENT -> {
          if (eventTop + 2 > events.size) {
            events = events.copyOf(events.size * 2)
          }
          events[eventTop] = code[pc + 1]
          events[eventTop + 1] = pos
          eventTop += 2
          pc += 2
        }

        OP_DEBUG -> {
          debugFns[code[pc + 1]].invoke()
          pc += 2
        }

        else -> error("Unknown opcode: ${code[pc]}")
      }

      if (failed) {
        if (pos > maxPos) maxPos = pos
        var resumed = false
        while (sp > 0) {
          val top = sp - FRAME_SIZE
          val header = stack[top]
          val frameTag = header and FRAME_TAG_MASK
          val framePc = header and FRAME_PC_MASK
          when (frameTag) {
            FRAME_CHOICE_TAG -> {
              pc = framePc
              pos = stack[top + 1]
              eventTop = stack[top + 2]
              loopPosTop = stack[top + 3]
              sp = top
              resumed = true
              break
            }

            FRAME_CHAR_REPEAT_TAG -> {
              val tryPos = stack[top + 1]
              val minPos = stack[top + 3]
              pc = framePc
              pos = tryPos
              eventTop = stack[top + 2]
              if (tryPos > minPos) {
                stack[top + 1] = tryPos - 1
              } else {
                sp = top
              }
              resumed = true
              break
            }

            FRAME_CHAR_OR_COUNT_TAG -> {
              val allowed = allowedTables[code[framePc + 2]]
              val min = code[framePc + 3]
              var nextCount = stack[top + 1] - 1
              while (nextCount >= min && !allowed[nextCount]) {
                nextCount -= 1
              }
              if (nextCount >= min) {
                val start = stack[top + 3]
                pos = start + nextCount
                eventTop = stack[top + 2]
                pc = framePc + 5
                if (nextCount > min) {
                  stack[top + 1] = nextCount
                } else {
                  sp = top
                }
                resumed = true
                break
              } else {
                sp = top
              }
            }

            else -> sp = top
          }
        }
        if (!resumed) {
          scratch.stack = stack
          scratch.events = events
          scratch.loopPos = loopPos
          return -(maxPos + 1)
        }
      }
    }
  }

  private fun evaluateEvents(
      input: String,
      parseParameters: Map<String, Any>,
      scratch: VmScratch,
      eventTop: Int
  ): Any? {
    scratch.evalCursor = 0
    return evalScope(
        depth = 0,
        input = input,
        parseParameters = parseParameters,
        scratch = scratch,
        eventTop = eventTop,
        isTransform = false
    )
  }

  /**
   * Evaluates a capture or transform scope starting at `scratch.evalCursor`
   * (pointing at `EVT_BEGIN_CAPTURE` or `EVT_BEGIN_TRANSFORM`), advancing
   * `scratch.evalCursor` past the matching `EVT_END_*` event.
   *
   * Also populates `scratch.lastChildTransformedText` if a capture scope had
   * internal transforms applied.
   */
  private fun evalScope(
      depth: Int,
      input: String,
      parseParameters: Map<String, Any>,
      scratch: VmScratch,
      eventTop: Int,
      isTransform: Boolean
  ): Any? {
    val events = scratch.events
    val beginEvtIdx = scratch.evalCursor
    val beginHeader = events[beginEvtIdx]
    val slotIdx = beginHeader and EVT_PAYLOAD_MASK
    val scopeStart = events[beginEvtIdx + 1]

    val scope = scratch.scopeAt(depth)
    scope.reset(input, scopeStart, beginEvtIdx)

    var openEntries = scope.openEntries
    var openTop = 0

    var lastCapBeginEvt = -1
    var lastCapEndEvt = -1
    var lastCapValue: Any? = null
    var lastCapTransformedText: String? = null

    var cursor = beginEvtIdx + 2
    while (cursor < eventTop) {
      val header = events[cursor]
      val tag = header ushr EVT_TAG_SHIFT
      val payload = header and EVT_PAYLOAD_MASK
      val pos = events[cursor + 1]

      when (tag) {
        EVT_BEGIN_GROUP -> {
          val entryIdx = scope.addGroupEntry(groupNames[payload], pos, cursor)
          if (openTop == openEntries.size) {
            openEntries = openEntries.copyOf(openEntries.size * 2)
            scope.openEntries = openEntries
          }
          openEntries[openTop] = entryIdx
          openTop += 1
          cursor += 2
        }

        EVT_END_GROUP -> {
          openTop -= 1
          val entryIdx = openEntries[openTop]
          scope.closeEntry(entryIdx, pos, cursor)
          val entryBeginEvt = scope.entryBeginEvt[entryIdx]
          if (entryBeginEvt + 2 == lastCapBeginEvt && lastCapEndEvt + 2 == cursor) {
            scope.attachCapture(entryIdx, lastCapValue, lastCapTransformedText)
            lastCapBeginEvt = entryBeginEvt
            lastCapEndEvt = cursor
          }
          cursor += 2
        }

        EVT_BEGIN_REF -> {
          val entryIdx = scope.addRefEntry(refGrammarIds[payload], pos, cursor)
          if (openTop == openEntries.size) {
            openEntries = openEntries.copyOf(openEntries.size * 2)
            scope.openEntries = openEntries
          }
          openEntries[openTop] = entryIdx
          openTop += 1
          cursor += 2
        }

        EVT_END_REF -> {
          openTop -= 1
          val entryIdx = openEntries[openTop]
          scope.closeEntry(entryIdx, pos, cursor)
          val entryBeginEvt = scope.entryBeginEvt[entryIdx]
          if (entryBeginEvt + 2 == lastCapBeginEvt && lastCapEndEvt + 2 == cursor) {
            scope.attachCapture(entryIdx, lastCapValue, lastCapTransformedText)
            lastCapBeginEvt = entryBeginEvt
            lastCapEndEvt = cursor
          }
          cursor += 2
        }

        EVT_BEGIN_CAPTURE -> {
          val capBegin = cursor
          scratch.evalCursor = cursor
          val childValue = evalScope(
              depth = depth + 1,
              input = input,
              parseParameters = parseParameters,
              scratch = scratch,
              eventTop = eventTop,
              isTransform = false
          )
          cursor = scratch.evalCursor
          lastCapBeginEvt = capBegin
          lastCapEndEvt = cursor - 2
          lastCapValue = childValue
          lastCapTransformedText = scratch.lastChildTransformedText
        }

        EVT_BEGIN_TRANSFORM -> {
          val trBegin = cursor
          scratch.evalCursor = cursor
          val transformed = evalScope(
              depth = depth + 1,
              input = input,
              parseParameters = parseParameters,
              scratch = scratch,
              eventTop = eventTop,
              isTransform = true
          ) as String
          cursor = scratch.evalCursor
          val trEndPos = events[cursor - 1]
          scope.addTransform(pos, trEndPos, trBegin, transformed)
        }

        EVT_END_CAPTURE, EVT_END_TRANSFORM -> {
          scope.finish(pos, cursor)
          scope.context.reset(cachedValue = null, parseParameters = parseParameters)
          val result = if (isTransform) {
            transforms[slotIdx].transformFunction.invoke(scope.context)
          } else {
            captures[slotIdx].captureFunction.invoke(scope.context)
          }
          scratch.lastChildTransformedText = if (!isTransform && scope.transformCount > 0) {
            scope.getScopeText()
          } else {
            null
          }
          scope.clearRefs()
          scratch.evalCursor = cursor + 2
          return result
        }

        else -> error("Unknown event tag: $tag")
      }
    }
    error("Unterminated scope event stream")
  }

  private class CompiledScope : ScopeLookup {
    var input: String = ""
    var scopeStart: Int = 0
    var scopeEnd: Int = 0
    var scopeBeginEvt: Int = 0
    var scopeEndEvt: Int = 0

    var openEntries: IntArray = IntArray(8)

    var entryKind: IntArray = IntArray(8)
    var entryGroupName: Array<String?> = arrayOfNulls(8)
    var entryRefId: IntArray = IntArray(8)
    var entryStart: IntArray = IntArray(8)
    var entryEnd: IntArray = IntArray(8)
    var entryBeginEvt: IntArray = IntArray(8)
    var entryEndEvt: IntArray = IntArray(8)
    var entryCaptureValue: Array<Any?> = arrayOfNulls(8)
    var entryHasCapture: BooleanArray = BooleanArray(8)
    var entryTransformedText: Array<String?> = arrayOfNulls(8)
    var entryCount: Int = 0

    var transformStart: IntArray = IntArray(4)
    var transformEnd: IntArray = IntArray(4)
    var transformEvt: IntArray = IntArray(4)
    var transformValue: Array<String?> = arrayOfNulls(4)
    var transformCount: Int = 0

    val context: SingleCaptureContext<String> = SingleCaptureContext(
        cachedValue = null,
        _parseParameters = emptyMap(),
        lookup = this
    )

    fun reset(input: String, scopeStart: Int, scopeBeginEvt: Int) {
      this.input = input
      this.scopeStart = scopeStart
      this.scopeBeginEvt = scopeBeginEvt
      this.entryCount = 0
      this.transformCount = 0
    }

    fun finish(scopeEnd: Int, scopeEndEvt: Int) {
      this.scopeEnd = scopeEnd
      this.scopeEndEvt = scopeEndEvt
    }

    fun clearRefs() {
      input = ""
      context.reset(cachedValue = null, parseParameters = emptyMap())
      for (i in 0 until entryCount) {
        entryGroupName[i] = null
        entryCaptureValue[i] = null
        entryTransformedText[i] = null
      }
      for (i in 0 until transformCount) {
        transformValue[i] = null
      }
      entryCount = 0
      transformCount = 0
    }

    private fun ensureEntryCapacity() {
      if (entryCount == entryKind.size) {
        val newSize = entryKind.size * 2
        entryKind = entryKind.copyOf(newSize)
        entryGroupName = entryGroupName.copyOf(newSize)
        entryRefId = entryRefId.copyOf(newSize)
        entryStart = entryStart.copyOf(newSize)
        entryEnd = entryEnd.copyOf(newSize)
        entryBeginEvt = entryBeginEvt.copyOf(newSize)
        entryEndEvt = entryEndEvt.copyOf(newSize)
        entryCaptureValue = entryCaptureValue.copyOf(newSize)
        entryHasCapture = entryHasCapture.copyOf(newSize)
        entryTransformedText = entryTransformedText.copyOf(newSize)
      }
    }

    fun addGroupEntry(group: String, start: Int, beginEvt: Int): Int {
      ensureEntryCapacity()
      val idx = entryCount
      entryKind[idx] = ENTRY_GROUP
      entryGroupName[idx] = group
      entryStart[idx] = start
      entryBeginEvt[idx] = beginEvt
      entryHasCapture[idx] = false
      entryTransformedText[idx] = null
      entryCount = idx + 1
      return idx
    }

    fun addRefEntry(refId: Int, start: Int, beginEvt: Int): Int {
      ensureEntryCapacity()
      val idx = entryCount
      entryKind[idx] = ENTRY_REF
      entryRefId[idx] = refId
      entryStart[idx] = start
      entryBeginEvt[idx] = beginEvt
      entryHasCapture[idx] = false
      entryTransformedText[idx] = null
      entryCount = idx + 1
      return idx
    }

    fun closeEntry(idx: Int, end: Int, endEvt: Int) {
      entryEnd[idx] = end
      entryEndEvt[idx] = endEvt
    }

    fun attachCapture(idx: Int, value: Any?, transformedText: String?) {
      entryHasCapture[idx] = true
      entryCaptureValue[idx] = value
      entryTransformedText[idx] = transformedText
    }

    fun addTransform(start: Int, end: Int, beginEvt: Int, value: String) {
      if (transformCount == transformStart.size) {
        val newSize = transformStart.size * 2
        transformStart = transformStart.copyOf(newSize)
        transformEnd = transformEnd.copyOf(newSize)
        transformEvt = transformEvt.copyOf(newSize)
        transformValue = transformValue.copyOf(newSize)
      }
      val idx = transformCount
      transformStart[idx] = start
      transformEnd[idx] = end
      transformEvt[idx] = beginEvt
      transformValue[idx] = value
      transformCount = idx + 1
    }

    private fun resolveText(rStart: Int, rEnd: Int, beginEvt: Int, endEvt: Int): String {
      val tCount = transformCount
      if (tCount == 0) {
        return input.substring(rStart, rEnd)
      }
      var matchCount = 0
      var firstIdx = -1
      for (i in 0 until tCount) {
        val te = transformEvt[i]
        if (te > beginEvt && te < endEvt) {
          if (matchCount == 0) firstIdx = i
          matchCount += 1
        }
      }
      if (matchCount == 0) {
        return input.substring(rStart, rEnd)
      }
      if (matchCount == 1 && transformStart[firstIdx] == rStart && transformEnd[firstIdx] == rEnd) {
        return transformValue[firstIdx]!!
      }
      val sb = StringBuilder(rEnd - rStart)
      var pos = rStart
      for (i in firstIdx until tCount) {
        val te = transformEvt[i]
        if (te >= endEvt) break
        if (te > beginEvt) {
          val ts = transformStart[i]
          if (pos != ts) {
            sb.append(input, pos, ts)
          }
          sb.append(transformValue[i]!!)
          pos = transformEnd[i]
        }
      }
      if (pos != rEnd) {
        sb.append(input, pos, rEnd)
      }
      return sb.toString()
    }

    private fun getEntryText(idx: Int): String {
      val pre = entryTransformedText[idx]
      if (pre != null && transformCount == 0) {
        return pre
      }
      return resolveText(entryStart[idx], entryEnd[idx], entryBeginEvt[idx], entryEndEvt[idx])
    }

    override fun getScopeText(): String {
      return resolveText(scopeStart, scopeEnd, scopeBeginEvt, scopeEndEvt)
    }

    override fun getGroupText(group: String): String? {
      for (i in 0 until entryCount) {
        if (entryKind[i] == ENTRY_GROUP && entryGroupName[i] == group) {
          return getEntryText(i)
        }
      }
      return null
    }

    override fun <S> getGroupValue(group: String, grammarHint: Grammar<S>): S? {
      val isCap = grammarHint is CaptureGrammar<*, *>
      for (i in 0 until entryCount) {
        if (entryKind[i] == ENTRY_GROUP && entryGroupName[i] == group) {
          return extractEntry(i, isCap)
        }
      }
      return null
    }

    override fun <S> getRefValue(grammar: Grammar<S>): S? {
      val targetId = grammar.id
      val isCap = grammar is CaptureGrammar<*, *>
      for (i in 0 until entryCount) {
        if (entryKind[i] == ENTRY_REF && entryRefId[i] == targetId) {
          return extractEntry(i, isCap)
        }
      }
      return null
    }

    override fun <S> getGroupValues(group: String, grammarHint: Grammar<S>): List<S> {
      val count = entryCount
      if (count == 0) return emptyList()
      val isCap = grammarHint is CaptureGrammar<*, *>
      var results: ArrayList<S>? = null
      for (i in 0 until count) {
        if (entryKind[i] == ENTRY_GROUP && entryGroupName[i] == group) {
          val v = extractEntry<S>(i, isCap)
          if (v != null) {
            if (results == null) results = ArrayList(count)
            results.add(v)
          }
        }
      }
      return results ?: emptyList()
    }

    override fun <S> getRefValues(grammar: Grammar<S>): List<S> {
      val count = entryCount
      if (count == 0) return emptyList()
      val targetId = grammar.id
      val isCap = grammar is CaptureGrammar<*, *>
      var results: ArrayList<S>? = null
      for (i in 0 until count) {
        if (entryKind[i] == ENTRY_REF && entryRefId[i] == targetId) {
          val v = extractEntry<S>(i, isCap)
          if (v != null) {
            if (results == null) results = ArrayList(count)
            results.add(v)
          }
        }
      }
      return results ?: emptyList()
    }

    @Suppress("UNCHECKED_CAST")
    private fun <S> extractEntry(idx: Int, isCaptureGrammar: Boolean): S? {
      return if (isCaptureGrammar) {
        if (entryHasCapture[idx]) entryCaptureValue[idx] as S? else null
      } else {
        getEntryText(idx) as S
      }
    }
  }

  private class VmScratch {
    var stack: IntArray = IntArray(256)
    var events: IntArray = IntArray(256)
    var loopPos: IntArray = IntArray(16)
    var evalCursor: Int = 0
    var lastChildTransformedText: String? = null
    private var scopes: Array<CompiledScope?> = arrayOfNulls(8)
    private var maxScopeDepth: Int = -1

    fun scopeAt(depth: Int): CompiledScope {
      if (depth >= scopes.size) {
        scopes = scopes.copyOf(depth + 8)
      }
      var s = scopes[depth]
      if (s == null) {
        s = CompiledScope()
        scopes[depth] = s
      }
      if (depth > maxScopeDepth) {
        maxScopeDepth = depth
      }
      return s
    }

    fun clearScopeRefs() {
      lastChildTransformedText = null
      for (i in 0..maxScopeDepth) {
        scopes[i]?.clearRefs()
      }
      maxScopeDepth = -1
    }
  }

  private class ScratchSlot {
    val scratch = VmScratch()
    var inUse = false
  }

  private class Compiler {
    private val code = IntList(128)
    private val asciiLows = mutableListOf<Long>()
    private val asciiHighs = mutableListOf<Long>()
    private val charMatchers = mutableListOf<CharMatcher>()
    private val strings = mutableListOf<String>()
    private val allowedCountTables = mutableListOf<BooleanArray>()
    private val captures = mutableListOf<CaptureGrammar<*, *>>()
    private val transforms = mutableListOf<TransformGrammar>()
    private val groupNames = mutableListOf<String>()
    private val refGrammarIds = mutableListOf<Int>()
    private val debugFns = mutableListOf<() -> Unit>()

    fun <T> compileRoot(root: CaptureGrammar<*, T>): CompiledGrammar<T> {
      compileNode(root)
      emit(OP_END_OF_INPUT)
      emit(OP_SUCCESS)
      val codeArr = IntArray(code.size) { code[it] }
      return CompiledGrammar(
          code = codeArr,
          asciiLows = asciiLows.toLongArray(),
          asciiHighs = asciiHighs.toLongArray(),
          charMatchers = charMatchers.toTypedArray(),
          strings = strings.toTypedArray(),
          allowedCountTables = allowedCountTables.toTypedArray(),
          captures = captures.toTypedArray(),
          transforms = transforms.toTypedArray(),
          groupNames = groupNames.toTypedArray(),
          refGrammarIds = refGrammarIds.toIntArray(),
          debugFns = debugFns.toTypedArray()
      )
    }

    private fun emit(word: Int): Int {
      val pos = code.size
      code += word
      return pos
    }

    private fun emit2(op: Int, arg: Int): Int {
      val pos = code.size
      code += op
      code += arg
      return pos
    }

    private fun emit3(op: Int, arg1: Int, arg2: Int): Int {
      val pos = code.size
      code += op
      code += arg1
      code += arg2
      return pos
    }

    private fun emit4(op: Int, a1: Int, a2: Int, a3: Int): Int {
      val pos = code.size
      code += op
      code += a1
      code += a2
      code += a3
      return pos
    }

    private fun addAsciiMatcher(low: Long, high: Long): Int {
      for (i in asciiLows.indices) {
        if (asciiLows[i] == low && asciiHighs[i] == high) return i
      }
      val idx = asciiLows.size
      asciiLows.add(low)
      asciiHighs.add(high)
      return idx
    }

    private fun addCharMatcher(matcher: CharMatcher): Int {
      val idx = charMatchers.indexOf(matcher)
      if (idx >= 0) return idx
      charMatchers.add(matcher)
      return charMatchers.size - 1
    }

    private fun addString(value: String): Int {
      val idx = strings.indexOf(value)
      if (idx >= 0) return idx
      strings.add(value)
      return strings.size - 1
    }

    private fun addGroupName(name: String): Int {
      val idx = groupNames.indexOf(name)
      if (idx >= 0) return idx
      groupNames.add(name)
      return groupNames.size - 1
    }

    private fun addRefId(id: Int): Int {
      val idx = refGrammarIds.indexOf(id)
      if (idx >= 0) return idx
      refGrammarIds.add(id)
      return refGrammarIds.size - 1
    }

    private fun emitCharMatcher(matcher: CharMatcher) {
      val single = matcher.singleCharOrNull()
      if (single != null) {
        emit2(OP_CHAR_SINGLE, single.code)
      } else if (matcher is SetCharMatcher && matcher.isPureAscii) {
        val idx = addAsciiMatcher(matcher.asciiLow, matcher.asciiHigh)
        emit2(OP_ASCII_CHAR, idx)
      } else {
        val idx = addCharMatcher(matcher)
        emit2(OP_CHAR, idx)
      }
    }

    private fun emitCharRepeat(matcher: CharMatcher, min: Int, max: Int) {
      val single = matcher.singleCharOrNull()
      if (single != null) {
        emit4(OP_CHAR_SINGLE_REPEAT, single.code, min, max)
      } else if (matcher is SetCharMatcher && matcher.isPureAscii) {
        val idx = addAsciiMatcher(matcher.asciiLow, matcher.asciiHigh)
        emit4(OP_ASCII_REPEAT, idx, min, max)
      } else {
        val idx = addCharMatcher(matcher)
        emit4(OP_CHAR_REPEAT, idx, min, max)
      }
    }

    private fun canMatchEmpty(g: Grammar<*>): Boolean = when (g) {
      is CharMatcherGrammar -> false
      is StringGrammar -> g.value.isEmpty()
      is AndThenGrammar -> canMatchEmpty(g.first) && canMatchEmpty(g.second)
      is OrGrammar -> canMatchEmpty(g.a) || canMatchEmpty(g.b)
      is XOrMoreGrammar<*> -> g.lowerLimit == 0 || canMatchEmpty(g.grammar)
      is RangeGrammar<*> -> g.range.first == 0 || canMatchEmpty(g.grammar)
      is OrCountGrammar<*> -> (0 in g.options) || canMatchEmpty(g.grammar)
      is RefGrammar<*> -> canMatchEmpty(g.ref)
      is GroupGrammar<*> -> canMatchEmpty(g.grouped)
      is CaptureGrammar<*, *> -> canMatchEmpty(g.grammar)
      is TransformGrammar -> canMatchEmpty(g.grammar)
      is DebugGrammar -> canMatchEmpty(g.grammar)
      else -> true
    }

    private fun requiredFirstChar(g: Grammar<*>): Char? = when (g) {
      is CharMatcherGrammar -> g.charMatcher.singleCharOrNull()
      is StringGrammar -> if (g.caseSensitive && g.value.isNotEmpty()) g.value[0] else null
      is AndThenGrammar -> requiredFirstChar(g.first)
      is RefGrammar<*> -> requiredFirstChar(g.ref)
      is GroupGrammar<*> -> requiredFirstChar(g.grouped)
      is CaptureGrammar<*, *> -> requiredFirstChar(g.grammar)
      is TransformGrammar -> requiredFirstChar(g.grammar)
      is XOrMoreGrammar<*> -> if (g.lowerLimit >= 1) requiredFirstChar(g.grammar) else null
      is RangeGrammar<*> -> if (g.range.first >= 1) requiredFirstChar(g.grammar) else null
      is OrCountGrammar<*> -> if ((g.options.minOrNull() ?: 0) >= 1) requiredFirstChar(g.grammar) else null
      is OrGrammar, is DebugGrammar -> null
      else -> null
    }

    private fun compileNode(g: Grammar<*>) {
      when (g) {
        is CharMatcherGrammar -> {
          emitCharMatcher(g.charMatcher)
        }

        is StringGrammar -> {
          if (g.value.isEmpty()) return
          if (g.caseSensitive && g.value.length == 1) {
            emit2(OP_CHAR_SINGLE, g.value[0].code)
          } else {
            val idx = addString(g.value)
            emit2(if (g.caseSensitive) OP_STRING_CS else OP_STRING_CI, idx)
          }
        }

        is AndThenGrammar -> {
          compileNode(g.first)
          compileNode(g.second)
        }

        is OrGrammar -> {
          val guardChar = requiredFirstChar(g.a)
          val guardPatch = if (guardChar != null) {
            emit3(OP_JUMP_IF_NOT_CHAR, guardChar.code, 0) + 2
          } else -1
          val choicePatch = emit2(OP_CHOICE, 0) + 1
          compileNode(g.a)
          val jumpPatch = emit2(OP_JUMP, 0) + 1
          val bStart = code.size
          code[choicePatch] = bStart
          if (guardPatch >= 0) {
            code[guardPatch] = bStart
          }
          compileNode(g.b)
          code[jumpPatch] = code.size
        }

        is XOrMoreGrammar<*> -> {
          val child = g.grammar
          if (child is CharMatcherGrammar) {
            emitCharRepeat(child.charMatcher, g.lowerLimit, Int.MAX_VALUE)
          } else {
            for (i in 0 until g.lowerLimit) {
              compileNode(child)
            }
            val mayBeEmpty = canMatchEmpty(child)
            // Fast path for `0.orMore(a / CharMatcher)` where `a` requires a
            // specific first char `c` (e.g. `0.orMore(QUOTED_PAIR / QD_TEXT)`
            // or `0.orMore(PCT_ENCODED / ATTR_CHAR)`). Runs of non-`c` chars
            // matching `b` scan in a single tight loop with one backtrack frame.
            if (!mayBeEmpty && child is OrGrammar && child.b is CharMatcherGrammar) {
              val guardChar = requiredFirstChar(child.a)
              if (guardChar != null) {
                val loopStart = code.size
                val bMatcher = child.b.charMatcher
                val scanDonePatch = if (bMatcher is SetCharMatcher && bMatcher.isPureAscii) {
                  val idx = addAsciiMatcher(bMatcher.asciiLow, bMatcher.asciiHigh)
                  emit4(OP_SCAN_NON_GUARD_ASCII, guardChar.code, idx, 0) + 3
                } else {
                  val idx = addCharMatcher(bMatcher)
                  emit4(OP_SCAN_NON_GUARD_CHARS, guardChar.code, idx, 0) + 3
                }
                val guardPatch = emit3(OP_JUMP_IF_NOT_CHAR, guardChar.code, 0) + 2
                val loopChoicePatch = emit2(OP_CHOICE, 0) + 1
                val altChoicePatch = emit2(OP_CHOICE, 0) + 1
                compileNode(child.a)
                emit2(OP_JUMP, loopStart)
                val bSingleStart = code.size
                code[altChoicePatch] = bSingleStart
                emitCharMatcher(bMatcher)
                emit2(OP_JUMP, loopStart)
                val donePc = code.size
                code[scanDonePatch] = donePc
                code[guardPatch] = donePc
                code[loopChoicePatch] = donePc
                return
              }
            }
            val loopStart = code.size
            val guardChar = if (!mayBeEmpty) requiredFirstChar(child) else null
            val guardPatch = if (guardChar != null) {
              emit3(OP_JUMP_IF_NOT_CHAR, guardChar.code, 0) + 2
            } else -1
            val choicePatch = if (mayBeEmpty) {
              emit2(OP_LOOP_GUARD_BEGIN, 0) + 1
            } else {
              emit2(OP_CHOICE, 0) + 1
            }
            compileNode(child)
            if (mayBeEmpty) {
              emit2(OP_LOOP_GUARD_NEXT, loopStart)
            } else {
              emit2(OP_JUMP, loopStart)
            }
            val donePc = code.size
            code[choicePatch] = donePc
            if (guardPatch >= 0) {
              code[guardPatch] = donePc
            }
          }
        }

        is RangeGrammar<*> -> {
          val child = g.grammar
          val min = g.range.first
          val max = g.range.last
          if (child is CharMatcherGrammar) {
            emitCharRepeat(child.charMatcher, min, max)
          } else {
            for (i in 0 until min) {
              compileNode(child)
            }
            val optionalCount = max - min
            if (optionalCount > 0) {
              val patches = IntArray(optionalCount)
              for (i in 0 until optionalCount) {
                patches[i] = emit2(OP_CHOICE, 0) + 1
                compileNode(child)
              }
              val donePc = code.size
              for (p in patches) {
                code[p] = donePc
              }
            }
          }
        }

        is OrCountGrammar<*> -> {
          val child = g.grammar
          val min = g.options.min()
          val max = g.options.max()
          if (child is CharMatcherGrammar) {
            val isContiguous = (max - min + 1) == g.options.size
            if (isContiguous) {
              emitCharRepeat(child.charMatcher, min, max)
            } else {
              val table = BooleanArray(max + 1) { it in g.options }
              val tableIdx = allowedCountTables.size
              allowedCountTables.add(table)
              val matcherIdx = addCharMatcher(child.charMatcher)
              emit(OP_CHAR_OR_COUNT)
              emit(matcherIdx)
              emit(tableIdx)
              emit(min)
              emit(max)
            }
          } else {
            val patches = mutableListOf<Int>()
            for (count in 0 until max) {
              if (count in g.options) {
                patches.add(emit2(OP_CHOICE, 0) + 1)
              }
              compileNode(child)
            }
            val donePc = code.size
            for (p in patches) {
              code[p] = donePc
            }
          }
        }

        is CaptureGrammar<*, *> -> {
          val slot = captures.size
          captures.add(g)
          emit2(OP_EVENT, (EVT_BEGIN_CAPTURE shl EVT_TAG_SHIFT) or slot)
          compileNode(g.grammar)
          emit2(OP_EVENT, (EVT_END_CAPTURE shl EVT_TAG_SHIFT) or slot)
        }

        is TransformGrammar -> {
          val slot = transforms.size
          transforms.add(g)
          emit2(OP_EVENT, (EVT_BEGIN_TRANSFORM shl EVT_TAG_SHIFT) or slot)
          compileNode(g.grammar)
          emit2(OP_EVENT, (EVT_END_TRANSFORM shl EVT_TAG_SHIFT) or slot)
        }

        is GroupGrammar<*> -> {
          val slot = addGroupName(g.group)
          emit2(OP_EVENT, (EVT_BEGIN_GROUP shl EVT_TAG_SHIFT) or slot)
          compileNode(g.grouped)
          emit2(OP_EVENT, (EVT_END_GROUP shl EVT_TAG_SHIFT) or slot)
        }

        is RefGrammar<*> -> {
          val slot = addRefId(g.ref.id)
          emit2(OP_EVENT, (EVT_BEGIN_REF shl EVT_TAG_SHIFT) or slot)
          compileNode(g.ref)
          emit2(OP_EVENT, (EVT_END_REF shl EVT_TAG_SHIFT) or slot)
        }

        is DebugGrammar -> {
          val slot = debugFns.size
          debugFns.add(g.function)
          emit2(OP_DEBUG, slot)
          compileNode(g.grammar)
        }

        else -> error("Unsupported grammar type: ${g::class.simpleName}")
      }
    }
  }

  companion object {
    private const val OP_SUCCESS = 0
    private const val OP_END_OF_INPUT = 1
    private const val OP_CHAR_SINGLE = 2
    private const val OP_ASCII_CHAR = 3
    private const val OP_CHAR = 4
    private const val OP_STRING_CI = 5
    private const val OP_STRING_CS = 6
    private const val OP_CHAR_SINGLE_REPEAT = 7
    private const val OP_ASCII_REPEAT = 8
    private const val OP_CHAR_REPEAT = 9
    private const val OP_CHAR_OR_COUNT = 10
    private const val OP_CHOICE = 11
    private const val OP_JUMP = 12
    private const val OP_JUMP_IF_NOT_CHAR = 13
    private const val OP_LOOP_GUARD_BEGIN = 14
    private const val OP_LOOP_GUARD_NEXT = 15
    private const val OP_EVENT = 16
    private const val OP_DEBUG = 17
    private const val OP_SCAN_NON_GUARD_CHARS = 18
    private const val OP_SCAN_NON_GUARD_ASCII = 19

    private const val FRAME_SIZE = 4
    private const val FRAME_TAG_MASK = 0xC0000000.toInt()
    private const val FRAME_PC_MASK = 0x3FFFFFFF
    private const val FRAME_CHOICE_TAG = 0
    private const val FRAME_CHAR_REPEAT_TAG = 1 shl 30
    private const val FRAME_CHAR_OR_COUNT_TAG = 2 shl 30

    private const val EVT_TAG_SHIFT = 28
    private const val EVT_PAYLOAD_MASK = 0x0FFFFFFF
    private const val EVT_BEGIN_CAPTURE = 1
    private const val EVT_END_CAPTURE = 2
    private const val EVT_BEGIN_TRANSFORM = 3
    private const val EVT_END_TRANSFORM = 4
    private const val EVT_BEGIN_GROUP = 5
    private const val EVT_END_GROUP = 6
    private const val EVT_BEGIN_REF = 7
    private const val EVT_END_REF = 8

    private const val ENTRY_GROUP = 0
    private const val ENTRY_REF = 1

    private val scratchPool = ThreadLocal.withInitial { ScratchSlot() }

    fun <T> compile(root: CaptureGrammar<*, T>): CompiledGrammar<T> {
      return Compiler().compileRoot(root)
    }
  }
}
