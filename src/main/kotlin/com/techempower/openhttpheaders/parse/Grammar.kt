package com.techempower.openhttpheaders.parse

import com.techempower.openhttpheaders.ProcessingException
import java.util.concurrent.atomic.AtomicInteger

// TODO CURRENT: Probably a good idea to use CharSpan here.

// TODO: For the possible eventual large file support, add a function named
//  `stream` which would be similar to `capture` but also similar to `x.oMore`.
//  Stream would make it so that it does parse its children, but it does so by
//  matching a child, and if it matches then it allows the child to do any
//  captures and runs the stream function once for it, then moves on to the
//  next match for the children. It would *not* support back-off/retry. Instead
//  it would work off of relative indexes and most likely use an implementation
//  of TokenizerState that relies on a wraparound list, where it maintains the
//  ability to reference children by relative index, but simply wraps around to
//  the beginning list if the index is out of bounds. "Out of bounds" would
//  instead refer to space in the list that is not currently populated. This
//  would allow it to avoid deleting elements from the list after one child has
//  finished, and can instead just keep writing forward. Or maybe it should
//  just truncate the child element after it completes and start fresh at the
//  beginning, with the existing tokenizer state class. Consider all options.
//  Either way, this likely would not be a grammar, as it would be potentially
//  difficult to have nested streamable grammars. Consider what this would look
//  like as well, maybe it's possible. Anyways, the benefit of this would be
//  that by no longer needing the child's index from the perspective of the
//  stream parent, it doesn't matter if there are more than max int children,
//  because those indexes aren't being used anyways. And furthermore, it would
//  likely only use as much memory is required to store the largest single
//  child found while parsing.

internal abstract class Grammar<T> {
  internal val id: Int = idSource.incrementAndGet()

  fun group(key: String): Grammar<T> =
      GroupGrammar(this, key)

  // By default, a capture will imply that it forms a scope, as it's generally
  // going to be the case that a) the grammar accessed by the scope will
  // contain groups or references and b) those references should not be
  // propagated beyond that capture.
  fun <S> capture(
      function: (SingleCaptureContext<String>) -> S
  ): ParsingGrammar<S> {
    return CaptureGrammar(this, function)
  }

  fun transform(
      function: (SingleCaptureContext<String>) -> String
  ): TransformGrammar {
    return TransformGrammar(this, function)
  }

  // This will basically tell the grammar to return a wrapped version of itself
  // that will map the wrapped instance to the context for captures.
  operator fun not(): Grammar<*> = RefGrammar(this)

  abstract fun copy(): Grammar<T>

  fun debug(function: () -> Unit): Grammar<String> =
      DebugGrammar(this, function)

  internal abstract fun match(
      nodeIndex: Int,
      previousSiblingIndex: Int,
      tokenizer: Tokenizer
  ): Int

  internal abstract fun collect(
      parseParameters: Map<String, Any>,
      scope: ProcessScope,
      nodeIndex: Int,
      tokenizer: Tokenizer
  )

  companion object {
    private val idSource = AtomicInteger()
  }
}

internal class ProcessScope {
  var transforms: MutableList<Transform>? = null
    private set

  var groupKeys: Array<String?>? = null
    private set
  var groupIndexes: IntArray? = null
    private set
  var groupCount: Int = 0
    private set

  var refIds: IntArray? = null
    private set
  var refIndexes: IntArray? = null
    private set
  var refCount: Int = 0
    private set

  private var captureNodeIndexes: IntArray? = null
  private var captureValues: Array<Any?>? = null
  private var captureCount: Int = 0

  private var transformedNodeIndexes: IntArray? = null
  private var transformedTexts: Array<String?>? = null
  private var transformedCount: Int = 0

  fun addTransform(transform: Transform) {
    var list = transforms
    if (list == null) {
      list = ArrayList(4)
      transforms = list
    }
    list.add(transform)
  }

  fun addGroup(key: String, nodeIndex: Int) {
    var keys = groupKeys
    var indexes = groupIndexes
    if (keys == null || indexes == null) {
      keys = arrayOfNulls(4)
      indexes = IntArray(4)
      groupKeys = keys
      groupIndexes = indexes
    } else if (groupCount == keys.size) {
      val newSize = keys.size * 2
      keys = keys.copyOf(newSize)
      indexes = indexes.copyOf(newSize)
      groupKeys = keys
      groupIndexes = indexes
    }
    keys[groupCount] = key
    indexes[groupCount] = nodeIndex
    groupCount++
  }

  fun addRef(refId: Int, nodeIndex: Int) {
    var ids = refIds
    var indexes = refIndexes
    if (ids == null || indexes == null) {
      ids = IntArray(4)
      indexes = IntArray(4)
      refIds = ids
      refIndexes = indexes
    } else if (refCount == ids.size) {
      val newSize = ids.size * 2
      ids = ids.copyOf(newSize)
      indexes = indexes.copyOf(newSize)
      refIds = ids
      refIndexes = indexes
    }
    ids[refCount] = refId
    indexes[refCount] = nodeIndex
    refCount++
  }

  fun setCaptureValue(nodeIndex: Int, value: Any?) {
    var indexes = captureNodeIndexes
    var values = captureValues
    if (indexes == null || values == null) {
      indexes = IntArray(4)
      values = arrayOfNulls(4)
      captureNodeIndexes = indexes
      captureValues = values
    } else {
      for (i in 0 until captureCount) {
        if (indexes[i] == nodeIndex) {
          values[i] = value
          return
        }
      }
      if (captureCount == indexes.size) {
        val newSize = indexes.size * 2
        indexes = indexes.copyOf(newSize)
        values = values.copyOf(newSize)
        captureNodeIndexes = indexes
        captureValues = values
      }
    }
    indexes[captureCount] = nodeIndex
    values[captureCount] = value
    captureCount++
  }

  fun getCaptureValue(nodeIndex: Int): Any? {
    val indexes = captureNodeIndexes ?: return null
    val values = captureValues ?: return null
    for (i in 0 until captureCount) {
      if (indexes[i] == nodeIndex) {
        return values[i]
      }
    }
    return null
  }

  fun setTransformedText(nodeIndex: Int, text: String) {
    var indexes = transformedNodeIndexes
    var texts = transformedTexts
    if (indexes == null || texts == null) {
      indexes = IntArray(4)
      texts = arrayOfNulls(4)
      transformedNodeIndexes = indexes
      transformedTexts = texts
    } else {
      for (i in 0 until transformedCount) {
        if (indexes[i] == nodeIndex) {
          texts[i] = text
          return
        }
      }
      if (transformedCount == indexes.size) {
        val newSize = indexes.size * 2
        indexes = indexes.copyOf(newSize)
        texts = texts.copyOf(newSize)
        transformedNodeIndexes = indexes
        transformedTexts = texts
      }
    }
    indexes[transformedCount] = nodeIndex
    texts[transformedCount] = text
    transformedCount++
  }

