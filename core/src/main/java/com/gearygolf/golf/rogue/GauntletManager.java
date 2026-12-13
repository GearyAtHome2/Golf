package com.gearygolf.golf.rogue;

import com.gearygolf.golf.Club;
import com.gearygolf.golf.terrain.level.LevelData;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Session controller for a Rogue Gauntlet run.
 *
 * <p>Owns the {@link GauntletInventory}, tracks hole progression, shot totals,
 * and selects the next archetype from a pre-generated hole sequence.</p>
 *
 * <h3>Front-10 sequence</h3>
 * <ul>
 *   <li>Hole 1: always STANDARD_LINKS (forced par 3)</li>
 *   <li>Holes 2–6: the 5 par-3 pool archetypes shuffled (each appears once)</li>
 *   <li>Holes 7–9: 3 random picks from the same pool, no consecutive repeats</li>
 *   <li>Hole 10: SPIRE_VALLEY boss (fixed par 3)</li>
 * </ul>
 * All gauntlet holes forced to par 3 via {@link #getNextForcedPar()}.
 */
public class GauntletManager {

    // ── Starting bag ─────────────────────────────────────────────────────────

    private static final float[] STARTING_POWER_SCALES = {
        0.65f, // DRIVER   (~234 yd)
        0.70f, // WOOD_5   (~210 yd)
        0.75f, // IRON_4   (~188 yd)
        0.75f, // IRON_5   (~172 yd)
        0.78f, // IRON_6   (~165 yd)
        0.80f, // IRON_7   (~150 yd)
        0.80f, // IRON_8   (~135 yd)
        0.82f, // PWEDGE   (~111 yd)
        1.00f, // PUTTER
    };

    // ── Map pools ─────────────────────────────────────────────────────────────

    /**
     * Par-3 pool for holes 2–9. Each appears at least once (holes 2–6),
     * with 3 random repeats for holes 7–9. All are either fixed par 3 or
     * variable-par archetypes that will be forced to par 3.
     */
    private static final LevelData.Archetype[] FRONT_9_POOL = {
        LevelData.Archetype.CYPRESS_BAYOU,
        LevelData.Archetype.OASIS_DUNES,
        LevelData.Archetype.WOODLAND_EDGE,
        LevelData.Archetype.GOLDSMITH_BOWL,
        LevelData.Archetype.WETLANDS,
    };

    // ── State ─────────────────────────────────────────────────────────────────

    private final GauntletInventory inventory;
    private int selectedIndex    = 0;
    private int currentHole      = 1;   // 1-indexed; advances on hole completion
    private int totalCompletedShots = 0;
    private int lastHoleScoreVsPar  = 0; // ≤0: birdie/eagle/HIO; for future reward rarity

    /** Pre-generated sequence of archetypes for the entire run. Extended lazily beyond hole 10. */
    private final List<LevelData.Archetype> holeSequence;
    private final Random rng;

    // ── Construction ─────────────────────────────────────────────────────────

    private GauntletManager(GauntletInventory inventory, long seed) {
        this.inventory = inventory;
        this.rng = new Random(seed);
        this.holeSequence = buildHoleSequence(rng);
    }

    /**
     * Builds the front-10 sequence:
     * hole 1 = STANDARD_LINKS, holes 2–6 = shuffled pool (each once),
     * holes 7–9 = 3 random picks (no consecutive repeats), hole 10 = SPIRE_VALLEY.
     */
    private static List<LevelData.Archetype> buildHoleSequence(Random rng) {
        List<LevelData.Archetype> pool = new ArrayList<>(Arrays.asList(FRONT_9_POOL));
        List<LevelData.Archetype> seq = new ArrayList<>();

        // Hole 1
        seq.add(LevelData.Archetype.STANDARD_LINKS);

        // Holes 2–6: each pool archetype exactly once, shuffled
        List<LevelData.Archetype> shuffled = new ArrayList<>(pool);
        Collections.shuffle(shuffled, rng);
        seq.addAll(shuffled);

        // Holes 7–9: 3 random picks, no consecutive repeats
        for (int i = 0; i < 3; i++) {
            LevelData.Archetype prev = seq.get(seq.size() - 1);
            List<LevelData.Archetype> candidates = new ArrayList<>(pool);
            candidates.remove(prev);
            seq.add(candidates.get(rng.nextInt(candidates.size())));
        }

        // Hole 10: SPIRE_VALLEY boss
        seq.add(LevelData.Archetype.SPIRE_VALLEY);

        return seq;
    }

    public static GauntletManager createNew() {
        List<Club> bases = Arrays.asList(
            Club.DRIVER, Club.WOOD_5,
            Club.IRON_4, Club.IRON_5, Club.IRON_6, Club.IRON_7, Club.IRON_8,
            Club.PWEDGE, Club.PUTTER
        );
        List<GauntletClub> startingBag = new ArrayList<>();
        for (int i = 0; i < bases.size(); i++) {
            startingBag.add(GauntletClub.fromBase(bases.get(i), STARTING_POWER_SCALES[i]));
        }
        return new GauntletManager(new GauntletInventory(startingBag), System.nanoTime());
    }

    // ── Club selection ───────────────────────────────────────────────────────

    public GauntletClub getActive() {
        List<GauntletClub> bag = inventory.getBag();
        if (bag.isEmpty()) return null;
        selectedIndex = Math.max(0, Math.min(selectedIndex, bag.size() - 1));
        return bag.get(selectedIndex);
    }

    public Club getActiveBase() {
        GauntletClub c = getActive();
        return c != null ? c.getBase() : Club.DRIVER;
    }

    public void cycleClub(int direction) {
        int size = inventory.getBag().size();
        if (size == 0) return;
        selectedIndex = Math.max(0, Math.min(selectedIndex + direction, size - 1));
    }

    public void selectFirst() { selectedIndex = 0; }
    public void selectLast()  { selectedIndex = Math.max(0, inventory.getBag().size() - 1); }

    public void selectPutter() {
        List<GauntletClub> bag = inventory.getBag();
        for (int i = 0; i < bag.size(); i++) {
            if (bag.get(i).getBase() == Club.PUTTER) { selectedIndex = i; return; }
        }
    }

    // ── Hole progression ─────────────────────────────────────────────────────

    /**
     * Called when the ball enters the hole. Records score vs par, accumulates total shots,
     * and advances the hole counter. Must be called before {@link #getNextArchetype()}.
     *
     * @param par        par for the completed hole
     * @param shotsHit   shots taken (from HUD.getShotCount())
     */
    public void completeHole(int par, int shotsHit) {
        lastHoleScoreVsPar  = shotsHit - par; // ≤0 always (fail condition already screened)
        totalCompletedShots += shotsHit;
        currentHole++;
    }

    /**
     * Returns the archetype to load for the current hole number.
     * Call after {@link #completeHole(int, int)} has advanced the counter,
     * or at run start (currentHole == 1) for the first map.
     *
     * <p>Holes 1–10 are pre-generated in {@code holeSequence}. Beyond hole 10,
     * picks randomly from the full par-3 pool (no consecutive repeats) until
     * back-9 par-4 logic is added.</p>
     */
    public LevelData.Archetype getNextArchetype() {
        int idx = currentHole - 1;
        if (idx < holeSequence.size()) {
            return holeSequence.get(idx);
        }
        // Beyond pre-generated sequence: extend with random no-consecutive-repeat picks
        List<LevelData.Archetype> pool = new ArrayList<>(Arrays.asList(FRONT_9_POOL));
        pool.add(LevelData.Archetype.SPIRE_VALLEY);
        LevelData.Archetype prev = holeSequence.get(holeSequence.size() - 1);
        List<LevelData.Archetype> candidates = new ArrayList<>(pool);
        candidates.remove(prev);
        LevelData.Archetype next = candidates.get(rng.nextInt(candidates.size()));
        holeSequence.add(next);
        return next;
    }

    /**
     * All gauntlet holes are currently par 3. Variable-par archetypes (STANDARD_LINKS,
     * CYPRESS_BAYOU) need this passed to {@code LevelLifecycleManager.setNextForcedPar()}.
     */
    public int getNextForcedPar() {
        return 3;
    }

    // ── Accessors ────────────────────────────────────────────────────────────

    public GauntletInventory getInventory()         { return inventory; }
    public int getCurrentHole()                     { return currentHole; }
    public int getHolesCompleted()                  { return currentHole - 1; }
    public int getTotalCompletedShots()             { return totalCompletedShots; }
    public int getLastHoleScoreVsPar()              { return lastHoleScoreVsPar; }
}
