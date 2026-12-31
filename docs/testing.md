# Fetch: how it's tested

Phases 1 (foundation), 2 (servers), 3 (calls) and 4 (bots and customization) were checked on two Android 15 emulators, `okfetch_test` (port 5554, "Ada") and `okfetch_b` (port 5556, "Bruno"), talking over the real public relays. There was no mock network.

## Automated

| Suite | Where | Count |
|---|---|---|
| Unit tests: crypto, protocol (handshake, ratchet, sender keys, gap tracker, server rules and keys), nostr (relay pacing, media upload), design-system contrast (any chosen colour, two-colour bubbles, all tones), bot rules and their wording, intro, settings, calls (ringing, both calling at once, busy, group mesh, rooms, lost connections, quality ladder) | `./gradlew testDebugUnitTest :core:protocol:test :core:nostr:test :core:crypto:test` | 120 |
| Server engine: several phones, a backup host and lossy, out-of-order relays, all simulated in memory. Covers joining, long history, repair, private rooms, revoking, takeover and handing back, bots (on time, greeting, word filter, roles, never twice after a takeover) | `ServerCoreTest` in `core/data/src/androidTest` (needs a running emulator) | 12 |
| WebRTC, two real ends in one process: sound and flags arrive and survive a restart, a camera turned on later arrives at 360p, a hidden address never leaves the phone | `RtcEngineTest` in `core/call/src/androidTest` (needs a running emulator) | 3 |
| Compose UI tests: intro skip, intro finishing on its own, avatar → profile menu → Settings, PIN pad, mixing a colour, every profile frame and effect, every chat background, GIF pictures | `./gradlew :app:connectedDebugAndroidTest` (needs a running emulator) | 11 |

`gradle.properties` sets `android.injected.androidTest.leaveApksInstalledAfterRun=true`. Without it, a connected test run uninstalls the app and deletes the emulator's identity.

## End to end on two emulators (verified 2026-12-21)

- **Onboarding**: intro, name, keys generated, code and password card. Running it again after a wipe also works.
- **Intro at any size**: recorded on a 1080×2400 phone, a 720×1280 phone, a 1600×2560 tablet and in landscape. The intro fills the screen edge to edge with the system bars hidden, and the skull scales to the shorter side.
- **Handshake**:
  - Add by code + password. The password ignores case, spaces and dashes.
  - The request appears with Accept and Decline.
  - Both phones show the same 20-character safety code.
- **DMs**:
  - Delivery takes about 1 s.
  - Offline catch-up works: with the receiver force-stopped, messages arrive when it starts again.
  - Receipts go from Sent to Delivered to Read.
  - Reactions and quoted replies work both ways.
  - Editing shows "edited" on both phones. Delete for everyone removes the message on both.
- **Disappearing messages**: with the timer at 30 s, the message is gone from both phones within 40 s of being read. The system line "X set disappearing messages to 30s" appears on both.
- **Groups**:
  - Create a group and add a member. The member gets the group and its messages.
  - If a sender key arrives before the group state, it is kept and used.
  - If a sender key is missing, the member asks for it, and the message decrypts within about 0.5 s.
  - A message missed entirely is re-sent by the gap/resend path after about 30 s, routed to the right group.
- **Screenshot notice**: a system screenshot (Android 14+ callback) puts "Bruno took a screenshot of this conversation" on the other phone and "You took a screenshot" locally.
- **Presence**:
  - Online and last seen update on leaving and returning to the app.
  - A phone that was killed or wiped expires to offline after 9 minutes without a heartbeat.
  - A freshly set-up phone shows online right after the handshake.
- **Notifications**: a message notification appears with Reply and Mark read. An inline reply from the shade reaches the other phone.
- **App lock**:
  - Set a PIN. A wrong PIN is rejected and the right one unlocks.
  - While locked, accessibility services see only the PIN pad.
  - The app-switcher snapshot is blank while a PIN is set.
- **Panic PIN**: typing it on the lock screen wipes the database, keys and settings, then restarts at the welcome screen. Checked on disk: the database file is gone and the vault holds only a fresh database key.
- **Same-name contacts**: when two contacts share a name, both the chat list and the contacts list show a slice of each key (for example `56cf·8993`). This also applies to an incoming request posing as an existing contact.
- **Relays**: 5 of 6 default relays connect from the emulator. `relay.nostr.band` times out and shows as "unreachable, timed out".

## Servers, end to end on two emulators (verified 2026-12-22)

Ada hosts "The Den" on her phone and Bruno is a member, over the real relays.

- **Upgrade**: installing over the Phase 1 app keeps contacts and chats (database 1 → 2).
- **Joining**: code, request at the host, approval, and the whole history on the new member's phone within seconds. The request also arrives as a notification when the host's screen is off.
- **Rooms**: messages both ways, mentions, custom emoji in text and as reactions, stickers, polls and votes, pins, threads, forum posts with replies, photos and voice notes.
- **Private room**: disappears from a member's list when it is made private, and comes back with the Moderator role.
- **Revoking**: takes effect within seconds. The old code, with uses left, is refused. A new code and a new approval bring the member back with the full history.
- **Ban**: a new code is refused until the ban is lifted.
- **Backup host**: Ada's app was force-stopped. After 6 minutes Bruno's phone took over and accepted messages. When Ada came back, her phone took the server back and had the message sent meanwhile.
- **Hosting in the background**: with the host's screen off, messages still get their number and reach everybody.

