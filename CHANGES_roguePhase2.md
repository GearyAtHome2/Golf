# Changes — Rogue Gauntlet Phase 2

## Session: 2026-12-12

### New files

#### `core/.../golf/IClubStats.java`
New interface in root package. Provides read-only access to club stats used by shot physics.
`Club` and `GauntletClub` both implement it. Lets `ShotController` / `MinigameController`
work without knowing whether a gauntlet run is active.

Fields exposed: `getBase()`, `getDisplayName()`, `getLoft()`, `getPowerMult()`,
`getBaseDifficulty()`, `getTeeBonus()`, `getSpinMult()`, `getNaturalAttackAngleDeg()`.

#### `core/.../golf/rogue/GauntletClub.java`
Per-instance club card for a gauntlet run. Wraps `Club` with mutable per-run stats
(powerMult reduced by power scale at creation), a display name, an art key (placeholder),
a slot count, and an empty augment list (typed `List<Object>` in v1; placeholder for v2 augments).
Implements `IClubStats`.

Factory methods: `fromBase(Club, float powerScale)` for starting bag, `rewardClub(Club)` for
full-power reward cards.

#### `core/.../golf/rogue/GauntletInventory.java`
Owns the player's bag (max 14, `MAX_BAG_SIZE` constant) and stash.
`equip()` moves stash → bag; `unequip()` moves bag → stash; `addToStash()` for reward clubs.
Also holds `skillBonus` and `strengthBonus` floats (always 0 in v1; wired up in v2).

#### `core/.../golf/rogue/GauntletManager.java`
Replaces `RogueSession`. Session controller: owns `GauntletInventory`, tracks
`selectedIndex` (active bag position) and `currentHole`.
`createNew()` builds starting 9-club bag with per-club power scales from design doc.
`cycleClub(direction)` advances selection; `getActive()` returns `GauntletClub`;
`getActiveBase()` returns the underlying `Club` enum for callers that need it.
`selectPutter()` finds putter in bag by enum identity.

---

### Modified files

#### `Club.java`
Added `implements IClubStats`. Added trivial getters for all 7 stat fields.
`getBase()` returns `this`. No logic changes — purely additive.

#### `ball/ShotController.java`
Changed `Club` → `IClubStats` at every boundary:
- `update()`, `executeShot()`, `calculateShotVector()`, `convertSwingResult()`,
  `clubSoundCategory()`, `tierBackspinMult()`, `relativeQuality()` method signatures.
- `pendingClub` and `shotStartClub` fields.
- All `club.fieldName` accesses → `club.getFieldName()`.
- All `club == Club.X` identity checks → `club.getBase() == Club.X`.
No physics logic changed — purely a type boundary change.

#### `hud/minigame/MinigameController.java`
`start()` now takes `IClubStats` instead of `Club`.
`club.baseDifficulty` → `club.getBaseDifficulty()`. Added import.

#### `hud/HUD.java`
- `logShotInitiated()` now takes `IClubStats` instead of `Club`.
- Added `private GauntletClub activeGauntletClub` field + `setActiveGauntletClub()` setter.
- `renderClubInfo(Club)`: when `activeGauntletClub != null`, delegates to
  `overlayRenderer.renderGauntletDetail()` instead of normal info box.

#### `hud/renderer/OverlayRenderer.java`
Added `renderGauntletDetail(SpriteBatch, ShapeRenderer, BitmapFont, Viewport, GauntletClub)`.
Delegates to new `ClubInfoRenderer.renderGauntletDetail()`.

#### `hud/renderer/ClubInfoRenderer.java`
Added `renderGauntletDetail()`: bottom 40% of screen, 65% width, centred.
Shows club display name, placeholder art box, all 5 stats (same colours as normal box),
and empty augment slot indicators (grey rounded rects). Tap-to-dismiss handled by caller.

#### `GolfGame.java`
- Import: `RogueSession` → `GauntletManager` (+ `GauntletClub`).
- Field: `private RogueSession rogueSession` → `private GauntletManager gauntletManager`.
- Added `private IClubStats effectiveClub()` helper: returns `gauntletManager.getActive()`
  when in gauntlet, else `currentClub` (Club enum).
