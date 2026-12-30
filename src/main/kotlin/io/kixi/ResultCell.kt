package io.kixi

import io.kixi.text.ParseException
import io.kixi.uom.Quantity
import io.kixi.uom.Unit
import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext

/**
 * What a [ResultCell] works out. As in spreadsheets, only numbers and quantities count: empty cells and text are passed
 * over. Without any, the result is null, but for [COUNT]. A [CellError] among them is the result.
 */
enum class CellFunction {
    /** Whole numbers give a Long, a Float or Double among them a Double, a Dec otherwise a Dec. */
    SUM,
    MEAN,
    MIN,
    MAX,

    /** How many numbers and quantities there are. */
    COUNT;

    /**
     * @throws IllegalArgumentException for numbers mixed with quantities
     * @throws io.kixi.uom.IncompatibleUnitsException for quantities that don't go together, such as grams and meters
     */
    fun of(values: Iterable<Any?>): Any? {
        values.firstOrNull { it is CellError }?.let { return it }
        val found = values.filter { it is Number || it is Quantity<*> }
        if (this == COUNT) return found.size
        if (found.isEmpty()) return null
        val numbers = found.filterIsInstance<Number>()
        require(numbers.isEmpty() || numbers.size == found.size) { "Numbers and quantities can't be put together" }
        return if (numbers.isEmpty()) ofQuantities(found) else ofNumbers(numbers)
    }

    private fun ofNumbers(numbers: List<Number>): Number {
        val floating = numbers.any { it is Double || it is Float }
        return when (this) {
            SUM -> if (floating) numbers.sumOf { it.toDouble() } else exact(numbers)
            MEAN ->
                if (numbers.none { it is BigDecimal } || floating) numbers.sumOf { it.toDouble() } / numbers.size
                else dec(exact(numbers)).divide(BigDecimal(numbers.size), MathContext.DECIMAL128)
            MIN -> if (floating) numbers.minBy { it.toDouble() } else numbers.minBy(::dec)
            else -> if (floating) numbers.maxBy { it.toDouble() } else numbers.maxBy(::dec)
        }
    }

    /** A Long for whole numbers, unless it doesn't fit one. */
    private fun exact(numbers: List<Number>): Number {
        val sum = numbers.sumOf(::dec)
        return if (numbers.any { it is BigDecimal }) sum else try { sum.longValueExact() } catch (_: ArithmeticException) { sum }
    }

    private fun dec(number: Number): BigDecimal = when (number) {
        is BigDecimal -> number
        is BigInteger -> BigDecimal(number)
        else -> BigDecimal.valueOf(number.toLong())
    }

    @Suppress("UNCHECKED_CAST")
    private fun ofQuantities(found: List<Any?>): Quantity<*> {
        val quantities = found as List<Quantity<Unit>>
        return when (this) {
            SUM -> quantities.reduce { sum, it -> sum + it }
            MEAN -> quantities.reduce { sum, it -> sum + it } / BigDecimal(quantities.size)
            MIN -> quantities.reduce { least, it -> if (it < least) it else least }
            else -> quantities.reduce { most, it -> if (it > most) it else most }
        }
    }
}

/** What a cell has in place of a value that can't be worked out, and why. */
data class CellError(val message: String)

/**
 * A [cell] that shows what [function] gives for the cells [from] which it is worked out, such as the sum below a line of
 * numbers. It holds no value: [valueIn] works it out from what is in a grid now, so it is right after every change.
 * [formula] is what to save.
 *
 * ```kotlin
 * val total = ResultCell.of(CellLine.of(Coordinate.parse("B2"), CellDirection.DOWN, 5), CellFunction.SUM, grid)
 * total.toString()     // "B7 = sum(B2:B6)"
 * total.formula        // "=sum(B2:B6)"
 * total.valueIn(grid)
 * ```
 *
 * @throws IllegalArgumentException if [cell] is one of those it is worked out from
 */
data class ResultCell(val cell: Coordinate, val function: CellFunction, val from: CellSet) {
    init {
        require(cell !in from) { "${cell.toSheetNotation()} can't be worked out from itself: $from" }
    }

    /** How it is worked out, as text in the cell that [parse] reads: `=sum(B2:B6)`. */
    val formula: String get() = "=${function.name.lowercase()}($from)"