  fun getTransformedText(nodeIndex: Int): String? {
    val indexes = transformedNodeIndexes ?: return null
    val texts = transformedTexts ?: return null
    for (i in 0 until transformedCount) {
      if (indexes[i] == nodeIndex) {
        return texts[i]
      }
    }
    return null
  }

  fun firstGroupIndex(group: String): Int {
    val keys = groupKeys ?: return TokenizerState.NONE
    val indexes = groupIndexes ?: return TokenizerState.NONE
    for (i in 0 until groupCount) {
      if (keys[i] == group) {
        return indexes[i]
      }
    }
    return TokenizerState.NONE
  }

  fun firstRefIndex(refId: Int): Int {
    val ids = refIds ?: return TokenizerState.NONE
    val indexes = refIndexes ?: return TokenizerState.NONE
    for (i in 0 until refCount) {
      if (ids[i] == refId) {
        return indexes[i]
      }
    }
    return TokenizerState.NONE
  }
}

internal class DebugGrammar(
    internal val grammar: Grammar<*>,
    internal val function: () -> Unit
) : Grammar<String>() {
  override fun copy(): Grammar<String> = DebugGrammar(grammar, function)
  override fun match(
      nodeIndex: Int,
      previousSiblingIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    function.invoke()
    return grammar.match(
        nodeIndex = nodeIndex,
        previousSiblingIndex = previousSiblingIndex,
        tokenizer = tokenizer
    )
  }

  override fun collect(
      parseParameters: Map<String, Any>,
      scope: ProcessScope,
      nodeIndex: Int,
      tokenizer: Tokenizer
  ) {
    function.invoke()
  }
}

internal interface ScopeLookup {
  fun getScopeText(): String
  fun getGroupText(group: String): String?
  fun <S> getGroupValue(group: String, grammarHint: Grammar<S>): S?
  fun <S> getRefValue(grammar: Grammar<S>): S?
  fun <S> getGroupValues(group: String, grammarHint: Grammar<S>): List<S>
  fun <S> getRefValues(grammar: Grammar<S>): List<S>
}

internal class TreeScopeLookup(
    private val nodeIndex: Int,
    private val tokenizer: Tokenizer,
    private val scope: ProcessScope
) : ScopeLookup {
  override fun getScopeText(): String {
    val start = tokenizer.state.getRangeStartInclusive(nodeIndex)
    val end = tokenizer.state.getRangeEndExclusive(nodeIndex)
    return tokenizer.input.substring(start, end)
  }

  override fun getGroupText(group: String): String? {
    val index = scope.firstGroupIndex(group)
    if (index == TokenizerState.NONE) return null
    return getTextForNode(index)
  }

  override fun <S> getGroupValue(group: String, grammarHint: Grammar<S>): S? {
    val index = scope.firstGroupIndex(group)
    if (index == TokenizerState.NONE) return null
    return extractValue(index, grammarHint)
  }

  override fun <S> getRefValue(grammar: Grammar<S>): S? {
    val index = scope.firstRefIndex(grammar.id)
    if (index == TokenizerState.NONE) return null
    return extractValue(index, grammar)
  }

  override fun <S> getGroupValues(group: String, grammarHint: Grammar<S>): List<S> {
    val count = scope.groupCount
    if (count == 0) return emptyList()
    val keys = scope.groupKeys!!
    val indexes = scope.groupIndexes!!
    val results = ArrayList<S>(count)
    for (i in 0 until count) {
      if (keys[i] == group) {
        val extracted = extractValue(indexes[i], grammarHint)
        if (extracted != null) {
          results.add(extracted)
        }
      }
    }
    return results
  }

  override fun <S> getRefValues(grammar: Grammar<S>): List<S> {
    val count = scope.refCount
    if (count == 0) return emptyList()
    val ids = scope.refIds!!
    val indexes = scope.refIndexes!!
    val targetId = grammar.id
    val results = ArrayList<S>(count)
    for (i in 0 until count) {
      if (ids[i] == targetId) {
        val extracted = extractValue(indexes[i], grammar)
        if (extracted != null) {
          results.add(extracted)
        }
      }
    }
    return results
  }

  private fun getTextForNode(targetIndex: Int): String {
    val transformed = scope.getTransformedText(targetIndex)
    if (transformed != null) return transformed
    val start = tokenizer.state.getRangeStartInclusive(targetIndex)
    val end = tokenizer.state.getRangeEndExclusive(targetIndex)
    return tokenizer.input.substring(start, end)
  }

  private fun <S> extractValue(
      targetIndex: Int,
      grammar: Grammar<S>
  ): S? {
    return if (grammar is CaptureGrammar<*, *>) {
      @Suppress("UNCHECKED_CAST")
      scope.getCaptureValue(targetIndex) as S?
    } else {
      @Suppress("UNCHECKED_CAST")
      getTextForNode(targetIndex) as S
    }
  }
}

internal class SingleCaptureContext<T>(
    private var cachedValue: T?,
    private var _parseParameters: Map<String, Any>,
    private val lookup: ScopeLookup
) {
  val parseParameters: Map<String, Any>
    get() = _parseParameters

  internal fun reset(cachedValue: T?, parseParameters: Map<String, Any>) {
    this.cachedValue = cachedValue
    this._parseParameters = parseParameters
  }

  val value: T
    get() {
      var v = cachedValue
      if (v == null) {
        @Suppress("UNCHECKED_CAST")
        v = lookup.getScopeText() as T
        cachedValue = v
      }
      @Suppress("UNCHECKED_CAST")
      return v as T
    }

  operator fun get(group: String): String? = lookup.getGroupText(group)

  operator fun <S> get(
      group: String,
      grammarHint: Grammar<S>
  ): S? = lookup.getGroupValue(group, grammarHint)

  operator fun <S> get(grammar: Grammar<S>): S? = lookup.getRefValue(grammar)

  fun <S> values(
      group: String,
      grammarHint: Grammar<S>
  ): List<S> = lookup.getGroupValues(group, grammarHint)

  fun <S> values(
      grammar: Grammar<S>
  ): List<S> = lookup.getRefValues(grammar)
}

