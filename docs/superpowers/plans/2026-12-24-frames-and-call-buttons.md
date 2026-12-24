# Frames and Call Buttons Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Text in lists stays readable over a moving scene, and a call shows all its buttons unless somebody wants them folded.

**Architecture:** One modifier in the design system, `plate()`, draws a frame and reads its darkness from `SceneState`. Screens put it on rows or groups. `BurstMenu` learns to live without its hub, driven by one new setting.

**Tech Stack:** Kotlin 2.2.20, Jetpack Compose and Compose Desktop 1.9.3, DataStore, JUnit 4. Windows compiles the phone's sources again, so nearly all changes are made once.

**Spec:** `docs/superpowers/specs/2026-12-24-frames-and-call-buttons-design.md`

## Global Constraints

- Corner 14 dp, line 0.5 dp in `hairline`, fill `surface`. Darkness 50 to 100 %, 85 % at first.
- No scene, no frames: rows then sit exactly where they do in 1.2.3.
- App text is English. New texts, word for word: "Behind text", "Fold into one button", "Off shows every button from the start".
- "Fold into one button" is off at first, also after an update, whatever `callOpen` says.
- Bubbles, sheets, dialogs and the tab bar don't change.
- **No commits.** The user asks for them. Everything stays in the working tree.
- Never edit `windows/engine/build/shared`. Run `./gradlew --stop` after the last build.
- Windows tests run with made-up sound and pictures (`fetch.fakeMedia`, already set in `windows/build.gradle.kts`).

## Review Focus

1. No scene chosen: lists must not move by a pixel or gain a line. (Task 1)
2. Update from 1.2.3 with "Start unfolded" stored as off: the call still shows every button. (Task 2)
3. Six buttons on a 320 dp wide phone: all of them inside the screen and pressable. (Task 2)
4. The switch is turned during a call: the row changes and the call goes on. (Task 2)
5. Long names at 130 % text size: they end in "…" inside the frame and don't push the time out. (Task 3)

---

### Task 1: The frame and its setting

**Files:**
- Create: `core/designsystem/src/main/kotlin/com/fetch/core/designsystem/Plate.kt`
- Modify: `core/designsystem/.../Scenery.kt` (`SceneState`, `SceneHost`), `core/model/.../Settings.kt`, `core/datastore/.../SettingsStore.kt`
- Modify: `app/.../HomeActivity.kt:110`, `windows/.../Shell.kt:184`, `windows/src/test/.../ArtSheet.kt:55,66` (the new argument)
- Modify: `feature/settings/.../LookPages.kt:222` (slider)
- Test: create `windows/src/test/kotlin/com/fetch/windows/PlateTest.kt`; modify `PagesTest.kt:23`

**Interfaces:**
- Produces: `@Composable fun Modifier.plate(shape: Shape = PlateShape, gap: Boolean = true): Modifier`. With `gap` it keeps 6 dp at the sides and 3 dp above and below; then it clips, fills and draws the line. It must come before `clickable` in a chain.
- Produces: `val PlateShape: Shape`, `AppSettings.plate: Int = 85`, `AppSettings.PLATES = 50..100`
- Produces: `SceneHost(key, strength, speed, tinted, plate: Int, running, modifier, content)` and `SceneState.plate: Float` (0 to 1)

- [ ] **Step 1: Write the failing tests** in `PlateTest.kt`, in a `stageOf(ada, 200, 100)` with a `SceneHost` around a black `Box` that holds a 200 × 40 dp row with `Modifier.plate()`:

```kotlin
@Test fun `a frame darkens what is behind it`()   // scene "leaf", plate 100: colourAt(100, 20) == surface (0x0D0D0D), colourAt(2, 20) != surface
@Test fun `a lighter frame lets the scene through`() // red Box instead of the scene picture: plate 50 leaves more red at (100, 20) than plate 85
@Test fun `without a scene nothing changes`()     // key Preset.NONE.key: the child starts at x = 0 and y = 0 and colourAt(100, 20) is what lies behind
```

In `PagesTest`, `changed()` also sets `plate = 70`, and before the change `assertEquals(85, first().plate)`.