    /** What it shows now. For results that are worked out from other results, see [valuesIn]. */
    fun valueIn(grid: Grid<*>): Any? = function.of(grid[from])

    /**
     * This result after [count] rows were inserted above number [at]. Rows right between it and the cells above that it is
     * worked out from become part of those, so that a total has what is added at the end of its line.
     */
    fun afterRowsInserted(at: Int, count: Int = 1): ResultCell = ResultCell(
        if (cell.y >= at) cell.down(count) else cell,
        from.mapAreas { it.resized(it.columns, it.rows.inserted(at, count, joins = cell.y == at && cell.x in it.columns)) }!!,
    )

    /** The same for columns, and a result on the right. */
    fun afterColumnsInserted(at: Int, count: Int = 1): ResultCell = ResultCell(
        if (cell.x >= at) cell.right(count) else cell,
        from.mapAreas { it.resized(it.columns.inserted(at, count, joins = cell.x == at && cell.y in it.rows), it.rows) }!!,
    )

    /** This result after the rows [gone] were deleted. Null when it was in one, or all that it is worked out from. */
    fun afterRowsDeleted(gone: IntRange): ResultCell? {
        if (cell.y in gone) return null
        return ResultCell(cell.up(gone.count { it < cell.y }), from.mapAreas { area -> area.rows.deleted(gone)?.let { area.resized(area.columns, it) } } ?: return null)
    }

    fun afterColumnsDeleted(gone: IntRange): ResultCell? {
        if (cell.x in gone) return null
        return ResultCell(cell.left(gone.count { it < cell.x }), from.mapAreas { area -> area.columns.deleted(gone)?.let { area.resized(it, area.rows) } } ?: return null)
    }

    private fun ResultCell(cell: Coordinate, from: CellSet) = ResultCell(cell, function, from)

    private fun IntRange.inserted(at: Int, count: Int, joins: Boolean): IntRange =
        (if (first >= at) first + count else first)..(if (last >= at || joins && last == at - 1) last + count else last)

    private fun IntRange.deleted(gone: IntRange): IntRange? {
        val left = count { it !in gone }
        val start = first - gone.count { it < first }
        return if (left == 0) null else start until start + left
    }

    override fun toString(): String = "${cell.toSheetNotation()} = ${formula.drop(1)}"