internal class CharMatcherGrammar(internal val charMatcher: CharMatcher) :
    Grammar<String>() {
  constructor(value: Char) : this(charMatcher { char(value) })

  override fun copy(): Grammar<String> = CharMatcherGrammar(charMatcher)
  override fun match(
      nodeIndex: Int,
      previousSiblingIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    val state = tokenizer.state
    val pos = state.getInputIndex()
    val input = tokenizer.input
    if (pos < input.length && charMatcher.matches(input[pos])) {
      state.setInputIndex(pos + 1)
      return TokenizerState.SKIP
    }
    return TokenizerState.NONE
  }

  override fun collect(
      parseParameters: Map<String, Any>,
      scope: ProcessScope,
      nodeIndex: Int,
      tokenizer: Tokenizer
  ) {
    // no-op
  }
}

internal class StringGrammar(
    internal val value: String,
    internal val caseSensitive: Boolean
) : Grammar<String>() {

  override fun copy(): Grammar<String> = StringGrammar(value, caseSensitive)
  override fun match(
      nodeIndex: Int,
      previousSiblingIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    val state = tokenizer.state
    if (state.isIndexPopulated(nodeIndex)) {
      // Either it matches the string or it doesn't.
      return TokenizerState.NONE
    }
    val start = state.getInputIndex()
    val len = value.length
    val input = tokenizer.input
    if (start + len > input.length) {
      return TokenizerState.NONE
    }
    if (!input.regionMatches(start, value, 0, len, ignoreCase = !caseSensitive)) {
      return TokenizerState.NONE
    }
    val end = start + len
    state.setInputIndex(end)
    val newNodeIndex = state.reserve(
        grammarId = id,
        rangeStartInclusive = start,
        previousSiblingIndex = previousSiblingIndex
    )
    state.update(
        index = newNodeIndex,
        grammarValue = TokenizerState.NONE,
        rangeEndExclusive = end,
        numberOfChildren = 0
    )
    return newNodeIndex
  }

  override fun collect(
      parseParameters: Map<String, Any>,
      scope: ProcessScope,
      nodeIndex: Int,
      tokenizer: Tokenizer
  ) {
    // no-op
  }

  // Will likely never be used, but supported regardless.
  @Suppress("unused")
  fun caseSensitive(): Grammar<String> = StringGrammar(value, true)
}

internal class AndThenGrammar(
    internal val first: Grammar<*>,
    internal val second: Grammar<*>
) : Grammar<String>() {
  private val interceptFirst = first is CharMatcherGrammar
  private val interceptSecond = second is CharMatcherGrammar

  override fun copy(): Grammar<String> = AndThenGrammar(first, second)

  override fun match(
      nodeIndex: Int,
      previousSiblingIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    return if (tokenizer.state.isIndexPopulated(nodeIndex)) {
      matchNextVariation(
          nodeIndex = nodeIndex,
          tokenizer = tokenizer
      )
    } else {
      matchAny(
          previousSiblingIndex = previousSiblingIndex,
          tokenizer = tokenizer
      )
    }
  }

  override fun collect(
      parseParameters: Map<String, Any>,
      scope: ProcessScope,
      nodeIndex: Int,
      tokenizer: Tokenizer
  ) {
    val firstIndex = if (!interceptFirst) {
      tokenizer.state.getNthChildIndex(nodeIndex, 0)
    } else TokenizerState.SKIP
    val secondIndex = if (!interceptSecond) {
      val relativeIndex =  if (!interceptFirst) 1 else 0
      tokenizer.state.getNthChildIndex(nodeIndex, relativeIndex)
    } else TokenizerState.SKIP
    first.collect(
        parseParameters = parseParameters,
        scope = scope,
        nodeIndex = firstIndex,
        tokenizer = tokenizer
    )
    second.collect(
        parseParameters = parseParameters,
        scope = scope,
        nodeIndex = secondIndex,
        tokenizer = tokenizer
    )
  }

  private fun matchNextVariation(
      nodeIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    val originalIndex = tokenizer.state.getInputIndex()
    val firstIndex = if (!interceptFirst) {
      tokenizer.state.getNthChildIndex(nodeIndex, 0)
    } else TokenizerState.SKIP
    val secondIndex = if (!interceptSecond) {
      val relativeIndex =  if (!interceptFirst) 1 else 0
      tokenizer.state.getNthChildIndex(nodeIndex, relativeIndex)
    } else TokenizerState.SKIP
    // Start off by trying for any new variations from the second child
    val newSecondIndex = if (!interceptSecond) {
      second.match(
          nodeIndex = secondIndex,
          previousSiblingIndex = firstIndex,
          tokenizer = tokenizer
      )
    } else TokenizerState.NONE
    if (newSecondIndex != TokenizerState.NONE) {
      tokenizer.state.update(
          index = nodeIndex,
          grammarValue = TokenizerState.NONE,
          rangeEndExclusive = tokenizer.state.getInputIndex(),
          numberOfChildren = 2
      )
      return nodeIndex
    }
    // If no new variations work for the second child, begin trying new
    // variations for both children, starting by restoring back to the first
    // child so that it can try new variations.
    val inputIndexToRestore = if (!interceptFirst) tokenizer.state.getRangeEndExclusive(firstIndex)
        else originalIndex
    if (secondIndex != TokenizerState.SKIP) {
      tokenizer.state.restore(
          inputIndex = inputIndexToRestore,
          blockIndex = secondIndex
      )
    } else {
      tokenizer.state.setInputIndex(inputIndexToRestore)
    }
    return findNextMatch(
        nodeIndex = nodeIndex,
        firstIndex = firstIndex,
        secondIndex = secondIndex,
        tokenizer = tokenizer
    )
  }

  private fun matchAny(
      previousSiblingIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    val nodeIndex = tokenizer.state.reserve(
        grammarId = id,
        rangeStartInclusive = tokenizer.state.getInputIndex(),
        previousSiblingIndex = previousSiblingIndex
    )
    return findNextMatch(
        nodeIndex = nodeIndex,
        firstIndex = TokenizerState.NONE,
        secondIndex = TokenizerState.NONE,
        tokenizer = tokenizer
    )
  }

  private fun findNextMatch(
      nodeIndex: Int,
      firstIndex: Int,
      secondIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    var newFirstIndex = firstIndex
    var newSecondIndex = secondIndex
    do {
      newFirstIndex = first.match(
          nodeIndex = newFirstIndex,
          previousSiblingIndex = TokenizerState.NONE,
          tokenizer = tokenizer
      )
      if (newFirstIndex == TokenizerState.NONE) {
        return TokenizerState.NONE
      }
      val savePoint = tokenizer.save()
      newSecondIndex = second.match(
          nodeIndex = newSecondIndex,
          previousSiblingIndex = newFirstIndex,
          tokenizer = tokenizer
      )
      if (newSecondIndex == TokenizerState.NONE) {
        // Since `start` is going to have to retry, the grammar needs to roll
        // back to the state that `start` was working with.
        tokenizer.restore(savePoint)
      } else {
        // Normally this checks for != TokenizerState.NONE, but in this case it
        // can also be a CharMatcherGrammar which returns TokenizerState.SKIP
        if (newFirstIndex >= 0) {
          tokenizer.state.setNextSiblingIndex(newFirstIndex, newSecondIndex)
        }
      }
    } while (
    // If `second` did not match but `first` did, then this needs to try a
    // new variation for `first`. However, if either `second` succeeded (in
    // which case the full match has been found) or `first` failed (in
    // which case no match has been found), then it should just stop.
        newSecondIndex == TokenizerState.NONE &&
        newFirstIndex != TokenizerState.NONE
    )
    if (newSecondIndex == TokenizerState.NONE) {
      return TokenizerState.NONE
    }
    tokenizer.state.update(
        index = nodeIndex,
        grammarValue = TokenizerState.NONE,
        rangeEndExclusive = tokenizer.state.getInputIndex(),
        numberOfChildren = (if (!interceptFirst) 1 else 0)
            + (if (!interceptSecond) 1 else 0)
    )
    return nodeIndex
  }
}

