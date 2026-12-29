  # Ichi

An Android card game about stacking cards and lying about it. Play solo against bots, or with up to 8 phones over Wi-Fi, a hotspot or Bluetooth. No server.

| Build a stack, claim what you like | Contest it, or let it go | Caught bluffing |
| :-: | :-: | :-: |
| <img src="docs/screenshots/stack.webp" width="240" alt="Three sevens picked, with the claims Jackpot 7-7-7 (true), 3 × 7 (true) and 3 × red (bluff)"> | <img src="docs/screenshots/contest.webp" width="240" alt="Kuma claims 3 × 7, with buttons to contest or let it go"> | <img src="docs/screenshots/caught.webp" width="240" alt="The hidden cards were 2, 8 and 7, stamped as a bluff"> |
| **Field effects set the scene** | **Watch on when you are done** | **Replay any game** |
| <img src="docs/screenshots/field.webp" width="240" alt="Shadow Realm: a dark violet table with eyes in the mist"> | <img src="docs/screenshots/watch.webp" width="240" alt="You came in 1st and look at Neko's hand while the others play on"> | <img src="docs/screenshots/replay.webp" width="240" alt="A replay at turn 3 of 33, with a slider and play controls"> |
| **Rule sets of your own** | **Bots check the balance** | **Winning** |
| <img src="docs/screenshots/rules.webp" width="240" alt="Rule sets, tuning dials and folded settings"> | <img src="docs/screenshots/balance.webp" width="240" alt="How often each type of player wins with the current rules"> | <img src="docs/screenshots/win.webp" width="240" alt="You win, with the final ranking"> |

## Layout

- `core/`: pure Kotlin. `Rules` (what is legal, what it costs), `GameEngine` (state machine), `Bot`, `GameHost` (clock and bots), `Session` (host and client over any `Connection`), `Config` (every rule knob, with JSON), `Fields` (field effects), `Simulation` and `Tuning` (the balance check and the dials), `Recording` (replays).
- `app/`: Compose UI, local network discovery (`Lan`), Bluetooth (`Nearby`), saved games (`Replays`), and app state (`AppModel`). `Walkthrough` is the hands-on tutorial (`Lessons` holds its prepared tables, checked against the real rules by `LessonsTest`). `Guide` is the illustrated rules page, which follows the current settings.

The host's phone runs the engine. Every other phone gets only a `GameView`: its own hand plus public information. While a table is open to Wi-Fi, `TableService` keeps the host's app running in the background; without it Android freezes the app within seconds and every guest drops.

## Bluetooth

Needs Android 10, no pairing. A phone at a table announces it with Bluetooth Low Energy and takes in others over an L2CAP channel. Guests do the same and pass everything on (`Tunnel`, `ClientSession.relay`), so a phone out of the host's reach joins through one in between. It is a tree, not a full mesh: if a phone in the middle leaves, those behind it look for another way in and get their seat back. A phone in the middle handles the hands of those behind it unencrypted, so play with people you trust.

## Rule sets, dials and the balance check

- Players save rule sets under a name, and clone, rename or delete them. They are kept on the phone.
- The dials (`Tuning`) make bluffing, contesting or playing it safe more or less rewarding by moving several amounts at once, and list what they changed.
- The balance check (`Simulation`) lets five types of bot play 400 games with the current rules: careful, all-rounder, bluffer, contester and hoarder. It shows who wins more than a fair share, and why the score is low.

## Watching and replays

Whoever gets rid of all cards is done, and the others play on until one is left. Players who are done or out see all hands: tap a player's box to pick one. The host records every game as a series of views and sends the recording to the others at the end. The last 50 are kept on each phone. A recording holds all hands, so it is only sent once the game is over.

## Combos of your own

`ComboRule` describes a made-up stack: a pattern of numbers, colors and sums or a list of exact cards, what it does, and what a contest costs. It depends on none of the built-in combos. Players make them in `ComboEditor`; they are saved in `modules.custom_combos`. `ComboIdeas` holds the examples.

## Motion and feedback

- The engine reports what just happened as `Happening`s (`Protocol.kt`), in the order they should be shown. They say how many cards moved, never which.
- `Stage` turns them into cues, one after the other, and knows where everything is on the screen. The view itself is always current: animations never hold back what a player may do.
- `Flights` moves the cards, `Effects` (with the ink toolkit in `Fx`) and `Feel` (vibration) answer the cues, `Results` shows contests and the end of a game. `Ambience` draws the weather of each field effect behind the table, and `Sounds` plays what `tools/sounds.py` made. `Motion` and `Ink` serve the other screens.
- Phones with animations switched off get a still but complete game, and the home screen offers to turn them on for Ichi only (`Motion`).

Debug builds can loop any moment of a game, or what happens around a table: `adb shell am start -S -n com.ichi.game/.ui.LabActivity -e scene caught` (scenes are listed in `Lab.kt`, or `all`, or `field:shadow_realm` and the like) and `.ui.ScreenLabActivity -e scene lobby`.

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
| 2 | 5.3 | 2.6 | 1.5 | 2.5 |
| 3 | 4.3 | 4.0 | 3.4 | 1.2 |
| 4 | 4.1 | 8.2 | 6.3 | 1.6 |
| 6 | 4.7 | 11.7 | 8.9 | 3.6 |
| 8 | 5.2 | 12.9 | 9.7 | 2.7 |

The score weighs targets set in `Stats.parts` before any result was seen, and plain Uno loses most of its points for having no stacks. It is about bots, not people.

**Is Swap too strong?** Not against bots. `habits` measures a player who contests everything and draws up to a big hand to swap it away. With Balanced and 4 players that wins 0.83 times a fair share when it stops at 6 cards, and 0.36 times at 14. Starting with a Swap in hand is worth no more than starting with a number card. If it feels too strong at your table, limit it with `base_rules.swap_max_gap`.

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
| Inverted Colors: extra match or replacement? | extra match | the separate Swapped Colors effect is the strict version |
| Does Flat Caps limit +2/+4 draws? | no | edit the effect: "Cap +2 and +4 draws too" |
| Colors | 4, up to 7 | `deck.colors` |
| Extra action cards: Again, Shield, Drop, Rain, Swap | none, up to 2 of each per color | `deck.again`, `shield`, `drop`, `rain`, `swap` |
| What does a Shield fit on? | its color or another Shield, and any draw stack, which it cancels | |
| Partners for Inverted and Swapped Colors with more colors | orange and violet; a color without a partner in the game stands alone | |
| "Terrain" or "field effect"? | the same thing, now always called field effect; old names in JSON still load | `modules.field_effects` |
| What follows Shadow Realm? | Realm of Truth: caught bluffers draw twice as much | edit the effect: "Then comes" |
| What was Double Speed? | the old one is now Skip Ahead; Double Speed halves the time for a turn, Half Speed doubles it | |
| Does the game go on after someone wins? | yes, for the next places | `base_rules.play_on` |
| Do those who are done see all hands? | yes | `base_rules.spectators_see_hands` |
| Too many cards | off; with more than 25 you're out | `elimination.max_hand`, `too_many`: `out`, `give_actions`, `return_actions` |
| Totem | off; one card that saves its holder once, but whoever is seen with it is out | `deck.totem`, `elimination.totem_keeps` |
| Starting hand | 10, because stacks empty 7 quickly | `base_rules.starting_hand` |

Fixed rules: claims follow the visible card, claims everyone can see are false are refused, and field effects look only at the visible card, so they never give away a hidden one.
