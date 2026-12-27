# Ichi

An Android card game about stacking cards and lying about it. Play solo against bots, or with up to 8 phones on the same Wi-Fi or hotspot. No server.

| Build a stack, claim what you like | Contest it, or let it go | Caught bluffing |
| :-: | :-: | :-: |
| <img src="docs/screenshots/stack.webp" width="240" alt="Three orange cards picked, with the claims 3 × orange (true) and 3 × Shield (bluff)"> | <img src="docs/screenshots/contest.webp" width="240" alt="Kuma claims 3 × 7, with buttons to contest or let it go"> | <img src="docs/screenshots/caught.webp" width="240" alt="The hidden cards were 2, 8 and 7, stamped as a bluff"> |
| **Home** | **Rules to change** | **Winning** |
| <img src="docs/screenshots/home.webp" width="240" alt="Home screen"> | <img src="docs/screenshots/rules.webp" width="240" alt="Deck settings with six colors and extra action cards"> | <img src="docs/screenshots/win.webp" width="240" alt="You win, with the final ranking"> |

## Layout

- `core/`: pure Kotlin. `Rules` (what is legal, what it costs), `GameEngine` (state machine), `Bot`, `GameHost` (clock and bots), `Session` (host and client over TCP), `Config` (every rule knob, with JSON).
- `app/`: Compose UI, local network discovery (`Lan`), and app state (`AppModel`). `Walkthrough` is the hands-on tutorial (`Lessons` holds its prepared tables, checked against the real rules by `LessonsTest`). `Guide` is the illustrated rules page, which follows the current settings.

The host's phone runs the engine. Every other phone gets only a `GameView`: its own hand plus public information. While a table is open to Wi-Fi, `TableService` keeps the host's app running in the background; without it Android freezes the app within seconds and every guest drops.

## Combos of your own

`ComboRule` describes a made-up stack: a pattern of numbers, colors and sums or a list of exact cards, what it does, and what a contest costs. It depends on none of the built-in combos. Players make them in `ComboEditor`; they are saved in `modules.custom_combos`. `ComboIdeas` holds the examples.

## Motion and feedback

- The engine reports what just happened as `Happening`s (`Protocol.kt`), in the order they should be shown. They say how many cards moved, never which.
- `Stage` turns them into cues, one after the other, and knows where everything is on the screen. The view itself is always current: animations never hold back what a player may do.
- `Flights` moves the cards, `Effects` (with the ink toolkit in `Fx`) and `Feel` (vibration) answer the cues, `Results` shows contests and the end of a game. `Motion` and `Ink` serve the other screens.
- Phones with animations switched off get a still but complete game, and the home screen offers to turn them on for Ichi only (`Motion`).

Debug builds can loop any moment of a game, or what happens around a table: `adb shell am start -S -n com.ichi.game/.ui.LabActivity -e scene caught` (scenes are listed in `Lab.kt`, or `all`) and `.ui.ScreenLabActivity -e scene lobby`.

## Build and test

```
./gradlew :app:assembleDebug            # app/build/outputs/apk/debug/app-debug.apk
./gradlew :core:test :app:testDebugUnitTest
```

If Gradle complains about "class file major version 71", your default Java is too new: set `JAVA_HOME` to JDK 25 or 21.

## Balance

`./gradlew :core:balance --args="tables"` plays thousands of bot games per rule set at tables of 2 to 8 and prints how even they are (`Balance.kt`, in the tests). Every bot gets a random habit, from never bluffing to bluffing a lot and from never contesting to contesting often. In fair rules no habit wins much more than the others. Other modes: `variants` (one rule changed at a time), `tune` (the same around Balanced) and `search 120 1` (random mixes).

The "Balanced" rules come from this. Score, where 0 is ideal and differences under about 0.4 are noise:

| Players | plain Uno | Simple | Standard | Balanced |
| --: | --: | --: | --: | --: |
| 2 | 5.3 | 2.6 | 1.6 | 2.8 |
| 3 | 4.3 | 4.1 | 3.5 | 1.8 |
| 4 | 4.1 | 8.2 | 6.7 | 2.3 |
| 6 | 4.7 | 11.7 | 10.0 | 3.9 |
| 8 | 5.2 | 12.9 | 10.3 | 4.3 |

