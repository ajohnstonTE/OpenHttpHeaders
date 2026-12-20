package com.techempower.openhttpheaders.parse

// Partially inspired by Guava: https://github.com/google/guava/blob/master/guava/src/com/google/common/net/MediaType.java#L1089
internal class Tokenizer(
    val input: String,
    val state: TokenizerState = TokenizerStateImpl()
) {

  fun hasNext(): Boolean = input.length > state.getInputIndex()

  fun peek(): Char = input[state.getInputIndex()]

  fun advance() {
    state.setInputIndex(state.getInputIndex() + 1)
  }

  fun save(): TokenizerSavePoint = state.save()

  fun restore(savePoint: TokenizerSavePoint) {
    state.restore(savePoint)
  }

  fun getScopeValue(
      nodeIndex: Int,
      scope: ProcessScope
  ): String {
    val originalStartInclusive = state.getRangeStartInclusive(nodeIndex)
    val originalEndExclusive = state.getRangeEndExclusive(nodeIndex)
    val transforms = scope.transforms
    if (transforms == null || transforms.isEmpty()) {
      return input.substring(originalStartInclusive, originalEndExclusive)
    }

    val stringBuilder = StringBuilder(originalEndExclusive - originalStartInclusive)
    var index = originalStartInclusive
    val transformCount = transforms.size
    for (i in 0 until transformCount) {
      val transform = transforms[i]
      if (index != transform.startInclusive) {
        stringBuilder.append(input, index, transform.startInclusive)
      }
      stringBuilder.append(transform.value)
      index = transform.endExclusive
    }
    if (index != originalEndExclusive) {
      stringBuilder.append(input, index, originalEndExclusive)
    }
    val value = stringBuilder.toString()

    // Update effective transformed text for all groups and refs in this scope.
    val groupCount = scope.groupCount
    if (groupCount > 0) {
      val groupIndexes = scope.groupIndexes!!
      for (i in 0 until groupCount) {
        applyTransformsToNode(groupIndexes[i], originalStartInclusive, transforms, value, scope)
      }
    }
    val refCount = scope.refCount
    if (refCount > 0) {
      val refIndexes = scope.refIndexes!!
      for (i in 0 until refCount) {
        applyTransformsToNode(refIndexes[i], originalStartInclusive, transforms, value, scope)
      }
    }
    return value
  }

  private fun applyTransformsToNode(
      targetNodeIndex: Int,
      originalStartInclusive: Int,
      transforms: List<Transform>,
      transformedScopeValue: String,
      scope: ProcessScope
  ) {
    // Preserve transformed text already recorded by a child CaptureGrammar's own scope.
    if (scope.getTransformedText(targetNodeIndex) != null) {
      return
    }
    val origStart = state.getRangeStartInclusive(targetNodeIndex)
    val origEnd = state.getRangeEndExclusive(targetNodeIndex)
    var startInclusive = origStart - originalStartInclusive
    var endExclusive = origEnd - originalStartInclusive
    for (i in 0 until transforms.size) {
      val transform = transforms[i]
      if (transform.endExclusive <= origStart && transform.startInclusive < origStart) {
        startInclusive += transform.offset
        endExclusive += transform.offset
      } else if (transform.startInclusive >= origStart && transform.endExclusive <= origEnd) {
        endExclusive += transform.offset
      }
    }
    scope.setTransformedText(
        targetNodeIndex,
        transformedScopeValue.substring(startInclusive, endExclusive)
    )
  }

  companion object {
    internal val reusableState = ThreadLocal.withInitial { ReusableStateSlot() }

    internal inline fun <R> withPooled(input: String, block: (Tokenizer) -> R): R {
      val slot = reusableState.get()
      if (!slot.inUse) {
        slot.inUse = true
        slot.state.reset()
        try {
          return block(Tokenizer(input, slot.state))
        } finally {
          slot.inUse = false
        }
      }
      return block(Tokenizer(input))
    }

    internal class ReusableStateSlot {
      val state = TokenizerStateImpl(initialCapacity = 512)
      var inUse = false
    }
  }
}

internal class Transform(
    val startInclusive: Int,
    val endExclusive: Int,
    val value: String
) {
  val offset: Int = value.length - (endExclusive - startInclusive)
}
