package com.gearygolf.golf;

public enum Club {
    // Name, Loft, Power, BaseDiff, TeeBonus, SpinMult, NaturalAttackAngle
    //
    // Lofts: real-world modern cavity-back lofts.
    // Power: old spindicator values × tier multiplier, baked in for the swing gesture system.
    //   In the old system MinigameEngine applied powerMod on top of these (PERFECTION×1.50,
    //   SUPER×1.25, GREAT×1.10). In the new system powerMod=1.0 for PERFECT tempo, so the
    //   same max distances are reached by multiplying once here.
    //   Tier boundaries: baseDiff>=1.6 → ×1.50, >=1.3 → ×1.25, >=1.0 → ×1.10, <1.0 → ×1.00
    // SpinMult: woods/hybrids generate less spin per unit energy (shallow face geometry).
    //   Irons all stay at 1.0 — higher loft naturally raises sForce, no manual boost needed.
    // NaturalAttackAngle: arc-bottom position for this club (degrees). Positive = ascending
    //   blow (driver, putter), negative = descending (irons). Sets the default spindicator Y
    //   position (old swing) and default ball placement (new swing). Based on TrackMan tour
    //   averages for normal swings (not stingers). Player can adjust ±9° via drag/dial.
    DRIVER  ("Driver",         10.5f, 46.7f,  1.9f,  0.6f, 0.55f,  1.5f),  // ~360
    WOOD_3  ("3 Wood",         15.0f, 39.5f,  1.7f,  0.4f, 0.63f, -1.0f),  // ~335
    IRON_2  ("2 Iron",         14.5f, 34.4f,  1.9f,  0.1f, 1.00f, -2.5f),  // ~300 (anchor)
    WOOD_5  ("5 Wood",         18.0f, 34.8f,  1.65f, 0.3f, 0.65f, -0.5f),  // ~310
    IRON_3  ("3 Iron",         20.0f, 28.5f,  1.75f, 0.1f, 1.00f, -3.0f),  // ~273
    HYBRID_3("3 Hybrid",       22.0f, 30.1f,  1.60f, 0.3f, 0.60f,  0.0f),  // ~280 (higher launch, neutral attack = hybrid sweep; reduced spin = more run-out, harder to control landing)
    IRON_4  ("4 Iron",         24.0f, 25.4f,  1.6f,  0.0f, 1.00f, -3.5f),  // ~251
    IRON_5  ("5 Iron",         27.0f, 23.1f,  1.4f,  0.0f, 1.00f, -4.0f),  // ~229
    IRON_6  ("6 Iron",         31.0f, 20.9f,  1.3f,  0.0f, 1.00f, -4.0f),  // ~208
    IRON_7  ("7 Iron",         35.0f, 19.1f,  1.2f,  0.0f, 1.00f, -4.3f),  // ~188
    IRON_8  ("8 Iron",         39.0f, 17.7f,  1.1f,  0.0f, 1.00f, -4.5f),  // ~169
    IRON_9  ("9 Iron",         43.0f, 16.4f,  1.0f,  0.0f, 1.00f, -4.5f),  // ~151
    PWEDGE  ("Pitching Wedge", 46.0f, 15.4f,  0.9f,  0.0f, 1.28f, -5.0f),  // ~135
    GWEDGE  ("Gap Wedge",      50.0f, 14.7f,  0.85f, 0.0f, 1.33f, -5.0f),  // ~120
    SWEDGE  ("Sand Wedge",     54.0f, 14.2f,  0.8f,  0.0f, 1.39f, -4.0f),  // ~106
    LWEDGE  ("Lob Wedge",      58.0f, 14.2f,  0.9f,  0.0f, 1.44f, -5.0f),  // ~93
    PUTTER  ("Putter",          0.0f,  4.5f,  0.4f,  0.0f, 1.00f,  0.0f);

    public final String name;
    public final float loft;
    public final float powerMult;
    public final float baseDifficulty;
    public final float teeBonus;
    /** Spin multiplier relative to a standard iron (1.0). Woods/hybrids &lt;1.0 (shallow face geometry).
     *  Wedges &gt;1.0 — groove quality offsets the low speedCompression penalty from slower swing speed. */
    public final float spinMult;
    /** Natural arc-bottom attack angle for this club (degrees). Positive = ascending blow,
     *  negative = descending. Used to pre-offset the swing camera and seed the attack-angle
     *  calculation in ShotController. */
    public final float naturalAttackAngleDeg;

    Club(String name, float loft, float powerMult, float baseDiff, float teeBonus, float spinMult,
         float naturalAttackAngleDeg) {
        this.name = name;
        this.loft = loft;
        this.powerMult = powerMult;
        this.baseDifficulty = baseDiff;
        this.teeBonus = teeBonus;
        this.spinMult = spinMult;
        this.naturalAttackAngleDeg = naturalAttackAngleDeg;
    }
}
