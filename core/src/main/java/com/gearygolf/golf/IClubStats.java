package com.gearygolf.golf;

/**
 * Read-only view of club statistics consumed by shot physics.
 *
 * <p>Implemented by {@link Club} (normal play) and
 * {@link com.gearygolf.golf.rogue.GauntletClub} (gauntlet per-instance cards).
 * {@link com.gearygolf.golf.ball.ShotController} and
 * {@link com.gearygolf.golf.hud.minigame.MinigameController} work exclusively
 * against this interface so they never need to know whether a gauntlet run is active.</p>
 */
public interface IClubStats {

    /** Underlying enum — used for identity checks (putter detection, sound category, etc.). */
    Club getBase();

    /** Human-readable display name (e.g. "7-Iron", "Cracked Driver"). */
    String getDisplayName();

    /** Club loft in degrees. May include additive offsets from augments. */
    float getLoft();

    /** Power multiplier applied to ball velocity at impact. */
    float getPowerMult();

    /**
     * Base difficulty for the minigame timing bar.
     * Thresholds: ≥1.6 → PERFECTION tier, ≥1.3 → SUPER, ≥1.0 → GREAT, else GOOD.
     */
    float getBaseDifficulty();

    /** Tee loft bonus (old swing path) or loft-delta scale (new swing). 0 for most irons. */
    float getTeeBonus();

    /**
     * Spin multiplier relative to a standard iron (1.0).
     * Woods/hybrids &lt;1.0; wedges &gt;1.0.
     */
    float getSpinMult();

    /**
     * Natural arc-bottom attack angle in degrees.
     * Positive = ascending blow (driver, putter); negative = descending (irons).
     */
    float getNaturalAttackAngleDeg();
}
