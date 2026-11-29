package com.gearygolf.golf.ball;

import com.gearygolf.golf.Club;
import com.gearygolf.golf.GameConfig;

/**
 * Computes per-difficulty swing parameters used by {@link ShotController} and the swing overlay HUD.
 *
 * <p>ShotController-side params (contact sweet spot, path scale, etc.) are stored as public
 * final fields so callers can read them back — e.g. to sync the follow-through threshold to
 * both ShotController and HUD with one call.</p>
 *
 * <p>HUD-only helpers (tempo windows, club rect size) are provided as separate static methods
 * since they are not stored on ShotController.</p>
 */
public final class SwingDifficultyCalculator {

    // ── ShotController params (stored per-shot via ShotController.setDifficultyParams) ──────────

    /** abs(contactOffset) below which non-putter clubs incur zero quality penalty. */
    public final float contactSweetSpot;
    /** Multiplier on path angle and gear-effect direction — 1.0 = Tour Pro, <1 = forgiving. */
    public final float pathScale;
    /** abs(contactOffset) at which a shank triggers — higher = harder to shank. */
    public final float shankThreshold;
    /** First bracket of the non-linear path curve (degrees); above this rate doubles. */
    public final float pathBreakpoint1;
    /** Follow-through deviation threshold (degrees) before the penalty bracket kicks in. */
    public final float ftAngleThreshold;
    /**
     * abs(contactOffset) fraction at which putter heel/toe contact penalty begins.
     * 0 when the current club is not a putter.
     */
    public final float putterContactThreshold;

    // ── Defaults (NOVICE / non-putter) — used as the field initialiser in ShotController ────────

    public static final SwingDifficultyCalculator DEFAULTS = build(GameConfig.Difficulty.NOVICE, false);

    // ── Constructor + factory ─────────────────────────────────────────────────────────────────────

    private SwingDifficultyCalculator(float contactSweetSpot, float pathScale,
                                       float shankThreshold, float pathBreakpoint1,
                                       float ftAngleThreshold, float putterContactThreshold) {
        this.contactSweetSpot       = contactSweetSpot;
        this.pathScale              = pathScale;
        this.shankThreshold         = shankThreshold;
        this.pathBreakpoint1        = pathBreakpoint1;
        this.ftAngleThreshold       = ftAngleThreshold;
        this.putterContactThreshold = putterContactThreshold;
    }

    /**
     * Builds the full set of ShotController difficulty params for a given difficulty and club type.
     *
     * @param diff     Current game difficulty.
     * @param isPutter True when the current club is a putter — widens contact threshold and
     *                 disables shank logic.
     */
    public static SwingDifficultyCalculator build(GameConfig.Difficulty diff, boolean isPutter) {
        return new SwingDifficultyCalculator(
                contactSweetSpot(diff),
                pathScale(diff),
                shankThreshold(diff),
                pathBreakpoint1(diff),
                followThroughAngleThreshold(diff),
                isPutter ? putterContactThreshold(diff) : 0f);
    }

    // ── ShotController param calculations ────────────────────────────────────────────────────────

    /**
     * Non-putter contact sweet spot: abs(contactOffset) below this = zero quality penalty.
     * Widens the central "clean contact" zone for easier difficulties.
     */
    public static float contactSweetSpot(GameConfig.Difficulty diff) {
        return switch (diff) {
            case NOVICE       -> 0.60f;
            case INTERMEDIATE -> 0.35f;
            case ADVANCED     -> 0.12f;
            case SCRATCH      -> 0.60f;
            case PRO          -> 0.48f;
            case TOUR_PRO     -> 0.35f;
        };
    }

    /**
     * Multiplier on path angle and gear-effect direction (1.0 = full, 0.35 = novice ≈ ÷3).
     * Applies to both the swing-line path and the heel/toe gear-effect curve.
     */
    public static float pathScale(GameConfig.Difficulty diff) {
        return switch (diff) {
            case NOVICE       -> 0.35f;
            case INTERMEDIATE -> 0.55f;
            case ADVANCED     -> 0.72f;
            case SCRATCH      -> 0.35f;
            case PRO          -> 0.45f;
            case TOUR_PRO     -> 0.55f;
        };
    }

    /**
     * abs(contactOffset) at which a shank triggers. Higher = harder to shank.
     * NOVICE: 0.95 (nearly impossible); TOUR_PRO: 0.85.
     */
    public static float shankThreshold(GameConfig.Difficulty diff) {
        return switch (diff) {
            case NOVICE       -> 0.95f;
            case INTERMEDIATE -> 0.92f;
            case ADVANCED     -> 0.89f;
            case SCRATCH      -> 0.95f;
            case PRO          -> 0.93f;
            case TOUR_PRO     -> 0.92f;
        };
    }

