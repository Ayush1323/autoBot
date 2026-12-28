# Autobot: Dots & Boxes automation for authorized testing

## Rules
- Automate only an app or test interface the user is authorized to automate.
- Never add anti-cheat evasion, "human-like" randomization, hidden operation, or access-control bypass.
- Never modify or copy the target game's files or artwork.
- Never send input when the screen or board reading is uncertain.
- Do not invent rules for hearts, spiders, beetles or power cards. Only documented ones are used (`docs/SPECIAL_MECHANICS.md`).
- Compare engine changes with `DuelTest` (fair only if both sides are warmed up); check it against itself first.
- Do not claim guaranteed wins, or recognition accuracy that has not been measured.
- Do not mark a feature as implemented until it is built and tested. Keep README limitations current.

## Layout
| Module | Kind | Contents |
|---|---|---|
| `core:models`, `core:rules`, `core:engine` | JVM | Board model, rules, strategy engine |
| `vision:detection`, `vision:classification` | JVM + OpenCV | Board detector, screen classifier |
| `automation:state-machine`, `automation:adapters` | JVM | Session controller, game adapters |
| `data:database`, `data:repositories` | Android | Room, statistics |
| `feature-dashboard`, `feature-session` | Android | Compose screens |
| `app` | Android | Service, MediaProjection, accessibility, wiring |
| `tests` | JVM | End-to-end tests |

`core`, `vision` and `automation` must not depend on Android APIs.

## Build
```
export JAVA_HOME=$HOME/.jdks/jdk-17.0.21.1+2/Contents/Home   # or any JDK 17
./gradlew test testDebugUnitTest
./gradlew assembleDebug
```

## Specialist roles
Use one agent per role, with non-overlapping directories: Android (`app`, `data`, `feature-*`),
computer vision (`vision`), game theory (`core`), testing (test sources), code review (read only).