// The only grammar that will care about rolling back the tokenizer if
// something does not match is the OrGrammar. For that reason, only the
// OrGrammar should make a copy of the tokenizer. And only for the first node,
// if the second node fails then it can just immediately fail upwards without
// rolling back.
internal class OrGrammar(
    internal val a: Grammar<*>,
    internal val b: Grammar<*>
) : Grammar<String>() {
  private val aIntercept = a is CharMatcherGrammar
  private val bIntercept = b is CharMatcherGrammar

  override fun copy(): Grammar<String> = OrGrammar(a, b)
  override fun match(
      nodeIndex: Int,
      previousSiblingIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    return if (tokenizer.state.isIndexPopulated(nodeIndex)) {
      matchNextVariation(
          nodeIndex = nodeIndex,
          tokenizer = tokenizer
      )
    } else {
      matchAny(
          previousSiblingIndex = previousSiblingIndex,
          tokenizer = tokenizer
      )
    }
  }

  override fun collect(
      parseParameters: Map<String, Any>,
      scope: ProcessScope,
      nodeIndex: Int,
      tokenizer: Tokenizer
  ) {
    val value = tokenizer.state.getGrammarValue(nodeIndex)
    val grammar = if (value == 0) a else b
    val childIndex = if (grammar !is CharMatcherGrammar) {
      tokenizer.state.getNthChildIndex(nodeIndex, 0)
    } else TokenizerState.NONE
    grammar.collect(
        parseParameters = parseParameters,
        scope = scope,
        nodeIndex = childIndex,
        tokenizer = tokenizer
    )
  }

  private fun matchNextVariation(
      nodeIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    var value = tokenizer.state.getGrammarValue(nodeIndex)
    var newChildIndex: Int = TokenizerState.NONE
    if (value == 0) {
      /// First try with `a` if `a` was the previous match grammar (value 0)
      val aIndex =
          if (aIntercept) TokenizerState.NONE else tokenizer.state.getNthChildIndex(
              nodeIndex,
              0
          )
      newChildIndex = a.match(
          nodeIndex = aIndex,
          previousSiblingIndex = TokenizerState.NONE,
          tokenizer = tokenizer
      )
      if (newChildIndex == TokenizerState.NONE) {
        value = 1
        if (aIndex != TokenizerState.SKIP) {
          tokenizer.state.restore(
              inputIndex = tokenizer.state.getRangeStartInclusive(nodeIndex),
              blockIndex = aIndex
          )
        }
      }
    }
    if (newChildIndex == TokenizerState.NONE) {
      val originalValue = tokenizer.state.getGrammarValue(nodeIndex)
      // Next try with `b` if it was previously on `a` but `a` didn't have any
      // other matching variations, or if it was previously on `b`
      newChildIndex = b.match(
          nodeIndex = if (bIntercept && originalValue == 1) TokenizerState.NONE else tokenizer.state.getNthChildIndex(
              nodeIndex,
              0
          ),
          previousSiblingIndex = TokenizerState.NONE,
          tokenizer = tokenizer
      )
    }
    if (newChildIndex == TokenizerState.NONE) {
      return TokenizerState.NONE
    }
    tokenizer.state.update(
        index = nodeIndex,
        grammarValue = value,
        rangeEndExclusive = tokenizer.state.getInputIndex(),
        numberOfChildren = 1
    )
    return nodeIndex
  }

  private fun matchAny(
      previousSiblingIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    val newNodeIndex = tokenizer.state.reserve(
        grammarId = id,
        rangeStartInclusive = tokenizer.state.getInputIndex(),
        previousSiblingIndex = previousSiblingIndex
    )
    var value = 0
    val savePoint = tokenizer.save()
    var matchIndex = a.match(
        nodeIndex = TokenizerState.NONE,
        previousSiblingIndex = TokenizerState.NONE,
        tokenizer = tokenizer
    )
    if (matchIndex == TokenizerState.NONE) {
      tokenizer.restore(savePoint)
      matchIndex = b.match(
          nodeIndex = TokenizerState.NONE,
          previousSiblingIndex = TokenizerState.NONE,
          tokenizer = tokenizer
      )
      value = 1
    }
    if (matchIndex == TokenizerState.NONE) {
      return TokenizerState.NONE
    }
    tokenizer.state.update(
        index = newNodeIndex,
        grammarValue = value,
        rangeEndExclusive = tokenizer.state.getInputIndex(),
        numberOfChildren = if (matchIndex != TokenizerState.SKIP) 1 else 0
    )
    return newNodeIndex
  }
}

internal class RefGrammar<T>(internal val ref: Grammar<T>) : Grammar<T>() {
  private val intercept = ref is CharMatcherGrammar

  override fun copy(): Grammar<T> = RefGrammar(ref)

  @Suppress("DuplicatedCode")
  override fun match(
      nodeIndex: Int,
      previousSiblingIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    if (intercept && tokenizer.state.isIndexPopulated(nodeIndex)) {
      return TokenizerState.NONE
    }
    val startIndex = tokenizer.state.getInputIndex()
    val refIndex = ref.match(
        nodeIndex = nodeIndex,
        previousSiblingIndex = previousSiblingIndex,
        tokenizer = tokenizer
    )
    if (refIndex == TokenizerState.SKIP) {
      val newRefIndex = tokenizer.state.reserve(
          grammarId = ref.id,
          rangeStartInclusive = startIndex,
          previousSiblingIndex = previousSiblingIndex
      )
      tokenizer.state.update(
          newRefIndex,
          grammarValue = TokenizerState.NONE,
          rangeEndExclusive = tokenizer.state.getInputIndex(),
          numberOfChildren = 0
      )
      return newRefIndex
    } else {
      return refIndex
    }
  }