- [ ] **Step 2: Run** `./gradlew :windows:test --offline -q --tests "*PlateTest" --tests "*PagesTest.what*"`. Expected: doesn't compile, `plate` is unknown.
- [ ] **Step 3: Implement.** `plate()` returns the modifier unchanged while `LocalScene.current` is null or its preset is `Preset.NONE`. It reads `SceneState.plate` only while drawing. `SettingsStore` coerces into `PLATES`, like `sceneStrength`.
- [ ] **Step 4: Add the slider** after "Speed", inside the same `if`: `Percent("Behind text", s.plate, AppSettings.PLATES, { "$it %" })`.
- [ ] **Step 5: Run the same command.** Expected: exit 0.

### Task 2: Call buttons without the menu

**Files:**
- Modify: `core/model/.../Settings.kt`, `core/datastore/.../SettingsStore.kt`
- Modify: `core/designsystem/.../BurstMenu.kt`, `feature/calls/.../CallViewModels.kt:64`, `feature/calls/.../CallScreen.kt:195-240,455,492`
- Modify: `feature/settings/.../SettingsScreens.kt:430-465`
- Test: `windows/src/test/.../CallTest.kt`, `PagesTest.kt`, `app/src/androidTest/.../UiTest.kt:189`

**Interfaces:**
- Produces: `AppSettings.callFold: Boolean = false`
- Produces: `BurstMenu(..., sharing: Boolean = false, folds: Boolean = true)`. Without `folds` the row is always open, has no "Call controls" button, and `open` and `style` don't matter.

- [ ] **Step 1: Write the failing tests** in `CallTest.kt`:

```kotlin
@Test fun `nothing folds unless asked to`()
// BurstMenu with folds = false and open = false, six items, 320 wide with 12 dp around, for each CallSide:
//   !has("Call controls"); all six pressed once, in order; each button's bounds lie within the window
@Test fun `a call after an update shows every button`()
// Ada's settings: callOpen = false, callFold left alone. A video call to Bruno:
//   has("Mute") && has("End") && !has("Call controls")
// then settings.update { it.copy(callFold = true) } during the call:
//   has("Call controls") && !has("Mute"), and phase() is still ACTIVE
```

The old test `video, screen and hanging up` first sets `callFold = true, callOpen = true`. `PagesTest`: false at first, `changed()` sets true. In `UiTest` add `theCallButtonsStandInARow`, the first test's assertions on the phone.

- [ ] **Step 2: Run** `./gradlew :windows:test --offline -q --tests "*CallTest" --tests "*PagesTest.what*"`. Expected: doesn't compile, `folds` is unknown.
- [ ] **Step 3: Implement `folds` in `BurstMenu`.** Without it: `units` doesn't count the hub, the first button stands where the hub would, nothing of the string or the light is drawn, and the animation stands at 1 from the first frame. On the right the order stays Mute to End from left to right.
- [ ] **Step 4: Open state.** `CallViewModel.open` is true whenever `callFold` is off, and also before the settings are read, so that nothing flashes. `CallScreen` passes `folds = look?.callFold ?: false`.
- [ ] **Step 5: Settings.** `Toggle("Fold into one button", "Off shows every button from the start", s.callFold, …)` stands right under the sample. The kinds of animation and "Start unfolded" only show while it is on; the side always does. `ControlsSample` takes `folds: Boolean` and shows the plain row without it.
- [ ] **Step 6: Run the same command.** Expected: exit 0. Look at `build/shots/call/*.png`.

### Task 3: Frames in the lists

**Files:**
- Modify: `feature/home/.../HomeScreen.kt` (`ConversationRow`, `TopBar`, `Rail`), `core/designsystem/.../FoundRow.kt`, `core/designsystem/.../Components.kt` (`SectionLabel`, `EmptyState`)
- Modify: `feature/servers/.../ServersTab.kt` (`ServerRow`, `WaitingRow`, `Welcome`), `ServerScreen.kt` (room with its `Seated`, planned event, `Gone`), `ForumScreen.kt` (only if `PostCard` has no fill of its own)
- Modify: `feature/calls/.../CallsTab.kt` (both rows), `feature/contacts/.../ContactsTab.kt` ("Add contact", `ContactRow`, `RequestRow`), `GroupScreens.kt` (members)
- Test: `PlateTest.kt`

