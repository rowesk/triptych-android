package info.rowesk.triptych

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate

class HomeTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val t get() = ui.activity.trip

    private fun openHome() {
        ui.waitUntil(15_000) { t.progress.isEmpty() }
        ui.runOnIdle { t.go(Step.WELCOME) }
    }

    @Test fun welcomeExplainsLinkedAlbumsAndOffersBothSources() {
        openHome()
        ui.onNodeWithText("without copying photos", substring = true).assertExists()
        ui.onNodeWithText("Your originals stay put.", substring = true).assertExists()
        ui.onNodeWithText("Choose photos myself").performScrollTo().assertHasClickAction()
        ui.onNodeWithText("Find my holiday").performScrollTo().performClick()
        ui.runOnIdle { assertEquals(Step.SOURCE, t.page) }
    }

    @Test fun searchAndAlbumWithSameCountAndDatesStayDistinct() {
        openHome()
        val source = Photo("content://triptych.test/unfinished", LocalDate.of(1968, 7, 10).start())
        val draft = source.copy(uri = "content://triptych.test/draft")
        val reading = Candidate(source, 1, 100, 1.0, "digest")
        ui.runOnIdle {
            t.album = Album(listOf(Moment(listOf(Frame(draft, "Draft photo")))))
            t.draftTitle = "A day in July"
            t.hasDraft = true
            t.imports.update(listOf(source), emptyList(), listOf(reading), selectPhotos(listOf(reading)), false)
            t.previews = listOf(Preview(source, byteArrayOf(1)))
            t.hasImport = true
            t.draftUpdatedAt = 100L
            t.importUpdatedAt = 200L
        }
        val items = ui.onAllNodes(hasText("Unfinished search") or hasText("A day in July"))
        items[0].assertTextEquals("Unfinished search")
        ui.runOnIdle { t.draftUpdatedAt = 300L }
        items[0].assertTextEquals("A day in July")
        ui.onAllNodesWithText("1968", substring = true).assertCountEquals(2)
        ui.onAllNodesWithText("1 photo", substring = true).assertCountEquals(2)
        ui.onNodeWithText("Unfinished search").assertExists()
        ui.onNodeWithText("Review photos").assertHasClickAction()
        ui.onNodeWithText("Continue editing").assertHasClickAction()
        ui.runOnIdle { t.excluded = setOf(source.uri) }
        ui.onNodeWithText("0 photos").assertExists()
        ui.runOnIdle { t.excluded = emptySet() }
        for (action in listOf("Discard unfinished search", "Choose another trip")) {
            ui.onNodeWithText(action).performScrollTo().performClick()
            ui.onNodeWithText("Triptych will keep “A day in July”.").assertExists()
            ui.onNodeWithText(ui.activity.getString(android.R.string.cancel)).performClick()
            ui.runOnIdle { assertTrue(t.hasDraft && t.hasImport) }
        }
        ui.onNodeWithText("Clear unfinished work").performScrollTo().performClick()
        ui.onNodeWithText("Triptych will clear the current draft of “A day in July”.").assertExists()
        ui.onNodeWithText(ui.activity.getString(android.R.string.cancel)).performClick()
        ui.onNodeWithText("Discard unfinished search").performScrollTo().performClick()
        ui.onNodeWithText("Discard search").performClick()
        ui.onNodeWithText("Unfinished search").assertDoesNotExist()
        ui.onNodeWithText("A day in July").assertExists()
        ui.runOnIdle {
            assertTrue(t.hasDraft)
            assertFalse(t.hasImport)
            assertEquals(draft, t.album.moments.single().pick.photo)
        }
    }

    @Test fun helpSeparatesEarlierMessagesFromCurrentAccessControls() {
        openHome()
        ui.runOnIdle { t.lastErrorCode = "TRIP-DATES" }
        ui.onNodeWithText("Help and privacy").performScrollTo().performClick()
        ui.onNodeWithText("Using Triptych").assertExists()
        ui.onNodeWithText("Privacy and access").assertExists()
        ui.onNodeWithText("Manage permissions in Android").assertHasClickAction()
        ui.onNodeWithText("Troubleshooting").assertExists()
        ui.onNodeWithText("Earlier message · TRIP-DATES").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Copy status code").assertHasClickAction()
        ui.onNodeWithText("Open Triptych issues on GitHub").assertHasClickAction()
    }

    @Test fun changingTheFormProviderCannotReplaceAnActiveKey() {
        assumeTrue(BuildConfig.CLOUD_AVAILABLE)
        openHome()
        ui.runOnIdle {
            t.addKey(Step.WELCOME)
            t.acceptKey("sk-" + "fixture".repeat(4), Provider.TERRA)
        }
        ui.onNodeWithText("Optional AI review").performScrollTo().performClick()
        ui.onNode(hasSetTextAction()).performScrollTo().performTextReplacement("unsaved input")
        ui.onNodeWithText(Provider.SONNET.title).performScrollTo().performClick()
        ui.onNodeWithText("Replace active key").performScrollTo().assertIsNotEnabled()
        ui.onNodeWithText("Cancel").performScrollTo().performClick()
        ui.runOnIdle {
            assertEquals(Step.WELCOME, t.page)
            assertTrue(t.hasKey)
            assertEquals(Provider.TERRA, t.provider)
            t.forget()
        }
    }
}
