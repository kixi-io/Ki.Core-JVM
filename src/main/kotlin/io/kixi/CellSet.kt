package io.kixi

/**
 * An [origin] cell, and the lines and single cells added to it. It says which cells are selected, and which ones a
 * [ResultCell] is worked out from, for user interfaces, data and scripts alike.
 *
 * It starts as one cell. Lines go from the origin or from anywhere else, and may cross:
 *
 * ```kotlin
 * val cells = CellSet.of("B2")
 *     .down(5)         // B2:B6
 *     .right(3)        // B2:D2
 *     .add("F9")       // one more cell
 *
 * cells.toString()     // "B2:B6, B2:D2, F9"
 * grid[cells]          // what is in them
 * grid.sum(cells)
 * ```
 *
 * It never changes: each function gives a new one. The origin is always the start of the first of the [lines], so
 * reading back what [toString] writes gives an equal one.
 *
 * @property lines in the order they were added. Single cells are lines of one.
 */
class CellSet private constructor(val lines: List<CellLine>) : Iterable<Coordinate> {

    /** The cell it started from. */
    val origin: Coordinate get() = lines.first().start

    /** Each cell once, also those where lines cross, in the order they were added. */
    val cells: Set<Coordinate> by lazy { lines.flatMapTo(LinkedHashSet()) { it } }

    val size: Int get() = cells.size

    operator fun contains(cell: Coordinate): Boolean = lines.any { cell in it }

    override fun iterator(): Iterator<Coordinate> = cells.iterator()

    /** With [line] too. It takes the place of what it covers, such as the origin when that is still alone. */
    fun add(line: CellLine): CellSet {
        if (lines.any { line in it }) return this
        val first = lines.first()
        val others = lines.drop(1).filter { it !in line }
        return CellSet(if (first in line && line.start == origin) listOf(line) + others else listOf(first) + others + listOf(line))
    }

    fun add(cell: Coordinate): CellSet = add(CellLine(cell))

    /** With the cells and lines in [text], such as `"F9"` or `"D2:D6, F9"`. */
    fun add(text: String): CellSet = parse(text).lines.fold(this, CellSet::add)

    /** With a line of [length] cells that starts at [from], which is one of them. */
    @JvmOverloads
    fun addLine(direction: CellDirection, length: Int, from: Coordinate = origin): CellSet =
        add(CellLine.of(from, direction, length))

    /** With a line of [length] cells that goes down from the origin, which is the first of them. */
    fun down(length: Int): CellSet = addLine(CellDirection.DOWN, length)
    fun up(length: Int): CellSet = addLine(CellDirection.UP, length)
    fun right(length: Int): CellSet = addLine(CellDirection.RIGHT, length)
    fun left(length: Int): CellSet = addLine(CellDirection.LEFT, length)

    /**
     * With what dragging from one cell to another selects: the line between them, or, when they are in different rows
     * and columns, the vertical lines side by side that fill the space between them.
     */
    fun addDrag(from: Coordinate, to: Coordinate): CellSet {
        if (from.x == to.x || from.y == to.y) return add(CellLine(from, to))
        val columns = if (from.x < to.x) from.x..to.x else from.x downTo to.x
        return columns.fold(this) { set, x -> set.add(CellLine(Coordinate.standard(x, from.y, from.z), Coordinate.standard(x, to.y, from.z))) }
    }

    /**
     * Without [cell]. A line that it was in the middle of becomes two. Without the origin, the first cell left is the
     * new origin. The last cell can't be removed.
     */
    fun remove(cell: Coordinate): CellSet {
        val left = lines.flatMap { it.without(cell) }
        return if (left.isEmpty() || cell !in this) this else of(left)
    }

    /** What Ctrl- or Cmd-clicking [cell] does: adds it, or removes it when it is in here. */
    fun toggle(cell: Coordinate): CellSet = if (cell in this) remove(cell) else add(cell)

    /** With all of each of the [merged] cells that a part of is in here. */
    fun withWhole(merged: Iterable<CoordinateRange>): CellSet =
        merged.filter { area -> cells.any { it in area } }.fold(this) { set, area -> set.addDrag(area.topLeft, area.bottomRight) }

    override fun equals(other: Any?): Boolean = other is CellSet && lines == other.lines
    override fun hashCode(): Int = lines.hashCode()

    /** The lines and cells in sheet notation, such as `B2:B6, F9`. */
    override fun toString(): String = lines.joinToString(", ")

    companion object {
        @JvmStatic
        fun of(origin: Coordinate): CellSet = CellSet(listOf(CellLine(origin)))

        /** The set of one cell, such as `"B2"`. */
        @JvmStatic
        fun of(origin: String): CellSet = of(Coordinate.parse(origin))

        /**
         * Reads what [toString] writes.
         *
         * @throws io.kixi.text.ParseException if a part of it isn't a cell or a line of them
         */
        @JvmStatic
        fun parse(text: String): CellSet = of(text.split(",").map { CellLine.parse(it) })

        private fun of(lines: List<CellLine>): CellSet = lines.drop(1).fold(CellSet(lines.take(1)), CellSet::add)
    }
}