    /**
     * First bracket boundary for the non-linear path curve (raw path degrees).
     * Path below this is 1× sensitivity; above it is 2× per extra degree.
     * NOVICE=4° (needs big path errors to curve much), TOUR_PRO=2° (amplifies sooner).
     */
    public static float pathBreakpoint1(GameConfig.Difficulty diff) {
        return switch (diff) {
            case NOVICE       -> 4.0f;
            case INTERMEDIATE -> 3.5f;
            case ADVANCED     -> 3.0f;
            case SCRATCH      -> 4.0f;
            case PRO          -> 3.75f;
            case TOUR_PRO     -> 3.5f;
        };
    }

    /**
     * Angle threshold (degrees) beyond which a follow-through is classified HIGH or LOW.
     * Easier difficulties forgive a wider deviation from the projected path line.
     * NOVICE=6°, TOUR_PRO=4°.
     */
    public static float followThroughAngleThreshold(GameConfig.Difficulty diff) {
        return switch (diff) {
            case NOVICE       -> 6.0f;
            case INTERMEDIATE -> 5.5f;
            case ADVANCED     -> 5.0f;
            case SCRATCH      -> 6.0f;
            case PRO          -> 5.75f;
            case TOUR_PRO     -> 5.5f;
        };
    }

    /**
     * Contact offset threshold beyond which putter heel/toe causes a penalty.
     * Value is the abs(contactOffset) fraction [0,1] where the penalty begins.
     */
    public static float putterContactThreshold(GameConfig.Difficulty diff) {
        return switch (diff) {
            case NOVICE       -> 0.80f;
            case INTERMEDIATE -> 0.65f;
            case ADVANCED     -> 0.55f;
            case SCRATCH      -> 0.80f;
            case PRO          -> 0.72f;
            case TOUR_PRO     -> 0.65f;
        };
    }

    // ── HUD-only helpers (not stored on ShotController) ──────────────────────────────────────────

    /**
     * Inner edge of the graded tempo window (below this → perfect timing quality).
     * Scaled by {@link #clubTempoModifier} for driver and wedge forgiveness.
     */
    public static float perfectFraction(GameConfig.Difficulty diff, Club club) {
        float base = switch (diff) {
            case NOVICE       -> 0.30f;
            case INTERMEDIATE -> 0.22f;
            case ADVANCED     -> 0.16f;
            case SCRATCH      -> 0.30f;
            case PRO          -> 0.26f;
            case TOUR_PRO     -> 0.22f;
        };
        return base * clubTempoModifier(club);
    }

    /** Outer edge of the graded tempo window (beyond this → quality = 0). */
    public static float maxFraction(GameConfig.Difficulty diff, Club club) {
        float base = switch (diff) {
            case NOVICE       -> 1.20f;
            case INTERMEDIATE -> 0.90f;
            case ADVANCED     -> 0.70f;
            case SCRATCH      -> 1.20f;
            case PRO          -> 1.05f;
            case TOUR_PRO     -> 0.90f;
        };
        return base * clubTempoModifier(club);
    }

    /**
     * Club head rect size [w, h] for the swing overlay.
     * Larger = visually bigger face AND mechanically more forgiving (offset normalised by h).
     */
    public static float[] clubSize(GameConfig.Difficulty diff) {
        // Heights increased ~1.3–1.4× vs previous values so that slight mishits normalise
        // to a smaller contactOffset and receive proportionally smaller penalties.
        // Scale gradient: SCRATCH/NOVICE (largest) → TOUR_PRO (smallest but still bigger than before).
        return switch (diff) {
            case NOVICE       -> new float[]{ 25f, 75f };
            case INTERMEDIATE -> new float[]{ 21f, 60f };
            case ADVANCED     -> new float[]{ 16f, 46f };
            case SCRATCH      -> new float[]{ 25f, 75f };
            case PRO          -> new float[]{ 22f, 66f };
            case TOUR_PRO     -> new float[]{ 20f, 57f };
        };
    }

    /** Extra tempo forgiveness per club category. */
    private static float clubTempoModifier(Club club) {
        if (club == Club.DRIVER || club == Club.PUTTER) return 1.40f;
        if (club.name().contains("WEDGE"))              return 0.85f;
        return 1.0f; // irons / woods / hybrids
    }
}
