# Autobot: Dots & Boxes automation for authorized testing

Reads a Dots & Boxes board from the screen, chooses a move and plays it, **only in an app you are
authorized to automate**. It does not guarantee wins.

## Status
| Area | State |
|---|---|
| Rules, strategy engine | Exact solver checked against brute force on small boards, also with gifts. Otherwise a tree search on several cores. In simulated games at 60 ms per move, one core, version 0.5.0 beat 0.4.1 by 107-13, and 72-8 on boards with gifts (`DuelTest`). Live results are in the phone row below; there are too few for a win rate |
| Board and screen recognition | Tested on synthetic shapes and on 2026-12 300 Mind screenshots from one 1080 x 2400 phone |
| Session state machine, adapters | Tested with fakes and simulated matches |
| Android app | Three moves and a result screen run on an API 35 x86_64 emulator, against a test app showing real captures with a painted your-turn banner. Real matches: see the next row |
| Vivo phone, real 300 Mind game | On 2026-12-25 versions 0.4.0 and 0.4.1 won 5 of 6 live matches (19-16, 23-12, 19-16, 20-15, 27-8 in boxes; lost 16-19). Version 0.5.0 won 24-11. Version 0.5.1 won a three-board match 33-12 (3-1, 13-3, 17-8; 52 moves confirmed, one tap held back because the turn was unclear and then repeated), and lost one that it joined at 2-13 on the last board. Version 0.5.2 won two (one of them 29-16) and lost one 17-28, with power cards switched off. Version 0.5.3 won both of its matches, 25-20 and 32-13; in the first the soldier turned a 1-11 board into 10-6, but it was probably used by hand, because the bot failed to use it. Version 0.5.4 fixes that. It won both its matches on 2026-12-25, 26-19 (both cards used by the bot) and 41-16 in the disco arena, and played more on 2026-12-27 and 28 with wins and losses, among them 76-41 in an arena with row and column multipliers. Version 0.5.6 won all eight of its live matches on 2026-12-28: five in the arena with multipliers (18-17 in boxes, then 64-62, 94-32, 78-48 and 82-44 in points) and three in Mexico (86-50, 61-60 and 84-47), whose rules it did not know. Version 0.5.7 lost both of its live matches in Mexico, 28-99 and 52-76. In both it did not recognize its first card (a blue bull, a soldier), so it never used it; 0.5.8 fixes that. Version 0.5.8 won its only live match, 89-47 after 6-63, with masked man, archer and orange bull all used by the bot. Version 0.5.9 played 17 matches in Mexico on 2026-12-28 and 29: 6 won (the first 87-53 after 9-66), 8 lost, and 3 without a recorded result (23-12, 15-20 and 13-22 in boxes). Version 0.6.0, which plays the skulls out, has not played a live match yet. The points of the disco arena (0.5.5) have not yet been used live |
| Boards | 7x5 boxes, and the match played on 2x2, 4x4 and 5x5 boxes one after the other. Other sizes are not played |
| Developer test interface (`DevTestApi`) | Interface only. No implementation was supplied |
| Gifts | Read from the screen and counted as three points |
| Boxes with pictures (disco arena) | Since 0.5.5 the points are read from the legend below the board (three real screenshots as tests) and used by the search and the card choice. In 150 simulated games at 120 ms per move it won 129 and lost 18 against the same engine without the points. Not yet played live |
| Arena with x1 to x3 per row and column | Since 0.5.6 the multipliers are read (never wrong in 137 recorded pictures with a board; a covered one counts as unknown) and used by the search and the card choice. The score counted by the bot equals the one the game shows in three real pictures. In 90 simulated games at 120 ms per move it won 61 and lost 28 against version 0.5.5, which did not know them; with a simulated dragon, which adds much luck, 33-25 in 60 games. It won five live matches (2026-12-28). The dragon that burns corners is not foreseen |
| Mexico arena (sums and skulls) | New in 0.5.7: reads +1 to +3 per row and column and the skulls, keeps the score when the numbers change (since 0.5.9 a box that is lost counts with the numbers of that moment, as in the game; the lead counted this way was exact in all eight pictures compared of one match and in another the final lead was 45 instead of 42, where the old way gave 25), and counts a skull as its box plus what its way brings on average. Checked with the pictures of three matches (no wrong number; a covered one counts as unknown). In 100 simulated games at 30 ms per move it won 67 and lost 33 against 0.5.6 as that played there, and 62-38 against 0.5.6 with the points told. In the simulation every way of a skull is equally likely; 48 ways found in the logs of about 25 live matches fit that. Since 0.6.0 the bot plays the skulls out once no safe move is left, instead of counting an average (a skull can cut the chain that is being taken; that cost at least one live match). In simulated games at 60 ms per move 0.6.0 beat 0.5.9 68-32 without cards. Against an opponent with an early phoenix, as in most live matches, and with archer, masked man and orange bull, it won 63 of 100 on boards where 0.5.9 won 43, and 62 of 100 on other boards. In two live matches of 0.5.7 the numbers, the skulls and the wait after a skull worked; both matches were lost. 0.5.8 won its only match and 0.5.9 6 of 17 (8 lost, 3 unknown); in the first match of 0.5.9 the lead counted from the recorded pictures was exact in all eight compared |
| Las Vegas arena (dice) | New in 0.7.0, which won its first live match there 82-49 on 2026-12-29 (36 moves, no error, penguin used on a six). The second match with it (0.7.1, 2026-12-29 at 19:04) was won 73-65, but not by the bot alone: at 11-63 it could not read 14 boxes under a turtle's shield, stopped and lost two hearts, and a person played the rest by hand. 0.7.2 reads such boxes, checked with the pictures of that match, not yet live. Two matches are too few for a win rate. Reads the dice, the kind of line they allow and the numbers in the closed boxes; the golden glow of the allowed lines no longer counts as drawn lines. Checked with the pictures of the one match recorded there (2026-12-29, played by 0.6.0 with wrong readings: it led 22-13 and lost by the third lost heart): the number of the dice was right in every picture, and the points equal the score of the game in every calm one. The move is searched with random dice, the last 11 lines are calculated (`DiceDuelTest`, checked against a plain calculation on small boards). In simulated games at 30 ms per move 0.7.1 won 156 and lost 43 against a simple player that closes what it can and gives away as little as possible. Dice bring much luck. Masked man, penguin, both foxes and the bulls are used there. "Auto roll" must be on. In that match the game showed that the turn passes when no line of the rolled kind is left; 0.7.0 assumed that the other kind is allowed then, 0.7.1 knows it |
| Power cards | On by default (Settings). Soldier, masked man, archer, penguin and orange bull have worked in live matches; in the eight matches of 0.5.6 the bot used archer five times, penguin four times, masked man six times, soldier and orange bull twice each. All helped, but one bull ran through another row than expected: the game chooses the row, which 0.5.7 knows. The game also chooses the line of the archer, which 0.5.9 knows. Until 0.5.7 the first of three cards was not recognized in Mexico when it was a soldier or a blue bull; replaying the pictures of the two matches lost there, 0.5.8 finds both cards and would have used them. The soldier worked there with 0.5.9. Since 0.8.0 the bot also uses the black and the orange fox, whose effect was recorded while a person used them. In simulated dice games against the same engine without cards both foxes won 61 and lost 10, together with an orange bull 53 and 7. **Not yet tried live by the bot:** both foxes, blue bull, and masked man and bull with dice. Turtle, phoenix and others are never used (`docs/SPECIAL_MECHANICS.md`). Cards wait until at most 20 of 35 boxes are open. In simulated games with dragon and multipliers against the same engine without cards, masked man, orange bull and penguin together won 41 and lost 2; the opponent had no cards and every card did exactly what is assumed, so real results will be lower |
| Hearts, spiders, beetles | **Not implemented** |

