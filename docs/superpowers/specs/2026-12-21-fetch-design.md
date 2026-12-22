# Fetch — design

## Intent
Fetch is a private messenger for Android. It works like Messenger for people and Discord for communities, and it has **no central server**. Encrypted traffic goes through public Nostr relays. Every conversation is stored locally on the phones that take part in it. A Discord-style server is hosted on its owner's phone. Everything Discord sells through Nitro (custom emoji, profile effects, themes, bigger uploads) is free.

The look is **modern and mysterious**. It is near-black and monochrome with small, precise type. The terminal shows up only as a hint: mono metadata, a typing cursor, and the boot intro with the glitch skull. It must never look like a shabby CMD clone. The UI language is English.

## Goals
- Phase 1 must be polished end to end: intro, design system, identity, avatar menu, contacts with a verified handshake, 1:1 DMs, P2P groups, background delivery, media, privacy and presence.
- Security must be genuinely good. Relays only ever see ciphertext. Each message gets a fresh key through a ratchet. Contact identity is verified with a 20-character safety code.
- Text is always readable, whatever background or theme the user picks.
- Every feature is covered by tests (JVM unit tests for crypto and protocol, Compose tests for UI) and checked on two emulators.

## Non-goals (for now)
- iOS and desktop.
- A self-hosted relay or any Fetch-operated infrastructure.
- Multi-device for one account.
- Bots written as code or run by an outside service. Bots are rules only.

## Anti-goals
- AI-slop visuals: gradients for their own sake, generic Material defaults, oversized type, emoji-icon soup.
- Anything that lets a relay operator read content or learn the social graph from tags.
- Text that can become unreadable.

## Constraints
- Kotlin with Jetpack Compose. No WebView anywhere.
- minSdk 26, targetSdk 35, compileSdk 36.
- Build with the cached toolchain: Gradle 8.14.3, AGP 8.13, Kotlin 2.2.x, Compose BOM 2025.10.
- The background connection is a foreground service. Google push (FCM) is impossible without a server.

## Decided by the user
- The handshake is ECDH with a 20-character safety code, plus a ratchet.
- Contacts are added with code + password, or by QR. The receiver accepts.
- There is a persistent foreground service, with an economy mode in settings.
- Media is P2P first, with an encrypted Blossom upload as fallback.
- Chat has replies and threads, reactions, edit and delete, voice messages.
- Privacy covers disappearing messages (configurable), app lock, panic PIN, and a screenshot **notice** posted into the chat instead of a block.
- Presence covers read receipts, typing, online status and last seen, each toggleable.
- Servers get a backup host, custom emoji and stickers, polls and pins, and forum channels.
- Streaming covers voice rooms, screen share, camera and video calls, and 1:1 and group calls. Quality presets include **Auto**.
- Bots are no-code rules.
- Design direction is "Signal-dark with server rail".

## Visual system
- **References**: Signal dark (density, bubbles), Session (anonymous, mysterious tone), Discord (server rail, roles), Vercel Geist and Linear (typography and hairlines).
- **Palette**:
  - bg `#000000`, raised `#0A0A0A`, surface `#0D0D0D`, elevated `#141414`
  - hairline `#1A1A1A`, stroke `#2A2A2A`
  - text primary `#EDEDED`, secondary `#A1A1A1`, muted `#8A8A8A` (icons and dividers `#6B6B6B`)
  - accent: user-chosen, default `#EDEDED`
  - danger `#E5484D` (used only for destructive actions)
- **Type**: Geist (UI) and Geist Mono (metadata), both bundled under OFL.
  - display 22sp, title 15sp, body 13sp, bodySmall 12sp, label 11sp, meta 10sp mono
  - the wordmark is `FETCH` in Geist Mono with 0.3em tracking
- **Shape**: avatars are circles, servers are 14dp squircles, bubbles 16dp with a 4dp tail corner, sheets 20dp. Borders are 0.5–1dp hairlines. There are no drop shadows.
- **Motion**: springs (medium-low stiffness) and stagger reveals. Glitch is limited to brief RGB-split moments: intro, avatar tap, errors.
- **ContrastGuard**: for custom backgrounds, sample the average luminance under each text region (downscaled bitmap). If contrast with the text color is below 7:1, draw a scrim (`#000` at a computed alpha) or switch the bubble to a solid surface.

