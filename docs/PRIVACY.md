# Triptych privacy

This guide covers Triptych for Android. In **Help and privacy**, you can find the installed version and limits. If you see an error, copy the status code, for example `TRIP-APPROVE`. It identifies the screen that showed your last message. Triptych keeps that code in memory and sends no diagnostic reports. Leave photos, file links and keys out of support messages.

## Choosing photos

**Suggest** compares photos locally. By default it includes eligible photos outside the preview shortlist. Choose **Shortlist only** to limit it to approved shortlist photos. The standard build has internet permission for optional reviews. Google ML Kit may send [SDK diagnostics and usage metrics](https://developers.google.com/ml-kit/terms). The offline-only build removes Android internet permission. Google ML Kit face detection and labelling and a MobileNet model run on the phone. Triptych keeps eye and smile probabilities, face detail scores, labels and image embeddings in memory while choosing and refining photos. It does not identify people or save face templates. The bundled SDKs may store local runtime state.

Use the Android photo picker for individual images. To search by date, allow Triptych to see photos in Android Settings. If you allow selected photos only, searches and suggestions can miss other images. Your provider may download cloud photos when Triptych opens them.

When you choose the place filter, Triptych asks for access to location tags in images. It groups photos on the phone. It never checks where your device is or tries to detect a return home.

Triptych can suggest dates when you open the app. It remembers dismissed ranges and counts locally. Turn off **Suggest trip dates on Home** in **Help and privacy** to stop suggestions. This leaves any reminder in place.

On the dates screen you can choose one reminder for a future date and local time. Android may ask for permission to show notifications. Triptych stores the date range, reminder time and delivery status on the device. Changing a reminder replaces the previous one. A restart or clock change can prompt Triptych to reschedule it. The alarm checks permissions without opening photos. The notification contains no trip dates, destinations or pictures. Opening it never sends an image, starts a review or creates an album.

Reminders are silent by default. Android can delay them. Triptych skips delivery at night and when a reminder is at least two hours late. Use **Cancel reminder** on Home, in **Help and privacy** or on the dates screen to remove one.

## Optional AI review

In **Optional AI review** on Home you can add one provider key at a time. Triptych keeps it in memory for this session and excludes it from the saved project. Changing the provider in the form clears the input. Accepting another key replaces the active one. Adding a key sends nothing.

When you confirm a paid review, Triptych sends the approved previews as still JPEGs up to 512 pixels, their relative day numbers and editing instructions to OpenAI, Anthropic or OpenCode. OpenCode routes the request to its inference providers. These services may retain data under their own policies. Faces, addresses and documents may be visible. Triptych omits GPS metadata, original filenames and calendar dates. The estimate can differ from your bill. A timeout can still incur a charge.

## Private storage and shared copies

Triptych keeps one draft, an unfinished search and your saved albums in private app storage. This can include photo links, access grants, capture times, fingerprints, preview files, exclusions, suggested choices and explanations, edits, cover framing, last edit times, album names and records of saved copies. For each on-device edit, Triptych also keeps a list of source links, dates, fingerprints, dimensions and basic light and focus scores. These let it rebuild the edit from the originals after a restart. Triptych keeps each list while an album or draft uses it. Android app backup is disabled.

**Save album** stores links to the originals. It does not copy, move or back up photos. Removing an original or revoking access can leave a gap in an album. Clearing app storage or uninstalling Triptych removes the albums.

**Save to Gallery** creates full-size copies under `Pictures/Triptych`. Those copies may carry location tags, capture times, motion and other camera details. Your gallery or cloud backup service may sync them.

By default, photo sharing sends still JPEGs up to 2,048 pixels on the long side without the original metadata. Sharing originals can pass on all the details in the source files. The HTML gallery includes the album title, an optional cover print and still JPEGs up to 1,600 pixels without the original metadata. It works as a file. Triptych does not host a gallery. A receiving app or recipient can keep and forward the files.

Triptych prepares share files in its private cache. It checks for files older than 24 hours during cleanup. Files can remain until that check runs.

## Removing your data

1. On Home, open **Optional AI review** and tap **Remove API key** to drop the session key. Revoke it with your provider if anyone else may have seen it.
2. On Home, choose **Discard unfinished search** to drop the current import. Triptych can keep a review receipt so you can check possible charges. **Clear unfinished work** clears the draft, unfinished search, local review records and reminder. To remove a saved album, open **My albums**, tap the three dots beside it and choose **Remove album**. Your photos stay in place. To remove all private albums, drafts, cached files and preferences, clear Triptych storage in Android Settings.
3. In Android Settings, open Apps, Triptych, Permissions to change photo and notification access. This can prevent Triptych from reopening a selection.
4. Delete saved copies in Gallery and exported files in Files separately. Check your cloud backup, trash and any apps used to share them. Triptych cannot delete a recipient's copy.
