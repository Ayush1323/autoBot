# Screenshot fixtures

No screenshots are included yet, so `ScreenshotFixtureTest` is skipped.

Add full-screen PNG captures, taken from a session you are authorized to record, as

    fixtures/<STATE_NAME>/<any-name>.png

`STATE_NAME` is one of `SPLASH`, `LOADING`, `POWER_UP_SELECTION`, `MATCH_BOARD`, `PLAYER_TURN`,
`OPPONENT_TURN`, `MATCH_RESULT`, `HOME`. Other directory names fail the test.

- One file per state checks only that the states can be told apart.
- Two or more per state also checks leave-one-out recognition. Use different matches and board contents.
- The test uses no ignore rectangles. If board contents or scores cause UNKNOWN, the templates need
  `ignored` areas chosen from the real layout.

Remove names, avatars and other personal data before committing screenshots.
