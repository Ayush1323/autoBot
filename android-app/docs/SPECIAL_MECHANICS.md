# Special mechanics

A mechanic is used only after its effect has been documented here. Sources: the game's own HELP page
(menu, HELP, "Power up flow") and recordings of live matches made on 2026-12-25.

## Known and used

| Element | Effect | Evidence | In the code |
|---|---|---|---|
| Gift box | The box counts more: one point plus a bonus | One match with 5 gifts; the bonuses were 1, 2, 2, 2 and 2 | `BoardState.GIFT_POINTS` = 3, `LatticeBoardDetector` (`giftBoxes`) |
| Pictures in the boxes (disco arena) | The legend below the board gives the points of each picture: beer 4, disco ball 3, speaker 2, cocktail -1. A box that is erased and won again pays again; a stolen box takes its points along | Score sums of one match on 2026-12-25 | `BoxLegend`, `BoardState.values` |
| Multipliers (arena above 1600 trophies) | A box is worth the number above its column times the number beside its row, each x1 to x3 | Added up over the boxes of each player this gives exactly the scores the game showed: 58-47, 39-15 and 47-41 (2026-12-28) | `Multipliers`, `BoardState.values`, test `multipliersGiveTheScoreTheGameShows` |
| Sums (Mexico arena, from 1900 trophies) | A box is worth the number above its column plus the number beside its row, each +1 to +3. When the numbers change, the score stays. But a box that is lost or changes owner later counts with the numbers of that moment, not with the points it once paid | Score changes of six matches on 2026-12-28. In every loss that tells the two apart it was the numbers of the moment: archer 74 to 64 (not 69) and 63 to 52 (not 55), blue bull 56 to 41 (not 36), orange bull 60 to 44 (not 47), masked man 59 to 55 (not 56), skulls 48 to 35 (not 33) and 42 to 29 (not 32) | `Multipliers` (`added`), `SessionController.noteValues` (`leadKept`) |
| Skull (Mexico arena) | Five skulls stand in open boxes. Whoever closes such a box gets it as usual and keeps the turn. Then a way of 3 or 4 boxes, from a neighbor of the skull to the edge of the board, loses the lines that it crosses, and its boxes their owners and points; the same player can take them all again. Afterwards all row and column numbers change. The game takes no input for up to 8 seconds | Fifteen skulls in three matches; seven ways noted box by box (test `recordedWaysArePossible`). The way fits a random choice: 48 ways found in the logs of about 25 matches crossed 2.19 closed boxes on average, and all possible ways together 2.25. A way can cut the chain that is being taken, so that the player has to open the rest for the other one (2026-12-29 17:31:58) | `SkullRules`: while safe moves are left, a skull counts as its box plus the average way. After that `SkullSearch` plays random ways out. The session waits 3 seconds after closing one |
| Dice (Las Vegas arena) | Before every line the dice roll by themselves ("Auto roll" is on). An odd number allows only vertical lines, an even one only horizontal ones; the allowed lines glow golden. A box that is closed pays the number rolled and shows it from then on; two boxes closed with one line both pay it (5 to 15 with a five, 2026-12-29 at 19:05:59). Whoever closes a box rolls again. When no line of the rolled kind is left, the game shows "No moves available" and the turn passes. When the turn timer runs out a heart is lost, but turn and roll stay | The INFO text of the game ("Roll the dice, odd means vertical lines, even means horizontal ones.") and one match on 2026-12-29 (18:04 to 18:09; the bot led 22-13 when the third heart was lost, which lost the match). "No moves available" was seen once, in the match won 82-49 on 2026-12-29 (18:49:37). The numbers in the closed boxes add up to the score in every calm picture of it | `Dice`, `BoardState.roll`, `DiceEngine`, `DiceBar`, `DiceBox` |
| Turtle's shield | Tints the boxes its player owns: the opponent's look purple, the bot's teal. In the Las Vegas arena the tint is pale and lightning runs over it; 0.7.1 could not read 14 such boxes on 2026-12-29 at 19:08 and stopped playing, 0.7.2 reads them (test `dice-shields`). They still count for their owner. When the way of a skull crosses such a box, only the shield breaks: the box, its lines and its points stay | The scores are right only with those boxes. All 584 purple boxes whose owner had been seen before were the opponent's; teal ones were seen on 2026-12-28 at 18:33, after a genie had given two shielded boxes to the bot. Skulls on 2026-12-28 at 18:06:30 (one shield) and 18:07:15 (four): no point was lost. What else the shield protects from is not known, so the bot uses no card on shielded boxes | `LatticeBoardDetector`, `BoardState.shielded`, `SkullRules.priced` |
| Soldier card | Erases the four lines around a box. Every box that loses a line loses its owner. The player keeps the turn and can win the boxes back | Seen once, line by line: soldier on box (5,3), score 6-4 to 3-3, then four boxes won back in the same turn. In all three uses by the bot on 2026-12-28 (14:00, 17:29, 17:36) exactly the lines of the tapped box disappeared. In Mexico 0.5.9 used it at 19:15:03 on box (1,3): 41-62 to 36-53, and the bot then won the boxes back | `CardRules.blast`, test `CardRulesTest` |
| Masked man card | One box of the other player changes owner. No line changes, and the player still draws a line afterwards | Seen twice | `CardRules.steal` |
| Phoenix card (opponent's) | One row or column of boxes lights up and exactly four lines appear along it. Each turns a box with two lines into one with three, and the player, who keeps the turn, takes them. Opponents use it early, at 33 to 59 lines drawn | Line by line in five recordings (2026-12-28 17:35, 17:57, 18:05, 18:20 and 18:21). Whether the player or the game chooses the row is not known. Making the search more careful while the opponent has the card did not win more simulated games (28 to 39 of 100 against 37), so it was left out. Rule for simulations: `phoenix` in `TestSupport` | `BoardState.opponentOpens`, `Playout`: the search expects it once only chains are left. Never used by the bot |
| Penguin card | A box that lacks two lines gets both and belongs to the player, who keeps the turn. In a chain this opens the rest for the same player | Three clear recordings of opponents: boxes (4,2), (4,3) and (4,1) of 5x5 boards | `CardRules.deliver`, `BoardState.opponentOpens`, `Playout`. Used by the bot since 0.5.6, worked in three live matches |
| Orange and blue bull | The orange one erases all upright lines of one row of boxes, the blue one all level lines of one column, board edges included. Boxes that lose a line have no owner and no points any more. The player keeps the turn. **The game chooses the row or column**, about two seconds after the card is tapped: the one where the other player has the most points without a shield | Orange: opponents three times, once a player's own card, twice the bot's (2026-12-28 17:58:46 row 1, 0-58 to 0-44; 18:07:56 row 4, 45-56 to 41-47). Blue: opponents several times. In all four uses whose points are known (14:20, 14:22, 17:58, 18:07) it was the dearest row or column, at 17:58 before the bot had tapped any box | `CardRules.bullLines`, `CardRules.bullTarget`. Used by the bot since 0.5.6, without a tap on the board since 0.5.7 |
| Archer card | Erases one line. Both boxes beside it lose their owner, and the player, who keeps the turn, wins them by drawing it again. **The game chooses the line**: the one beside which the other player has the most points without a shield | Own card on 2026-12-28 at 14:02:07, used by hand: line H3,4, 12-8 to 12-6 and then 14-6. The same was logged at 09:19:55. In Mexico another line than the tapped one disappeared in 3 of 4 uses (17:45:27 H3,2 for H2,1; 18:06:56 H1,4 for V1,1; 18:52:04 H4,2 for V4,2), each time one with the most points. At 19:14:17 0.5.9 expected H6,1, and that line disappeared (66 to 55). In the arena with multipliers it was the tapped line three times of three; whether that was also the line with the most points was not checked | `CardRules.archerTarget`, `CardRules.shotGain`. Used by the bot since 0.5.6; it aims at the line that the game is expected to choose since 0.5.9 |
| Black fox ("vertical") and orange fox ("horizontal") | The player taps the card, the game shows "Pick a box" and lights up the boxes that can be chosen: closed boxes of the player whose next box is open, below it (black) or to the right of it (orange). The fox runs from there to the edge of the board and closes every open box on its way, also behind closed boxes of the player. Its lines can complete a box beside the way, which counts too. With dice every box pays the number rolled. The player keeps the turn; with dice there is a new roll. Without a box to start from the game shows "No valid box to use this power-up" and the card is kept. It never runs up; whether it can run to the left, or closes boxes behind one of the other player, was not seen, so neither is counted | Both used by hand on 2026-12-29 with a four: orange from (4,2) at 19:11:09, 50 to 58; black from (4,4) at 19:11:23, 58 to 70, with one box beside the way. Before that the black one had no valid box, though the box above (6,3) was open. Black by an opponent the same day with a one: 18:48:28 from (0,2), three boxes, one of them behind three of its own (24 to 27); 18:49:46 two boxes (47 to 49). Orange by an opponent on 2026-12-28 at 17:27: a whole top row | `CardRules.foxBoxes`, `CardRules.run`, tests `foxesDoWhatWasRecorded`, `aFoxRunsPastBoxesOfItsPlayer`. The bot has not used one in a live match yet |
| Card brightness | Bright: can be used now. Dim: the other player's turn. Grey: used | All recordings | `ColorCardReader` |
| Keeping cards | After a win or draw unused cards are kept. After a defeat used and unused cards are lost | HELP page | `CardAdvisor` saves a card only when the lead looks safe; otherwise it uses it at a good opportunity or when waiting is not expected to bring more |

## How the player uses a card

- On 2026-12-25 at 17:14 the bot tapped the soldier. The game then showed a view that
  is not recognized as a turn, for about 5 seconds; 0.5.3 gave up there. At the end of it the card was drawn larger, and a
  second tap on the card made it small again without using it. So it seems that the card is selected by the first tap and
  the box has to be tapped while that view is open. The soldier was used 20 seconds later on the same box, probably by hand.
  Since 0.5.4 the bot taps the card once, checks that the board is still in its place, and taps the box. This worked
  in live matches: soldier and masked man on 2026-12-25 (19:46, 19:47), soldier on 2026-12-28 (14:00).
- The penguin is aimed by tapping the box, in the same view. That worked in three live matches of 0.5.6 on 2026-12-28 (16:28,
  17:00, 17:19). For the archer the bot taps the line, but the game seems to choose the line itself (see above).
- In the Las Vegas arena an opponent used these two on 2026-12-29: the masked man took a box with
  its six points (17-4 became 11-10), and the penguin closed a box that lacked two lines for the number on the dice (3), after which
  the same player rolled again. The bot used its penguin on a six on 2026-12-29 at 18:45:58 and got six points; it has
  not used the masked man there yet. The orange bull was used there by hand at 19:10:36 with a five on the dice: it ran through the row
  with the most points without a shield (1 + 5, 71 to 65), two shielded boxes in that row lost only their shield, and the number
  on the dice stayed. `CardAdvisor` uses these three, the foxes and
  the blue bull there, no other card; the blue bull has not been seen with dice.
- Where three cards per player are allowed, the cards stand up to 16 pixels further out. Before 0.5.6 the masked man was not
  recognized there. In Mexico the first card stands at 103 to 105 and the soldier 32 pixels higher. Until 0.5.8 a soldier and a
  blue bull at the first place were not recognized there, in two matches that were lost (28-99 and 52-76).

## Assumed, not yet seen

- Lines on the edge of the board are erased like any other.
- A gift box that is erased and won again is counted as one point.
- Dice: "Auto roll" has to be on. The bot never taps the dice.

If a card has no visible effect it is tried once more, and then the match goes on without it.

## Unknown, never used

| Element | Seen |
|---|---|
| Genie (blue woman) | Seen twice, used by opponents on 2026-12-28. At 17:44:57 one column lit up and the closed boxes of the other player in it changed owner (24-55 to 10-69). At 18:32:51 every closed box of the first column changed owner, the opponent's own too, also under a shield (34-39 to 31-42). So it swaps a column; who chooses it is not known. In the Las Vegas arena on 2026-12-29 at 18:48:17: the light moved over the columns and stopped at one whose four closed boxes changed owner with their points (71-4 to 51-24) |
| Wise man (old man with many arms) | Seen three times, used by opponents on 2026-12-28 (17:43:18, 18:51:07, 18:51:47). The lines that belong to no closed box move to other places. At 18:51:07, with 2 boxes closed by each player, this closed seven boxes for the user of the card and left more to take: 6-7 became 6-54 in the same turn. The second one, later in the same turn, moved few lines and closed none. The player keeps the turn |
| Monkey, white rabbit | Seen as cards (2026-12-28 at 17:57, 2026-12-29 at 18:04), not used by anybody |
| The locked cards | Not seen in use |
| Phoenix as an own card | Who chooses the three lines is not known, so the bot does not use it |
| Dragon | In the arena with multipliers it burns a corner of 2 x 3 boxes with their lines, whoever owns them, up to four times in a match and never the same corner twice in a row. It first came after about 32 lines drawn, then after 8 to 27 more. The middle row and column never burned. Valuing the corners lower did not win more simulated games (124-126), so the engine does not plan for it |
| Beetles | No extra points in the one match checked |
| Spiders | Boxes covered with a cobweb belong to nobody |
| Hearts | One is lost each time the turn timer runs out; at zero the match is lost as "Timed out" |

`Diagnostics` keeps pictures from just before until six seconds after any card is used (`card-*.jpg` in the
app's diagnostics folder), so that these effects can be learned from normal matches.

## To add one
1. Document the effect here with its source.
2. Add it to `CardRules` with a test that replays a recording.
3. Add its picture signature to `ColorCardReader`, with a real screenshot as test.
4. Teach `CardAdvisor` when it helps.
