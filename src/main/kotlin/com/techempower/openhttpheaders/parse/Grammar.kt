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

  internal open val skipsNode: Boolean
    get() = false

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
  override val skipsNode: Boolean
    get() = grammar.skipsNode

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
    grammar.collect(
        parseParameters = parseParameters,
        scope = scope,
        nodeIndex = nodeIndex,
        tokenizer = tokenizer
    )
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

  override val skipsNode: Boolean
    get() = true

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
  private val interceptFirst = first.skipsNode
  private val interceptSecond = second.skipsNode
  private val childCount = (if (!interceptFirst) 1 else 0) + (if (!interceptSecond) 1 else 0)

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
      val relativeIndex = if (!interceptFirst) 1 else 0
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
    val state = tokenizer.state
    val firstIndex = if (!interceptFirst) {
      state.getNthChildIndex(nodeIndex, 0)
    } else TokenizerState.SKIP
    val secondIndex = if (!interceptSecond) {
      val relativeIndex = if (!interceptFirst) 1 else 0
      state.getNthChildIndex(nodeIndex, relativeIndex)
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
      state.update(
          index = nodeIndex,
          grammarValue = TokenizerState.NONE,
          rangeEndExclusive = state.getInputIndex(),
          numberOfChildren = childCount
      )
      return nodeIndex
    }
    // If `first` is a single-char node-skipping grammar, it has no further variations.
    if (interceptFirst) {
      return TokenizerState.NONE
    }
    // Restore back to the end of `first` (dropping `second`'s subtree if any)
    // so `first` can try its next variation and `second` will match fresh.
    val inputIndexToRestore = state.getRangeEndExclusive(firstIndex)
    if (!interceptSecond) {
      state.restore(
          inputIndex = inputIndexToRestore,
          blockIndex = secondIndex
      )
    } else {
      state.setInputIndex(inputIndexToRestore)
    }
    return findNextMatch(
        nodeIndex = nodeIndex,
        firstIndex = firstIndex,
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
        tokenizer = tokenizer
    )
  }

  private fun findNextMatch(
      nodeIndex: Int,
      firstIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    var newFirstIndex = firstIndex
    var newSecondIndex: Int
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
          nodeIndex = TokenizerState.NONE,
          previousSiblingIndex = if (newFirstIndex >= 0) newFirstIndex else TokenizerState.NONE,
          tokenizer = tokenizer
      )
      if (newSecondIndex == TokenizerState.NONE) {
        // Since `first` is going to have to retry, roll back anything `second` wrote.
        tokenizer.restore(savePoint)
      } else if (newFirstIndex >= 0 && newSecondIndex >= 0) {
        tokenizer.state.setNextSiblingIndex(newFirstIndex, newSecondIndex)
      }
    } while (newSecondIndex == TokenizerState.NONE)
    tokenizer.state.update(
        index = nodeIndex,
        grammarValue = TokenizerState.NONE,
        rangeEndExclusive = tokenizer.state.getInputIndex(),
        numberOfChildren = childCount
    )
    return nodeIndex
  }
}