Problems this testing found, now fixed: `relay.damus.io` banned the emulators for sending too fast; `blossom.primal.net` refuses encrypted files (error 415), so no larger photo could be sent, in ordinary chats either; several quick taps on Back could empty the screen; a revoked member could knock again with an old code.

## Calls, end to end on two emulators (verified 2026-12-22)

- **Voice call**: rings within about 1 s and connects a few seconds after Answer. The two emulators reach each other directly.
- **Video call**: both cameras, the small own picture, shrinking into Android's floating window, and the bar on top of the app.
- **Screen sharing**: the other phone sees the whole screen, also after leaving the app.
- **Locked phone**: the screen turns on and shows the call over the lock screen. With the phone in use outside Fetch, a call notification appears instead.
- **Declined, missed and unanswered** calls end correctly on both sides, with a line in the chat, an entry in the history and a badge.
- **Group call**: video, answering without a camera, leaving. **Voice room**: the server shows who is inside.
- **TURN with a hidden address**: checked against a small test server on this PC. All traffic went through it and both phones said so.
- **Network loss**: with airplane mode on for 9 s, the call showed "reconnecting" and came back within about 3 s. When the other app was killed, the call ended by itself.
- **Release build**: a video call works after R8.

Problems this testing found, now fixed: turning on the camera crashed (WebRTC retires its objects when asked for them twice), the picture stayed at half size, and a missed call said "Someone" instead of the name.

## Bots and customization, end to end on two emulators (verified 2026-12-22)

- **Message at a chosen time**: with Ada's phone forced into deep sleep, the bot's daily message reached Bruno in the minute it was due. "Try it now" sends it at once.
- **Word filter**: Bruno's message with a listed word is deleted on both phones and the bot answers under it.
- **Role by reaction**: reacting to the chosen message gives the role within seconds, and taking the reaction back removes it.
- **Server look**: two colours, a banner pattern and a background appear in Bruno's rooms right after Ada saves them. Bruno can switch server looks off.
- **Role colours**: a name shows both of its role's colours.
- **Profile**: a GIF picture, a banner photo, two colours, a frame and an effect all arrive on the contact's phone.
- **Appearance**: own accent from the sliders, the Midnight tone, and text at 130 %.
- **Release build**: a bot, the server look and the profile page work after R8.

Problems this testing found, now fixed: a host that stopped and started again no longer listened to its relays; a bot's answer stood above the deleted message it answered; the Glyph rain background crashed the app; a GIF with one frame counted as moving; the hue slider started on a different colour than the one it mixed.

## Version 1.1.0 (2026-12-22)

The last full runs passed: 182 unit tests and all 15 `ServerCoreTest` tests. A few small fixes came after them. Those were built and partly tried by hand, but the suites weren't run again.

Seen working on the two emulators, over the real relays, in a group and on a server:

- **Message effects** (removed in 1.3.3): a sealed message with a wrong and a right password, and locked again after leaving the chat. The other effects were checked too.
- **Chat**: a shared background, reaction bursts, saving a sticker from a person and an emoji from a server, a nickname, search, saved messages, five in a row, connect four, rock paper scissors, events and their notification at the start, a look applied from a message.
- **Files**: a 14 MB file arrived identical, opened in another app and was saved as a copy. A video plays.
- **Servers**: rights for one member take effect at once, and so does Only members.
- **Phone**: changing the app icon, and the widget with and without names.
- **Updates**, against a small test server on this PC: progress, cancelling, installing and keeping the data. A wrong digest and a forged signature are refused. The real GitHub answered "You have the newest version".

Problems this testing found, now fixed: a message sent later could be lost, because taking it out of the queue cancelled its own sending; rubbing ink from the edge of the screen counted as Android's Back.

**Open in 1.1.0:**

- The one-to-one chat between the two emulators stopped delivering ("Message authentication failed"). The likely cause is that an emulator went back to an older snapshot and its keys no longer match. This isn't confirmed. For the same reason a sender didn't see that a message had burned, since that news travels over the same keys.
- The upgrade from 1.0.0, a chat between 1.0.0 and 1.1.0, and the release build after R8 (it builds, but was never started).
- The fix for messages sent later, on a phone.
- Joining a server with an own key through the app, playing a round video message, fetching a photo that is gone from the media server, and the reminder 15 minutes before an event.
- What the sounds and voice effects sound like, and any vibration.

## Version 1.1.2 (2026-12-23)

183 unit tests passed. The update check was tried on an emulator against a small test server that answers like GitHub:

- Opened offline, Fetch asks as soon as the connection is back.
- Opened again right away or five minutes after the last answer, it doesn't ask. After twenty minutes it does, and gets an empty "nothing has changed".
- A newer version found in the background brings one notification. Tapping it opens About with the Update button, and the card is on the home screen too.
- The real way with the released files: 1.1.0 found 1.1.1 on GitHub, the Update button installed it, and 1.1.2 went over it. The identity stayed and nothing crashed.

Not tried: the check from economy mode, and the six-hour gap on a phone that really sleeps.

## Version 1.2.0, Fetch for Windows (2026-12-23)

The Windows program compiles the phone's own source files a second time and adds counterparts for the parts that belong to Android. So the tests below check the same engine on another system, not a copy of it.

| Suite | Where | Count |
|---|---|---|
| Unit tests, as above, with the messages between a phone and its computer | `./gradlew testDebugUnitTest :core:protocol:test :core:nostr:test :core:crypto:test :core:model:test :core:common:test` | 193 |
| Windows: accounts, chats, servers, calls, pages, linking with a phone, updates, files that another program is reading, and a window that breaks. Whole accounts talk over a relay that runs inside the test | `windows/src/test` | 44 |
| Emulator: the interface, every banner and every way the call button unfolds (`UiTest`, `MotionTest`) | `app/src/androidTest` | 15 |
| Emulator: `ServerCoreTest`, `TakePlaceTest` | `core/data/src/androidTest` | 17 |
| Emulator: `RtcEngineTest`, `RtcPipesTest` | `core/call/src/androidTest` | 4 |

The Windows tests use made-up sound and picture (`-Dfetch.fakeMedia=true`), never the computer's microphone or camera.

Seen working between the Windows program and an emulator, over the real relays:

- **Old and new together**: an account on the computer added a phone that still had 1.1.2, and they wrote to each other. Then the phone went from 1.1.2 to the release build of 1.2.0 and kept its account and chats (database 5 to 6).
- **Video call** from the computer to the phone, with a picture both ways.
- **Linking**: the phone found the computer 3 s after the code was typed in and copied its history over. A message written on the computer went out through the phone. With the phone stopped, a message waits with a clock and a line says that the phone is offline; it was delivered within 12 s after the phone came back. Removing the computer on the phone deletes the copy on the computer at once, and the computer says so.
- **Backup** made on the phone, opened on the computer. A wrong password is refused.
- **A server hosted on the computer**: invite, a phone asks to join, approval, messages both ways.
- **Several accounts** in one window, with notifications that name the account.
- **Window**: 100, 150 and 200 %, and narrow, where the columns hide by themselves.
- **Around the window**: Start with Windows writes and removes its entry, closing leaves Fetch next to the clock, starting it again brings the window back to the front, and while something burns the window is marked to stay out of screenshots.
- **Installer**: install, start, update from 1.2.0 to a trial 1.2.1 through a stand-in for GitHub with a signed installer, uninstall. The accounts stay after an uninstall.

Problems this testing found, now fixed:

- Somebody who accepted a request was seen offline for up to 4 minutes. The phone had this too.
- An upright video was cropped to a strip in a wide window.
- Somebody who left a voice room right after joining could stay in it for the others for about half a minute, because the goodbye overtook the greeting. The phone had this too. The voice room test failed 3 times out of 5 before and passed 18 times out of 18 since.
- Linking could stay on "Getting your chats" for good: Windows doesn't let a file be replaced while an antivirus reads it, and saving the settings failed for that moment (3 of 60 tries). Settings, keys and received files now try again, and linking goes on without waiting for them. Deleting a removed account tries again as well.
- Once the window stopped drawing while the rest of Fetch went on. **The cause wasn't found** and it couldn't be repeated, not even with Fetch on one slow processor. Fetch now notices a window that stopped drawing or broke, builds it again within about 30 s and notes the place in `errors.txt` in its data folder, without any text of messages. A stop made on purpose is repaired this way.

The first start after an installation took 14 s on an idle computer and 17 to 49 s on a busy one, because the antivirus reads every library once. Later starts took 2 s, and up to 16 s on a busy computer. A small bubble with moving dots shows that Fetch is coming, but in the first start only shortly before the window.

On a computer that is busy with something else, give the Windows tests more time with `-Dfetch.patience=4`.

Not verified: a real microphone, camera and speakers, sharing a real screen, another computer, Windows 10, a real phone, calls over mobile networks, and what a call sounds like. The computer's own sound isn't sent with a shared screen.

## Version 1.2.0, calls in one button, moving backdrops and banners (2026-12-24)

The counts above include this part. Looked at on an emulator and on Windows: the six backdrops, the ten banners that reach out of their frame, nine patterns, five effects, the five ways the call button unfolds, the new Appearance page, a narrow window, text at 130 %, and a call with a made-up picture and a shared screen. The Moiré backdrop was only looked at on Windows; on the phone it is covered by the tests.

**Update from 1.1.2**: the released 1.1.2 with an identity, a server and a message, then the release build of 1.2.0 over it. All three stayed and nothing crashed.

