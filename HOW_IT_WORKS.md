# How Autobot works

Autobot is an Android app that plays Dots and Boxes by itself, for testing. It plays the way a person does: it looks at the screen, finds the best line and taps it. It never changes the game.

## The game in short

Two players draw lines between dots, one line per turn. If you draw the last side of a box, you get the box and must draw one more line. The player with more boxes at the end wins.

## One turn has five steps

| Step | What happens |
|---|---|
| 1. Look | Take a picture of the screen. |
| 2. Read | Find the dots, the drawn lines and who owns each box. |
| 3. Think | Compare the possible lines and choose the best one. |
| 4. Check | Look again. Is it still my turn, on the same board? |
| 5. Tap | Tap the line, then wait until it shows on the screen. |

## The algorithms it uses

An algorithm is a fixed list of steps. Autobot uses well-known ones. There is no neural network, and it does not learn by itself.

### Play many quick games (Monte Carlo tree search)

Used while many lines are free. The bot plays a line, finishes the game quickly in its head and notes the result. Good lines get more games. In the end it draws the line with the most games.

### Check every ending (minimax with alpha-beta pruning)

Used when few lines are left. The bot expects the other player to answer with the move that is worst for the bot.

```
                 Bot's turn
               /            \
       Line A: +3          Line B: -1 or less
        /     \              /     \
      +5      +3           -1     (skipped)
```

Line B can already end at -1, so line A is better. The rest of B is not checked. Skipping like this saves a lot of time.

### Solve the groups once (dynamic programming)

Near the end only groups of boxes are left. The bot solves small sets of groups, remembers the answers and uses them for bigger sets. This is how it knows when to give two boxes (see the trick below).

### How they work together

First the bot tries for a moment to check every ending. If there are too many, one thread keeps checking while three threads play quick games. If the check finishes, its answer is exact and the bot uses it. If not, the quick games decide. This takes up to 1.5 seconds, or 2.5 seconds when the turn decides the game.

### Which algorithm does which job

| Job | Algorithm | In simple words |
|---|---|---|
| Find the dots | Morphological opening and connected components (OpenCV) | Keep only the pale pixels, rub out the thin lines and collect the round spots that are left. |
| Build the grid | Flood fill with median spacing | Walk from dot to dot in equal steps. Ignore what does not fit. |
| Read the lines | Color and shape check | Look at 21 points between two dots. Is it a line color, or a wide band? |
| See whose turn it is | Color matching | The bar is green on the bot's turn and pink on the other player's turn. |
| Recognize a card | Nearest color match | Compare the average colors of the card with the cards it knows. |
| Choose a line, early | Monte Carlo tree search (UCT) | Play many quick games. Good lines get more games. |
| Choose a line, late | Minimax with alpha-beta pruning, iterative deepening and a transposition table | Check the endings step by step, skip what cannot matter and remember boards already seen. |
| Play the last groups | Dynamic programming | Solve small sets of groups once and use the answers again. |
| Use a power card | Simulation | Play the rest of the board quickly in its head. Use the card now if waiting would not bring more. |
| Know what to do next | State machine | The app is always in one state, such as waiting, thinking or tapping. Only some changes are allowed. |

## The trick: give two boxes to win more

If you close a box, you must draw another line. So taking everything can hurt you: after the last box you have to open the next group for the other player.

Example: there are two groups of four boxes, and the other player has just opened the first group.

```
Beginner: takes all four, then has to open the second group.

  [bot  ][bot  ][bot  ][bot  ]    [other][other][other][other]    4 - 4

Autobot: takes two and leaves two. The other player takes those
two and must open the second group.

  [bot  ][bot  ][other][other]    [bot  ][bot  ][bot  ][bot  ]    6 - 2
```

## The parts of the app

```
            +-----------------------------+
            |     Game on the screen      |
            +-----------------------------+
               | pictures           ^ tap
               v                    |
            +--------+          +--------+
            |  Eyes  |          |  Hand  |
            +--------+          +--------+
               | the board          ^ tap here
               v                    |
            +-----------------------------+
            |            Boss             |
            +-----------------------------+
               ^                    |
               | best line          | results
               v                    v
            +--------+          +--------+
            | Brain  |          | Diary  |
            +--------+          +--------+
```

