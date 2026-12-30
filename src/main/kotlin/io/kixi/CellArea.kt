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
 * What going from one cell to another selects: a [CellLine] in the same row or column, and a [CellBlock] otherwise.
 *
 * It knows where it was started and which way it went, so `B2:B6` and `B6:B2` aren't equal, though they have the same
 * cells.
 */
sealed interface CellArea : Iterable<Coordinate> {
    val start: Coordinate
    val end: Coordinate

    /** The zero-based columns it is in, from left to right. */
    val columns: IntRange get() = minOf(start.x, end.x)..maxOf(start.x, end.x)

    /** The zero-based rows it is in, from top to bottom. */
    val rows: IntRange get() = minOf(start.y, end.y)..maxOf(start.y, end.y)

    val width: Int get() = columns.last - columns.first + 1
    val height: Int get() = rows.last - rows.first + 1

    operator fun contains(cell: Coordinate): Boolean = cell.x in columns && cell.y in rows && cell.z == start.z
    operator fun contains(area: CellArea): Boolean = area.start in this && area.end in this

    /** The area of these [columns] and [rows] that goes the same way as this one. */
    fun resized(columns: IntRange, rows: IntRange): CellArea {
        val (left, right) = if (start.x <= end.x) columns.first to columns.last else columns.last to columns.first
        val (top, bottom) = if (start.y <= end.y) rows.first to rows.last else rows.last to rows.first
        return of(Coordinate.standard(left, top, start.z), Coordinate.standard(right, bottom, start.z))
    }

    /** What is left of it without [cell]: up to two lines, or four parts of a block. The one with the [start] is first. */
    fun without(cell: Coordinate): List<CellArea> {
        if (cell !in this) return listOf(this)
        val row = cell.y..cell.y
        return listOf(
            columns to (rows.first until cell.y), (columns.first until cell.x) to row,
            (cell.x + 1..columns.last) to row, columns to (cell.y + 1..rows.last),
        ).filter { (columns, rows) -> !columns.isEmpty() && !rows.isEmpty() }
            .map { (columns, rows) -> resized(columns, rows) }.sortedBy { start !in it }
    }

    /** The cells from [start] to [end], one row after the other. */
    override fun iterator(): Iterator<Coordinate> {
        fun way(from: Int, to: Int) = if (from <= to) from..to else from downTo to
        return way(start.y, end.y).asSequence().flatMap { y -> way(start.x, end.x).asSequence().map { x -> Coordinate.standard(x, y, start.z) } }.iterator()
    }

    companion object {
        @JvmStatic
        fun of(start: Coordinate, end: Coordinate): CellArea =
            if (start.x == end.x || start.y == end.y) CellLine(start, end) else CellBlock(start, end)

        /**
         * Reads an area as spreadsheets write it, such as `B2`, `B2:B6` or `B2:D6`, or with `..` as Ki ranges have it.
         *
         * @throws ParseException if it isn't one
         */
        @JvmStatic
        fun parse(text: String): CellArea {
            val ends = text.split("..", ":").map { Coordinate.parse(it) }
            if (ends.size > 2) throw ParseException("An area of cells has two ends: '$text'", index = 0)
            return of(ends.first(), ends.last())
        }
    }
}

/**
 * A line of cells: those next to each other from [start] up, down, left or right to [end]. A single cell is a line of
 * one.
 *
 * ```kotlin
 * CellLine.of(Coordinate.parse("B2"), CellDirection.DOWN, length = 5) // B2:B6
 * ```
 *
 * @throws IllegalArgumentException if the two cells are in different rows and different columns
 */
data class CellLine(override val start: Coordinate, override val end: Coordinate = start) : CellArea {
    init {
        require(start.x == end.x || start.y == end.y) {
            "A line of cells goes up, down, left or right, not from ${start.toSheetNotation()} to ${end.toSheetNotation()}"
        }
        require(start.z == end.z) { "A line of cells stays at one depth" }
    }

    val length: Int get() = maxOf(width, height)
    val isCell: Boolean get() = start == end

    /** The way it goes from [start]. A single cell goes [down][CellDirection.DOWN], as most lines do. */
    val direction: CellDirection
        get() = when {
            end.y < start.y -> CellDirection.UP
            end.x < start.x -> CellDirection.LEFT
            end.x > start.x -> CellDirection.RIGHT
            else -> CellDirection.DOWN
        }

    /** The lowest cell of a vertical line, or the one furthest right of a horizontal one, whichever way it was drawn. */
    val last: Coordinate get() = maxOf(start, end)

    /** The cell after the [last]. */
    val next: Coordinate get() = if (direction.isVertical) last.down() else last.right()

    /** As spreadsheets write it, such as `B2:B6`, or `B2` for a single cell. */
    override fun toString(): String = if (isCell) start.toSheetNotation() else "${start.toSheetNotation()}:${end.toSheetNotation()}"

    companion object {
        /** The line of [length] cells from [start], which is one of them. */
        @JvmStatic
        fun of(start: Coordinate, direction: CellDirection, length: Int): CellLine {
            require(length >= 1) { "A line has at least one cell, not $length" }
            return CellLine(start, start.offset(direction.dx * (length - 1), direction.dy * (length - 1)))
        }
    }
}

/**
 * A rectangle of cells, from the corner it was started at to the opposite one, in any of the four diagonal directions.
 *
 * @throws IllegalArgumentException if the two cells are in one row or column, which is a [CellLine]
 */
data class CellBlock(override val start: Coordinate, override val end: Coordinate) : CellArea {
    init {
        require(start.x != end.x && start.y != end.y) { "${start.toSheetNotation()}:${end.toSheetNotation()} is a line, not a block" }
        require(start.z == end.z) { "A block of cells stays at one depth" }
    }

    /** The two corners as spreadsheets write them, such as `B2:D6`. */
    override fun toString(): String = "${start.toSheetNotation()}:${end.toSheetNotation()}"
}
