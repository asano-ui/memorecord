# Memo Rec — Phase 1

A floating memo button for Android. Capture **voice**, **text** or **photo** memos from any app and send them anywhere.

## Build the APK (GitHub Actions)
1. Create a new GitHub repo and upload everything in this folder (keep the `.github` folder).
2. Open the **Actions** tab. The "Build APK" job starts by itself after each push (or tap **Run workflow**).
3. When it turns green, open the run and download **MemoRec-debug** under Artifacts. Unzip it and install the APK.

## First run
1. Open Memo Rec and allow notifications.
2. Tap **Start floating button** and turn on **Display over other apps** for Memo Rec, then come back.
3. Mic permission is asked the first time you record a voice memo.

## Using the floating button
- **Tap**: open the menu (Voice / Text / Photo)
- **Drag**: move it; it snaps to the nearest edge
- **Long-press**: open the memo list
- Hide it from the notification ("Hide button") or the app

## Theme
Auto / Day / Dark toggle at the top of the app. The floating button follows it too.

## Coming in next phases
2. Hands-free: auto-stop on silence, shake to record, Bluetooth button, wake word
3. Smart: GPS location, quick tags, voice-to-text, search, reminders
4. Camera: receipt OCR (RM amount), short video, date/time/location stamp
5. Send & safety: favourite contact, daily summary, Drive backup, fingerprint lock, SOS
6. Stats: weekly spending from Money-tagged memos
