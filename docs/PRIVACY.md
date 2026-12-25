# Triptych privacy

This guide covers the Android app. In **Help and privacy**, you can find the installed version, model and limits. If you see an error, copy the status code, for example `TRIP-APPROVE`. It identifies the screen that showed your last message. Triptych keeps that code in memory and sends no diagnostic reports. Leave photos, file links and keys out of support messages.

## Choosing photos

**Pick on this phone** compares approved photos locally. Triptych sends no photos or measurements to OpenAI for this option. You can save the album without entering a key.

Use the Android photo picker for individual images. To search by date, allow Triptych to see photos in Android Settings. If you allow selected photos only, searches and suggestions can miss other images. Your provider may download cloud photos when Triptych opens them.

When you choose the place filter, Triptych asks for access to location tags in images. It groups photos on the phone. It never checks where your device is or tries to detect a return home.

Triptych can suggest dates when you open the app. It remembers dismissed ranges and counts locally. Turn off **Suggest trip dates on Home** in **Help and privacy** to stop suggestions and cancel a pending reminder.

On the dates screen you can choose one reminder for a future date and local time. Android may ask for permission to show notifications. Triptych stores the date range, reminder time and delivery status on the device. Changing a reminder replaces the previous one. A restart or clock change can prompt Triptych to reschedule it. The alarm checks permissions without opening photos. The notification contains no trip dates, destinations or pictures. Opening it never sends an image, starts a review or creates an album.

Reminders are silent by default. Android can delay them. Triptych skips delivery at night and when a reminder is at least two hours late. Use **Cancel reminder** in **Help and privacy** or on the dates screen to remove one.

## Optional OpenAI review

You can pick and save an album without sending previews to OpenAI. For AI review, Triptych uses your personal OpenAI API project and its billing account. It sends the key to OpenAI for authentication over HTTPS. Triptych keeps the key in memory for the session. Your clipboard or keyboard may retain a pasted key separately.

After you approve, Triptych sends OpenAI the review instructions, numbered JPEG previews up to 512 pixels on the long side and relative trip days where known. Larger reviews can send selected previews again for later comparisons. Triptych omits original filenames, photo links, GPS tags and exact capture times from the request. Visible faces, signs, documents or addresses can still identify people and places. Check each preview before sending.

Triptych sets `store` to `false` on the Responses API request. OpenAI may still retain data for safety checks. See [OpenAI API data controls](https://developers.openai.com/api/docs/guides/your-data) for provider retention and exceptions. Forgetting a selection on the phone cannot retract a request. If you lose the connection, check [OpenAI usage](https://platform.openai.com/usage) before approving another charge.

## Private storage and shared copies

Triptych keeps work in progress and the last selection in private app storage. This can include photo links, access grants, capture times, fingerprints, preview files, exclusions, review progress, token counts, suggested choices and explanations, edits, album names and records of saved copies. Android app backup is disabled.

Saving creates full-size copies under `Pictures/Triptych`. Those copies may carry location tags, capture times, motion and other camera details. Your gallery or cloud backup service may sync them.

By default, photo sharing sends still JPEGs up to 2,048 pixels on the long side without the original metadata. Sharing originals can pass on all the details in the saved copies. The HTML gallery includes the album title and still JPEGs up to 1,600 pixels without the original metadata. It works as a file. Triptych does not host a gallery. A receiving app or recipient can keep and forward the files.

Triptych prepares share files in its private cache. It checks for files older than 24 hours during cleanup. Files can remain until that check runs.

## Removing your data

1. On Home, open **Manage selections and key** and tap **Forget API key** to drop the session key. [Revoke it at OpenAI](https://platform.openai.com/api-keys) if anyone else may have seen it.
2. Under **Manage selections and key**, choose **Discard unfinished selection** to drop the current import. Triptych can keep a review receipt so you can check possible charges. **Forget all selections** clears both the saved project and unfinished work, including local review records. To remove all private drafts, cached files and preferences, clear Triptych storage in Android Settings.
3. In Android Settings, open Apps, Triptych, Permissions to change photo and notification access. This can prevent Triptych from reopening a selection.
4. Delete saved copies in Gallery and exported files in Files separately. Check your cloud backup, trash and any apps used to share them. Triptych cannot delete a recipient's copy.