## Install
Needs Android 10 or later.

```
adb install app/build/outputs/apk/debug/app-arm64-v8a-debug.apk    # most phones
```

Use `app-x86_64-debug.apk` on an Intel emulator, or `app-universal-debug.apk` if unsure.
For play use `assembleRelease` (much faster); it is signed with the debug key, for sideloading only.

## Permissions
| Permission | Why |
|---|---|
| Screen capture (asked at every session) | Read the screen |
| Accessibility service | Tap or drag, know which app is in front, volume-down emergency stop |
| Notifications | Pause, Resume and Emergency stop controls |
| Foreground service | Keep the session running while the game is open |

There is no internet permission, and app data is excluded from backup. On Android 13+, a sideloaded app
may need **Settings > Apps > Autobot > Allow restricted settings** before the accessibility service can
be enabled.

## First use
1. Press **START**. It asks, one at a time, for anything missing: the game (picked automatically if one
   installed app is named like Dots and Boxes), agreement to use it in friendly matches only,
   accessibility, notifications, then screen capture.
2. Open a Friendly Challenge match. Autobot plays your turns and keeps waiting for the next match.

Screen recognition and board colors are built in for 300 Mind (`ColorScreenClassifier`,
`DetectorProfile.THREE_HUNDRED_MIND`). The theme's box colors are measured from each screen, so an unseen theme should be read without changes
(tested on three real themes and on recolored captures). The newest line blinks; its darker phases count as drawn. A board
that changes (a line removed) is accepted after three identical readings. Stop with **STOP**, the notification action, or volume-down.

