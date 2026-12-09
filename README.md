# TapFriends Bot

An Android overlay app that plays the **Tap Friends** whack-a-mole round automatically:
it taps every avatar and mouse, and **never** taps bombs or skulls.

## How it works

```
MediaProjection (screen capture)
        │
        ▼
   BotCore.java  ── pure-Java vision core (unit-tested against 30 real frames)
        │  1. green-field + brightness guard  → ignores chat / loading / countdown
        │  2. calibrate 9 holes (2-1-2-1-2-1 row pattern)
        │  3. classify each hole: EMPTY / TARGET / BOMB / SKULL
        │       • object area vs empty-hole reference
        │       • masked NCC vs bomb & skull sprites (bombs/skulls are fixed art)
        │       • dark-fraction for bombs
        ▼
TapAccessibilityService ── dispatchGesture() taps TARGET holes only
```

Safety rules:

- **Never tap** while the board isn't at normal brightness (countdown/chat/loading rejected)
- **Never tap** `BOMB` or `SKULL` classifications — borderline cases skip (a missed tap,
  not a wrong one)
- 500 ms per-hole tap cooldown
- session auto-stops after 60 s of continuous play
- draggable status bubble shows live state (taps, bombs avoided, skulls avoided)

## Build

CI builds the APK — no local Android SDK needed:

1. Push to GitHub → the **Build APK** workflow runs
2. Download the `TapFriendsBot-debug-apk` artifact from the workflow run
3. Install on the phone: `adb install TapFriendsBot-debug.apk` (or open the APK on the device)

To build locally (requires Android SDK + JDK 17):

```bash
gradle assembleDebug     # APK at app/build/outputs/apk/debug/
```

## Install & run on the phone

1. Install the APK
2. Open **TapFriends Bot** and grant, in order:
   1. **Display over other apps** (status bubble)
   2. **Accessibility → TapFriends Bot Tapper → On** (this is what taps the screen)
   3. **Start bot → Screen capture → Start now**
3. Open Tap Friends and start a round — the bot taps automatically

The app shows a draggable HUD bubble; the notification has a **Stop** button.

## Test the vision core locally

The exact `BotCore.java` that ships in the APK is tested against real gameplay frames:

```bash
javac -encoding UTF-8 -d tools/core_test/out \
  app/src/main/java/com/tapfriends/bot/core/BotCore.java \
  tools/core_test/TestMain.java
java -cp tools/core_test/out TestMain
# → ALL FRAMES PASS (30 pass)
```

`FRAMES_DIR` env var points at the frame directory (frames are intentionally **not**
committed — they contain personal chat content).

## Layout

```
app/src/main/java/com/tapfriends/bot/
  BotCore.java                ← vision core (pure Java, shared with tests)
  BotService.kt               ← capture → classify → tap loop + HUD
  TapAccessibilityService.kt  ← performs taps
  MainActivity.kt             ← 3-step permission flow
app/src/main/assets/          ← bomb/skull templates (40×40 + mask)
tools/core_test/              ← local test harness for BotCore
```

## Known limitations

- A very dark photo avatar could read as a bomb → it's skipped (never tapped by mistake)
- Portrait orientation only; recalibrates automatically if the board moves
- Round auto-stops after 60 s — tap **Start bot** again for the next round