- `updateClubSelection()`: rogueSession branches → gauntletManager.cycleClub() / selectFirst() / selectLast();
  `currentClub` synced via `gauntletManager.getActiveBase()`.
- `onSelectRogueGauntlet()`: creates `GauntletManager.createNew()` instead of `RogueSession`.
- `exitToMainMenu()`: clears `gauntletManager`.
- Auto-putter switch: also calls `gauntletManager.selectPutter()` when in gauntlet.
- ShotController.update() call: now passes `effectiveClub()` instead of `currentClub`.
- Before rendering: calls `hud.setActiveGauntletClub(gauntletManager != null ? gauntletManager.getActive() : null)`.

#### Deleted
`rogue/RogueSession.java` — replaced entirely by `GauntletManager`.

---

### Fix: First gauntlet map → WOODLAND_EDGE (2026-12-12)

**`GolfGame.java` — `onSelectRogueGauntlet()`**
Changed `setSelectedArchetype(STANDARD_LINKS)` → `setSelectedArchetype(WOODLAND_EDGE)`.
Reason: STANDARD_LINKS uses `.par345()` and can generate par 3/4/5 holes. WOODLAND_EDGE
always generates par 3 (170–205 yd), which is the required first-hole difficulty.

---

## Session: 2026-12-13

### Pool redetermination + pre-generated sequence

#### `core/.../rogue/GauntletManager.java`

**FRONT_9_POOL updated:**
Replaced old pool (CYPRESS_BAYOU, OASIS_DUNES, WOODLAND_EDGE, GOLDSMITH_BOWL, WETLANDS, HIGHLAND_BURNS)
with the confirmed front-9 par-3 pool:
```
CYPRESS_BAYOU, OASIS_DUNES, WOODLAND_EDGE, GOLDSMITH_BOWL, WETLANDS
```
(5 archetypes — all either fixed par 3 or variable-par with par3 range defined)

**Sequence logic rewritten — pre-generated deterministic hole sequence:**
Replaced the old 70% anti-repeat random approach with a `buildHoleSequence(Random rng)` static
method that generates the full 10-hole front sequence at construction time:
- Hole 1: always `STANDARD_LINKS` (forced par 3 via `getNextForcedPar()=3`)
- Holes 2–6: shuffled pool of 5 archetypes, each appearing exactly once
- Holes 7–9: 3 random picks from pool, no consecutive repeats
- Hole 10: `SPIRE_VALLEY` boss (fixed par 3, 340–375 yd)
Beyond hole 10: extends lazily using the full pool + SPIRE_VALLEY, no consecutive repeats.

**Constructor** now takes a `long seed`; `holeSequence` and `rng` stored as finals.
`createNew()` passes `System.nanoTime()` as seed.

**`getNextArchetype()`** now simply indexes into `holeSequence` for holes 1–10; extends the list
lazily for back-9 continuation.

**Par 3 enforcement for variable-par archetypes:**
`getNextForcedPar()` returns 3 for all gauntlet holes. This is passed to
`LevelLifecycleManager.setNextForcedPar()` which forwards it to
`LevelDataGenerator.createFixedLevelData(seed, archetype, forcedPar=3)`.
That method directly samples from `par3DistMin/Max` range — no retry loop needed.
Both STANDARD_LINKS and CYPRESS_BAYOU have `par3DistMin/Max` defined so this works cleanly.

**Removed:** `HOLE_1_ARCHETYPE` constant, `BACK_9_EXTRAS` pool, `lastPoolArchetype` state field,
old 70% branch logic in `getNextArchetype()`.

**Added import:** `java.util.Collections`

#### `GolfGame.java` — `onSelectRogueGauntlet()`

Replaced hardcoded `setSelectedArchetype(WOODLAND_EDGE)` with:
```java
gauntletManager = GauntletManager.createNew();
currentClub = gauntletManager.getActiveBase();
levelLifecycle.setSelectedArchetype(gauntletManager.getNextArchetype());  // hole 1 = STANDARD_LINKS
levelLifecycle.setNextForcedPar(gauntletManager.getNextForcedPar());       // forces par 3
levelLifecycle.startLoadingLevel(GameState.ROGUE_GAUNTLET, -1);
```
This wires the GauntletManager's sequence directly into the level lifecycle from hole 1.
