package com.gearygolf.golf.terrain.features;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector3;
import com.gearygolf.golf.terrain.Terrain;
import com.gearygolf.golf.terrain.TerrainUtils;
import com.gearygolf.golf.terrain.level.LevelData;

import java.util.Random;

/**
 * Archetype generator for OASIS_DUNES — v2 rewrite.
 *
 * Heights are set entirely by this generator (not inherited from the base algo),
 * giving full control over the terrain profile and eliminating random dune hills.
 *
 * Layout (Z-axis, tee at low Z, green at high Z):
 *   Tee zone     — flat at teeH
 *   Pre-oasis    — gentle dip down from teeH toward the pond
 *   Oasis bowl   — Gaussian depression carved below waterLevel
 *   Ramp to green — smooth rise from teeH back up to greenH
 *   Backdrop     — slight continued rise behind the green
 *
 * Everything that is not GREEN/TEE/water becomes SAND; the oasis shoreline is
 * typed ROUGH via BFS from water tiles.  Trees (variable-height acacia/palm)
 * are placed by TreePlacer.placeOasisTrees().
 */
public class OasisDunesGenerator {

    // ── Terrain profile tuning ─────────────────────────────────────────────────
    /**
     * Fraction of the oasis→green span over which the ramp reaches greenH.
     * 0.50 = ramp finishes halfway to the green; terrain is flat at greenH after that.
     * Lower = steeper rise right after the valley.
     */
    private static final float RAMP_FRAC       = 0.50f;
    /** How much the terrain rises behind the green (adds a backdrop). */
    private static final float BACK_RISE        = 4.0f;
    /**
     * How many height units the terrain drops from teeH as it approaches the oasis.
     * This creates a visible downward slope from the tee pad to the pond edge,
     * and sets the starting height for the post-oasis ramp back up to greenH.
     */
    private static final float PRE_OASIS_DIP   = 4.0f;

    // ── Oasis bowl tuning ──────────────────────────────────────────────────────
    /** Bowl radius as fraction of map width. */
    private static final float BOWL_RADIUS_FRAC = 0.35f;
    /** How far below waterLevel the bowl floor sits. */
    private static final float BOWL_EXTRA_DEPTH = 2.5f;

    // ── Shore band tuning ──────────────────────────────────────────────────────
    /** Tile-distance from water edge → ROUGH shore. */
    private static final float SHORE_BAND       = 16.0f;

    // ── Sand ripple tuning ─────────────────────────────────────────────────────
    private static final float RIPPLE_FREQ      = 0.45f;
    private static final float RIPPLE_AMP       = 0.25f;
    private static final float SLOPE_MIN        = 0.15f;

    // ── Background noise tuning ────────────────────────────────────────────────
    /** Low spatial frequency → gently rolling sand surface, no sharp dunes. */
    private static final float NOISE_FREQ       = 0.025f;
    /** Max amplitude — well below teeH→greenH span so nothing can occlude the green. */
    private static final float NOISE_AMP        = 1.2f;

    // ── Oasis placement tuning ─────────────────────────────────────────────────
    /** Centre of oasis Z range as a fraction of SIZE_Z (before seed jitter). */
    private static final float OASIS_Z_FRAC     = 0.37f;
    /** ±half-range of Z jitter on the above fraction. */
    private static final float OASIS_Z_JITTER   = 0.03f;
    /** ±half-range of X jitter as a fraction of SIZE_X. */
    private static final float OASIS_X_JITTER   = 0.10f;

    // ── Public outputs (read by ClassicGenerator after generation) ─────────────
    public int   oasisX, oasisZ;
    public float oasisRadius;

    private final LevelData    data;
    private final Random       rng;
    private final SimplexNoise noiseGen;
    private final float        nOff1x, nOff1z;
    private final float        rippleAngle, ripplePhase;
    private final float        p1, p2, p3, p4; // shore wobble phases