| Part | What it does | Made with | Folder in `android-app` |
|---|---|---|---|
| Eyes | Read the board, whose turn it is and which power cards are ready | Android screen capture (MediaProjection), OpenCV | `vision` |
| Brain | Knows the rules, chooses the line and decides when a power card helps | Our own Kotlin code | `core` |
| Boss | Runs the five steps, waits for the other player and stops when something is wrong | Kotlin coroutines | `automation` |
| Hand | Taps the middle of the chosen line | Android accessibility service | `app` |
| Diary | Saves the results, and pictures of screens the bot could not read | Room database, files on the phone | `data`, `app` |
| Screen with START | One button to begin. Android asks for permission to see the screen each time | Jetpack Compose | `feature-dashboard`, `feature-session` |

## If it is not sure, it does not tap

A wrong tap can lose a match, so waiting is better. Before a tap, all of these must be true:

- The right game is open in front.
- The screen clearly shows "your turn".
- The board was read without doubt, two times, with the same result.
- After thinking, the board is still the same.
- Nothing moved around the target just before the tap.

## How it was built

1. **Rules:** write the game as data: dots, lines, boxes, owners and whose turn it is.
2. **Brain:** write the search. Compare it with a full calculation on small boards, where the right answer is known.
3. **Eyes:** teach the app to read real screenshots. Each hard screenshot becomes a test, so an old mistake cannot come back unseen.
4. **Boss:** practice whole matches against a pretend game with slow screens, lost taps and pauses.
5. **Android app:** connect screen capture, tapping, the START button and the stop button.
6. **Real matches:** play, read the diary, find the mistake, fix it, run all tests, play again.

Version 0.5.9 passed all 244 tests that ran (one is skipped).

## Results

The bot won 13 of 16 recorded matches on 25 December 2026, and version 0.5.6 won all 8 of its matches on 28 December. On the same day version 0.5.7 lost both of its matches and versions 0.5.8 and 0.5.9 won one each. All were on one phone. Version 0.5.4 also played on 27 and 28 December, with wins and losses that are not in this table. This is too few to promise a win rate. The bot's score is first (18–17 is in boxes).

| Version | Won | Lost |
|---|---|---|
| 0.4.0 and 0.4.1 | 19–16, 23–12, 19–16, 20–15, 27–8 | 16–19 |
| 0.5.0 | 24–11 | |
| 0.5.1 | 33–12 | one match that the bot joined at 2–13 |
| 0.5.2 | 29–16, and one more win | 17–28 |
| 0.5.3 | 25–20, 32–13 | |
| 0.5.4 | 26–19, 41–16 | |
| 0.5.6 | 18–17, 64–62, 94–32, 78–48, 82–44, 86–50, 61–60, 84–47 | |
| 0.5.7 | | 28–99, 52–76 |
| 0.5.8 | 89–47 | |
| 0.5.9 | 87–53 | |

## What it cannot do yet

- It cannot promise a win. A strong player with good power cards can beat it.
- It has used five power cards in real matches: the soldier, the masked man, the archer, the penguin and the orange bull. It can also use the blue bull, but this is not yet tried in a real match. Other cards are left alone until we know exactly what they do.
- In the disco arena boxes are worth +4, +3, +2 or −1 points, and in the next arena row number × column number (x1 to x3). The bot reads these points and plays for them. In the x1 to x3 arena it won its first five real matches. In the Mexico arena a box is worth row number + column number, and closing a box with a skull opens other boxes again. Version 0.5.6 won three matches there without knowing these rules. Version 0.5.7 knew them but lost two, against opponents with strong cards, and it did not recognize one of its own cards. Version 0.5.8 fixed that and won its only match there. Version 0.5.9 counts lost points like the game does and won its only match so far. The disco points are not yet proven in a real match.
- It does not know when the dragon burns a corner of the board.
- It does not start matches. A person opens each one.
- It was only tested on one phone in real matches. Other screen shapes may not work.

## Questions people ask

**Is this AI like ChatGPT?**
No. It is a game-playing search, the same family of methods as classic chess programs. It runs on the phone, and the app has no internet permission.

**Does it change or hack the game?**
No. It only sees the screen and taps, and only in a game you are allowed to automate.

**Does it pretend to be a human?**
No. It is a test tool. It has no code to hide or to look like a person.

**Why does it look at the screen and not at the game's data?**
Because then the game does not have to be changed. The price is that animations and new designs can confuse it, so it has to check carefully.