**Smoothness**, on an emulator that draws with a real graphics card (`-gpu host`), release build:

| What | Pictures a second | Half of them took at most | 95 % took at most |
|---|---|---|---|
| Home with Space | 31 (the limit is 30) | 17 ms | 18 ms |
| Profile with the Devil banner | 62 | 24 ms | 27 ms |

**Processor**, as a share of one core:

| | Space | None |
|---|---|---|
| Emulator, release build | 9 % | under 1 % |
| Windows, packaged program | 12 % | 2 % |

These are short samples of 8 to 15 s and vary by a few percent. The scene stands still in battery saver and when nobody can see it: 4 pictures in 8 s and 0 in the background. An emulator without `-gpu host` draws on the processor and shows 12 to 25 pictures a second, which says nothing about a phone.

Problems the measuring found, now fixed:

- The leaves were worked out anew for each picture, which took 150 ms on the slow emulator. They are now drawn once and reused.
- The samples in the banner gallery moved while they were out of sight.
- The backdrop's clock went on with the plain background, 11 % of a core on Windows for nothing.
- A backdrop and a banner asked for a picture each. They now share one.

Not verified: a real phone and its battery, a slow phone, and a real camera and microphone.

## Screenshots for the README

`DemoData.kt` in `app/src/androidTest` fills an **empty, throwaway** phone with a made-up server, chats and calls. Normal test runs skip it. It replaces the app's identity, so never run it on a phone that is in use.

1. Start an emulator with `-read-only`, clear the app's data and put the pictures it reads into `/data/local/tmp/demo`. They aren't in the repository.
2. Fill it, in airplane mode: `adb shell am instrument -w -e demo seed -e class com.fetch.app.DemoData#seed com.fetch.messenger.test/androidx.test.runner.AndroidJUnitRunner`
3. Keep it alive for up to 15 minutes: the same with `-e demo hold` and `DemoData#hold`. `adb shell setprop debug.fetch.scene <incoming|voice|grid|video|none|stop>` picks the call to show.

The pictures of the Windows version come from the same account:

1. `adb shell am instrument -w -e demo backup -e password <any> -e class com.fetch.app.DemoData#backup …` writes `files/demo.fetchbackup` in the app's data. `adb exec-out run-as com.fetch.messenger cat files/demo.fetchbackup` copies it.
2. `DemoShots <new folder> <backup> <password> <folder with the pictures>` in `windows/src/test` draws the pages into `windows/build/shots/demo`, without a window on the screen. With `sizes` at the end it draws them in three widths instead, to check that nothing breaks.

Problems this found, now fixed: the name and time were hard to read on a bright video call; a notification from a forum room opened it as a plain chat; a camera without a 360p size sent 480p.

## Version 1.2.1, the colour field and the banners (2026-12-24)

Measured in the emulator with release builds, 1.2.0 against 1.2.1. `dumpsys gfxinfo` counts the frames of a three-second drag, or of four seconds of scrolling.

| What | 1.2.0 | 1.2.1 |
|---|---|---|
| Dragging the accent, median and 90th percentile | 36 to 38 ms, 46 to 48 ms | 25 ms, 27 to 28 ms |
| Dragging a profile colour | 42 ms, 46 ms | 29 ms, 32 ms |
| Scrolling a profile with the Planet over a photo, late frames | 27 of 252 and 19 of 259 | 8 of 270 and 10 of 264 |

**Update from 1.2.0**: the released 1.2.0 with an identity, a server, an accent and a banner, then the release build of 1.2.1 over it. All of them stayed and nothing crashed.

A drag is saved once, when the finger lifts. A banner is one layer that scrolling only moves. A real phone has not been measured.

## Version 1.2.2, the look of a chat and the lock on Windows (2026-12-24)

Unit tests 196, Windows tests 51, app tests in the emulator 15, `:core:data` 17 and `:core:call` 4. All passed.

- **Look of a chat**: one side saves a photo for both, and it arrives with its full brightness. Changing only the darkness and the colours reaches the other side without sending the picture again. "Just me" leaves the other side alone. From a linked computer the same works with a small and a large photo.
- **Older versions**: a message with a look can still be read by the format of 1.2.1, which shows the background without the colours. A background sent by an older version keeps the colours that are there.
- **Lock on Windows**: going from one window of Fetch to another, or to a file dialog, doesn't lock. Leaving all of them does. The PIN can be typed with the upper row and the number pad, when unlocking and when choosing a new one.
- **Full pictures on Windows**: the title bar underneath no longer takes the click meant for the X.
- **Database**: one put back to the structure of 1.2.1 opens with its messages and background.
- **Update from 1.2.1**: the released 1.2.1 in the emulator with an identity, a message and a chat background, then the release build of 1.2.2 over it. All of them stayed.
- **Real windows**: `-Dfetch.windows=true` opens two for a moment and changes between them. Fetch counted as left only after both were closed. A real call in its own window has not been tried with the lock on.