  override fun collect(
      parseParameters: Map<String, Any>,
      scope: ProcessScope,
      nodeIndex: Int,
      tokenizer: Tokenizer
  ) {
    scope.addRef(ref.id, nodeIndex)
    ref.collect(
        scope = scope,
        nodeIndex = nodeIndex,
        tokenizer = tokenizer,
        parseParameters = parseParameters
    )
  }
}

internal class GroupGrammar<T>(
    internal val grouped: Grammar<T>,
    internal val group: String
) : Grammar<T>() {
  private val intercept = grouped is CharMatcherGrammar

  override fun copy(): Grammar<T> = GroupGrammar(grouped, group)

  @Suppress("DuplicatedCode")
  override fun match(
      nodeIndex: Int,
      previousSiblingIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    if (intercept && tokenizer.state.isIndexPopulated(nodeIndex)) {
      return TokenizerState.NONE
    }
    val startIndex = tokenizer.state.getInputIndex()
    val refIndex = grouped.match(
        nodeIndex = nodeIndex,
        previousSiblingIndex = previousSiblingIndex,
        tokenizer = tokenizer
    )
    if (refIndex == TokenizerState.SKIP) {
      val newRefIndex = tokenizer.state.reserve(
          grammarId = grouped.id,
          rangeStartInclusive = startIndex,
          previousSiblingIndex = previousSiblingIndex
      )
      tokenizer.state.update(
          newRefIndex,
          grammarValue = TokenizerState.NONE,
          rangeEndExclusive = tokenizer.state.getInputIndex(),
          numberOfChildren = 0
      )
      return newRefIndex
    } else {
      return refIndex
    }
  }

  override fun collect(
      parseParameters: Map<String, Any>,
      scope: ProcessScope,
      nodeIndex: Int,
      tokenizer: Tokenizer
  ) {
    scope.addGroup(group, nodeIndex)
    grouped.collect(
        scope = scope,
        nodeIndex = nodeIndex,
        tokenizer = tokenizer,
        parseParameters = parseParameters
    )
  }
}

internal abstract class ParsingGrammar<T> : Grammar<T>() {
  abstract fun parse(
      input: String,
      parseParameters: Map<String, Any> = mapOf()
  ): T
}

internal class CaptureGrammar<S, T>(
    internal val grammar: Grammar<S>,
    internal val captureFunction: (SingleCaptureContext<String>) -> T
) : ParsingGrammar<T>() {
  private val compiled: CompiledGrammar<T> by lazy(LazyThreadSafetyMode.PUBLICATION) {
    CompiledGrammar.compile(this)
  }

  override fun parse(input: String, parseParameters: Map<String, Any>): T {
    return compiled.parse(input, parseParameters)
  }

  override fun copy(): Grammar<T> = CaptureGrammar(grammar, captureFunction)

  @Suppress("DuplicatedCode")
  override fun match(
      nodeIndex: Int,
      previousSiblingIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    val childIndex: Int
    val newOrOldNodeIndex: Int
    if (tokenizer.state.isIndexPopulated(nodeIndex)) {
      childIndex = grammar.match(
          nodeIndex = tokenizer.state.getNthChildIndex(nodeIndex, 0),
          previousSiblingIndex = TokenizerState.NONE,
          tokenizer = tokenizer
      )
      newOrOldNodeIndex = nodeIndex
    } else {
      newOrOldNodeIndex = tokenizer.state.reserve(
          grammarId = id,
          rangeStartInclusive = tokenizer.state.getInputIndex(),
          previousSiblingIndex = previousSiblingIndex
      )
      childIndex = grammar.match(
          nodeIndex = TokenizerState.NONE,
          previousSiblingIndex = TokenizerState.NONE,
          tokenizer = tokenizer
      )
      if (childIndex != TokenizerState.NONE) {
        tokenizer.state.update(
            index = newOrOldNodeIndex,
            grammarValue = TokenizerState.NONE,
            rangeEndExclusive = tokenizer.state.getInputIndex(),
            numberOfChildren = 1
        )
      }
    }
    return if (childIndex != TokenizerState.NONE) {
      newOrOldNodeIndex
    } else {
      TokenizerState.NONE
    }
  }

  private fun collectValue(
      parseParameters: Map<String, Any>,
      nodeIndex: Int,
      tokenizer: Tokenizer,
      parentScope: ProcessScope? = null
  ): T {
    val newScope = ProcessScope()
    val childIndex = tokenizer.state.getNthChildIndex(nodeIndex, 0)
    grammar.collect(
        parseParameters = parseParameters,
        scope = newScope,
        nodeIndex = childIndex,
        tokenizer = tokenizer
    )
    val cachedValue = if (newScope.transforms != null) {
      val transformed = tokenizer.getScopeValue(
          nodeIndex = nodeIndex,
          scope = newScope
      )
      parentScope?.setTransformedText(nodeIndex, transformed)
      transformed
    } else {
      null
    }
    return captureFunction.invoke(
        SingleCaptureContext(
            cachedValue = cachedValue,
            _parseParameters = parseParameters,
            lookup = TreeScopeLookup(
                nodeIndex = nodeIndex,
                tokenizer = tokenizer,
                scope = newScope
            )
        )
    )
  }

  override fun collect(
      parseParameters: Map<String, Any>,
      scope: ProcessScope,
      nodeIndex: Int,
      tokenizer: Tokenizer
  ) {
    val value = collectValue(
        parseParameters = parseParameters,
        nodeIndex = nodeIndex,
        tokenizer = tokenizer,
        parentScope = scope
    )
    scope.setCaptureValue(nodeIndex, value)
  }
}

