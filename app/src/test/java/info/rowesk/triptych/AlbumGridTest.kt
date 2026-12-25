package info.rowesk.triptych

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntRect
import org.junit.Assert.*
import org.junit.Test

class AlbumGridTest {
    @Test fun sparseAlbumsUseTheActualGridWindow() {
        assertEquals(1, albumColumns(379, 650, 1f, 1))
        assertEquals(1, albumColumns(379, 650, 1f, 2))
        assertEquals(2, albumColumns(379, 260, 1f, 2))
        assertEquals(2, albumColumns(379, 650, 1f, 3))
        assertEquals(2, albumColumns(379, 650, 1f, 4))
        assertEquals(5, albumColumns(768, 960, 1f, 20))
    }

    @Test fun largeTextGetsAnEntireCaptionRow() {
        for (width in listOf(288, 328, 379)) {
            assertEquals(2, albumColumns(width, 490, 1f, 100))
            assertEquals(1, albumColumns(width, 490, 1.5f, 100))
            assertEquals(1, albumColumns(width, 490, 2f, 100))
        }
    }

    @Test fun edgeScrollRampsAndStopsBeyondTheGrid() {
        assertEquals(0f, edgeSpeed(-1f, 600))
        assertEquals(0f, edgeSpeed(601f, 600))
        assertEquals(0f, edgeSpeed(300f, 600))
        assertTrue(edgeSpeed(20f, 600) < edgeSpeed(55f, 600))
        assertTrue(edgeSpeed(580f, 600) > edgeSpeed(545f, 600))
        assertEquals(-edgeSpeed(20f, 600), edgeSpeed(580f, 600), .001f)
    }

    @Test fun gutterChoosesAdjacentCellWithoutTreatingTheEndAsAPhoto() {
        val left = IntRect(0, 0, 100, 100)
        val right = IntRect(108, 0, 208, 100)
        val between = Offset(106f, 50f)
        assertTrue(dropDistance(between, right) < dropDistance(between, left))
        assertEquals(0f, dropDistance(Offset(32f, 19f), left))
        assertTrue(dropDistance(Offset(160f, 130f), right) > 8f * 8f)
    }

    @Test fun datesExcludeUnknownAndNeverInventATimeForAnAssignedDay() {
        val assigned = Photo("a", 0, dateSource = DateSource.TRIP_DAY)
        val captured = Photo("b", 0, dateSource = DateSource.CAPTURE)
        val missing = Photo("c", 0)
        assertEquals(assigned.caption(), assigned.whenTaken())
        assertTrue(captured.whenTaken().contains(":"))
        assertEquals("Date unknown", missing.whenTaken())
        assertEquals(captured.time.localDate().displayDate(), manualAlbum(listOf(missing, assigned, captured)).dateLabel())
    }
}