    companion object {
        private val FORMULA = Regex("""=\s*([A-Za-z]+)\s*\((.*)\)""")

        /**
         * Reads the [formula] that is in [cell]. Capitals don't matter, and `average` is another name for the mean.
         *
         * @throws ParseException if it isn't one, or uses the cell that it is in
         */
        @JvmStatic
        fun parse(cell: Coordinate, formula: String): ResultCell {
            val (name, cells) = FORMULA.matchEntire(formula.trim())?.destructured
                ?: throw ParseException("Not a formula such as =sum(B2:B6): '$formula'", index = 0)
            val function = CellFunction.entries.find { it.name.equals(name, ignoreCase = true) }
                ?: CellFunction.MEAN.takeIf { name.equals("average", ignoreCase = true) }
                ?: throw ParseException("There is no function '$name'", index = 0)
            val from = CellSet.parse(cells)
            if (cell in from) throw ParseException("${cell.toSheetNotation()} can't be worked out from itself: '$formula'", index = 0)
            return ResultCell(cell, function, from)
        }

        /**
         * What all of the [results] of a grid show now, also those worked out from others, such as the total of some
         * subtotals. One that can't be worked out has a [CellError]: it goes round in a circle, uses a cell outside of the
         * grid, or puts together what doesn't go together.
         */
        @JvmStatic
        fun valuesIn(grid: Grid<*>, results: Iterable<ResultCell>): Map<Coordinate, Any?> {
            val byCell = results.associateBy { it.cell }
            val values = LinkedHashMap<Coordinate, Any?>()
            val open = HashSet<Coordinate>()
            fun value(cell: Coordinate): Any? {
                val result = byCell[cell] ?: return if (cell.x < grid.width && cell.y < grid.height) grid[cell]
                    else CellError("There is no cell ${cell.toSheetNotation()}")
                if (cell in values) return values[cell]
                if (!open.add(cell)) return CellError("${cell.toSheetNotation()} is worked out from itself")
                val value = try {
                    // Looked for first, since a formula can name far more cells than there are.
                    val missing = result.from.areas.filter { it.columns.last >= grid.width || it.rows.last >= grid.height }
                        .firstNotNullOfOrNull { area -> area.firstOrNull { (it.x >= grid.width || it.y >= grid.height) && it !in byCell } }
                    if (missing != null) value(missing) else result.function.of(result.from.map(::value))
                } catch (e: RuntimeException) {
                    CellError(e.message ?: "Can't be worked out")
                }
                open -= cell
                values[cell] = value
                return value
            }
            byCell.keys.forEach(::value)
            return values
        }

        /**
         * The result at the bottom of a vertical [line] or at the right of a horizontal one, whichever way it was drawn:
         * in its last cell when that is empty in [grid], otherwise in the one after, which may be just outside of the grid.
         */
        @JvmStatic
        fun of(line: CellLine, function: CellFunction, grid: Grid<*>): ResultCell {
            val rest = line.without(line.last)
            return if (rest.isNotEmpty() && grid[line.last] == null) ResultCell(line.last, function, CellSet.of(rest.single()))
            else ResultCell(line.next, function, CellSet.of(line))
        }

        /**
         * The result of a line, or one below each column of a block. They go in the block's last row when that is empty.
         * When its last column is empty, there is one for each row in that, and one of all in the corner where both are.
         * Columns and rows that have only text get none.
         */
        @JvmStatic
        fun allOf(area: CellArea, function: CellFunction, grid: Grid<*>): List<ResultCell> {
            if (area is CellLine) return listOf(of(area, function, grid))
            val (left, right) = area.columns.first to area.columns.last
            val (top, bottom) = area.rows.first to area.rows.last
            fun hasOnlyText(cells: Iterable<Coordinate>) = cells.mapNotNull { grid[it] }.let { found -> found.isNotEmpty() && found.none(::isNumber) }
            // What the last row and column say about a row or column of words, such as "Total", doesn't matter.
            val atBottom = area.columns.none { x -> !hasOnlyText(area.resized(x..x, top until bottom)) && grid[x, bottom] != null }
            val atRight = area.rows.none { y -> !hasOnlyText(area.resized(left until right, y..y)) && grid[right, y] != null }
            val columns = left..if (atRight) right - 1 else right
            val rows = top..if (atBottom) bottom - 1 else bottom
            fun result(x: Int, y: Int, columns: IntRange, rows: IntRange): ResultCell? {
                val from = area.resized(columns, rows)
                return if (hasOnlyText(from)) null else ResultCell(Coordinate.standard(x, y, area.start.z), function, CellSet.of(from))
            }
            return listOfNotNull(
                *(if (atBottom || !atRight) columns.map { result(it, rows.last + 1, it..it, rows) } else emptyList()).toTypedArray(),
                *(if (atRight) rows.map { result(right, it, columns, it..it) } else emptyList()).toTypedArray(),
                if (atBottom && atRight) result(right, bottom, columns, rows) else null,
            )
        }

        private fun isNumber(value: Any?) = value is Number || value is Quantity<*>

        /**
         * The result that [cell] is most likely meant to have, as the Sum button of a spreadsheet guesses it: of the
         * numbers right above it, up to the first cell without one, or else of those on its left. Null without any.
         */
        @JvmStatic
        fun guess(cell: Coordinate, function: CellFunction, grid: Grid<*>): ResultCell? {
            fun numbers(direction: CellDirection): CellLine? {
                fun at(steps: Int): Coordinate? {
                    val x = cell.x + direction.dx * steps
                    val y = cell.y + direction.dy * steps
                    return if (x in 0 until grid.width && y in 0 until grid.height) Coordinate.standard(x, y) else null
                }
                val found = generateSequence(1) { it + 1 }.map(::at).takeWhile { it != null && isNumber(grid[it]) }.toList()
                return if (found.isEmpty()) null else CellLine(found.last()!!, found.first()!!)
            }
            return (numbers(CellDirection.UP) ?: numbers(CellDirection.LEFT))?.let { ResultCell(cell, function, CellSet.of(it)) }
        }
    }
}
