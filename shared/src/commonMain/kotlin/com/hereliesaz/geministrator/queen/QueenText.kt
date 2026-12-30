package com.hereliesaz.geministrator.queen

import kotlinx.serialization.Serializable

@Serializable
private data class TextLine(val raw: String, val max: Int)

/**
 * Text from the run made safe to show on a line of the queen's: one line, control and hidden
 * direction characters gone, markup characters and links neutralised, capped at [max] with an ellipsis.
 */
internal fun queenText(raw: String, max: Int): String = askQueenRules("text.line", TextLine(raw, max))

/** A name or other short value used inside a sentence. */
internal fun queenSlot(raw: String, max: Int = 40): String = queenText(raw, max)

/** A quoted line: longer than a slot, still one safe line. */
internal fun queenQuoteText(raw: String, max: Int): String = queenText(raw, max)

/** A stable id from the state a note stands for: no clock, no randomness. */
internal fun queenNoteId(vararg parts: String): String = askQueenRules("text.noteId", parts.toList())
