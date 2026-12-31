<h1 align="center">Fetch</h1>

<p align="center">Private messages, calls and servers without a company in the middle.</p>

<p align="center"><b>Complete app.</b> Since version 1.4.0 everything Fetch was meant to do is in it.</p>

Fetch is a messenger for Android and Windows that has no central server and needs no phone number, email or sign-up. Messages are end-to-end encrypted on your own device and travel through public Nostr relays, which can't read them. You add people with a code and a password or by scanning a QR code, and a 20-character safety code shows that nobody is listening in. Chats and groups have replies, threads, reactions, photos, voice messages, disappearing messages and a notice when someone takes a screenshot. Up to 20 photos go at once and arrive as one block, videos, files and links can be shared to Fetch from other Android apps, and every chat can have its own photo behind it and its own colours. Stories show your friends a photo or a video of up to a minute for anything from an hour to 30 days, with text, drawing, filters, stickers and music, picked from a list of every song on your phone that you can search. They are encrypted for each friend, and you see who looked, who liked it and what they wrote under it, and you can mention friends there with @. Once a day you can take a photo of your day with the camera and keep a streak going. A long streak earns ranks, from Photographer after 20 days to Eternal after 1000, and you choose which one your profile shows. All your contacts are listed with their streaks, a ring that moves marks who has a new photo, and Fetch blocks screenshots of these photos. When the day is over, a photo stays only with you, in a calendar of your own. You can also run a whole server from your own phone or computer, with text, voice and forum rooms, roles, polls, custom emoji and stickers, and turn it off and on whenever you like. While it is off, any member can host it. Private rooms are encrypted with a key of their own that only the chosen members ever get. Voice calls, video calls and screen sharing go straight from one device to the other. Bots you build without code, moving backdrops, profile banners and server themes make the place yours.

On a computer, Fetch can have accounts of its own, several in one window, or be linked to your phone. A linked computer gets a copy of your chats and sends everything through the phone, so your keys never leave it. The phone has to be on and connected for that.

## Screenshots

### Windows

<table>
  <tr>
    <td width="50%"><img src="docs/screenshots/windows-chat.webp" alt="Fetch for Windows: stories and chats, an open chat and the profile of the person in it"></td>
    <td width="50%"><img src="docs/screenshots/windows-server.webp" alt="Fetch for Windows: a server room with a poll and the list of members"></td>
  </tr>
  <tr>
    <td align="center"><sub>Stories and chats, with the other person beside them</sub></td>
    <td align="center"><sub>A server and its members</sub></td>
  </tr>
</table>

### Android

<table>
  <tr>
    <td width="25%"><img src="docs/screenshots/server.webp" alt="A server with text, forum, private and voice rooms"></td>
    <td width="25%"><img src="docs/screenshots/memes.webp" alt="A room with a meme, reactions, a bot message and a poll"></td>
    <td width="25%"><img src="docs/screenshots/direct.webp" alt="A direct chat with a photo, a voice message and a screenshot notice"></td>
    <td width="25%"><img src="docs/screenshots/private.webp" alt="A private room encrypted with its own key"></td>
  </tr>
  <tr>
    <td align="center"><sub>Your own server</sub></td>
    <td align="center"><sub>Polls, reactions, custom emoji</sub></td>
    <td align="center"><sub>Disappearing messages, screenshot notice</sub></td>
    <td align="center"><sub>Private room with its own key</sub></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/chats.webp" alt="Rings of stories above the list of chats, over a moving backdrop"></td>
    <td><img src="docs/screenshots/profile.webp" alt="A profile with a cat that reaches out of its banner, and a safety code"></td>
    <td><img src="docs/screenshots/banners.webp" alt="Choosing colours, a banner and a frame for a profile"></td>
    <td><img src="docs/screenshots/appearance.webp" alt="The Appearance page with its colour fields and backdrops"></td>
  </tr>
  <tr>
    <td align="center"><sub>Stories and chats, over a moving backdrop</sub></td>
    <td align="center"><sub>Profile and safety code</sub></td>
    <td align="center"><sub>Colours, banners and frames</sub></td>
    <td align="center"><sub>Any accent, any backdrop</sub></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/moments.webp" alt="Photos of the day: a streak of 12 days, the time left today and the contacts with their streaks, a green ring around those who have a photo"></td>
    <td><img src="docs/screenshots/story.webp" alt="A friend's story: a duck on a lake with the words out of office"></td>
    <td><img src="docs/screenshots/comments.webp" alt="Three comments under a story"></td>
    <td><img src="docs/screenshots/story-filters.webp" alt="The story editor with a row of filters under a photo of pyramids"></td>
  </tr>
  <tr>
    <td align="center"><sub>A photo a day, and your streak</sub></td>
    <td align="center"><sub>A friend's story</sub></td>
    <td align="center"><sub>Comments</sub></td>
    <td align="center"><sub>Filters, text, stickers and sound</sub></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/video-call.webp" alt="A video call with its controls folded into one button"></td>
    <td><img src="docs/screenshots/voice-room.webp" alt="Six people in a voice room"></td>
    <td><img src="docs/screenshots/screen-share.webp" alt="Someone sharing their screen in a voice room, with the controls unfolded"></td>
    <td><img src="docs/screenshots/bots.webp" alt="A bot with two timed rules"></td>
  </tr>
  <tr>
    <td align="center"><sub>Video call, controls folded away</sub></td>
    <td align="center"><sub>Voice room</sub></td>
    <td align="center"><sub>Screen sharing</sub></td>
    <td align="center"><sub>Bots without code</sub></td>
  </tr>
</table>

<sub>The people, messages and calls in these pictures are made up.</sub>

## Install

Everything is in the [latest release](https://github.com/OpiKula2877/Fetch/releases/latest). Later versions download quietly. Once one is ready, Fetch asks with two buttons, **Update** and **Next time**. The settings show how far a download is.

### Android

You need a phone with Android 8.0 or newer.

1. Download the file that ends in `.apk`.
2. Open it and, if Android asks, allow installing apps from this source.
3. Tap **Install**, open Fetch and pick a name.

### Windows

Fetch was tried on Windows 11.

1. Download the file that ends in `-setup.exe`. You don't need the `.sig` file next to it.
2. Open it. The installer has no paid certificate, so Windows may warn that it doesn't know the publisher. The release notes list the file's SHA-256 if you want to check it first.
3. Open Fetch and choose **Create identity** to start fresh, or **Link my phone** to use the one you have. To link, go on the phone to Settings, Linked computers, **Link a computer** and scan the code.

The first start can take up to a minute.