The score weighs targets set in `Stats.parts` before any result was seen, and plain Uno loses most of its points for having no stacks. It is about bots, not people.

## How open points in the spec were settled

Every doubtful mechanic is a setting under Edit rules. The built-in field effects can be edited there too.

| Question | Default | Setting (JSON) |
| :-- | :-- | :-- |
| Which card of a stack must go on the pile? | any card in it | `stack_bluffing.connect`: `any_card`, `visible_card`, `bottom_card` |
| May a stack be played if none of its cards match the pile? | yes, but every claim includes that one does, so it is a bluff: four greens on a blue Shield claim a green Shield. Players are told which card must be hidden, and why a stack was caught. Off: a true claim that doesn't match can't be played | `stack_bluffing.mismatch_is_bluff` |
| What does catching a bluff earn? | the turn | `stack_bluffing.catch_reward`: `none`, `take_turn`, `discard`, `take_turn_and_discard` |
| Shapes: four 4s, five 5s … nine 9s (from 5 colors; the usual deck has eight of each number) | discard as many again; the loser of a contest draws the size squared | `square`: `any_number`, `smallest`, `largest`, `reward`, `light_contest`, `max_draw`, `both_draw_on_contest` |
| What does a caught bluffer pay? | takes the stack back and draws as many cards | `stack_bluffing.return_mode`, `cap_mode` |
| Do big stacks skip the next player? | no, it hit bystanders and made one color better than poker | `combos.big_combo_reward` |
| What does a poker hand earn? | one extra discard | `poker_hands.reward` |
| Four of a kind next to 4 × 6? | off, they were nearly the same; it only adds wilds and the pile card | `poker_hands.four_of_a_kind` |
| Do unchallenged "same action" claims add up? | yes, 3 claimed +2 cards are +6 | `combos.same_action_multiplies` |
| Do action cards a caught bluffer leaves behind take effect? | no | `stack_bluffing.caught_actions_take_effect` |
| Does the draw cap limit straight, jackpot and draw-stack penalties? | no | `stack_bluffing.cap_combo_penalties` |
| Fake straight 3-4-5-6 | draw 7 | `poker_hands.straight_punishment_mode` (`next_rank_plus_len` gives 10) |
| Extra draw for contesting a real draw stack | 0 | `base_rules.contestor_pool_bonus` |
| What may you play after drawing? | any card | `base_rules.play_after_draw`: `any_card`, `drawn_card`, `none` |
| Does taking a draw stack end the turn? | no | `base_rules.draw_skips_turn` |
| Jackpot "7 cards each" | the loser of the contest draws 7 | `jackpot.both_draw_on_contest`, `symmetric_on_contest` |
| Is a colored Skip, Reverse or +2 "action" in the guess? | no, only wilds | `ichi.colored_actions_are_action` |
| Who guesses the last card? | everyone, majority wins, ties go to the caller | `ichi.guess_mode`: `majority`, `caller_only` |
| Silence Zone (named in the sample config, never defined) | off; only the next player may contest | edit the effect; Quiet Ending is the "no Ichi calls" version |
| Inverted Colors: extra match or replacement? | extra match | the separate Swapped Colors terrain is the strict version |
| Does Flat Caps limit +2/+4 draws? | no | edit the effect: "Cap +2 and +4 draws too" |
| Colors | 4, up to 7 | `deck.colors` |
| Extra action cards: Again, Shield, Drop, Rain, Swap | none, up to 2 of each per color | `deck.again`, `shield`, `drop`, `rain`, `swap` |
| What does a Shield fit on? | its color or another Shield, and any draw stack, which it cancels | |
| Partners for Inverted and Swapped Colors with more colors | orange and violet; a color without a partner in the game stands alone | |
| Starting hand | 10, because stacks empty 7 quickly | `base_rules.starting_hand` |

Fixed rules: claims follow the visible card, claims everyone can see are false are refused, and field effects look only at the visible card, so they never give away a hidden one.
