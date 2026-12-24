# Frames behind text, and call buttons without the menu

Part 1 of 3. Part 2 is stories with an editor, part 3 is daily moments with streaks. Each gets a design of its own.

## Why

- With a scene such as leaves behind the app, grey text in lists can't be read where a leaf lies under it. Nothing darkens the scene there today.
- In a call the buttons hide behind three dots and burst out with an animation. That should be a choice, and off unless somebody wants it.

## What it does

### Frames

- Every row of a list lies in a frame of its own: rounded by 14 dp, a thin line around it, and the scene darkened behind it. The scene shows between the rows.
- Appearance, under the scene, gets **Behind text**: how dark the frames are, from 50 to 100 %, 85 % at first. It only shows while a scene is on.
- Without a scene there are no frames, and lists look as they do now.
- The open chat on a computer keeps its lighter fill, inside its frame.
- Labels such as `// messages` get a small dark pill, just as wide as the words.

Where, on the phone and on Windows:

| Place | Frame around |
|---|---|
| Messages, search results | each chat, each message found |
| Servers, a server's rooms | each server, each room together with the people sitting in it |
| Calls, Contacts | each call, each person, each request |
| Settings, server settings, contact and group pages | each group of settings, not each line |
| Empty pages ("No conversations") | the words and their buttons together |

Chat bubbles, sheets, dialogs and the tab bar stay as they are: they have a fill of their own.

### Call buttons

- Settings, Calls, controls gets **Fold into one button**, off at first, also after an update.
- Off: all buttons are there from the start, in one row. No three dots and no animation. The row keeps to the side chosen in settings.
- On: as in 1.2.3, with the three dots, the kind of animation and **Start unfolded**. These two choices only show while it is on.
- Over a picture the row still fades when nobody touches the screen, and a tap brings it back.

## Approaches

**Frames**

1. *A frame for each row* (picked by the user). The scene stays visible, and each chat stands out.
2. One panel around the whole list. Calmer, but hardly anything of the scene is left.
3. Only a shadow behind the letters. The smallest change, but thin grey text on a bright green leaf still isn't clear.

**Call buttons**

1. *A switch of its own* (picked). Off means that nothing folds, and whoever turns it on finds the old choices unchanged.
2. A sixth kind of animation called "None". The three dots would stay, and those are what should go.
3. Only turning "Start unfolded" on. The dots and the animation would still be there.

## How it is built

- `Modifier.plate()` in the design system draws the frame and reads its darkness from `SceneState`, so moving the slider redraws and doesn't compose again. No blur: it would cost too much with a moving scene.
- `AppSettings` gets `plate: Int = 85` and `callFold: Boolean = false`, both kept in `SettingsStore`. `callUnfold`, `callSide` and `callOpen` stay.
- `BurstMenu` gets `folds: Boolean`. Without it there is no hub, the row takes the whole width it may, and every button is a full target.
- Shared sources cover both the phone and Windows. The phone's top rail stays as it is until part 2 replaces it.

## Checks

- Screenshots of every place in the table with leaves, a bright scene and no scene, at the largest text size too.
- Scrolling a long list with a moving scene must not drop more frames than 1.2.3 does.
- A call with the switch off and on, on both sides and in the middle, muted, sharing, and over a picture.
- Settings survive a restart, and an update from 1.2.3 starts with the switch off.

## Not part of this

Stories, moments, streaks, and any change to bubbles or chat backgrounds. No release until all that the user wants in it is done.