An open sheet or picture used to stay above the lock screen. It is hidden now while Fetch is locked.

## Version 1.2.3, photos from the camera (2026-12-24)

All 196 unit tests and all Windows tests passed. Two of the Windows ones are new and use a pretended camera. The debug build was tried by hand in the emulator, with its made-up camera.

- **Several at once**: three photos, one drawn on and one removed, arrive in the order they were taken. The caption is under the last one, and the first one is the answer to the message replied to.
- **Nothing gets lost**: without a connection the photos and the caption come back with the reason, and can be sent again. Turning the phone, leaving the app and closing the chat while sending keep them too.
- **Nothing stays behind**: the files are deleted after sending and after throwing them away.
- **Held sideways**: the photo is upright.
- **Update from 1.2.2**: the released 1.2.2 in the emulator with an identity and an unsent message, then the release build of 1.2.3 over it. Both stayed, and two photos could be taken and sent.

On Windows a full-screen page such as the photo preview had no back button. It has one now.

Not verified: a real camera on a phone or a computer, the flash, the camera during a video call, and slow mode, where only one photo can be taken at a time.

## Version 1.2.4, frames over the background and the buttons of a call (2026-12-24)

All 196 unit tests, all Windows tests and the 13 screen tests in the emulator passed. Ten of the Windows ones are new.

- **Frames**: over a moving background, chats, contacts, calls, servers, rooms and settings lie in frames that darken what is behind them. The tests look at the colour next to the words, on Windows, over the busiest background. The same pages were looked at in the emulator, also with letters at 130 %.
- **Without a background** nothing is framed, and lists and settings stay where they were. The pages in the emulator look like those of 1.2.3. Two small things did change: the label of the "Size" slider got more room, and so did the shortcuts on the empty page on Windows.
- **Buttons of a call**: all of them stand in a row unless "Fold into one button" is on. The row fits a phone 320 dp wide. An installation that is updated starts with the row too.
- **Scrolling**: a list of 40 chats over the leaves, 20 drags, three times for each version, both built without debugging, before the last small corrections. The middle result is 1.7 % late frames, 1.1 % in 1.2.3. The app starts in 521 ms, 516 ms in 1.2.3.
- **Update from 1.2.3**: the released 1.2.3 in the emulator with an identity and an unsent message, then the release build of 1.2.4 over it. Both stayed.

The emulator said "Fetch isn't responding" once, a minute after it had started, with a debug build and everything drawn by the processor. It didn't come back in the starts after that.

Not verified: a real phone, and a call between two real phones with the new row.

## Version 1.3.0, less battery in the background (2026-12-25)

Measured in the emulator with the screen off, for three minutes after a minute to settle, on real relays. Both versions are debug builds. Only packets to and from relays count. The radio is taken to stay on for five seconds after each.

| | 1.2.4 | 1.3.0 |
|---|---|---|
| Radio on, nothing happening | 78 % | 24 to 34 % |
| Radio on, hosting a server | 71 % | 18 to 38 % |
| Processor per minute, nothing happening | 903 ms | 10 ms |
| Processor per minute, hosting a server | 680 ms | 37 ms |

- **Deep sleep**: with the emulator forced into it and the clock set forward, the alarm came, the resting relays were visited, and the phone was let go after 8 seconds. One of the six relays didn't work, and was not waited for.
- **Messages between two phones in the background**, both ways, with four relays, and one that only a resting relay had: in the Windows tests, which run the same code.
- **A late message**: after a time without any relay everything is asked for again. Without that a message sent late under its old date could have taken hours. Found while checking, before the release.
- **An old fault**: two relays that connected at the same moment could leave one of them shown as "connecting" for ever. It is fixed.
- **Windows**: hidden, a trial copy took 219 ms of processor time a minute, so there was little to win. The backdrop now rests when another program is in front. How much that saves was not measured.
- **Update from 1.2.4**: the released 1.2.4 in the emulator with an account, a server and a message, then the release build of 1.3.0 over it. All stayed, and in the background three connections were left.
- **All tests**: 205 unit tests, 13 in the emulator, 68 on Windows.

Not verified: how long a real phone's battery lasts, and whether its maker's own warning goes away.

## Version 1.3.1, links that open (2026-12-25)

- **Emulator, on the real internet**: links to YouTube and Seznam got their cards. A tap on the card and a tap on the address both opened Chrome at the right place. Holding the address opened the message's menu.
- **Page reader**: tried on twelve public sites. All gave a title and eleven a picture.
- **Windows**: the tests click an address, the word next to it, a covered address and a card, and use the right button and a long touch. A slow site keeps messages in order, a dead one holds a message for 2.5 seconds at most. The browser is a stand-in there.
- **What is never asked**: addresses inside the device or the home network, also after a redirect, and sites without https. Covered by `PagePeekTest`.
- **Update from 1.3.0**: the released 1.3.0 in the emulator with an account, a server and a link, then the release build of 1.3.1 over it. All stayed, and the old link opens.
- **All tests**: 230 unit tests, 13 in the emulator, 17 of the data layer in the emulator, 74 on Windows.

