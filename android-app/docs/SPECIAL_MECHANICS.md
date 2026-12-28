# Special mechanics

A mechanic is used only after its effect has been documented here. Sources: the game's own HELP page
(menu, HELP, "Power up flow") and recordings of live matches made on 2026-12-25.

## Known and used

| Element | Effect | Evidence | In the code |
|---|---|---|---|
| Gift box | The box counts more: one point plus a bonus | One match with 5 gifts; the bonuses were 1, 2, 2, 2 and 2 | `BoardState.GIFT_POINTS` = 3, `LatticeBoardDetector` (`giftBoxes`) |
| Soldier card | Erases the four lines around a box. Every box that loses a line loses its owner. The player keeps the turn and can win the boxes back | Seen once, line by line: soldier on box (5,3), score 6-4 to 3-3, then four boxes won back in the same turn | `CardRules.blast`, test `CardRulesTest` |
| Masked man card | One box of the other player changes owner. No line changes, and the player still draws a line afterwards | Seen twice | `CardRules.steal` |
| Phoenix card (opponent's) | Three lines appear at once, wherever they are on the board, and the player keeps the turn. Each time this opened boxes that the player then took (4, 8 and 8 boxes); it cost a match on 2026-12-25 that stood at about +3 for the bot by the normal rules | Seen in three matches. Whether the player or the game chooses the lines is not known | `BoardState.opponentOpens`, `Playout`: the search expects it once only chains are left. Never used by the bot |
| Penguin card (opponent's) | A box that lacks two lines gets both and belongs to the player, who keeps the turn. In a chain this opens the rest for the same player | Three clear recordings: boxes (4,2), (4,3) and (4,1) of 5x5 boards | `BoardState.opponentOpens`, `Playout`. Never used by the bot |
| Card brightness | Bright: can be used now. Dim: the other player's turn. Grey: used | All recordings | `ColorCardReader` |
| Keeping cards | After a win or draw unused cards are kept. After a defeat used and unused cards are lost | HELP page | `CardAdvisor` saves a card only when the lead looks safe; otherwise it uses it at a good opportunity or when waiting is not expected to bring more |

## Assumed, not yet seen

- **How the player uses a card.** On 2026-12-25 at 17:14 the bot tapped the soldier. The game then showed a view that
  is not recognized as a turn, for about 5 seconds; 0.5.3 gave up there. At the end of it the card was drawn larger, and a
  second tap on the card made it small again without using it. So it seems that the card is selected by the first tap and
  the box has to be tapped while that view is open. The soldier was used 20 seconds later on the same box, probably by hand.
  Since 0.5.4 the bot taps the card once, checks that the board is still in its place, and taps the box. **This has not
  yet worked in a live match.** The view itself is now kept in the diagnostics pictures.
- Lines on the edge of the board are erased like any other.
- A gift box that is erased and won again is counted as one point.

If a card has no visible effect it is tried once more, and then the match goes on without it.

## Unknown, never used

| Element | Seen |
|---|---|
| Archer, bulls and the locked cards | Used by opponents. After one of them (orange, 18:16 on 2026-12-25) all five vertical lines in one row of boxes were gone, and the box completed there had no owner; seen once |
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