### Screens (Phase 1)
1. **Intro**: CRT power-on line, systemd log scroll (~1.2 s), char-grid skull with laughing jaw and chromatic glitch (~1.6 s), collapse to the `FETCH` wordmark, fade. A tap skips it. The length is set in settings: Full / Short / Off.
2. **Onboarding**: pick a display name, then the keys are generated (the progress shows real key fingerprints), then set the contact password.
3. **Home**:
   - Top bar: `FETCH` wordmark on the left. On the right, the avatar, ringed by status.
   - Server rail: servers first, then groups.
   - The `// messages` list.
   - Bottom navigation: Messages, Servers, Calls, Contacts.
4. **Avatar menu**: the avatar wobbles (rotation spring ±8° plus scale 0.9→1.05→1 plus 120 ms RGB split), then a top-anchored sheet opens with a staggered list:
   - profile header with code and fingerprint
   - My profile, Share code, Show QR, Status (Online / Idle / DND / Invisible)
   - Appearance, Privacy and security, Notifications, Relays, Storage, About
5. **Conversation**:
   - Header: avatar, name, status line in mono ("typing▍", "last seen 18:42", "verified ✓").
   - Bubbles with reply previews, reactions row, edited marker, ticks (sent / delivered / read), disappearing timer badge, and system lines (screenshot notice, key change).
   - Composer: attach, text, mic hold-to-record, send.
   - Long-press menu: react, reply, thread, copy, edit, delete for everyone, info.
6. **Thread view**: the replies chain for one message.
7. **Contacts**: list, add contact (code + password or scan QR), pending requests (accept or decline), contact detail with safety code and "mark verified".
8. **New group**: pick members, name, avatar. Group info: members, add or remove (admin), leave.
9. **Settings**:
   - Appearance: accent, chat background per chat or global, bubble style, density, CRT/grain effect, intro length and sound.
   - Privacy: read receipts, typing, online, last seen, screenshot notice, default disappearing timer, app lock, panic PIN.
   - Notifications.
   - Relays: list with live status and latency, add or remove.
   - Connection mode: always-on or economy.
   - Storage.

## Protocol

### Identity
- **Relay key**: secp256k1 (BIP-340 Schnorr), used only to sign outer Nostr events. A fresh **ephemeral** key is generated for every outgoing wrap, so relays can't link senders.
- **Identity key (IK)**: Ed25519 for signing handshake material. **DH key**: X25519.
- **Inbox key**: the secp256k1 pubkey that others use as the `p` tag to reach you. It rotates only when the user asks.
- **Contact code**: `fetch:` + base32(inboxPub ‖ x25519Pub ‖ ed25519Pub ‖ crc). The QR carries the same string plus a one-time password.
- Private keys are encrypted at rest with an AES-GCM key held in Android Keystore.

### Envelope (every Fetch message)
- The outer layer is a Nostr event, kind `1059` (gift wrap style).
  - It is signed by an ephemeral secp256k1 key.
  - Its tags are `["p", recipientInboxPub]`.
  - `created_at` is randomized up to −2 days, as in NIP-59.
- `content` is base64 of `version(1) ‖ ephemeralX25519Pub(32) ‖ nonce(24)`. The rest is sealed:
  - The sealed box is encrypted with XChaCha20-Poly1305. Its key comes from HKDF over X25519(ephemeral, recipientDH).
  - The sealed box contains the inner frame: `senderIdentity, type, payload`, signed with the sender's Ed25519 key.
- Payload types:
  - `CONTACT_REQUEST`
  - `CONTACT_ACCEPT`
  - `DM`, where the payload is a ratchet message
  - `GROUP_*`
  - `RECEIPT`, `TYPING`, `PRESENCE`
  - `RESEND_REQUEST`
  - `MEDIA_OFFER`

### Contact handshake
1. A shares the code + password, or a QR.
2. B sends A a `CONTACT_REQUEST`. It carries B's keys, B's display name, B's avatar thumbnail, and `proof = HMAC(Argon2id(password, salt=A.inboxPub), B.ed25519Pub ‖ ts)`.
3. A checks the proof. A wrong password is dropped silently and rate-limited. A sees a pending request and accepts it.
4. A replies with `CONTACT_ACCEPT` and its own profile.
5. Both sides compute `root = HKDF(X25519(A.dh, B.dh), info="fetch-root-v1")` and initialise the Double Ratchet. A is the initiator on accept.
6. **Safety code**: base32(SHA-256(sorted(A.ed25519‖A.x25519, B.ed25519‖B.x25519)))[0..20], shown as `XXXX XXXX XXXX XXXX XXXX` and identical on both phones.