Not verified: the real browser on Windows opening from a click, and a real phone.

## Version 1.3.2, stories (2026-12-25)

- **Emulator and a second account, over the real relays**: a story with a photo, a title, a description and a sound reached the phone, and its author learned who had looked. A story made on the phone with a filter, text and a sound reached the other side with the right length of stay. Holding a finger on a story hides everything but the picture and stops the time.
- **Making one on the phone**: a photo from the gallery and one from the camera, the six fonts, a sound file cut from second 17. A video without sound says so. Turning the phone in the middle loses nothing.
- **Moving text over the photo**: 439 frames in five seconds, half of them within 16 ms and 99 % within 18 ms.
- **Update from 1.3.1**: the released 1.3.1 in the emulator with an account and a friend, then the release build of 1.3.2 over it. All stayed.
- **Mixed versions**: 1.3.1 ignores a story without an error. It isn't sent again after the update.
- **Windows**: the tests post, look, go on with keys and buttons, delete, leave somebody out, lose a picture on the server, let a story end, and post from a linked computer. An old database gets the new tables.
- **All tests**: 239 unit tests, 19 in the emulator, 17 of the data layer in the emulator, 88 on Windows.

Not verified: a real phone, two fingers on a real screen (the emulator has one), how the sounds sound, and stories up for longer than the tests run.

## Version 1.3.3, photos of the day and comments (2026-12-25)

- **Stories on a linked computer**: the tests first showed the bug. A computer with an older version passes over stories, and nothing brings them back after its update. Now it copies them again once either side was updated.
- **A friend who updates later**: the same for a friend. After the update their device says so quietly, and gets the stories, photos and comments that are still up.
- **Photos of the day**: posting, replacing, deleting, one per day, the streak on both sides, posting from a linked computer, a photo from another day turned down.
- **The wheel**: a won and a lost bet, no second try, none after noon by the server's clock, none without a missed day, and friends who know the result. 2,000 drawn colours are close to half red.
- **Cheating**: friends turn down a longer run than they have seen, a day in the future, a lost bet told as won, two saved days in a row and a longest streak out of nowhere.
- **Comments**: through the author to everybody who sees the story and to nobody else, taken back by their writer, taken down by the author, hearts, and all of it from a linked computer.
- **Mixed versions**: nothing new is sent to somebody whose version can't read it. An older version reads the new greeting without an error.
- **Effects that are gone**: messages from an older version turn into plain words, and there is no button or menu for them.
- **Update from 1.3.2, over the real relays**: the released 1.3.2 in the emulator with an account and a friend who already had 1.3.3. The story arrived, the photo of the day didn't. Ten seconds after the update to 1.3.3 the photo was there. The phone then posted its own with the camera, and the friend's comment and heart came back with notifications.
- **All tests**: 245 unit tests, 20 of the interface and calls in the emulator, 17 of the data layer in the emulator, 103 on Windows.

Not verified: a real phone, the two notifications coming by themselves at 20:00 and 8:00 on a phone that sleeps, and a day that really passes. The tests move the server's clock instead.

## Version 1.4.0, the complete app (2026-12-25)

- **Photo of the day**: only the camera opens, there is no way in from the gallery. A computer without a camera says so.
- **Contacts with their streaks**: everybody is in the list, those with a photo first and with a green ring. Tapping one opens the photo, somebody without a photo opens nothing.
- **Screenshots**: the block is up only while a photo of the day is open. In the emulator a system screenshot of an open photo is black, before and after it is not.
- **Stories from before an update**: a story without hearts and comments gets them once its author has a version that passes them on, on both sides.
- **Turning a server off**: only the owner can. Members see it at once, what they write waits and arrives in both directions after it is on, it stays off after a reconnect, and deleting it while it is off still reaches them. With a backup host the server goes on there, and comes back with nothing lost. The test of that found two devices hosting at once after turning it on again, which is fixed. Also from a linked computer.
- **A computer and a phone of different versions**: a new column in a copied table has to allow being empty, or an older phone would stop the copy on a newer computer. A test checks every column that came later.
- **Update from 1.3.3, over the real relays**: the released 1.3.3 in the emulator with an account and a server, then the release build of 1.4.0 over it. All stayed and the server went on. Somebody joined it, it was turned off, and they knew within seconds. The notice "Hosting 1 server" went away. What they wrote meanwhile arrived after it was turned on. A photo of the day was taken with the camera and posted.
- **All tests**: 245 unit tests, 20 of the interface and calls in the emulator, 19 of the data layer in the emulator, 105 on Windows.

Not verified: a real phone, screenshots on phones of different makers, and a server that is off for days.

## Version 1.4.1, quiet updates (2026-12-25)

