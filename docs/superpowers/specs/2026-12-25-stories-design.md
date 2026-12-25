# Stories and their editor

Part 2 of 3. Part 1 was frames and call buttons (1.2.4), part 3 is daily moments with streaks and gets a design of its own.

The user split this part in two: **1.3.2** has photo stories with the editor, **1.3.3** adds video and cutting on a timeline. This document is about 1.3.2, on the phone and on Windows.

## Intent

A place in Messages where friends see what somebody is up to without being written to: a photo of today, or of a holiday that stays up for a month. It takes the place of the rail (home, servers, groups) at the top of Messages, as Instagram has it.

## What the user decided

- Rings at the top of Messages, in place of the rail. A press on one shows the story.
- Photo, filters, text (colour, font, background, also see-through), stickers, music or a sound.
- Before it goes: a title, a description and how long it stays, a month for instance.
- Friends only. Phone and PC. Versions 1.3.2 and 1.3.3.

## Our calls

- Friends are accepted contacts. People met only through a group are not, unless one has written to them. Single people can be left out; the choice is remembered for the next story.
- The author sees who looked. It follows the setting for read receipts, as in chats: who doesn't send them isn't listed.
- No notification for a new story: the ring lights up. Nobody asked for one more thing that beeps.
- A story can't be changed once it is up, only deleted.
- How long: 6 hours, 24 hours (preset), 3 days, 1 week, 1 month, or any number of hours or days up to 30 days.
- Moving stickers stand still, because a story is a photo. That changes with 1.3.3.
- On Windows the strip at the very left keeps the servers and groups. The rings are above the list of chats.
- "New group" is in the sheet behind the plus in Messages already, servers have their tab. Nothing is lost with the rail.

## Approaches

1. **To each friend by the ratchet that messages use (picked).** Encrypted for each of them, kept by relays while they are offline, sent again until acknowledged. The photo lies encrypted on the media server and each device keeps its own copy. Costs one small event per friend.
2. A story on a public relay under a key all friends hold. One event for everybody, but leaving somebody out means a new key for all, and relays would see that something is published for a month.
3. Straight from the author's device. Nothing on servers, but nobody sees it while the author is offline.

## On the wire

Three bodies, unnumbered and acknowledged like the shared background, so versions before 1.3.2 drop them without a hole:

- `story`: id, start, end, title, description, picture (`Body.Media`), a small preview, optional sound (`Body.Media`) with its name.
- `storygone`: ids the author took down.
- `storyseen`: ids the reader looked at.
- `storyask`: ids whose files the media server no longer has. The author's device uploads them again and answers with the same `story`, at most once in 10 minutes for each story.

The receiver doesn't trust it: only from an accepted contact, end at most 31 days after the start and never later than 31 days from now, titles of 60 and descriptions of 400 characters, a picture of at most 8 MB, a sound of at most 3 MB, a preview of at most 9 kB, at most 40 live stories of one person. A story that arrives after its own `storygone` stays gone.

A story ends by itself everywhere. Its row, its files and what is still waiting to be sent go with it. Blocking somebody deletes theirs.

A friend who is accepted later gets the stories that are still up.

## Stored

Database version 8: `stories` and `story_views`. Paths of files stay on each device; everything else is copied to linked computers by the usual triggers. New acts for a computer: post, take down, seen. A computer loads the files from the media server, or from its phone.

## Screens

**Rings.** The first is "Your story" with a plus. Then friends: unseen first, then by time. The ring is split into as many parts as there are stories; unseen parts are bright, seen ones grey.

**Editor.** One canvas of 9:16, drawn by the same code that makes the final picture of 1080 by 1920, so nothing moves between the preview and the result. The photo fills the frame or lies on a ground made of its own colours; with nothing selected it can be moved, scaled and turned. Things on it are moved with one finger, scaled and turned with two; a computer has the wheel, and both have sliders. Tools: Filters, Text, Stickers, Sound. Undo goes back step by step.

- Filters: colour matrices with a strength, drawn by the graphics chip.
- Text: 6 fonts, 3 alignments, any colour, a background from none to solid in any colour.
- Stickers: the library that chats use, and large emoji.
- Sound: sounds from the library, or up to 30 seconds out of any sound file, with the part to be picked.

**Details.** Title, description, how long, who sees it, Share.

**Viewer.** The whole screen; on a computer the picture stands in the middle. Bars on top show how many there are and how far it is. A press on the right goes on, on the left back, holding pauses, a pull down or Escape closes, arrow keys work. A photo stays for 6 seconds, with a sound as long as the sound. The author sees who looked and can delete it. Others can open the chat.

## Not in it

Video, cutting, drawing, reactions to stories, stories of groups or servers, moments, streaks, changing a story that is up.

## Order of the work

1. Protocol, tables, engine: post, receive, take down, seen, ask again, end, late friends. Tests with two accounts and with a linked computer.
2. Files: upload, fetch, sound cut out of a longer one.
3. Rings and viewer.
4. Drawing and editor.
5. Details and who sees it.
6. All tests, the emulator, notes in `docs/testing.md`, pictures.