internal class TransformGrammar(
    internal val grammar: Grammar<*>,
    internal val transformFunction: (SingleCaptureContext<String>) -> String
) : Grammar<String>() {
  override fun copy(): Grammar<String> =
      TransformGrammar(grammar, transformFunction)

  @Suppress("DuplicatedCode")
  override fun match(
      nodeIndex: Int,
      previousSiblingIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    val childIndex: Int
    val newOrOldNodeIndex: Int
    if (tokenizer.state.isIndexPopulated(nodeIndex)) {
      childIndex = grammar.match(
          nodeIndex = tokenizer.state.getNthChildIndex(nodeIndex, 0),
          previousSiblingIndex = TokenizerState.NONE,
          tokenizer = tokenizer
      )
      newOrOldNodeIndex = nodeIndex
    } else {
      newOrOldNodeIndex = tokenizer.state.reserve(
          grammarId = id,
          rangeStartInclusive = tokenizer.state.getInputIndex(),
          previousSiblingIndex = previousSiblingIndex
      )
      childIndex = grammar.match(
          nodeIndex = TokenizerState.NONE,
          previousSiblingIndex = TokenizerState.NONE,
          tokenizer = tokenizer
      )
      if (childIndex != TokenizerState.NONE) {
        tokenizer.state.update(
            index = newOrOldNodeIndex,
            grammarValue = TokenizerState.NONE,
            rangeEndExclusive = tokenizer.state.getInputIndex(),
            numberOfChildren = 1
        )
      }
    }
    return if (childIndex != TokenizerState.NONE) {
      newOrOldNodeIndex
    } else {
      TokenizerState.NONE
    }
  }

  override fun collect(
      parseParameters: Map<String, Any>,
      scope: ProcessScope,
      nodeIndex: Int,
      tokenizer: Tokenizer
  ) {
    val newScope = ProcessScope()
    val childIndex = tokenizer.state.getNthChildIndex(nodeIndex, 0)
    grammar.collect(
        parseParameters = parseParameters,
        scope = newScope,
        nodeIndex = childIndex,
        tokenizer = tokenizer
    )
    val cachedValue = if (newScope.transforms != null) {
      tokenizer.getScopeValue(
          nodeIndex = nodeIndex,
          scope = newScope
      )
    } else {
      null
    }
    val rangeStartInclusive = tokenizer.state.getRangeStartInclusive(nodeIndex)
    val rangeEndExclusive = tokenizer.state.getRangeEndExclusive(nodeIndex)
    val transformedText = transformFunction.invoke(
        SingleCaptureContext(
            cachedValue = cachedValue,
            _parseParameters = parseParameters,
            lookup = TreeScopeLookup(
                nodeIndex = nodeIndex,
                tokenizer = tokenizer,
                scope = newScope
            )
        )
    )
    scope.addTransform(
        Transform(
            startInclusive = rangeStartInclusive,
            endExclusive = rangeEndExclusive,
            value = transformedText
        )
    )
  }
}

internal class XOrMoreGrammar<T>(
    internal val grammar: Grammar<T>,
    internal val lowerLimit: Int
) : Grammar<T>() {
  private val charMatcher: CharMatcher? = (grammar as? CharMatcherGrammar)?.charMatcher
  private val intercept = charMatcher != null

  override fun copy(): Grammar<T> = XOrMoreGrammar(grammar, lowerLimit)

  override fun match(
      nodeIndex: Int,
      previousSiblingIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    return if (tokenizer.state.isIndexPopulated(nodeIndex)) {
      matchNextVariation(
          nodeIndex = nodeIndex,
          tokenizer = tokenizer
      )
    } else {
      matchAll(
          previousSiblingIndex = previousSiblingIndex,
          tokenizer = tokenizer
      )
    }
  }

  override fun collect(
      parseParameters: Map<String, Any>,
      scope: ProcessScope,
      nodeIndex: Int,
      tokenizer: Tokenizer
  ) {
    if (!intercept) {
      val value = tokenizer.state.getGrammarValue(nodeIndex)
      for (i in 0 until value) {
        val childIndex = tokenizer.state.getNthChildIndex(nodeIndex, i)
        grammar.collect(
            parseParameters = parseParameters,
            scope = scope,
            nodeIndex = childIndex,
            tokenizer = tokenizer
        )
      }
    }
  }

  private fun matchNextVariation(
      nodeIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    val state = tokenizer.state
    var value = state.getGrammarValue(nodeIndex)
    var numberOfChildren = state.getNumberOfChildren(nodeIndex)
    var rangeEndExclusive = state.getRangeEndExclusive(nodeIndex)
    if (value == 0) {
      // It's possible to match 0 times, so this must be accounted for
      return TokenizerState.NONE
    }
    // This will only happen if the child nodes should not be skipped
    if (numberOfChildren == value) {
      val lastChildIndex =
          state.getNthChildIndex(nodeIndex, value - 1)
      val secondToLastChildIndex =
          if (value >= 2) state.getNthChildIndex(
              nodeIndex,
              value - 2
          ) else TokenizerState.NONE
      val newMatchIndex = grammar.match(
          nodeIndex = lastChildIndex,
          previousSiblingIndex = secondToLastChildIndex,
          tokenizer = tokenizer
      )
      if (newMatchIndex == TokenizerState.NONE) {
        // Already on the last match. No need to restore, the parent can handle
        // that.
        if (value <= lowerLimit) {
          return TokenizerState.NONE
        }
        val newInputIndex =
            state.getRangeStartInclusive(lastChildIndex)
        state.restore(newInputIndex, lastChildIndex)
        numberOfChildren -= 1
        rangeEndExclusive = newInputIndex
      } else {
        if (newMatchIndex == TokenizerState.SKIP) {
          rangeEndExclusive =
              state.getRangeEndExclusive(lastChildIndex)
        }
      }
    } else {
      // Assumed to be a CharMatcherGrammar, so it would only have matched a
      // single character
      if (value <= lowerLimit) {
        return TokenizerState.NONE
      }
      rangeEndExclusive -= 1
    }
    value -= 1
    state.update(
        index = nodeIndex,
        grammarValue = value,
        rangeEndExclusive = rangeEndExclusive,
        numberOfChildren = numberOfChildren
    )
    state.setInputIndex(rangeEndExclusive)
    return nodeIndex
  }

  private fun matchAll(
      previousSiblingIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    val state = tokenizer.state
    val matcher = charMatcher
    if (matcher != null) {
      val input = tokenizer.input
      val start = state.getInputIndex()
      val length = input.length
      var pos = start
      while (pos < length && matcher.matches(input[pos])) {
        pos++
      }
      val count = pos - start
      if (count < lowerLimit) {
        return TokenizerState.NONE
      }
      val newNodeIndex = state.reserve(
          grammarId = id,
          rangeStartInclusive = start,
          previousSiblingIndex = previousSiblingIndex
      )
      state.update(
          index = newNodeIndex,
          grammarValue = count,
          rangeEndExclusive = pos,
          numberOfChildren = 0
      )
      state.setInputIndex(pos)
      return newNodeIndex
    }

    val newNodeIndex = state.reserve(
        grammarId = id,
        rangeStartInclusive = state.getInputIndex(),
        previousSiblingIndex = previousSiblingIndex
    )
    var savePoint = tokenizer.save()
    var previousChildIndex = TokenizerState.NONE
    var value = 0
    var numberOfChildren = 0
    do {
      val childIndex = grammar.match(
          tokenizer = tokenizer,
          nodeIndex = TokenizerState.NONE,
          previousSiblingIndex = previousChildIndex,
      )
      if (childIndex != TokenizerState.NONE) {
        value += 1
        // CharMatcherGrammars, for the sake of memory conservation, do not
        // count as children.
        if (childIndex != TokenizerState.SKIP) {
          if (previousChildIndex != TokenizerState.NONE) {
            state.setNextSiblingIndex(previousChildIndex, childIndex)
          }
          numberOfChildren += 1
        }
        savePoint = tokenizer.save()
        previousChildIndex = childIndex
      } else {
        tokenizer.restore(savePoint)
      }
    } while (childIndex != TokenizerState.NONE)
    return if (value >= lowerLimit) {
      state.update(
          index = newNodeIndex,
          grammarValue = value,
          rangeEndExclusive = state.getInputIndex(),
          numberOfChildren = numberOfChildren
      )
      // If enough matches were found, let the parent know where the child
      // can be found.
      newNodeIndex
    } else {
      // If not enough matches, just return the NONE flag. The parent will
      // clean up and restore.
      TokenizerState.NONE
    }
  }
}