**Interfaces:**
- Consumes: `Modifier.plate(shape, gap)` from Task 1.

- [ ] **Step 1: Write the failing test** `every chat has a frame`: Ada with scene "leaf", still, plate 100 and Bruno as a friend; the pixel 10 dp inside the right edge at Bruno's row is `surface`, and the one 2 dp from the edge isn't. Then a nickname of 60 letters at `textScale = 130`: the time is still shown inside the window.
- [ ] **Step 2: Run** `./gradlew :windows:test --offline -q --tests "*PlateTest"`. Expected: the new test fails on the first pixel.
- [ ] **Step 3: Put `plate()` first in the chain of every row above.** `animateItem()` stays before it, the open chat's `surfaceHigh` after it. A room and the people in it share one frame around their `Column`; so does a request with its two buttons, whose `Hairline` goes while framed. `SectionLabel` gets `plate(PlateShape, gap = false)` with 8 × 3 dp around its words only. `EmptyState`, `Welcome` and `Gone` get one frame around words and buttons.
- [ ] **Step 4: The phone's top.** `TopBar` and `Rail` get `background(c.veil)`, as every other page's bar has, so that "FETCH" and the relays stay readable too.
- [ ] **Step 5: Run the same command.** Expected: exit 0.

### Task 4: Frames on pages of settings

**Files:**
- Modify: `feature/settings/.../SettingsScreens.kt:158` (`Group`, and `tucked()` only without frames)
- Modify: `core/designsystem/.../Scaffolding.kt:157` (`Panel`)
- Modify: `feature/servers/.../ServerSettingsScreen.kt`, `BotPages.kt`, `LookPage.kt`, `MemberPages.kt`, `EventsPage.kt`, `SharedSounds.kt`

**Interfaces:**
- Consumes: `Modifier.plate`.
- Produces: `@Composable fun Section(label: String? = null, modifier: Modifier = Modifier, trailing: (@Composable RowScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit)` in `Scaffolding.kt`: a frame with its `// label` inside. Without a scene it draws just what `SectionLabel` and the rows draw now.

- [ ] **Step 1: `Group`.** With a scene: `plate()` instead of its `Hairline`. Without: as now.
- [ ] **Step 2: `Panel`.** While a scene is on, its fill follows `SceneState.plate`; its look is otherwise unchanged.
- [ ] **Step 3: Server settings.** Each `SectionLabel(…)` followed by rows becomes `Section(…) { rows }`. People, bots, bans and invites stay single rows with `plate()` each. A `Note` that belongs to a section goes into it, a lone one gets a frame of its own. `ServerPage.ROOT` ends in a `Section` with "Delete server" or "Leave server".
- [ ] **Step 4: Check every page.** Extend `PagesTest.every page opens` so that it runs with scene "leaf" at plate 85. Run `./gradlew :windows:test --offline -q --tests "*PagesTest"` and look at every picture in `build/shots/pages`: no text straight on a leaf, no frame within a frame, nothing cut off.

### Task 5: The whole

**Files:**
- Modify: `docs/testing.md` (a new section with what was checked, and what wasn't)

- [ ] **Step 1: All tests,** in parts that run at the same time: the unit tests with `./gradlew testDebugUnitTest :core:protocol:test :core:nostr:test :core:crypto:test :core:common:test :core:model:test --offline -q`, and the Windows classes split over three processes through `:windows:classpathFile`. Expected: no failure.
- [ ] **Step 2: The phone.** Debug build in the emulator, scenes "leaf", "space" and none, text at 100 and 130 %: Messages, Servers, Calls, Contacts, Settings, a server and its settings. Then `UiTest.theCallButtonsStandInARow` and `theCallButtonUnfoldsInEveryWay`.
- [ ] **Step 3: Scrolling.** `adb shell dumpsys gfxinfo` over the same 20 swipes in a list of 40 chats with scene "leaf", 1.2.3 and this build, three times each. Expected: the median share of janky frames isn't higher than in 1.2.3 by more than 2 points. If it is, draw the frame without its line first and measure again.
- [ ] **Step 4: Write it down** in `docs/testing.md`, stop the emulator and Gradle, and show the user pictures of Messages and of a call.