### Double Ratchet
- Follows the Signal spec, with X25519 DH, HKDF-SHA256 for the root KDF, HMAC-SHA256 for the chain KDF, and XChaCha20-Poly1305 for AEAD.
- The header carries `dhPub, pn, n`.
- At most 1000 skipped message keys are stored, and they are deleted after use.

### Groups (P2P, no host)
- Sender keys: each member holds a chain key and an Ed25519 signing key per group. The sender key is distributed over each pairwise ratchet session.
- A group message is encrypted once with the sender's chain. It is fanned out as one wrap per member, because each wrap is addressed to an inbox. Groups are capped at 64 members in Phase 1.
- When a member is removed or leaves, every remaining member rotates their sender key.

### Sync and reliability
- Each sender keeps a counter `seq` per conversation, inside the encrypted payload.
- The receiver stores the highest contiguous `seq` per sender, plus a set of gaps.
- If a gap stays open for more than 30 s after later messages arrive, the receiver sends `RESEND_REQUEST{conv, from, to}`. The sender re-wraps those messages from its local DB with fresh ratchet steps.
- Relay subscriptions use `{"kinds":[1059],"#p":[myInbox],"since": lastSync − 2d}`. Events are deduplicated by event id and by `(sender, conv, seq)`.
- Messages are published to the connected relays that can take them (see the relay limits under Phase 2). A message counts as "sent" when at least one relay returns `OK`.
- Delivery receipts (`RECEIPT delivered/read`) are batched every 1.5 s.
- Servers use sequence numbers assigned by the host, a full download, a hash comparison, and then a live tail (see below).

### Media
- Small items (up to 20 KB after compression: short voice notes, small pictures) go inline in the payload. Base64 is applied three times on the way out, so anything bigger would pass the 64 KB many relays allow.
- Larger items are encrypted with a random XChaCha key. If the peer is online, the plan is to send them over a WebRTC data channel (not built yet). Until then, and as the fallback, they are uploaded to a Blossom server (default `nostr.download`, editable; if it refuses, the next one from a built-in list is tried, because many servers only accept files they can recognise). The message carries `url, sha256, key, mime, size, thumb`.

### Privacy features
- **Disappearing messages**: the timer is set per conversation (off, 30 s, 5 m, 1 h, 8 h, 1 d, 1 w). The setting is synced as a system message. A WorkManager job and an on-open sweep delete expired messages.
- **App lock**: a PIN (stored as an Argon2id hash) and/or BiometricPrompt. It locks on background after a configurable delay.
- **Panic PIN**: a second PIN. Entering it wipes the DB and keys and opens a fresh empty profile.
- **Screenshot notice**: `Activity.ScreenCaptureCallback` on API 34+ inside a conversation sends a `SYSTEM screenshot` message, shown as "Anna took a screenshot of this conversation". It can be switched off in settings.
- **Presence**: `TYPING` (throttled to 3 s), `PRESENCE` (online, idle, dnd, invisible, broadcast to contacts on change and every 5 min while online), last seen. Each toggle also stops you seeing others, in the reciprocal style of WhatsApp.

