<h1 align="center">Fetch</h1>

<p align="center">Private messages, calls and servers without a company in the middle.</p>

Fetch is a messenger for Android and Windows that has no central server and needs no phone number, email or sign-up. Messages are end-to-end encrypted on your own device and travel through public Nostr relays, which can't read them. You add people with a code and a password or by scanning a QR code, and a 20-character safety code shows that nobody is listening in. Chats and groups have replies, threads, reactions, photos, voice messages, disappearing messages and a notice when someone takes a screenshot. You can also run a whole server from your own phone or computer, with text, voice and forum rooms, roles, polls, custom emoji and stickers. Private rooms are encrypted with a key of their own that only the chosen members ever get. Voice calls, video calls and screen sharing go straight from one device to the other. Bots you build without code, moving backdrops, profile banners and server themes make the place yours.

On a computer, Fetch can have accounts of its own, several in one window, or be linked to your phone. A linked computer gets a copy of your chats and sends everything through the phone, so your keys never leave it. The phone has to be on and connected for that.

## Screenshots

<table>
  <tr>
    <td width="25%"><img src="docs/screenshots/server.webp" alt="A server with text, forum, private and voice rooms"></td>
    <td width="25%"><img src="docs/screenshots/memes.webp" alt="A room with a meme, reactions, a bot message and a poll"></td>
    <td width="25%"><img src="docs/screenshots/gta.webp" alt="A room where a bot removed a message"></td>
    <td width="25%"><img src="docs/screenshots/private.webp" alt="A private room encrypted with its own key"></td>
  </tr>
  <tr>
    <td align="center"><sub>Your own server</sub></td>
    <td align="center"><sub>Polls, reactions, custom emoji</sub></td>
    <td align="center"><sub>A bot keeping order</sub></td>
    <td align="center"><sub>Private room with its own key</sub></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/chats.webp" alt="The list of chats"></td>
    <td><img src="docs/screenshots/direct.webp" alt="A direct chat with a photo, a voice message and a screenshot notice"></td>
    <td><img src="docs/screenshots/incoming-call.webp" alt="An incoming video call"></td>
    <td><img src="docs/screenshots/video-call.webp" alt="A video call"></td>
  </tr>
  <tr>
    <td align="center"><sub>Chats and groups</sub></td>
    <td align="center"><sub>Disappearing messages, screenshot notice</sub></td>
    <td align="center"><sub>Incoming call</sub></td>
    <td align="center"><sub>Video call</sub></td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/voice-room.webp" alt="Six people in a voice room"></td>
    <td><img src="docs/screenshots/screen-share.webp" alt="Someone sharing their screen in a voice room"></td>
    <td><img src="docs/screenshots/bots.webp" alt="A bot with two timed rules"></td>
    <td><img src="docs/screenshots/profile.webp" alt="A profile with a frame, an effect and a safety code"></td>
  </tr>
  <tr>
    <td align="center"><sub>Voice room</sub></td>
    <td align="center"><sub>Screen sharing</sub></td>
    <td align="center"><sub>Bots without code</sub></td>
    <td align="center"><sub>Profile and safety code</sub></td>
  </tr>
</table>

<sub>The people, messages and calls in these pictures are made up.</sub>

## Install

Everything is in the [latest release](https://github.com/OpiKula2877/Fetch/releases/latest). Later versions come through **Update** in Settings, About.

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
