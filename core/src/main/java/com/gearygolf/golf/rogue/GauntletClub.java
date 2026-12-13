package com.gearygolf.golf.rogue;

import com.gearygolf.golf.Club;
import com.gearygolf.golf.IClubStats;
import java.util.ArrayList;
import java.util.List;

/**
 * A per-instance club card used during a Rogue Gauntlet run.
 *
 * <p>Wraps a {@link Club} base and stores mutable per-run stat modifiers.
 * Implements {@link IClubStats} so it can be passed directly to
 * {@code ShotController} and {@code MinigameController} without those
 * systems knowing a gauntlet run is active.</p>
 *
 * <h3>Augment slots (v2+)</h3>
 * <p>{@code maxSlots} and {@code augmentSlots} are present in v1 but always empty.
 * Future versions will add typed Augment objects into the slots list.
 * The slot count is set at card creation time and may differ per club card.</p>
 */
public class GauntletClub implements IClubStats {

    public final Club   base;
    public final String displayName;
    public final String artKey;     // asset key for pixel card art; "placeholder" in v1
    public final int    maxSlots;   // augment capacity; 2 for starting clubs

    // Per-run mutable stats — copied from base, then scaled / augmented
    public float powerMult;
    public float spinMult;
    public float baseDifficulty;
    public float loftOffset;            // additive degrees on top of base.loft; starts at 0
    public float naturalAttackAngleDeg;
    public float teeBonus;

    // Augment slots — empty in v1; typed properly when augments ship.
    // maxSlots is always respected as the capacity ceiling.
    private final List<Object> augmentSlots;

    private GauntletClub(Club base, String displayName, String artKey,
                         int maxSlots, float powerScale) {
        this.base               = base;
        this.displayName        = displayName;
        this.artKey             = artKey;
        this.maxSlots           = maxSlots;
        this.powerMult          = base.powerMult * powerScale;
        this.spinMult           = base.spinMult;
        this.baseDifficulty     = base.baseDifficulty;
        this.loftOffset         = 0f;
        this.naturalAttackAngleDeg = base.naturalAttackAngleDeg;
        this.teeBonus           = base.teeBonus;
        this.augmentSlots       = new ArrayList<>(maxSlots);
    }

    /**
     * Creates a starting-bag club at the given power scale (e.g. 0.65 = 65% of base power).
     * Slot count is 2 — the default for starting clubs.
     */
    public static GauntletClub fromBase(Club base, float powerScale) {
        return new GauntletClub(base, base.name, "placeholder", 2, powerScale);
    }

    /**
     * Creates a reward club at full base stats (not yet augmented).
     * Slot count defaults to 2; future design may vary this per rarity.
     */
    public static GauntletClub rewardClub(Club base) {
        return new GauntletClub(base, base.name, "placeholder", 2, 1.0f);
    }

    // ── IClubStats ──────────────────────────────────────────────────────────

    @Override public Club   getBase()                  { return base; }
    @Override public String getDisplayName()           { return displayName; }
    @Override public float  getLoft()                  { return base.loft + loftOffset; }
    @Override public float  getPowerMult()             { return powerMult; }
    @Override public float  getBaseDifficulty()        { return baseDifficulty; }
    @Override public float  getTeeBonus()              { return teeBonus; }
    @Override public float  getSpinMult()              { return spinMult; }
    @Override public float  getNaturalAttackAngleDeg() { return naturalAttackAngleDeg; }

    // ── Augment helpers (v2 wiring points) ──────────────────────────────────

    /** Number of augments currently equipped (always 0 in v1). */
    public int equippedAugmentCount() { return augmentSlots.size(); }

    /** True if at least one augment slot is free. */
    public boolean hasOpenSlot() { return augmentSlots.size() < maxSlots; }
}
