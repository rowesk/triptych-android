# Triptych 0.8.0

Open **Preview** to read the album from start to finish. Use **Adjust** to change the selection. **Name and save** shows where the copies will go.

<p>
  <img src="screens/flow-results.webp" width="31%" alt="Album editor with two columns of photographs">
  <img src="screens/flow-adjust.webp" width="31%" alt="Adjustments and the opening and closing pictures">
  <img src="screens/flow-album.webp" width="31%" alt="An uncropped album preview">
</p>

## What changed

Numbers follow the 0.7.0 design review. This list records implementation decisions. The checks below describe what ran.

### Finding a trip

1. Triptych saves the local selection scope and the actual shortlist. Pinning a shot no longer switches the pool to all eligible photos. Older imports without a saved scope open on the shortlist.
2. Each filter starts with a fresh grid. The header, actions and image identities come from the same group. Restoring the last changed photo clears the old grid.
3. Home explains the Gallery copies before requesting access. Choose individual photos right there or find a trip by date.
4. After a permission denial the picker leads. Selected-only access has its own explanation.
5. The calendar shows both dates, previous changes and Undo. Long ranges show monthly activity and suggested periods. A year remains available for a retrospective.
6. Location permission messages follow the place switch. You can continue on the same dates without location tags.
7. Areas have sample frames and dates. The count combines overlapping areas once. You can clear the selection without losing area names.
8. A pending reminder keeps the requested time while you handle permissions. Home, dates and Help expose the reminder separately from automatic date suggestions.
9. A local scan shows its current stage and real counts. The shortlist step explains the normal 200-preview limit. Cancel stays at the bottom.

### Reviewing photos

10. The checkbox makes a photo available. A pin reserves a place. The primary action states the number of suggestions.
11. Open a photo to pin it, remove it from consideration or restore it. Undo reverses the last change.
12. The viewer distinguishes local previews from optional provider review. Zoom works on the preview image itself.
13. New imports start at 20 or the available count, whichever is smaller. Size suggestions use the chosen pool. The same numeric dialog handles pins, presets, errors and keyboard confirmation.
14. Manual picking has its own entry, a stable Clear action, visible exclusions and a chosen-only view. Back preserves the ordered list while the input stays the same. Restarting the process restores the source selection, but loses an uncommitted manual list.

### Editing

15. The grid keeps Preview and Name and save in reach. Opening the reader preserves your place.
16. The comparison binds the image, caption and enabled action to the same choice. Tap or hold to check the current photo.
17. Replacing a pinned photo explicitly transfers its pin. Undo restores the earlier picture and pin.
18. The editor explains date moves and changes in position. Adjust can pin the first and last pictures in story order.
19. Adding and replacing from the library use the same comparison controls. Cancelling a proposal leaves the album alone.
20. The change list pairs arrivals with departures, distinguishes moves and lets you restore a shot. Styles show examples from this trip.
21. Adjust and the end of the album surface overlooked shots. At capacity you choose which unpinned picture to replace.

### Saving and sharing

22. Naming shows a cover, count, folder, collision suffix, required space and what the copies contain. A proposed correction for an invalid name requires a tap.
23. The saved screen leads with the actual folder name. Verification preserves expanded file details and scroll position.
24. Sharing starts with still JPEGs. The final action names the format. Original files have a separate confirmation about location, camera details and motion.
25. You can read the ordered album before naming, after naming and after saving. Saving an HTML gallery is independent of sending it. Triptych reports the filename the document provider returns and offers to open it.
26. Repair shows pictures and dates where available. A mismatched replacement leaves the original slot untouched.
27. If no original opens, Triptych offers one access check before asking you to fix individual photos. Each file still has to match its recorded fingerprint.
28. Home distinguishes an unfinished search from an editable or saved album. Last activity determines which comes first. Discarding a search and forgetting all selections have separate confirmations.
29. Make cover follows the chosen picture through sorting, saving and reopening. Adjust cover gives the print its own optional square crop. The full frame keeps its place in the sequence. Other Gallery apps decide how to display folders.
30. Home separates optional review from Help. Help links to permissions, reminders and support. It warns that GitHub issues are public.

### Layout and recovery

31. Large text gets more vertical room, fewer columns and a compact menu. Photo identifiers sit below each print.
32. Short landscape windows put actions beside the image. The comparison keeps Done visible when space permits.
33. Primary actions, outlined commands, text links and choices use separate treatments. Running counts use the sans serif face.
34. Two-tone focus outlines remain visible over light and dark content. The editor offers accessible moves as an alternative to dragging.
35. An unreadable photo shows its position, date and filename where available. You can retry or choose a replacement. Changed files need a review.
36. Mixed searches show direct additions separately. Use only these dates removes the extra items from that search.
37. Dates before 1970 and a true epoch timestamp are valid. Assigned days are distinct from capture times. Legacy zero timestamps still mean unknown.
38. Calendar dismissal follows the screen lifecycle. Date queries run off the main thread, support cancellation and check the current range before publishing. Trace markers cover date commit, dismissal and MediaStore counts. The original input timeout has no confirmed cause.

### Motion

39. Preparing local edit options leaves the grid in place.
40. A drag carries the image with your finger, marks the insertion point and scrolls near the edges. Undo restores the order.
41. Comparing versions switches the contents of fixed positions. The grid clips photos at its boundaries. The adjustment window stays opaque.
42. The editor observes Android animation settings while open. It skips decorative movement when a scale is zero. The grid keeps both versions of visible comparison shots ready and disables actions while an image is loading.

## Checks

Run the JVM suite and Android lint with the commands in the [build guide](../README.md). Run the Android tests only on an isolated emulator. They create and remove fixture files and reset the test app’s local selection.

The most useful regressions are in `ApprovalTest` for pinning and filter identity, `AlbumGridUiTest` for fixed comparisons, `EditorTest` for pin transfer and dragging, `TripTest` for the complete offline workflow and cover persistence, and `SaveRecoveryTest` and `ShareTest` for file recovery and metadata. The tests use a replacement transport for provider requests.

### Emulator coverage

The test device ran Android 15 in airplane mode with Wi-Fi and mobile data disabled. Additional runs used 320 and 360 dp wide portraits, short landscape windows, dark mode, enlarged text and zero animation scales. The reader survived activity recreation. The four-photo cover test compared every saved copy with its original byte for byte. The 81-photo trip exercised local analysis, a swap and saving 20 copies.

The optional provider test uses dummy credentials. No live review, external recipient, physical Samsung device, TalkBack or Switch Access session was part of this check. The 5,000-photo boundary test checks the warning before opening files. It does not measure a full 5,000-photo analysis. The date tests exercise repeated range changes, but do not recreate the exact long session that produced the earlier timeout.

On 25 December 2026, 102 JVM tests and 53 Android tests passed. Android lint reported zero errors and two warnings for the ARM64 build. One concerns x86_64 support on ChromeOS. The other suggests a preferences shortcut where Triptych needs the return value of the disk write before publishing a photo. The separate preview APK installed and cold-started offline. The offline-only release manifest omitted the internet permission.

The signed 0.8.0 release installed over the published 0.7.0 APK on an Android 15 emulator in airplane mode. Android kept the original installation time and launched the new version. Both APKs use the same signing certificate.
