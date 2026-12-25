package info.rowesk.triptych

import org.junit.Assert.*
import org.junit.Test

class ExportNamesTest {
    @Test fun feedbackNamesTheActualCharactersAndProposalsAlwaysPassValidation() {
        assertEquals("Give your album a name.", nameFeedback("  "))
        assertEquals("Remove / and : from the name.", nameFeedback("Day/1:"))
        assertEquals("Day1", proposedAlbumName("Day/1:"))
        assertEquals("Remove the leading dot and the trailing dot from the name.", nameFeedback(".Day."))
        for (raw in listOf("...", ". .Day. .", "*?<>|", "A\u0000B", "🍋".repeat(31), "夏".repeat(41))) {
            assertNotNull(nameFeedback(raw))
            val fixed = proposedAlbumName(raw)
            assertNull(albumProblem(fixed))
            assertEquals(fixed, fixed.toByteArray().decodeToString())
        }
        assertEquals("🍋".repeat(30), proposedAlbumName("🍋".repeat(31)))
        assertEquals("夏".repeat(40), proposedAlbumName("夏".repeat(41)))
        assertNull(nameFeedback("Amalfi · 夏"))
    }

    @Test fun galleryNameKeepsTheActualSuffixAndNeverUsesPathCharacters() {
        assertEquals("Trip.html", galleryFilename("../:"))
        assertEquals("Leeds 2026.html", galleryFilename("Leeds /2026"))
        assertEquals("海 (2).html", galleryFilename("海 (2)"))
        val maximum = "🍋".repeat(30)
        assertEquals("$maximum (2).html", galleryFilename("$maximum (2)"))
        assertNotEquals(galleryFilename(maximum), galleryFilename("$maximum (2)"))
    }
}