- **Quiet download**: a stand-in for GitHub sent the file slowly and broke the connection in the middle. In the app and in the notifications there was nothing about it, only the row in Settings, About says that something downloads. The next try asked for the missing half only.
- **The question**: once the file was complete and checked, one line with the buttons Update and Next time came. In the app it is a card above the chats, otherwise a notification on the phone and a card in the corner on Windows. The card in the corner goes away by itself and comes again after the chosen time.
- **Next time**: the card and the notification went away. After the emulator's clock was moved by 31 minutes it asked again without loading anything. The time can be changed, holds over a restart, and a clock that was moved back doesn't keep it quiet for ever.
- **Update**: from the card and from the notification the new version was installed over the old one without another download, and the account stayed.
- **Update from 1.4.0**: the released 1.4.0 in the emulator with an account, then the release build of 1.4.1 over it. The account stayed.
- **Files that aren't right**: a foreign signature, an old installer, a missing signature and another file than announced are refused without a word, and aren't loaded over and over. An installer that was changed after the download isn't run.
- **All tests**: 245 unit tests, 20 of the interface and calls in the emulator, 19 of the data layer in the emulator, 110 on Windows.

Not verified: a real phone, and a download over a real mobile network.

## Version 1.5.0, the story editor (2026-12-25)

- **Emulator**: text with the keyboard open, empty text that leaves nothing, a pen and a neon line, a sound file whose title, artist and cover are read from the file, a photo as a sticker, dragging into the bin, and a shared story in which the record turns.
- **Windows**: a story with a filter, a frame, text, a drawing, stickers and a song from one account to another. Every way a song can show arrives as it was chosen, and a song that is only heard isn't named.
- **All tests**: 251 unit tests, 111 on Windows, 19 of the interface and calls in the emulator, 18 of 19 of the data layer in the emulator. `longHistory_downloadsQuickly` failed in 3 of 5 runs because the history came in more events than it allows. The released 1.4.1 fails it too, in 1 of 4 runs.

Not verified: a real phone, two fingers on a real screen, and how the sound goes with the moving picture.

## Version 1.5.0, the day of the photo (2026-12-26)

- **Windows**: a photo of the day ends at midnight in Prague however late it was taken, by itself while the app is open, and its run still counts for a friend who was offline until after midnight. A friend whose clock differs has their country and local time in the list and in the viewer ("Japan 17:34"). 21 tests of the photo of the day and the story screens.
- **Unit tests**: midnight in Prague in summer and winter time, countries of time zones, and nothing shown where clocks agree.

Not verified: two real devices in different time zones.

## Version 1.5.0, hosting, video, reactions, mentions, the archive and the backup (2026-12-26)

In the emulator, the phone app talked to two accounts on a computer through a relay of its own.

- **Hosting a server that is off**: a member's phone takes it over with "Host it", what waited reaches everybody, the owner too, and the owner gets the server back after turning it on. The same on Windows with three accounts.
- **Video in stories**: recorded with the emulator's camera, chosen in the picker, trimmed from 6 to 3 seconds, shared, and played on the phone. The computer got each with its right length. On Windows recorded with a made-up camera and played.
- **Reaction animations**: off by default. Switched on, fire and the laughing face on a message in the emulator. On Windows every one was drawn and looked at.
- **Mentions**: in both directions between phone and computer, with the notification "Ada mentioned you". Whoever is named learns no more than a name, and a private nickname never leaves its owner.
- **The archive**: a photo of the day appears in the calendar, replacing it leaves one a day, and it opens from its square. When its day is over only the owner still has it, on the linked computer too (tested on Windows with moved clocks).
- **Backup**: exported and restored in the emulator through the system's file picker. Chats, streak and the archive came back, and the photo was the same byte for byte. A wrong password, a cut, a changed and a foreign file are refused before anything is touched. A backup made by 1.4.1 restores in the new version, on the phone and on Windows.
- **Update**: the new version installed over 1.4.1 in the emulator kept everything, and that day's photo moved into the archive.
- **The files people get**: the released 1.4.1 in the emulator, then the release build of 1.5.0 over it. The account, the streak and the photo stayed. In that build a video story, a backup and its restore, and a new server worked. The program out of the Windows installer started on empty data, and its signature is valid for 1.5.0 only. 49 of the tests on Windows ran once more with the new version number.
- **All tests**: 331 unit tests, 127 on Windows, 22 of the data layer, 16 of the interface and 4 of calls in the emulator. In the last full run on Windows 124 passed at once. The other three ran out of time on a busy computer and passed when repeated, one of them (recording a video) after the test itself was corrected.

Problems this testing found, now fixed:

- On Windows, a key file that another program held at the moment Fetch opened the account was taken for an empty one and written over, and the account was lost. The released versions have this too. It showed in 2 of 40 restores on a busy computer.
- After restoring a backup, the app that was about to close could use up the note that all contacts need fresh keys, so the one that started next never asked for them.
- The camera for videos and for round video messages closed as soon as it opened. Only this unreleased work had it.
- Dragging the right end of the trim strip went back instead, because Android takes a drag from the edge for that.

Not verified: a real phone, its camera and microphone, how the sound goes with the picture, an archive with hundreds of photos in a backup, and a day that really passes on a phone.

