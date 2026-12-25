package info.rowesk.triptych

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class ReminderTest {
    private val date = LocalDate.of(2027, 3, 28)
    private val event = Reminder(date.minusDays(6), date, date.atTime(18, 0))

    @Test fun acceptsOnlyFutureDaytimeRemindersForValidDates() {
        val now = date.atTime(7, 30)
        assertTrue(event.valid(now))
        assertTrue(event.copy(at = date.atTime(8, 0)).valid(now))
        assertFalse(event.copy(at = date.atTime(7, 59)).valid(now))
        assertFalse(event.copy(at = date.atTime(21, 0)).valid(now))
        assertFalse(event.valid(event.at))
        assertFalse(event.valid(event.at.plusMinutes(1)))
        assertFalse(event.copy(from = date.plusDays(1)).valid(now))
    }

    @Test fun limitsDeliveryToOneRecentDaytimeNotification() {
        assertFalse(event.due(event.at.minusSeconds(1)))
        assertTrue(event.due(event.at))
        assertTrue(event.due(event.at.plusMinutes(119)))
        assertFalse(event.due(event.at.plusHours(2)))
        assertFalse(event.due(event.at.plusDays(1)))
        assertFalse(event.copy(delivered = true).due(event.at))
        assertFalse(event.copy(at = date.atTime(20, 59)).due(date.atTime(21, 0)))
    }

    @Test fun codesContainOnlyScreenNames() {
        Step.entries.forEach { page -> assertEquals("TRIP-" + page.name, diagnosticCode(page)) }
    }
}
