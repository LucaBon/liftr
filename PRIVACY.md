# Liftr Privacy Policy

Version: 1.0 (draft, pre-release)
Date: 2026-11-19

## 1. Who this applies to

This policy describes how the Liftr Android app (package `com.liftr`) handles data. Liftr is free software under the GNU Affero General Public License v3.0, maintained by one person. There is no company and no server behind it. The source code is public, so every statement below can be checked against it.

## 2. In short

- Liftr analyses your camera video on your phone. It has no account and no analytics.
- The app declares no network permission. Its build removes `INTERNET` and `ACCESS_NETWORK_STATE`, so the app cannot send data over the network, and Liftr's own code contains no network calls.
- Your workout history, calibration and settings are stored in the app's private storage on the phone.
- Video leaves the phone only if you share it or save it to the gallery yourself (a gallery or backup app may then upload it).

## 3. Permissions

The app declares these permissions:

- Camera: to film your sets and to calibrate. Camera frames are analysed on the phone by the MediaPipe Pose Landmarker model.
- Vibrate: for haptic feedback during a set.
- Wake lock: keeps the processor running while a video is analysed, so the analysis goes on with the screen off. It is released when the analysis ends.
- Foreground service (data sync) and notifications: video analysis runs in a foreground service. Android ties such a service to a notification, which shows the analysis progress. On Android 13 and later the app asks for the notification permission once on the phone, after the first set of a visit to the workout screen has been handed over for analysis and no set is being recorded. If you decline, or turn notifications off in Android settings, the analysis still runs and only the progress notification is missing. On Android 12 and earlier the app asks nothing.

The app does not declare microphone, location, contacts, storage or network permissions. Recordings are made without sound.

The app also declares an internal permission (`com.liftr.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`) that only lets its own components talk to each other.

## 4. Network

The app declares no network permission and its manifest removes the network permissions that libraries would otherwise add. Because of that, no data can be sent from the app over the network. The project's pre-merge checks fail if a release build requests either permission.

The app includes Google's MediaPipe Tasks library for pose detection. That library contains a usage logger (built on Google's datatransport library). The app removes the datatransport backend service from its manifest and has no network permission, so this logger cannot send anything from your phone.

The "Open in browser" button in About passes the source-code address to your browser; the browser, not Liftr, then opens it.

## 5. What is stored on your phone

In a database in the app's private storage (`liftr_db`):

- Workouts: date, duration, notes.
- Sets: exercise, weight, target and completed repetitions, average and peak velocity, power, jump height, time, notes, and whether the set was entered by hand.
- Repetitions: velocity, range of motion, timing, quality scores, and for jumps the measured jump data and the path of the body's centre of mass; for jumps this includes the mass used in the power calculation (your body weight plus any load).

While a workout is in progress, its finished sets are also kept in a file in private storage (`no_backup/workout_draft.json`), so they are not lost if the app closes unexpectedly. The file holds the same data as the sets and repetitions above, is deleted when you save or discard the workout, and is not part of a phone transfer.

In the app's settings store (private storage, `datastore/settings.preferences_pb`):

- Your settings (for example squat depth, plate size, feedback and rest timer options, and whether you finished the onboarding).
- Your height, your body weight if you entered it, and the body proportions measured during calibration (segment lengths and widths as ratios of your height), the camera scale and shoulder width measured during calibration and the date of the calibration, and the text-to-speech engine you picked.
- The names of any custom exercises you added.

A small separate file in private storage records only that the camera and notification permission prompts have been shown; it is not part of a phone transfer.

A crash log in private storage (`files/crash/`) holds at most 20 small text files, up to 512 KB in all, oldest dropped first: the stack trace of an app crash, the native crash and not-responding records Android keeps for the app, and one entry for each video analysis that failed or could not run (time, exercise, how far the analysis got, and the error text). Entries can contain file paths and the device model, and a native crash record can contain fragments of what was in the app's memory at the moment of the crash. The log never leaves the phone unless you tap Share crash log in About and send the file yourself; sharing puts a copy in the app's cache, as for an export (section 7). Clear crash log in About deletes the log and those copies.

Spoken cues use the phone's text-to-speech engine, or the one you pick in Liftr's settings. The app hands the cue text to that engine and does not control what the engine does with it.

## 6. Video

- Recordings made by the app are saved in the app's private storage, in a folder other apps cannot read, and have no sound track.
- If you import a video, the app copies it, unchanged and with any sound it has, into the same folder and analyses the copy; the original is not changed.
- After an analysis the set summary can play the recording back. The recording is deleted when you close that summary, delete the video from it, or leave the workout screen; if you turned on annotated videos, it is deleted as soon as the annotated video is made (unless the summary offers to analyse it again after you tap the plate, in which case it goes when the summary closes). A recording whose analysis failed stays, and the workout screen offers Retry and Discard: Discard deletes the recording at once; if a retry succeeds, the recording is handled as described above; if you do neither, it stays until the cleanup below, also after you leave the workout screen. A recording left behind because the app was closed before you saw its summary also stays until the cleanup below.
- Each time the app starts, it deletes files in the recordings folder (including annotated videos) that were last modified more than 7 days ago.
- The set summary shows the set's video: the annotated video if you turned that option on, otherwise the recording itself. Annotated videos are written in a subfolder of the same private folder. The video in the summary is deleted when you close the summary or leave the workout screen; if the app is closed before that, the 7-day cleanup removes it. It goes to the gallery or to another app only when you tap Save or Share.
- Saving to the gallery (Android 10 and later) copies that video to `Movies/Liftr` on the phone, where other apps with access to your media can see it. These copies are not removed when you uninstall the app or delete the workout; delete them in your gallery app. On earlier Android versions the app does not save to the gallery.
- Sharing opens the Android share sheet with the file. What happens next depends on the app you pick, not on Liftr.

## 7. Data export

The Export action in Settings writes your workout data as a CSV (sets or repetitions) or JSON file to the app's cache and opens the Android share sheet. The file goes only where you send it. The cached copy is not part of any backup. Each time the app starts, it deletes exports in its cache that are more than one day old; Android clearing the cache, or you clearing the app's storage, removes them sooner.

## 8. Backup and phone transfer

Liftr does not use cloud backup, on any Android version. On Android 9 and later, a direct phone-to-phone transfer carries the workout database and the settings file (section 5). Recordings, annotated videos, exports and the crash log never transfer. On Android 8.0 and 8.1 nothing is backed up or transferred. This is set in the app's backup rules files. Backups made by tools supplied by your phone's maker are not covered by these rules and are outside what this policy can describe.

## 9. What the app does not collect

The app has no account, advertising, analytics or telemetry code of its own, it sends no crash reports (the crash log in section 5 stays on the phone), and it asks for no name, email address, phone number or location. The only personal measurements it keeps are the ones in section 5.

## 10. Deleting your data

- Delete a workout from the History screen: this removes it, with its sets and repetitions, from the app's database.
- Recordings are not linked to workouts: deleting a workout does not delete them; any recording still on the phone is removed by the 7-day cleanup.
- Uninstalling the app (or clearing its data in Android settings) removes the database, the settings, the crash log and all recordings in private storage.
- Videos you saved to the gallery stay until you delete them yourself (section 6).

## 11. Changes

If this policy changes, the version and date above change with it. The full history is in the source repository.

## 12. Contact

Questions and reports: through the project's source repository, whose address is shown in the app's About screen.