## Version 1.5.1, several photos at once (2026-12-27)

- **Emulator**: six photos chosen in Android's own picker, looked at and sent in one go. They stand in the chat as one block of four with "+2", open into all six, and "Download" put all six into the gallery.
- **Windows**: seven photos chosen in Fetch's own window arrive at the other account as one block, and are deleted together. The sample of a chat's look matches the chat, and message colours go down to black.
- **The files people get**: the released 1.5.0 in the emulator, then the release build of 1.5.1 over it. The account and its server stayed, and in that build photos went out as a block, in the order they were chosen, and were saved to the gallery. The program out of the Windows installer started on empty data, and its signature is valid for 1.5.1 only.
- **All tests**: 331 unit tests, once more with the new version number. The day before, on the same code with the old number: 136 on Windows, 22 of the data layer, 19 of the interface and 4 of calls in the emulator. 22 of those on Windows, on photos, picking files, updates and older versions, ran again with the new number.

Not verified: a real phone.

## Version 1.5.2, sharing to Fetch and ranks (2026-12-29)

- **Sharing in the emulator** (Android 15): Android's list for a photo and for a video shows Fetch and the people in it. Picking one opens "Send to" with that person ticked, and after the button the photo and the video stood in the chat, the video with Fetch not running before. A link lands in the message field.
- **What is refused**: a file named by its path, and a file from Fetch's own storage. Both only say "Fetch can't read that".
- **App lock**: with a PIN, the names leave Android's list at once, and what was shared waits until Fetch is unlocked.
- **All tests**: the unit tests, with new ones for the ranks and for how a download is counted, 145 on Windows, and 22 of the data layer, 16 of the interface and 4 of calls in the emulator.

A problem this testing found, now fixed: the people were missing in Android's list unless "Show message text" was on, and it is off at first.

Not verified: a real phone, several photos shared at once from another app, Android 8 to 14, and sharing after the app's icon was changed. Notifications that lead to what they are about were not tried by hand.

## Version 1.5.2, the list of music (2026-12-31)

- **In the emulator** (Android 15): choosing music opens Fetch's own list. Seven sound files from Music and its folders, Podcasts and Download were all there, with covers. A search for "zlut" finds "Příliš žluťoučký kůň".
- **Where it was used**: a song for a story, which plays in the editor, and a new sound in the settings, which opens in the cutter. The chat and calls use the same list.
- **Permission**: Fetch asks when the list is opened. After two refusals the button leads to the phone's settings, and the songs appear on the way back.
- **Tests**: all 345 unit tests, five of them new for the search, and 144 of the 145 on Windows. The last one, `what is done on the computer happens through the phone`, fails now and then: the first message in a new group, sent from a linked computer, sometimes never reaches the other person (3 of 34 repeated runs). The code for messages was the same as before this change. Fixed below.

Not verified: a real phone, Android 12 and older, which use another permission, and a phone with thousands of songs.

## Version 1.5.2, a lost message, the clock and a phone on its side (2026-12-31)

- **The first message in a new group**: it could arrive before the key it was written with. The phone then asked for the key and got one that begins after that message, which threw the message away. Now the message waits for the earlier key, and no key replaces what another one opens. The test that failed now and then passed 30 times out of 30, and in 5 of them the message did come first.
- **The bar with the clock**, in the emulator (Android 15, with a camera hole in the upper edge): it is away on every screen, in sheets and in full-screen windows. A finger from the very top brings it back on black, Fetch gets smaller, and about 3 seconds later it is gone again.
- **The camera hole**: the top row goes up to the edge next to it. A long chat name or the search field moves the row below the camera.
- **A phone on its side**: the rings of the stories stand in a column on the right, your story first. The column rolls when they don't fit.
- **Tests**: all 346 unit tests and 146 on Windows, one of them new, and 19 of the interface, 22 of the data layer and 4 of calls in the emulator.

During a call Android keeps the bar visible itself, and Fetch leaves room for it. Not verified: a real phone, and Android 14 and older.

## Not verified yet

- What a call sounds like, echo cancelling, the proximity sensor, Bluetooth and wired headsets. The emulator's microphone is silent, so only the arrival of sound packets is checked.
- Calls between real mobile networks, and calls or voice rooms with three or more real phones. The mesh of several people is covered only by simulated tests.
- 1080p and the Auto setting on a real, changing connection. The ladder has unit tests.

- What a voice note sounds like. Notes are recorded, sent and shown, but the emulator's microphone is silent. Taking a photo with the camera.
- The vibration in the intro on a real phone. Emulators don't vibrate.
- A server with more than two real phones, or with a long history over the real relays. Both are covered only by the simulated tests.
- QR scanning, because the emulator has no physical camera.
- Biometric unlock.
- Economy mode and the 15-minute worker.
- A real phone, and Android versions below 14 (the screenshot notice needs 14+).
- A bot's timed message when Android has killed the host's app completely. Deep sleep with the app alive is verified.
- A greeting by a bot over the real relays. The simulated tests cover it.
