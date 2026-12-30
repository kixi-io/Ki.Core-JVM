package io.kixi

/**
 * An [origin] cell, and the lines, blocks and single cells added to it. It says which cells are selected, and which ones
 * a [ResultCell] is worked out from, for user interfaces, data and scripts alike.
 *
 * It starts as one cell. The others go from the origin or from anywhere else, and may cross:
 *
 * ```kotlin
 * val cells = CellSet.of("B2")
 *     .down(5)         // B2:B6
 *     .right(3)        // B2:D2
 *     .add("F9")       // one more cell
 *     .add("H2:J4")    // a block
 *
 * cells.toString()     // "B2:B6, B2:D2, F9, H2:J4"
 * grid[cells]          // what is in them
 * grid.sum(cells)
 * ```
 *
 * It never changes: each function gives a new one. The origin is always the start of the first of the [areas], so
 * reading back what [toString] writes gives an equal one.
 *
 * @property areas the lines and blocks in the order they were added. Single cells are lines of one.
 */
class CellSet private constructor(val areas: List<CellArea>) : Iterable<Coordinate> {

    /** The cell it started from. */
    val origin: Coordinate get() = areas.first().start

    /** Each cell once, also those where lines cross, in the order they were added. */
    val cells: Set<Coordinate> by lazy { areas.flatMapTo(LinkedHashSet()) { it } }

    val size: Int get() = cells.size

    operator fun contains(cell: Coordinate): Boolean = areas.any { cell in it }

    override fun iterator(): Iterator<Coordinate> = cells.iterator()

    /** With [area] too. It takes the place of what it covers, such as the origin when that is still alone. */
    fun add(area: CellArea): CellSet {
        if (areas.any { area in it }) return this
        val first = areas.first()
        val others = areas.drop(1).filter { it !in area }
        return CellSet(if (first in area && area.start == origin) listOf(area) + others else listOf(first) + others + listOf(area))
    }

    fun add(cell: Coordinate): CellSet = add(CellLine(cell))

    /** With the line or block that dragging from one cell to another selects. */
    fun add(from: Coordinate, to: Coordinate): CellSet = add(CellArea.of(from, to))

    /** With what is in [text], such as `"F9"` or `"D2:D6, F9"`. */
    fun add(text: String): CellSet = parse(text).areas.fold(this, CellSet::add)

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
     * Without [cell]. What is left of a line or block that it was in becomes several. Without the origin, the first cell
     * left is the new origin. The last cell can't be removed.
     */
    fun remove(cell: Coordinate): CellSet {
        val left = areas.flatMap { it.without(cell) }
        return if (left.isEmpty() || cell !in this) this else of(left)
    }

    /** What Ctrl- or Cmd-clicking [cell] does: adds it, or removes it when it is in here. */
    fun toggle(cell: Coordinate): CellSet = if (cell in this) remove(cell) else add(cell)

    /** With each line and block made as large as it takes to have all of each of the [merged] cells that it has a part of. */
    fun withWhole(merged: Iterable<CoordinateRange>): CellSet = of(areas.map { area ->
        var grown = area
        do {
            val before = grown
            for (it in merged) if (it.minX <= grown.columns.last && it.maxX >= grown.columns.first && it.minY <= grown.rows.last && it.maxY >= grown.rows.first) {
                grown = grown.resized(minOf(it.minX, grown.columns.first)..maxOf(it.maxX, grown.columns.last), minOf(it.minY, grown.rows.first)..maxOf(it.maxY, grown.rows.last))
            }
        } while (grown != before)
        grown
    })

    /** With what [change] makes of each area, or without it where that is null. Null when nothing is left. */
    internal fun mapAreas(change: (CellArea) -> CellArea?): CellSet? = areas.mapNotNull(change).takeIf { it.isNotEmpty() }?.let(::of)

    override fun equals(other: Any?): Boolean = other is CellSet && areas == other.areas
    override fun hashCode(): Int = areas.hashCode()

    /** As spreadsheets write it, such as `B2:B6, F9`. */
    override fun toString(): String = areas.joinToString(", ")

    companion object {
        @JvmStatic
        fun of(origin: Coordinate): CellSet = CellSet(listOf(CellLine(origin)))

        @JvmStatic
        fun of(area: CellArea): CellSet = CellSet(listOf(area))

        /** The set of what is in [text]: a cell to start from, such as `"B2"`, or any that [toString] writes. */
        @JvmStatic
        fun of(text: String): CellSet = parse(text)

        /**
         * Reads what [toString] writes.
         *
         * @throws io.kixi.text.ParseException if a part of it isn't a cell, a line or a block
         */
        @JvmStatic
        fun parse(text: String): CellSet = of(text.split(",").map { CellArea.parse(it) })

        private fun of(areas: List<CellArea>): CellSet = areas.drop(1).fold(CellSet(areas.take(1)), CellSet::add)
    }
}