## Phase 2: servers (built)
- **Identity**: a server's id is an Ed25519 root key made on the owner's phone. The root key never leaves that phone. It signs a certificate for the backup host, so members accept the backup's word without trusting anybody else.
- **Host**: the owner's phone, inside the always-on foreground service. Hosting forces the always-on connection, whatever the battery setting says. The host sends a heartbeat every 2 minutes.
- **Requests**: posts, edits, votes, joins and admin actions go encrypted to the server's inbox. The host checks them against the roles, gives each room entry a `seq`, encrypts it and publishes it once under a tag derived from the current key. The author signs the entry too, so a host can't put words in someone's mouth.
- **Keys**: one key per epoch for the server plus one for each private room. Servers don't use the per-message ratchet, because people who join later must be able to read the history. A new epoch starts whenever somebody loses access to the server or to a room.
- **Who can read what**: the owner and the backup host can read every room, private ones included. The app says so where it matters. Relays see ciphertext and tags that change with every epoch.
- **Download and repair**: history arrives deflate-compressed in chunks of 30 to 40 KB. Once it has settled, SHA-256 hashes per block of 256 entries are compared and only the missing blocks are fetched again. After that, single gaps in `seq` are requested as they appear.
- **Invites**: a code (or QR) with a use limit and an expiry. Only its hash is stored. It lets somebody knock; a member with the right permission lets them in.
- **Revoking**: removes the member and rotates the keys. Codes made before that moment no longer work for that person, even if they have uses left. A ban refuses new codes as well.
- **Backup host**: chosen by the owner, and has to accept. It keeps a full copy, takes over after 6 minutes without a heartbeat, and hands everything back when the owner's phone returns. Requests already handled are remembered, so a takeover doesn't repeat them.
- **Roles**: a permission bitset with role colours, plus overrides per room. Nobody can grant what they don't have or touch a role at or above their own.
- **Rooms**: text, forum and voice. Voice rooms are described under Phase 3.
- **Extras**: custom emoji, stickers, polls, pins, threads, slow mode, mentions.
- **Relay limits**: public relays throttle and then ban phones that send too much. Each relay gets an allowance (12 at once, then 1.5 per second). One that complains is left alone for 30 seconds, longer each time, and 20 minutes after a ban. Under load an event goes to three relays instead of all.

