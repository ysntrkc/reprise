# Changelog

What each Android release of Reprise brought. The server and the web app (PWA) are deployed
continuously from `main`; each entry also names the server and web changes that shipped with that
release. Every Android release adds an entry here, newest first.

Versions follow [Semantic Versioning](https://semver.org/). Each release from 0.6.0 on is a signed APK on the
[Releases](https://github.com/ysntrkc/reprise/releases) page; the app checks for a newer one at most once a day and installs it
only when you tap.

## [Unreleased]

## [0.7.3] — 2026-12-26

Updates show up on time, and you can check for them yourself.

- **Updates show up on time** (Android): the app now looks for a new version whenever you come back
  to it, still at most once a day. Before, it looked only on a fresh start, which could be days apart.
- **Check for updates yourself** (Android): tap the version line at the bottom of Settings.

## [0.7.2] — 2026-12-26

Bottom sheets no longer bounce.

- **Bottom sheets stay still** (Android): a sheet almost as tall as the screen, such as a long
  routine's preview, no longer keeps bouncing after you swipe it up. Every sheet now stops below the
  status bar.

## [0.7.1] — 2026-12-25

One icon on every surface.

- **One icon everywhere**: the Android launcher and the installed web app now show the barbell on
  orange that the website and the browser tab already use. Android also gets a themed icon.

## [0.7.0] — 2026-12-16

Muscle recovery, import from any CSV, and a fix for two phones editing at the same moment.

- **Recovery map**: Train shows which muscles have recovered and what to train today, and Stats ▸
  Recovery has a front and back body map with each muscle's state, time since you trained it and
  its volume over the last seven days. It is worked out on the phone, offline. The PWA has the same
  card and map.
- **Import any CSV**: a file whose columns the importer does not recognise opens a column-map step
  first, where you say which column is the date, the exercise and the measures. The Fitness
  Antrenman Takibi spreadsheet imports once saved as CSV. Both clients.
- **Background limits on Xiaomi, Redmi and POCO phones**: when sync or a reminder runs late, Train
  offers to open the autostart and battery settings once; Settings ▸ Reminders keeps the shortcut.
- **Two devices, one millisecond**: each push now carries its own id, so another device's edit with
  the same timestamp is shown as a conflict instead of being taken for your own.
- **Assisted sets add zero volume** everywhere: in the session totals, the max-volume record and
  the server's progression charts. They still count as working sets.
- **Server and MCP**: symptom entries can be edited and deleted over REST, and assistants get
  `update_symptom` and `delete_symptom` (preview first, offered only to a token with both symptom scopes).

## [0.6.0] — 2026-12-09

The first release from the public repository.

- **Back gesture**: going back no longer shows the previous screen shrunken and see-through over the
  one beneath. The leaving screen shrinks toward the edge with rounded corners, tabs fade through and
  new screens slide in.
- **Full-screen exercise pictures**: tap a picture to open it full screen, swipe between the two
  pictures, swipe down or go back to close. The PWA has the same viewer.
- **Where an exercise comes from**: catalogue exercises name their source, free-exercise-db (public
  domain), with links, in the app and the PWA.
- **Server**: the api gets more memory room, so a PDF export can no longer restart it.

## 0.5.0 — 2026-12-09

Fixes that keep the Android app and the PWA in step.

- **A session's day is the phone's local date**, not the UTC date, so a late-evening session lands
  on the day you trained.
- **Dumbbell weight is per hand.** A new *Weight is* switch on the set sheet chooses per hand or
  total, and the session's Focus view has a Total mode.
- **Reminders list the browsers that also get them**, each with *Remove*.
- **Your own lost edit is recognised** after a dropped connection instead of being shown as a
  conflict with yourself.

Upgrading from 0.4.x: a 0.4.x app saves new dumbbell sets as totals. Switch any such set to per hand
by hand after installing 0.5.0.

## 0.4.0 — 2026-11-26

Stats, body and the symptom diary: the app now covers every screen of the PWA.

- **Stats tab**: progression per exercise, personal records and muscle balance.
- **Body measurements** with a weight trend.
- **Symptom diary**, offline; its free text is encrypted on the server.
- **Settings**: weekly training reminders, API tokens, AI assistants (MCP), invites (for
  administrators), export and import, your data, and account deletion.

## 0.3.0 — 2026-11-21

Routines and exercises.

- **Routines**: build and edit routines offline.
- **Exercise catalogue** with pictures, plus your own custom exercises.
- **Save a session as a routine**, or update a routine from a session.
- **Share a routine by link**; a shared copy carries its structure, never your weights.

## 0.2.0 — 2026-11-16

The first Android release.

- **Sign in** (or create an account with an invite) and reset a forgotten password.
- **Log workouts offline**: sessions, sets, reps, weight and cardio; the rest timer runs on the lock
  screen.
- **History** of past sessions.
- **Places and racks**: the equipment at each place, used to suggest loadable weights.
- **Sync** with the server and the PWA; when two devices changed the same thing, you choose which
  copy to keep.

[Unreleased]: https://github.com/ysntrkc/reprise/compare/android-v0.7.3...HEAD
[0.7.3]: https://github.com/ysntrkc/reprise/releases/tag/android-v0.7.3
[0.7.2]: https://github.com/ysntrkc/reprise/releases/tag/android-v0.7.2
[0.7.1]: https://github.com/ysntrkc/reprise/releases/tag/android-v0.7.1
[0.7.0]: https://github.com/ysntrkc/reprise/releases/tag/android-v0.7.0
[0.6.0]: https://github.com/ysntrkc/reprise/releases/tag/android-v0.6.0
