package com.gearygolf.golf.rogue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Owns everything the player has collected during a Rogue Gauntlet run.
 *
 * <p>The <em>bag</em> holds clubs currently in play (max {@value #MAX_BAG_SIZE}).
 * The <em>stash</em> holds reward clubs that have not yet been equipped.
 * Players manage the bag via the between-hole bag screen ({@code ROGUE_BAG} state).</p>
 *
 * <h3>Future (v2+)</h3>
 * <p>{@code skillBonus} and {@code strengthBonus} are stored here but never modified in v1.
 * Hard cap for both is 0.5 (50%). ShotController will read them at shot time once wired up.</p>
 */
public class GauntletInventory {

    public static final int MAX_BAG_SIZE = 14;

    private final List<GauntletClub> bag;
    private final List<GauntletClub> stash;

    /**
     * Global needle-speed reduction: [0.0, 0.5].
     * Hard cap 0.5 — Skill cards are removed from pool once reached.
     * Never modified in v1.
     */
    public float skillBonus    = 0f;

    /**
     * Global power multiplier on top of per-club powerMult: [0.0, 0.5].
     * Hard cap 0.5 — Strength cards are removed from pool once reached.
     * Never modified in v1.
     */
    public float strengthBonus = 0f;

    public GauntletInventory(List<GauntletClub> startingBag) {
        this.bag   = new ArrayList<>(startingBag);
        this.stash = new ArrayList<>();
    }

    // ── Bag ─────────────────────────────────────────────────────────────────

    public List<GauntletClub> getBag()   { return Collections.unmodifiableList(bag); }
    public List<GauntletClub> getStash() { return Collections.unmodifiableList(stash); }
    public boolean isBagFull()           { return bag.size() >= MAX_BAG_SIZE; }
    public int bagSize()                 { return bag.size(); }

    /**
     * Moves a club from the stash into the bag.
     * @return false if the club is already in the bag or the bag is full.
     */
    public boolean equip(GauntletClub club) {
        if (bag.contains(club) || isBagFull()) return false;
        stash.remove(club);
        bag.add(club);
        return true;
    }

    /** Moves a club from the bag to the stash. @return false if club is not in the bag. */
    public boolean unequip(GauntletClub club) {
        if (!bag.contains(club)) return false;
        bag.remove(club);
        stash.add(club);
        return true;
    }

    /**
     * Reward clubs always go straight to the stash.
     * The player manages what goes into their bag on the bag screen between holes.
     */
    public void addToStash(GauntletClub club) {
        stash.add(club);
    }
}