internal class RangeGrammar<T>(
    internal val grammar: Grammar<T>,
    internal val range: IntRange
) : Grammar<T>() {
  private val charMatcher: CharMatcher? = (grammar as? CharMatcherGrammar)?.charMatcher
  private val intercept = charMatcher != null
  private val minCount = range.first
  private val maxCount = range.last

  override fun copy(): Grammar<T> = RangeGrammar(grammar, range)
  override fun match(
      nodeIndex: Int,
      previousSiblingIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    return if (tokenizer.state.isIndexPopulated(nodeIndex)) {
      matchNextVariation(
          nodeIndex = nodeIndex,
          tokenizer = tokenizer
      )
    } else {
      matchAll(
          previousSiblingIndex = previousSiblingIndex,
          tokenizer = tokenizer
      )
    }
  }

  override fun collect(
      parseParameters: Map<String, Any>,
      scope: ProcessScope,
      nodeIndex: Int,
      tokenizer: Tokenizer
  ) {
    if (!intercept) {
      val value = tokenizer.state.getGrammarValue(nodeIndex)
      for (i in 0 until value) {
        val childIndex = tokenizer.state.getNthChildIndex(nodeIndex, i)
        grammar.collect(
            parseParameters = parseParameters,
            scope = scope,
            nodeIndex = childIndex,
            tokenizer = tokenizer
        )
      }
    }
  }

  private fun matchNextVariation(
      nodeIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    val state = tokenizer.state
    var value = state.getGrammarValue(nodeIndex)
    var numberOfChildren = state.getNumberOfChildren(nodeIndex)
    var rangeEndExclusive = state.getRangeEndExclusive(nodeIndex)
    if (value == 0) {
      // It's possible to match 0 times, so this must be accounted for
      return TokenizerState.NONE
    }
    // This will only happen if the child nodes should not be skipped
    if (numberOfChildren == value) {
      val lastChildIndex =
          state.getNthChildIndex(nodeIndex, value - 1)
      val secondToLastChildIndex =
          if (value >= 2) state.getNthChildIndex(
              nodeIndex,
              value - 2
          ) else TokenizerState.NONE
      val newMatchIndex = grammar.match(
          nodeIndex = lastChildIndex,
          previousSiblingIndex = secondToLastChildIndex,
          tokenizer = tokenizer
      )
      if (newMatchIndex == TokenizerState.NONE) {
        // Already on the last allowable match. No need to restore, the parent
        // can handle that.
        if (value <= minCount) {
          return TokenizerState.NONE
        }
        val newInputIndex =
            state.getRangeStartInclusive(lastChildIndex)
        state.restore(newInputIndex, lastChildIndex)
        numberOfChildren -= 1
        rangeEndExclusive = newInputIndex
      } else {
        if (newMatchIndex == TokenizerState.SKIP) {
          rangeEndExclusive =
              state.getRangeEndExclusive(lastChildIndex)
        }
      }
    } else {
      // Assumed to be a CharMatcherGrammar, so it would only have matched a
      // single character
      if (value <= minCount) {
        return TokenizerState.NONE
      }
      rangeEndExclusive -= 1
    }
    value -= 1
    state.update(
        index = nodeIndex,
        grammarValue = value,
        rangeEndExclusive = rangeEndExclusive,
        numberOfChildren = numberOfChildren
    )
    state.setInputIndex(rangeEndExclusive)
    return nodeIndex
  }

  // TODO CURRENT: A lot of these functions are copy-pasted. Eventually these
  //  should be refactored into common methods as is possible.
  @Suppress("DuplicatedCode")
  private fun matchAll(
      previousSiblingIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    val state = tokenizer.state
    val matcher = charMatcher
    if (matcher != null) {
      val input = tokenizer.input
      val start = state.getInputIndex()
      val limit = (start + maxCount).coerceAtMost(input.length)
      var pos = start
      while (pos < limit && matcher.matches(input[pos])) {
        pos++
      }
      val count = pos - start
      if (count < minCount) {
        return TokenizerState.NONE
      }
      val newNodeIndex = state.reserve(
          grammarId = id,
          rangeStartInclusive = start,
          previousSiblingIndex = previousSiblingIndex
      )
      state.update(
          index = newNodeIndex,
          grammarValue = count,
          rangeEndExclusive = pos,
          numberOfChildren = 0
      )
      state.setInputIndex(pos)
      return newNodeIndex
    }

    val newNodeIndex = state.reserve(
        grammarId = id,
        rangeStartInclusive = state.getInputIndex(),
        previousSiblingIndex = previousSiblingIndex
    )
    var savePoint = tokenizer.save()
    var previousChildIndex = TokenizerState.NONE
    var value = 0
    var numberOfChildren = 0
    do {
      val childIndex = grammar.match(
          tokenizer = tokenizer,
          nodeIndex = TokenizerState.NONE,
          previousSiblingIndex = previousChildIndex,
      )
      if (childIndex != TokenizerState.NONE) {
        value += 1
        // CharMatcherGrammars, for the sake of memory conservation, do not
        // count as children.
        if (childIndex != TokenizerState.SKIP) {
          if (previousChildIndex != TokenizerState.NONE) {
            state.setNextSiblingIndex(previousChildIndex, childIndex)
          }
          numberOfChildren += 1
        }
        savePoint = tokenizer.save()
        previousChildIndex = childIndex
      } else {
        tokenizer.restore(savePoint)
      }
    } while (childIndex != TokenizerState.NONE && value < maxCount)
    return if (value >= minCount) {
      state.update(
          index = newNodeIndex,
          grammarValue = value,
          rangeEndExclusive = state.getInputIndex(),
          numberOfChildren = numberOfChildren
      )
      // If enough matches were found, let the parent know where the child
      // can be found.
      newNodeIndex
    } else {
      // If not enough matches, just return the NONE flag. The parent will
      // clean up and restore.
      TokenizerState.NONE
    }
  }
}