internal class OrGrammar(
    internal val a: Grammar<*>,
    internal val b: Grammar<*>
) : Grammar<String>() {
  private val aIntercept = a.skipsNode
  private val bIntercept = b.skipsNode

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
    val childIndex = if (!grammar.skipsNode) {
      tokenizer.state.getNthChildIndex(nodeIndex, 0)
    } else TokenizerState.SKIP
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
    val state = tokenizer.state
    val originalValue = state.getGrammarValue(nodeIndex)
    var value = originalValue
    var newChildIndex = TokenizerState.NONE

    if (originalValue == 0) {
      if (!aIntercept) {
        val aIndex = state.getNthChildIndex(nodeIndex, 0)
        newChildIndex = a.match(
            nodeIndex = aIndex,
            previousSiblingIndex = TokenizerState.NONE,
            tokenizer = tokenizer
        )
      }
      if (newChildIndex == TokenizerState.NONE) {
        // `a` has no further variations; roll back to the start of this Or node
        // and try `b` fresh.
        value = 1
        val startInput = state.getRangeStartInclusive(nodeIndex)
        if (!aIntercept) {
          val aIndex = state.getNthChildIndex(nodeIndex, 0)
          state.restore(inputIndex = startInput, blockIndex = aIndex)
        } else {
          state.setInputIndex(startInput)
        }
        newChildIndex = b.match(
            nodeIndex = TokenizerState.NONE,
            previousSiblingIndex = TokenizerState.NONE,
            tokenizer = tokenizer
        )
      }
    } else if (!bIntercept) {
      val bIndex = state.getNthChildIndex(nodeIndex, 0)
      newChildIndex = b.match(
          nodeIndex = bIndex,
          previousSiblingIndex = TokenizerState.NONE,
          tokenizer = tokenizer
      )
    }

    if (newChildIndex == TokenizerState.NONE) {
      return TokenizerState.NONE
    }
    state.update(
        index = nodeIndex,
        grammarValue = value,
        rangeEndExclusive = state.getInputIndex(),
        numberOfChildren = if (newChildIndex != TokenizerState.SKIP) 1 else 0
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
  private val intercept = ref.skipsNode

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
  private val intercept = grouped.skipsNode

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
  private val intercept = grammar.skipsNode

  private val compiled: CompiledGrammar<T> by lazy(LazyThreadSafetyMode.PUBLICATION) {
    CompiledGrammar.compile(this)
  }

  override fun parse(input: String, parseParameters: Map<String, Any>): T {
    return compiled.parse(input, parseParameters)
  }

  internal fun parseTree(
      input: String,
      parseParameters: Map<String, Any> = mapOf()
  ): T {
    return Tokenizer.withPooled(input) { tokenizer ->
      var matchIndex = match(
          nodeIndex = TokenizerState.NONE,
          previousSiblingIndex = TokenizerState.NONE,
          tokenizer = tokenizer
      )
      var maxPos = tokenizer.state.getInputIndex()
      while (matchIndex != TokenizerState.NONE && tokenizer.state.getInputIndex() != input.length) {
        matchIndex = match(
            nodeIndex = matchIndex,
            previousSiblingIndex = TokenizerState.NONE,
            tokenizer = tokenizer
        )
        val pos = tokenizer.state.getInputIndex()
        if (pos > maxPos) maxPos = pos
      }
      if (matchIndex == TokenizerState.NONE || tokenizer.state.getInputIndex() != input.length) {
        throw ProcessingException(
            "Could not fully parse \"$input\", parsed up to position $maxPos."
        )
      }
      collectValue(
          parseParameters = parseParameters,
          nodeIndex = matchIndex,
          tokenizer = tokenizer
      )
    }
  }

  override fun copy(): Grammar<T> = CaptureGrammar(grammar, captureFunction)

  override fun match(
      nodeIndex: Int,
      previousSiblingIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    return matchSingleChildWrapper(
        wrapperId = id,
        child = grammar,
        skipsChildNode = intercept,
        nodeIndex = nodeIndex,
        previousSiblingIndex = previousSiblingIndex,
        tokenizer = tokenizer
    )
  }

  private fun collectValue(
      parseParameters: Map<String, Any>,
      nodeIndex: Int,
      tokenizer: Tokenizer,
      parentScope: ProcessScope? = null
  ): T {
    val newScope = ProcessScope()
    val childIndex = if (!intercept) {
      tokenizer.state.getNthChildIndex(nodeIndex, 0)
    } else {
      TokenizerState.SKIP
    }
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
  private val intercept = grammar.skipsNode

  override fun copy(): Grammar<String> =
      TransformGrammar(grammar, transformFunction)

  override fun match(
      nodeIndex: Int,
      previousSiblingIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    return matchSingleChildWrapper(
        wrapperId = id,
        child = grammar,
        skipsChildNode = intercept,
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
    val newScope = ProcessScope()
    val childIndex = if (!intercept) {
      tokenizer.state.getNthChildIndex(nodeIndex, 0)
    } else {
      TokenizerState.SKIP
    }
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

private fun matchSingleChildWrapper(
    wrapperId: Int,
    child: Grammar<*>,
    skipsChildNode: Boolean,
    nodeIndex: Int,
    previousSiblingIndex: Int,
    tokenizer: Tokenizer
): Int {
  val state = tokenizer.state
  val childIndex: Int
  val targetNodeIndex: Int
  if (state.isIndexPopulated(nodeIndex)) {
    if (skipsChildNode) {
      return TokenizerState.NONE
    }
    childIndex = child.match(
        nodeIndex = state.getNthChildIndex(nodeIndex, 0),
        previousSiblingIndex = TokenizerState.NONE,
        tokenizer = tokenizer
    )
    targetNodeIndex = nodeIndex
  } else {
    targetNodeIndex = state.reserve(
        grammarId = wrapperId,
        rangeStartInclusive = state.getInputIndex(),
        previousSiblingIndex = previousSiblingIndex
    )
    childIndex = child.match(
        nodeIndex = TokenizerState.NONE,
        previousSiblingIndex = TokenizerState.NONE,
        tokenizer = tokenizer
    )
  }
  if (childIndex == TokenizerState.NONE) {
    return TokenizerState.NONE
  }
  state.update(
      index = targetNodeIndex,
      grammarValue = TokenizerState.NONE,
      rangeEndExclusive = state.getInputIndex(),
      numberOfChildren = if (childIndex != TokenizerState.SKIP) 1 else 0
  )
  return targetNodeIndex
}

internal abstract class RepetitionGrammar<T>(
    internal val grammar: Grammar<T>
) : Grammar<T>() {
  private val charMatcher: CharMatcher? = (grammar as? CharMatcherGrammar)?.charMatcher
  private val skipsChildNode: Boolean = grammar.skipsNode

  protected abstract val minCount: Int
  protected abstract val maxCount: Int
  protected open val isContiguous: Boolean
    get() = true

  protected abstract fun isAllowed(count: Int): Boolean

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
    if (!skipsChildNode) {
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

  private fun matchAll(
      previousSiblingIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    val matcher = charMatcher
    if (matcher != null) {
      return matchAllCharMatcher(matcher, previousSiblingIndex, tokenizer)
    }
    if (skipsChildNode) {
      return matchAllSkippedChild(previousSiblingIndex, tokenizer)
    }
    val state = tokenizer.state
    val newNodeIndex = state.reserve(
        grammarId = id,
        rangeStartInclusive = state.getInputIndex(),
        previousSiblingIndex = previousSiblingIndex
    )
    val count = extendGreedy(
        startCount = 0,
        startPrevChildIndex = TokenizerState.NONE,
        tokenizer = tokenizer
    )
    if (isAllowed(count)) {
      state.update(
          index = newNodeIndex,
          grammarValue = count,
          rangeEndExclusive = state.getInputIndex(),
          numberOfChildren = count
      )
      return newNodeIndex
    }
    if (count == 0) {
      return TokenizerState.NONE
    }
    state.update(
        index = newNodeIndex,
        grammarValue = count,
        rangeEndExclusive = state.getInputIndex(),
        numberOfChildren = count
    )
    return matchNextVariation(
        nodeIndex = newNodeIndex,
        tokenizer = tokenizer
    )
  }

  private fun matchAllCharMatcher(
      matcher: CharMatcher,
      previousSiblingIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    val state = tokenizer.state
    val input = tokenizer.input
    val start = state.getInputIndex()
    val length = input.length
    val limit = if (maxCount == Int.MAX_VALUE) {
      length
    } else {
      val end = start + maxCount
      if (end < 0 || end > length) length else end
    }
    var pos = start
    val bestCount: Int
    if (isContiguous) {
      while (pos < limit && matcher.matches(input[pos])) {
        pos++
      }
      val count = pos - start
      bestCount = if (count >= minCount) count else -1
    } else {
      var best = if (isAllowed(0)) 0 else -1
      while (pos < limit && matcher.matches(input[pos])) {
        pos++
        val count = pos - start
        if (isAllowed(count)) {
          best = count
        }
      }
      bestCount = best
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

  private fun matchAllSkippedChild(
      previousSiblingIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    val state = tokenizer.state
    val start = state.getInputIndex()
    var count = 0
    var bestCount = if (isAllowed(0)) 0 else -1
    var bestEnd = start
    while (count < maxCount) {
      val iterStart = state.getInputIndex()
      val childIndex = grammar.match(
          nodeIndex = TokenizerState.NONE,
          previousSiblingIndex = TokenizerState.NONE,
          tokenizer = tokenizer
      )
      if (childIndex == TokenizerState.NONE) {
        state.setInputIndex(iterStart)
        break
      }
      count += 1
      val iterEnd = state.getInputIndex()
      if (isAllowed(count)) {
        bestCount = count
        bestEnd = iterEnd
      }
      if (maxCount == Int.MAX_VALUE && count >= minCount && iterEnd == iterStart) {
        break
      }
    }
    if (bestCount < 0) {
      return TokenizerState.NONE
    }
    val newNodeIndex = state.reserve(
        grammarId = id,
        rangeStartInclusive = start,
        previousSiblingIndex = previousSiblingIndex
    )
    state.update(
        index = newNodeIndex,
        grammarValue = bestCount,
        rangeEndExclusive = bestEnd,
        numberOfChildren = 0
    )
    state.setInputIndex(bestEnd)
    return newNodeIndex
  }

  private fun extendGreedy(
      startCount: Int,
      startPrevChildIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    val state = tokenizer.state
    var count = startCount
    var prevChildIndex = startPrevChildIndex
    while (count < maxCount) {
      val iterStart = state.getInputIndex()
      val savePoint = tokenizer.save()
      val childIndex = grammar.match(
          nodeIndex = TokenizerState.NONE,
          previousSiblingIndex = prevChildIndex,
          tokenizer = tokenizer
      )
      if (childIndex == TokenizerState.NONE) {
        tokenizer.restore(savePoint)
        break
      }
      if (prevChildIndex != TokenizerState.NONE) {
        state.setNextSiblingIndex(prevChildIndex, childIndex)
      }
      count += 1
      prevChildIndex = childIndex
      if (maxCount == Int.MAX_VALUE && count >= minCount && state.getInputIndex() == iterStart) {
        break
      }
    }
    return count
  }

  private fun matchNextVariation(
      nodeIndex: Int,
      tokenizer: Tokenizer
  ): Int {
    val state = tokenizer.state
    var value = state.getGrammarValue(nodeIndex)
    if (value == 0) {
      return TokenizerState.NONE
    }
    if (skipsChildNode) {
      var nextCount = value - 1
      while (nextCount >= minCount && !isAllowed(nextCount)) {
        nextCount -= 1
      }
      if (nextCount < minCount) {
        return TokenizerState.NONE
      }
      val newEnd = state.getRangeStartInclusive(nodeIndex) + nextCount
      state.update(
          index = nodeIndex,
          grammarValue = nextCount,
          rangeEndExclusive = newEnd,
          numberOfChildren = 0
      )
      state.setInputIndex(newEnd)
      return nodeIndex
    }

    while (value > 0) {
      val lastChildIndex = state.getNthChildIndex(nodeIndex, value - 1)
      val prevChildIndex = if (value >= 2) {
        state.getNthChildIndex(nodeIndex, value - 2)
      } else {
        TokenizerState.NONE
      }
      val lastChildStart = state.getRangeStartInclusive(lastChildIndex)
      val newMatchIndex = grammar.match(
          nodeIndex = lastChildIndex,
          previousSiblingIndex = prevChildIndex,
          tokenizer = tokenizer
      )
      if (newMatchIndex != TokenizerState.NONE) {
        val newChildEnd = state.getInputIndex()
        value = if (maxCount == Int.MAX_VALUE && value >= minCount && newChildEnd == lastChildStart) {
          value
        } else {
          extendGreedy(
              startCount = value,
              startPrevChildIndex = lastChildIndex,
              tokenizer = tokenizer
          )
        }
        state.update(
            index = nodeIndex,
            grammarValue = value,
            rangeEndExclusive = state.getInputIndex(),
            numberOfChildren = value
        )
        if (isAllowed(value)) {
          return nodeIndex
        }
      } else {
        state.restore(lastChildStart, lastChildIndex)
        value -= 1
        state.update(
            index = nodeIndex,
            grammarValue = value,
            rangeEndExclusive = lastChildStart,
            numberOfChildren = value
        )
        if (isAllowed(value)) {
          return nodeIndex
        }
      }
    }
    return TokenizerState.NONE
  }
}

internal class XOrMoreGrammar<T>(
    grammar: Grammar<T>,
    internal val lowerLimit: Int
) : RepetitionGrammar<T>(grammar) {
  override val minCount: Int = lowerLimit
  override val maxCount: Int = Int.MAX_VALUE
  override fun isAllowed(count: Int): Boolean = count >= lowerLimit

  override fun copy(): Grammar<T> = XOrMoreGrammar(grammar, lowerLimit)
}

internal class RangeGrammar<T>(
    grammar: Grammar<T>,
    internal val range: IntRange
) : RepetitionGrammar<T>(grammar) {
  override val minCount: Int = range.first
  override val maxCount: Int = range.last
  override fun isAllowed(count: Int): Boolean = count in minCount..maxCount

  override fun copy(): Grammar<T> = RangeGrammar(grammar, range)
}

internal class OrCountGrammar<T>(
    grammar: Grammar<T>,
    internal val options: Set<Int>
) : RepetitionGrammar<T>(grammar) {
  override val minCount: Int = options.min()
  override val maxCount: Int = options.max()
  override val isContiguous: Boolean = (maxCount - minCount + 1) == options.size

  private val allowedCounts: BooleanArray? = if (maxCount in 0..1024) {
    BooleanArray(maxCount + 1) { it in options }
  } else null

  override fun isAllowed(count: Int): Boolean {
    val table = allowedCounts
    return if (table != null) {
      count in 0..maxCount && table[count]
    } else {
      options.contains(count)
    }
  }

  override fun copy(): Grammar<T> = OrCountGrammar(grammar, options)
}