    public OasisDunesGenerator(LevelData data) {
        this.data = data;
        this.rng  = new Random(data.getSeed() ^ 0x0A515000L);

        noiseGen = new SimplexNoise(data.getSeed() ^ 0xFA77D05EL);
        Random noiseRng = new Random(data.getSeed() ^ 0xB19E5300L);
        nOff1x = noiseRng.nextFloat() * 500f;
        nOff1z = noiseRng.nextFloat() * 500f;

        Vector3 wind = data.getWind();
        float len = (float) Math.sqrt(wind.x * wind.x + wind.z * wind.z);
        rippleAngle = len > 0.001f
            ? MathUtils.atan2(wind.z / len, wind.x / len) + MathUtils.HALF_PI
            : MathUtils.PI * 0.25f;

        Random phaseRng = new Random(data.getSeed() ^ 0xD00E5000L);
        ripplePhase = phaseRng.nextFloat() * MathUtils.PI2;
        p1          = phaseRng.nextFloat() * MathUtils.PI2;
        p2          = phaseRng.nextFloat() * MathUtils.PI2;
        p3          = phaseRng.nextFloat() * MathUtils.PI2;
        p4          = phaseRng.nextFloat() * MathUtils.PI2;
    }

    public void generateOasisDunes(Terrain.TerrainType[][] map, float[][] heights,
                                   int greenCenterX, int greenCenterZ,
                                   int teeCenterX, int teeCenterZ) {
        int   SIZE_X = map.length;
        int   SIZE_Z = map[0].length;
        float teeH   = data.getTeeHeight();
        float greenH = data.getGreenHeight();

        float waterLevel = data.getWaterLevel(); // always 0 — teeH/greenH are heights above water

        Gdx.app.log("OasisDunes", String.format(
            "teeH=%.1f  greenH=%.1f  waterLevel=%.1f  dipLevel=%.1f  bowlFloor=%.1f",
            teeH, greenH, waterLevel, teeH - PRE_OASIS_DIP, waterLevel - BOWL_EXTRA_DEPTH));

        // ── 1. Establish oasis position ───────────────────────────────────────
        oasisX = SIZE_X / 2 + (int)((rng.nextFloat() - 0.5f) * SIZE_X * OASIS_X_JITTER * 2f);
        oasisZ = (int)(SIZE_Z * (OASIS_Z_FRAC + (rng.nextFloat() - 0.5f) * OASIS_Z_JITTER * 2f));
        oasisRadius = SIZE_X * BOWL_RADIUS_FRAC * (0.9f + rng.nextFloat() * 0.2f);

        // ── 2. Override all heights with deterministic terrain profile ─────────
        //   * GREEN tiles are skipped — the green surface was flattened by ClassicGenerator.
        //   * Everything else is rebuilt from scratch so no base-algo hills survive.
        //
        // Profile (Z-axis):
        //   z ≤ teeCenterZ            → exactly teeH          (flat tee pad)
        //   teeCenterZ < z ≤ oasisZ   → smoothstep drop to teeH−DIP  (approach drop)
        //   oasisZ < z ≤ rampEnd      → smoothstep rise to greenH    (C1 at oasisZ — both sides = teeH−DIP)
        //   rampEnd < z ≤ greenCenterZ→ flat at greenH               (green plateau)
        //   z > greenCenterZ          → rise to greenH+BACK_RISE     (backdrop)
        float dipLevel = teeH - PRE_OASIS_DIP;
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                float baseH;
                if (z <= teeCenterZ) {
                    baseH = teeH;  // perfectly flat tee pad
                } else if (z <= oasisZ) {
                    // Smooth drop from teeH at the tee pad edge down to dipLevel at oasisZ.
                    float t = (z - teeCenterZ) / (float) Math.max(oasisZ - teeCenterZ, 1);
                    baseH = MathUtils.lerp(teeH, dipLevel, TerrainUtils.smoothstep(t));
                } else {
                    float rampEnd = oasisZ + (greenCenterZ - oasisZ) * RAMP_FRAC;
                    if (z <= rampEnd) {
                        // Rise from dipLevel (at oasisZ) to greenH (at rampEnd).
                        // C1-smooth join at oasisZ: both sides arrive at dipLevel with
                        // zero slope (smoothstep endpoints), so no visible seam.
                        float t = (z - oasisZ) / Math.max(rampEnd - oasisZ, 1f);
                        baseH = MathUtils.lerp(dipLevel, greenH, TerrainUtils.smoothstep(t));
                    } else if (z <= greenCenterZ) {
                        baseH = greenH;  // plateau — green sits in flat terrain
                    } else {
                        // Slight backdrop rise behind the green
                        float t = MathUtils.clamp(
                            (z - greenCenterZ) / (float) Math.max(SIZE_Z - greenCenterZ, 1), 0f, 1f);
                        baseH = MathUtils.lerp(greenH, greenH + BACK_RISE, t);
                    }
                }

                // Noise ramps in from zero at the tee centre so the pad stays flat.
                // By oasisZ the ramp is 1.0, giving full NOISE_AMP texture on the
                // slopes and far terrain while never touching the tee pad.
                float noiseRamp = TerrainUtils.smoothstep(
                    MathUtils.clamp((z - teeCenterZ) / (SIZE_Z * 0.15f), 0f, 1f));
                float noise = noiseGen.noise(x * NOISE_FREQ + nOff1x, z * NOISE_FREQ + nOff1z)
                              * NOISE_AMP * noiseRamp;
                heights[x][z] = baseH + noise;
            }
        }

        // ── 3. Carve oasis bowl with super-Gaussian blend ────────────────────
        // Super-Gaussian exp(-(r/R)^4) vs plain Gaussian exp(-(r/R)^2):
        //   r=0.5R: 94% depth (vs 78%)  → flatter centre
        //   r=R:    37% depth (same)
        //   r=1.5R: 0.6% depth (vs 11%) → steeper walls, clean edge
        float bowlFloor = waterLevel - BOWL_EXTRA_DEPTH;
        float bowlR2    = oasisRadius * oasisRadius;
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                float dx = x - oasisX, dz = z - oasisZ;
                float rNormSq = (dx * dx + dz * dz) / bowlR2; // (r/R)²
                float t = (float) Math.exp(-rNormSq * rNormSq); // exp(-(r/R)^4)
                float carved = MathUtils.lerp(heights[x][z], bowlFloor, t);
                if (carved < heights[x][z]) heights[x][z] = carved;
            }
        }

        // ── 4. Suppress stray water pockets outside the oasis zone ───────────
        // The gentle noise could theoretically push a tile below waterLevel; raise it.
        float suppressRSq = (oasisRadius * 2.5f) * (oasisRadius * 2.5f);
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                if (heights[x][z] < waterLevel) {
                    float ddx = x - oasisX, ddz = z - oasisZ;
                    if (ddx * ddx + ddz * ddz > suppressRSq) {
                        heights[x][z] = waterLevel + 0.5f;
                    }
                }
            }
        }

        // ── 5. Convert ROUGH + FAIRWAY → SAND ────────────────────────────────
        // No fairway strip on this map; all non-green, non-water ground is sand.
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                Terrain.TerrainType tt = map[x][z];
                if (tt == Terrain.TerrainType.ROUGH || tt == Terrain.TerrainType.FAIRWAY) {
                    map[x][z] = Terrain.TerrainType.SAND;
                }
            }
        }

        // ── 6. Shore BFS: SAND near water → ROUGH ────────────────────────────
        // O(N) multi-source BFS from water tiles; exact Euclidean distance check
        // with organic wobble gives an irregular shoreline.
        final int BFS_CUTOFF = (int) Math.ceil((SHORE_BAND + 1.0f) * 1.415f) + 1;

        int mapSize = SIZE_X * SIZE_Z;
        int[] srcX    = new int[mapSize];
        int[] srcZ    = new int[mapSize];
        int[] bfsDist = new int[mapSize];
        java.util.Arrays.fill(srcX, -1);

        int[] bfsQueue = new int[mapSize];
        int qHead = 0, qTail = 0;

        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                if (heights[x][z] < waterLevel) {
                    int idx = x * SIZE_Z + z;
                    srcX[idx]    = x;
                    srcZ[idx]    = z;
                    bfsDist[idx] = 0;
                    bfsQueue[qTail++] = idx;
                }
            }
        }

        while (qHead != qTail) {
            int idx = bfsQueue[qHead++];
            int d   = bfsDist[idx];
            if (d >= BFS_CUTOFF) continue;
            int x  = idx / SIZE_Z, z = idx % SIZE_Z;
            int sx = srcX[idx], sz = srcZ[idx];
            int nd = d + 1;

            if (x > 0) {
                int n = idx - SIZE_Z;
                if (srcX[n] < 0) { srcX[n] = sx; srcZ[n] = sz; bfsDist[n] = nd; bfsQueue[qTail++] = n; }
            }
            if (x < SIZE_X - 1) {
                int n = idx + SIZE_Z;
                if (srcX[n] < 0) { srcX[n] = sx; srcZ[n] = sz; bfsDist[n] = nd; bfsQueue[qTail++] = n; }
            }
            if (z > 0) {
                int n = idx - 1;
                if (srcX[n] < 0) { srcX[n] = sx; srcZ[n] = sz; bfsDist[n] = nd; bfsQueue[qTail++] = n; }
            }
            if (z < SIZE_Z - 1) {
                int n = idx + 1;
                if (srcX[n] < 0) { srcX[n] = sx; srcZ[n] = sz; bfsDist[n] = nd; bfsQueue[qTail++] = n; }
            }
        }

        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                if (map[x][z] != Terrain.TerrainType.SAND) continue;
                int idx = x * SIZE_Z + z;
                if (srcX[idx] < 0) continue;

                float ddx = x - srcX[idx], ddz = z - srcZ[idx];
                float exactDist = (float) Math.sqrt(ddx * ddx + ddz * ddz);

                float wobble = (MathUtils.sin(x * 0.30f + p1) * 0.6f
                              + MathUtils.cos(z * 0.37f + p2) * 0.5f
                              + MathUtils.sin(x * 0.71f + p3) * 0.3f
                              + MathUtils.cos(z * 0.63f + p4) * 0.3f) * 0.5f;

                if (exactDist <= SHORE_BAND + wobble) {
                    map[x][z] = Terrain.TerrainType.ROUGH;
                }
            }
        }

        // ── 7. Ripple micro-relief on SAND slopes ─────────────────────────────
        float cosA = MathUtils.cos(rippleAngle);
        float sinA = MathUtils.sin(rippleAngle);
        for (int x = 1; x < SIZE_X - 1; x++) {
            for (int z = 1; z < SIZE_Z - 1; z++) {
                if (map[x][z] != Terrain.TerrainType.SAND) continue;

                float dx    = heights[x + 1][z] - heights[x - 1][z];
                float dz    = heights[x][z + 1] - heights[x][z - 1];
                float slope = (float) Math.sqrt(dx * dx + dz * dz);
                if (slope < SLOPE_MIN) continue;

                float proj   = x * cosA + z * sinA;
                float ripple = MathUtils.sin(proj * RIPPLE_FREQ + ripplePhase) * RIPPLE_AMP;
                float blend  = MathUtils.clamp((slope - SLOPE_MIN) / 1.0f, 0f, 1f);
                heights[x][z] += ripple * blend;
            }
        }

        // ── 8. Re-apply z-based tee-flatten pass ─────────────────────────────
        // ClassicGenerator flattened the tee area before we ran, but we overwrote
        // those heights above.  Reapply so the tee pad is clean.
        // We use teeH (not teeH+0.2) as the safety value: our baseline is already
        // exactly teeH for z≤oasisZ, so lerp(teeH, teeH, t) = teeH — genuinely flat.
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                float zNorm = z / (float)(SIZE_Z - 1);
                float teeT  = MathUtils.clamp(zNorm / 0.22f, 0f, 1f);
                heights[x][z] = MathUtils.lerp(teeH, heights[x][z], TerrainUtils.smoothstep(teeT));
            }
        }

    }
}
