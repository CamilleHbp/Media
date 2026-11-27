package ac.mdiq.podcini.ui.screens

import androidx.compose.ui.unit.Density
import org.junit.Assert.assertArrayEquals
import org.junit.Test

class LibraryIndexArrangementTest {
    private fun positions(height: Int, headers: Int, categories: Int, vararg sizes: Int): IntArray {
        val result = IntArray(sizes.size)
        with(LibraryIndexArrangement(headers, categories)) {
            with(Density(1f)) { arrange(height, sizes, result) }
        }
        return result
    }

    @Test fun cardsUseEqualSpaceAboveAndBelow() {
        assertArrayEquals(intArrayOf(0, 200, 700), positions(800, 1, 1, 100, 400, 100))
    }

    @Test fun listRowsStayTogetherWithPinsAndEmptyState() {
        assertArrayEquals(intArrayOf(0, 80, 240, 300, 360, 540, 600),
            positions(700, 2, 3, 80, 40, 60, 60, 60, 60, 100))
    }

    @Test fun overflowRemovesExtraSpaceWithoutShrinkingContent() {
        assertArrayEquals(intArrayOf(0, 100, 500), positions(400, 1, 1, 100, 400, 100))
    }

    @Test fun exactFitNeedsNoExtraSpace() {
        assertArrayEquals(intArrayOf(0, 100, 500), positions(600, 1, 1, 100, 400, 100))
    }
}