internal class OrCountGrammar<T>(
    internal val grammar: Grammar<T>,
    internal val options: Set<Int>
) : Grammar<T>() {
  private val charMatcher: CharMatcher? = (grammar as? CharMatcherGrammar)?.charMatcher
  private val intercept = charMatcher != null

  private val max = options.max()
  private val min = options.min()
  private val allowedCounts: BooleanArray? = if (max in 0..1024) {
    BooleanArray(max + 1) { it in options }
  } else null

  private fun isAllowed(count: Int): Boolean {
    val table = allowedCounts
    return if (table != null) {
      count in 0..max && table[count]
    } else {
      options.contains(count)
    }
  }

  override fun copy(): Grammar<T> = OrCountGrammar(grammar, options)

  override fun collect(
      parseParameters: Map<String, Any>,
      scope: ProcessScope,
      nodeIndex: Int,
      tokenizer: Tokenizer
  ) {
    if (!intercept) {
      val value = tokenizer.state.getGrammarValue(nodeIndex)
      for (i in 0 until value) {
        val childIndex = tokenizer.state.getNthChildIndex(nodeIndex, i)
        grammar.collect(
            parseParameters = parseParameters,
            scope = scope,
            nodeIndex = childIndex,
            tokenizer = tokenizer
        )
      }
    }
  }

  override fun match(
      nodeIndex: Int,
      previousSiblingIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    return if (tokenizer.state.isIndexPopulated(nodeIndex)) {
      matchNextVariation(
          nodeIndex = nodeIndex,
          tokenizer = tokenizer
      )
    } else {
      matchAll(
          previousSiblingIndex = previousSiblingIndex,
          tokenizer = tokenizer
      )
    }
  }

  private fun matchNextVariation(
      nodeIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    val state = tokenizer.state
    var value = state.getGrammarValue(nodeIndex)
    var numberOfChildren = state.getNumberOfChildren(nodeIndex)
    var rangeEndExclusive = state.getRangeEndExclusive(nodeIndex)
    if (value == 0) {
      // It's possible to match 0 times, so this must be accounted for
      return TokenizerState.NONE
    }
    do {
      // This will only happen if the child nodes should not be skipped
      if (numberOfChildren == value) {
        val lastChildIndex =
            state.getNthChildIndex(nodeIndex, value - 1)
        val secondToLastChildIndex =
            if (value >= 2) state.getNthChildIndex(
                nodeIndex,
                value - 2
            ) else TokenizerState.NONE
        val newMatchIndex = grammar.match(
            nodeIndex = lastChildIndex,
            previousSiblingIndex = secondToLastChildIndex,
            tokenizer = tokenizer
        )
        if (newMatchIndex == TokenizerState.NONE) {
          // Already on the last allowable match. No need to restore, the parent
          // can handle that.
          if (value <= min) {
            return TokenizerState.NONE
          }
          val newInputIndex =
              state.getRangeStartInclusive(lastChildIndex)
          state.restore(newInputIndex, lastChildIndex)
          numberOfChildren -= 1
          rangeEndExclusive = newInputIndex
        } else {
          if (newMatchIndex == TokenizerState.SKIP) {
            rangeEndExclusive =
                state.getRangeEndExclusive(lastChildIndex)
          }
        }
      } else {
        // Assumed to be a CharMatcherGrammar, so it would only have matched a
        // single character
        if (value <= min) {
          return TokenizerState.NONE
        }
        rangeEndExclusive -= 1
      }
      value -= 1
    } while (!isAllowed(value))
    state.update(
        index = nodeIndex,
        grammarValue = value,
        rangeEndExclusive = rangeEndExclusive,
        numberOfChildren = numberOfChildren
    )
    state.setInputIndex(rangeEndExclusive)
    return nodeIndex
  }

  @Suppress("DuplicatedCode")
  private fun matchAll(
      previousSiblingIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    val state = tokenizer.state
    val matcher = charMatcher
    if (matcher != null) {
      val input = tokenizer.input
      val start = state.getInputIndex()
      val limit = (start + max).coerceAtMost(input.length)
      var pos = start
      var bestCount = if (isAllowed(0)) 0 else -1
      while (pos < limit && matcher.matches(input[pos])) {
        pos++
        val count = pos - start
        if (isAllowed(count)) {
          bestCount = count
        }
      }
      if (bestCount < 0) {
        return TokenizerState.NONE
      }
      val end = start + bestCount
      val newNodeIndex = state.reserve(
          grammarId = id,
          rangeStartInclusive = start,
          previousSiblingIndex = previousSiblingIndex
      )
      state.update(
          index = newNodeIndex,
          grammarValue = bestCount,
          rangeEndExclusive = end,
          numberOfChildren = 0
      )
      state.setInputIndex(end)
      return newNodeIndex
    }

    val newNodeIndex = state.reserve(
        grammarId = id,
        rangeStartInclusive = state.getInputIndex(),
        previousSiblingIndex = previousSiblingIndex
    )
    var savePoint = tokenizer.save()
    var previousChildIndex = TokenizerState.NONE
    var value = 0
    var internalValue = 0
    var numberOfChildren = 0
    var internalNumberOfChildren = 0
    do {
      val childIndex = grammar.match(
          tokenizer = tokenizer,
          nodeIndex = TokenizerState.NONE,
          previousSiblingIndex = previousChildIndex,
      )
      if (childIndex != TokenizerState.NONE) {
        internalValue += 1
        // CharMatcherGrammars, for the sake of memory conservation, do not
        // count as children.
        if (childIndex != TokenizerState.SKIP) {
          if (previousChildIndex != TokenizerState.NONE) {
            state.setNextSiblingIndex(previousChildIndex, childIndex)
          }
          internalNumberOfChildren += 1
        }
        previousChildIndex = childIndex
        if (isAllowed(internalValue)) {
          savePoint = tokenizer.save()
          value = internalValue
          numberOfChildren = internalNumberOfChildren
        }
      } else {
        tokenizer.restore(savePoint)
      }
    } while (childIndex != TokenizerState.NONE && value < max)
    return if (value >= min) {
      state.update(
          index = newNodeIndex,
          grammarValue = value,
          rangeEndExclusive = state.getInputIndex(),
          numberOfChildren = numberOfChildren
      )
      // If enough matches were found, let the parent know where the child
      // can be found.
      newNodeIndex
    } else {
      // If not enough matches, just return the NONE flag. The parent will
      // clean up and restore.
      TokenizerState.NONE
    }
  }
}
