package io.kixi

import io.kixi.text.ParseException
import io.kixi.uom.Quantity
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlin.random.Random

class CellSetTest : FunSpec({
    fun cell(text: String) = Coordinate.parse(text)
    fun line(text: String) = CellLine.parse(text)
    fun Iterable<Coordinate>.names() = joinToString(" ") { it.toSheetNotation() }

    context("lines") {
        test("go four ways from their first cell") {
            CellDirection.entries.map { CellLine.of(cell("C3"), it, 3).names() } shouldContainExactly
                listOf("C3 C2 C1", "C3 C4 C5", "C3 B3 A3", "C3 D3 E3")
            CellDirection.entries.map { CellLine.of(cell("C3"), it, 3).direction } shouldBe CellDirection.entries
            CellLine.of(cell("C3"), CellDirection.UP, 1).isCell shouldBe true
        }

        test("don't go diagonally or out of the sheet") {
            shouldThrow<IllegalArgumentException> { CellLine(cell("A1"), cell("B2")) }
            shouldThrow<IllegalArgumentException> { CellLine.of(cell("B2"), CellDirection.UP, 3) }
            shouldThrow<ParseException> { line("A1:B2") }
            shouldThrow<ParseException> { line("A1:A2..A3") }
        }

        test("end below or at the right, whichever way they are drawn") {
            listOf("B2:B6", "B6:B2", "B2:D2", "D2:B2", "B2").map { line(it).next.toSheetNotation() } shouldBe
                listOf("B7", "B7", "E2", "E2", "B3")
        }
    }

    context("sets") {
        test("grow from an origin") {
            val set = CellSet.of("B2").down(5).right(3).add("F9")
            set.toString() shouldBe "B2:B6, B2:D2, F9"
            set.origin shouldBe cell("B2")
            set.names() shouldBe "B2 B3 B4 B5 B6 C2 D2 F9"
        }

        test("take lines from elsewhere and keep the origin") {
            val set = CellSet.of("B2").addLine(CellDirection.UP, 2, from = cell("D4")).add("B1:B4")
            set.toString() shouldBe "B2, D4:D3, B1:B4"
            set.origin shouldBe cell("B2")
            set.size shouldBe 6
        }

        test("lose a cell from the middle of a line") {
            val set = CellSet.parse("B2:B6, D2")
            set.toggle(cell("B4")).toString() shouldBe "B2:B3, B5:B6, D2"
            set.toggle(cell("B4")).toggle(cell("B4")).cells shouldBe set.cells
            set.remove(cell("B2")).origin shouldBe cell("B3")
            CellSet.of("B2").remove(cell("B2")) shouldBe CellSet.of("B2")
        }

        test("a drag across rows and columns is lines side by side") {
            CellSet.of("B2").addDrag(cell("B2"), cell("D4")).toString() shouldBe "B2:B4, C2:C4, D2:D4"
            CellSet.of("D4").addDrag(cell("D4"), cell("B2")).toString() shouldBe "D4:D2, C4:C2, B4:B2"
        }

        test("take in the whole of merged cells") {
            val merged = listOf(cell("B3")..cell("C4"), cell("E1")..cell("E2"))
            CellSet.parse("B1:B3").withWhole(merged).cells shouldBe
                listOf("B1", "B2", "B3", "B4", "C3", "C4").map(::cell).toSet()
        }

        test("made at random keep their promises") {
            val random = Random(7)
            fun cell() = Coordinate.standard(random.nextInt(8), random.nextInt(8))
            repeat(2000) {
                val origin = cell()
                var set = CellSet.of(origin)
                val expected = mutableSetOf(origin)
                repeat(random.nextInt(12)) {
                    val from = cell()
                    val to = cell()
                    when (random.nextInt(4)) {
                        0 -> { set = set.addDrag(from, to); expected += (from..to) }
                        1 -> CellLine(from, Coordinate.standard(from.x, to.y)).let { set = set.add(it); expected += it }
                        2 -> { set = set.toggle(from); if (from !in expected) expected += from else if (expected.size > 1) expected -= from }
                        else -> { set = set.remove(from); if (expected.size > 1) expected -= from }
                    }
                    set.cells shouldBe expected
                    (set.origin in expected) shouldBe true
                    (CellSet.parse(set.toString()) == set) shouldBe true
                }
            }
        }
    }

    context("results") {
        val sheet = Grid.fromRows<Any>(
            listOf("Item", "Jan", "Feb", null),
            listOf("Tea", 3, 1.5, null),
            listOf("Milk", 4, 2.0, null),
            listOf("Rice", 5, 2.5, null),
            listOf("Total", null, null, null),
        )

        test("a line ending in an empty cell has its sum there") {
            val sum = ResultCell.of(line("B2:B5"), CellFunction.SUM, sheet)
            sum.toString() shouldBe "B5 = sum(B2:B4)"
            sum.valueIn(sheet) shouldBe 12L
            ResultCell.of(line("B5:B2"), CellFunction.SUM, sheet).toString() shouldBe "B5 = sum(B4:B2)"
        }

        test("a full line has its sum in the next cell") {
            ResultCell.of(line("B2:B4"), CellFunction.SUM, sheet).toString() shouldBe "B5 = sum(B2:B4)"
            ResultCell.of(line("B2:C2"), CellFunction.SUM, sheet).run { toString() to valueIn(sheet) } shouldBe ("D2 = sum(B2:C2)" to 4.5)
        }

        test("is guessed from the numbers above, or else on the left") {
            ResultCell.guess(cell("C5"), CellFunction.MEAN, sheet)!!.run { toString() to valueIn(sheet) } shouldBe ("C5 = mean(C2:C4)" to 2.0)
            ResultCell.guess(cell("D3"), CellFunction.SUM, sheet).toString() shouldBe "D3 = sum(B3:C3)"
            ResultCell.guess(cell("B6"), CellFunction.SUM, sheet) shouldBe null
        }

        test("follow what is in the grid") {
            val grid = Grid.fromRows(listOf(1), listOf(2), listOf(null))
            val sum = ResultCell(cell("A3"), CellFunction.SUM, CellSet.parse("A1:A2"))
            grid[0, 0] = 40
            sum.valueIn(grid) shouldBe 42L
            grid.sum(grid.cells("A1").down(2)) shouldBe 42L
        }

        test("are saved as formulas") {
            val sum = ResultCell(cell("B7"), CellFunction.SUM, CellSet.parse("B2:B6, D2"))
            sum.formula shouldBe "=sum(B2:B6, D2)"
            ResultCell.parse(cell("B7"), sum.formula) shouldBe sum
            ResultCell.parse(cell("B7"), " = SUM( b2:b6,D2 ) ") shouldBe sum
            ResultCell.parse(cell("B7"), "=average(b2..b6)").formula shouldBe "=mean(B2:B6)"
            listOf("=total(B2)", "sum(B2)", "=sum()", "=sum(B7)", "=sum(A1:B2)").forEach {
                shouldThrow<ParseException> { ResultCell.parse(cell("B7"), it) }
            }
        }

        test("can be worked out from other results, but not in a circle") {
            val grid = Grid.fromRows<Any>(listOf(1, 2, null), listOf(3, 4, null), listOf(null, null, null))
            fun values(vararg formulas: Pair<String, String>) =
                ResultCell.valuesIn(grid, formulas.map { (at, formula) -> ResultCell.parse(cell(at), formula) }).mapKeys { it.key.toSheetNotation() }
            values("C3" to "=sum(A3:B3)", "A3" to "=sum(A1:A2)", "B3" to "=sum(B1:B2)") shouldBe mapOf("A3" to 4L, "B3" to 6L, "C3" to 10L)
            values("A3" to "=sum(B3)", "B3" to "=sum(A3)", "C3" to "=sum(A1:B1)").mapValues { it.value is CellError } shouldBe
                mapOf("A3" to true, "B3" to true, "C3" to false)
            values("A3" to "=sum(A9)")["A3"] shouldBe CellError("There is no cell A9")
        }

        test("aren't worked out from themselves") {
            shouldThrow<IllegalArgumentException> { ResultCell(cell("A2"), CellFunction.SUM, CellSet.parse("A1:A3")) }
        }

        test("count a cell where lines cross once") {
            CellFunction.SUM.of(sheet[CellSet.parse("B2:B4, A3:C3")]) shouldBe 14.0
        }

        test("keep whole numbers, decimals and quantities exact") {
            CellFunction.SUM.of(listOf(Long.MAX_VALUE, 1)) shouldBe Long.MAX_VALUE.toBigDecimal() + 1.toBigDecimal()
            CellFunction.SUM.of(listOf("0.1".toBigDecimal(), "0.2".toBigDecimal(), 1)) shouldBe "1.3".toBigDecimal()
            CellFunction.SUM.of(listOf(Quantity.parse("2g"), Quantity.parse("500mg"))) shouldBe Quantity.parse("2500mg")
            CellFunction.MAX.of(listOf(Quantity.parse("2g"), Quantity.parse("500mg"))) shouldBe Quantity.parse("2g")
            CellFunction.MIN.of(listOf(3, 1.5, null, "x")) shouldBe 1.5
            CellFunction.COUNT.of(listOf(3, null, "x", 4)) shouldBe 2
            CellFunction.SUM.of(listOf(null, "x")) shouldBe null
            shouldThrow<IllegalArgumentException> { CellFunction.SUM.of(listOf(1, Quantity.parse("2g"))) }
        }
    }
})