## Phase 3: real-time media (built)
Code: `core/call` (rules, WebRTC, sound), `feature/calls` (screens), `app/Calls.kt` (ringing, notifications, service, the call's own window).

- **Everything is a mesh** (user, 2026-12-22): 1:1 calls, group calls and voice rooms all connect every phone to every other one, at most 8 people. This replaces the earlier plan of the host passing sound along. The host hears nothing unless they are in the room, and a voice room keeps working while the host is offline, though nobody new can be let in.
- **Signals** travel as ordinary sealed and signed envelopes (`Frame.Call`). The signature covers the DTLS fingerprint, so nobody in between can swap keys. Ringing, declining and hanging up before an answer are stored by relays (kind 1059), so an offline phone finds a missed call. The rest is short-lived (kind 21059, which relays don't keep).
- **No address before an answer**: session descriptions and candidates are sent only once both people are in the call. A ring alone doesn't give away an IP address.
- **Direct by default, TURN optional** (user, 2026-12-22): public STUN servers (editable) help phones find each other. In Settings → Calls one can enter a TURN server and turn on "Hide my IP address", which then allows only that server. Without TURN, two phones on some mobile networks can't connect. The TURN password is kept in the key vault.
- **Sound, camera and screen** each have their place from the start, so turning one on needs no new negotiation. What is on (microphone, camera, screen) goes over a small data channel.
- **Quality**: 360p, 720p, 1080p or Auto. Auto drops at once when the bandwidth estimate falls and climbs a step after three good measurements. With more receivers the ceiling goes down (1080p for one, 720p for two, 540p for up to four, 360p above that), since every receiver costs one more upload. WebRTC's own resizing is off: it halved the picture on the first slow second and didn't give it back.
- **Voice rooms**: presence is a message to the members every 30 s, and a seat is dropped after 80 s of silence. Who may speak follows the room's permissions. Receivers enforce it by silencing whoever may not.
- **Ringing**: full-screen over the lock screen, own ringtone and vibration that follow the phone's ringer mode, silent when the status is Busy. The call window has its own task, so it can lie over the lock screen without showing any chats.
- **History** is kept only on the phone (database version 3).

## Phase 4: bots and customization (built)

### Bots
- **A bot is a member-like name with rules.** It has its own Ed25519 key, and its id is the public key. What it writes is a normal log entry signed with that key, so members check it like anyone else's and nobody can write in its name. Everyone sees the bot's name, colour and picture. Only the host, the backup host and members who may run bots see the rules, and the key never leaves the hosting phones.
- **Triggers**: chosen days at a time (in a named time zone, so daylight saving is right), one moment, every N minutes (5 or more), someone joins, someone writes one of a list of words, someone reacts (to one message or to any).
- **Actions**: write one of several texts (picked at random), give or take a role, delete the message, pin it. Up to four per rule. Texts have blanks: `{name}`, `{server}`, `{room}`, `{members}`, `{date}`, `{day}`, `{time}`. Taking a reaction back undoes the role.
- **A bot can't do what its maker can't.** The right to run bots (`MANAGE_BOTS`) only opens the editor. When a rule is saved, the host checks it against the saver's own rights in the rooms and over the roles it names. Someone who names themselves "everyone" can't make a greeting notify the whole server.
- **Bots don't set each other off**, so two of them can't talk in circles. A server's bots write at most 20 messages a minute, and a member's roles change through bots at most 6 times a minute.
- **On time while asleep**: the host's phone sets an exact alarm for the next timed rule and stays awake for 30 s to send it. A run missed because the phone was off is still sent within 15 minutes, or within a day if the rule says so. Only the newest missed run is sent.
- **Never twice**: the id of a timed message is a hash of the rule and the time it was due. If the backup host takes over, it can tell what was already sent.
- **Editor**: rules read as sentences ("Weekdays at 09:00", "Give the role Night owl"). A new bot starts from Good morning, Welcome, Word filter or Roles by reaction. A saved message rule has a button to try it.

### Server looks
- Two colours that run into each other, a banner (own picture or one of three patterns grown from the server's key), and a background behind every room (own picture or a preset in the server's colour). Role colours can run between two colours as well.
- The server's own screens and rooms wear its colours. A member can switch that off in Appearance. A member's own background for a room always wins.

### Profiles
- Two colours, a banner, a moving picture made from a GIF, five frames and five effects. The editor shows the profile exactly as contacts will see it.
- A GIF becomes at most 16 square frames on one WebP sheet of 18 KB or less, behind a six-byte header. The receiving phone checks the size before decoding. The banner and the moving picture travel in messages of their own, so none outgrows a relay's limit, and only when they change.
- Servers get the colours, frame, effect and moving picture, but not the banner: with many members the host would have to store and send too much.

### Appearance
- Any accent colour, an optional second one for bubbles, three tones (Black, Graphite, Midnight), text size from 90 to 130 %, and a live sample on top.
- **Contrast**: any chosen colour is lightened until it reaches 7:1 on every surface. Text on a two-colour bubble is tested along the whole gradient.
- Everything that moves stops when "Moving profiles" is off, or when animations are off for the whole phone.

## Decisions after builder review
- **Backup** (user): an encrypted backup file holds keys, contacts and optionally history. It is encrypted with a password through Argon2id and XChaCha20-Poly1305. The user exports and restores it in Settings → Storage. A restored identity keeps the same keys, so contacts see no key change.
- **Distribution** (user): APK and F-Droid, not Play. The always-on service uses the `specialUse` foreground type (the `remoteMessaging` type is used where it applies) and asks for a battery-optimisation exemption.
- **Group membership with non-contacts** (builder's call): the admin who adds a member sends every member a signed `GROUP_INTRO` with the newcomer's public keys. Introduced members get a group-scoped session without the password step. They show as "added by Adam · unverified" until both sides compare safety codes.
- **Group authority** (builder's call): the creator is owner, and the owner can promote admins. Membership changes are signed ops with a group `epoch`. A higher epoch wins, and ties go to the lower ed25519 key. If the owner leaves, ownership passes to the oldest admin, or else to the oldest member.
- **Offline window** (builder's call): a sender re-publishes unacknowledged messages (no `delivered` receipt yet) on reconnect and every 24 h for up to 14 days. After that the message shows "not delivered", with a retry button. Disappearing messages are never re-published after they expire.
- **Session setup** (builder's call): X3DH-lite. The accept and request messages each carry a fresh signed ephemeral X25519 key, and `root = HKDF(DH(IK_a,EK_b) ‖ DH(EK_a,IK_b) ‖ DH(EK_a,EK_b))`. This gives initial forward secrecy, and re-adding a contact produces a new root.
- **Contrast** (builder's call): the 7:1 rule covers body text everywhere. Secondary text moves to `#A1A1A1` (about 7.9:1) and muted metadata to `#8A8A8A` (about 6.1:1, AA+), never darker for text. `#6B6B6B` is used only for icons and dividers.
- **Key change line**: shown only when a contact's keys change after a restore without backup (they re-add you). The old contact is archived, not merged.

## Left to the builder
- Module boundaries, class names, DB schema details, the exact animation curves (within the specs above), the default relay list, and test structure.
