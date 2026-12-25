# Photos of the day, streaks and comments (1.3.3)

Part 3 of 3 after frames and stories. It takes the place of video stories, which were planned for this version.

## What the user decided

- One button from which everybody's photos of today can be seen. A photo is there for 24 hours.
- One photo a day. It can be replaced or deleted; a deleted one doesn't count for the streak.
- Next to each person: the streak, the longest one and how many photos of friends they have looked at. The longest streak also in the profile.
- A missed day brings a notification and a bet on red or black, with a wheel to the right of the buttons. The right colour saves the streak, the wrong one ends it. This works for 12 hours after the missed day.
- It should be hard to cheat.
- Comments on stories and on these photos, as on Instagram.
- Stories have to reach a linked computer and a friend who updates later. The message effects go.

## Our calls

- The button is in the row of stories, right after "Your story". A flame with the streak, bright when friends have something new.
- Days are calendar days where the person is, not 24 hours since the last photo. Otherwise the time to post would creep forward every day. A streak is safe with a photo before midnight, and a missed day can be saved until noon.
- A saved day keeps the streak alive but doesn't add to it. After a saved day the next one can't be missed too.
- A photo with a date in it has to be from today. Screenshots and the like have none and are let through. (Until 1.4.0, see below.)
- Friends who are left out of stories don't get these photos either.
- Notifications: at 20:00 when a streak would end at midnight, at 8:00 when the wheel can still save one. Once each.
- Comments can be read by everybody who sees the story, and the sheet says so. A heart goes only to the author.

## Against cheating

There is no server that could keep score, so friends' devices do.

- A streak travels as its days, one letter each, not as a number. Every friend counts it and compares it with the days they have already seen. A run can't get older, a missed day can't get a photo, and a longest streak can't appear out of nowhere. What contradicts is ignored.
- The colour comes from a hash of the person, the start of the run and the day. Trying again gives the same colour. Friends work it out too, so a lost bet can't be told as a won one.
- The bet is stored and sent before the wheel stops. Closing the app changes nothing.
- The day comes from the clock of the media server that takes the photo, not from the device. The bet needs a connection for the same reason. Without a time from the server the device's clock is used.

What this can't stop: a changed version of Fetch can work the colour out before it bets, and somebody can post a photo of a photo. A new friend has seen nothing yet and has to believe the days within reason.

## On the wire

- `hello` now says the level the sender's version understands, and the level it knows of the other side. Every device says it to all friends once after an update. Whoever hears a higher level than before sends everything that is still up. A list of versions on a server would do the same, but there is no server.
- `story` got a photo's day with the streak, and a mark that its author passes comments on.
- `storynote` goes to the author, `storynotes` from the author to everybody who sees the story. Somebody they don't know is a name and a mark made of the story and the person's id, which only friends of that person can recognise.
- `storylike` and `streak` for the rest.
- Older versions get none of these. They would take a photo of the day for a story.

## A linked computer

An older version passes over tables it doesn't know, and its place in the copy moves on. After an update on either side the computer goes back to the first of the newer tables and copies from there again. New: `streaks`, `story_notes`. The phone decides about a bet and about the days; the computer asks it.

## Message effects

Ink, bomb, time capsule, burning, earthquake, nuke and sweep are gone, with their button. What was sent before shows its words. What was meant to disappear still does. Sealed messages can't be made any more, but old ones open with their password. A message with an effect from an older version is shown as plain words.

# Changes in 1.4.0

## What the user decided

- The photo of the day comes only from the camera. Picking one from the gallery is gone.
- A list of contacts with their streaks. Tapping somebody opens their photo if there is one, and a green ring around their picture says so.
- These photos can't be screenshotted.
- Hearts and comments on stories as well.
- Servers can be turned off and on again, so that they don't have to run in the background.
- 1.4.0 is the complete app.

## Our calls

- A computer without a camera can't make a photo of the day. It says so.
- While a photo of the day is open, Android shows black in screenshots and recordings, and Windows leaves the window out of them. A second device pointed at the screen can't be stopped, and neither can a changed version of Fetch. Versions before 1.4.0 don't block it.
- Stories posted before their author had 1.3.3 had no hearts and comments for good. Now they get them as soon as the author has a version that passes them on.

## Turning a server off

- Only the owner can. A turned-off server doesn't run on their device: no beats, no bots, no answers, and it doesn't keep the connection open. It stays off after a restart.
- The last beat says `off`. Members see "turned off" at once instead of "host offline" some minutes later. Versions before 1.4.0 pass over the mark and see an offline host after a while.
- What members write waits in their outboxes and on the relays, as it does when the host's phone is off. The outbox tries for 14 days.
- With a backup host the server goes on there right away, and the owner's device doesn't ask for it back until it is turned on. A backup host with an older version takes over after 6 minutes.
- Turning it on goes the way of a restart: listen for somebody who hosts meanwhile, take the server back from them or go on.
- Deleting a turned-off server still tells the members.
- A linked computer asks the phone, which needs 1.4.0 for it.
