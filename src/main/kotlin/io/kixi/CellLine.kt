package io.kixi

import io.kixi.text.ParseException

/** The four ways a [CellLine] can go. */
enum class CellDirection(val dx: Int, val dy: Int) {
    UP(0, -1),
    DOWN(0, 1),
    LEFT(-1, 0),
    RIGHT(1, 0);

    val isVertical: Boolean get() = dx == 0
}

/**
 * A line of cells: those next to each other from [start] up, down, left or right to [end]. A single cell is a line of
 * one.
 *
 * ```kotlin
 * CellLine.parse("B2:B6")                                             // down, 5 cells
 * CellLine.of(Coordinate.parse("B2"), CellDirection.RIGHT, length = 3) // B2:D2
 * ```
 *
 * It knows which way it was drawn, so `B2:B6` and `B6:B2` aren't equal, though they have the same cells.
 *
 * @throws IllegalArgumentException if the two cells are in different rows and different columns
 */
data class CellLine(val start: Coordinate, val end: Coordinate = start) : Iterable<Coordinate> {
    init {
        require(start.x == end.x || start.y == end.y) {
            "A line of cells goes up, down, left or right, not from ${start.toSheetNotation()} to ${end.toSheetNotation()}"
        }
        require(start.z == end.z) { "A line of cells stays at one depth" }
    }

    val length: Int get() = maxOf(maxX - minX, maxY - minY) + 1
    val isCell: Boolean get() = start == end

    /** The way it goes from [start]. A single cell goes [down][CellDirection.DOWN], as most lines do. */
    val direction: CellDirection
        get() = when {
            end.y < start.y -> CellDirection.UP
            end.x < start.x -> CellDirection.LEFT
            end.x > start.x -> CellDirection.RIGHT
            else -> CellDirection.DOWN
        }

    /** The same cells from top to bottom, or from left to right. */
    val forward: CellLine get() = if (end < start) CellLine(end, start) else this

    /** The cell below a vertical line, or on the right of a horizontal one, whichever way it was drawn. */
    val next: Coordinate get() = forward.let { if (it.direction.isVertical) it.end.down() else it.end.right() }

    private val minX get() = minOf(start.x, end.x)
    private val maxX get() = maxOf(start.x, end.x)
    private val minY get() = minOf(start.y, end.y)
    private val maxY get() = maxOf(start.y, end.y)

    operator fun contains(cell: Coordinate): Boolean =
        cell.x in minX..maxX && cell.y in minY..maxY && cell.z == start.z

    operator fun contains(line: CellLine): Boolean = line.start in this && line.end in this

    /** What is left of it without [cell]: up to two lines, which go the same way. */
    fun without(cell: Coordinate): List<CellLine> {
        if (cell !in this) return listOf(this)
        val (dx, dy) = direction.let { it.dx to it.dy }
        return listOfNotNull(
            if (cell == start) null else CellLine(start, cell.offset(-dx, -dy)),
            if (cell == end) null else CellLine(cell.offset(dx, dy), end),
        )
    }

    /** The cells, from [start] to [end]. */
    override fun iterator(): Iterator<Coordinate> {
        val direction = direction
        return (0 until length).asSequence().map { start.offset(direction.dx * it, direction.dy * it) }.iterator()
    }

    /** As spreadsheets write it, such as `B2:B6`, or `B2` for a single cell. */
    override fun toString(): String =
        if (isCell) start.toSheetNotation() else "${start.toSheetNotation()}:${end.toSheetNotation()}"

    companion object {
        /** The line of [length] cells from [start], which is one of them. */
        @JvmStatic
        fun of(start: Coordinate, direction: CellDirection, length: Int): CellLine {
            require(length >= 1) { "A line has at least one cell, not $length" }
            return CellLine(start, start.offset(direction.dx * (length - 1), direction.dy * (length - 1)))
        }

        /**
         * Reads what [toString] writes, or the same with `..` as Ki ranges have it.
         *
         * @throws ParseException if it isn't a cell or a line of them
         */
        @JvmStatic
        fun parse(text: String): CellLine {
            val ends = text.split("..", ":").map { Coordinate.parse(it) }
            if (ends.size > 2) throw ParseException("A line of cells has two ends: '$text'", index = 0)
            return try {
                CellLine(ends.first(), ends.last())
            } catch (e: IllegalArgumentException) {
                throw ParseException(e.message ?: "Not a line of cells: '$text'", index = 0)
            }
        }
    }
}