## Safety behavior
- Sends input only when the authorized app is in front, the screen is confidently your turn, and two
  board readings agree. It reads the screen again after choosing a move, and checks that the area
  around the target has not changed just before the input.
- A move that cannot be confirmed is not resent at once; the board is read again. The third
  unconfirmed move in a row stops the session.
- Stops after 10 minutes on an unrecognized screen or other wait, and on unconfirmed moves, maximum runtime, battery at 5% without a charger, or
  severe heat.

## Limitations
- It never presses Play or starts a match. The user opens each one.
- Layout positions were measured at 1080 x 2400; other screen shapes may not be recognized.
- A line still appearing, or a moving effect over the board, makes it wait.
- Wins and losses are usually recorded as **UNKNOWN**, so win percentage is not meaningful yet.
- "Recognition confidence" is shown instead of accuracy, which has not been measured.
- On the power-up screen you choose manually.
- Except for gifts and the points of boxes the engine assumes standard rules, and of the opponent's cards it foresees only the phoenix and the penguin. An opponent who uses that well usually wins the board.
- Thinking takes up to 1.5 seconds per move, 2.5 once few safe lines are left; forced moves are played at once.
- An emergency stop during a search takes effect when the search ends (up to 2.5 s); no move is sent.
- Locking the phone ends the session, because Android stops the screen capture. Press START again.
- The session ends at the time limit (120 minutes by default) and a notification says why it ended.
- A log and pictures of unreadable boards (at most 40), and pictures around the use of a card (at most 120), are kept on the phone in
  `Android/data/com.mindinventory.autobot/files/diagnostics`. They show the game screen, including player names.
- Rotating the screen after the game has been read stops the session.
- A notification banner or a dialog from the game itself is only detected if it changes the area
  around the target before the tap.
- The bundled OpenCV 4.9.0 native library is not 16 KB page aligned, which affects some newer devices.
- Volume-down stop was not re-tested on this build (the emulator cannot inject it).
- Not verified on devices: drag gesture, battery and heat stops, maximum runtime, Android 10-14 and 16.

## Build and test
Needs JDK 17 and the Android SDK (platform 36). Set `sdk.dir` in `local.properties`.

```
export JAVA_HOME=/path/to/jdk-17
./gradlew test testDebugUnitTest     # both are needed
./gradlew assembleDebug
```

Screenshot fixtures (most contain player names; blur before sharing) are in
`vision/classification/src/test/resources/fixtures/`.

Project rules are in `CLAUDE.md`.
