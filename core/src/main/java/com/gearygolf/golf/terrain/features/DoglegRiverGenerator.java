package com.gearygolf.golf.terrain.features;

import com.badlogic.gdx.math.MathUtils;
import com.gearygolf.golf.terrain.Terrain;
import com.gearygolf.golf.terrain.level.ArchetypeSpec;
import com.gearygolf.golf.terrain.level.LevelData;
import com.gearygolf.golf.terrain.objects.Tree;

import java.util.List;
import java.util.Random;

/**
 * Generates the DOGLEG_RIVER layout with smooth cliff-edge transitions.
 */
public class DoglegRiverGenerator {

    // ── Seeded layout parameters ───────────────────────────────────────────────

    private final int   numLegs;
    private final float safeXFrac;
    private final float fwBaseHalfWidth;
    private final float[] legEndZFrac;   // normalised Z where each leg ends
    private final float[] gapZFrac;      // normalised Z gap between consecutive legs

    // ── Island (single sliver, tee→green bearing) ────────────────────────────

    private final float islandFrac;       // 0.52–0.53 along tee→green line
    private final float islandPerpJitter; // ±10 units perpendicular to that line
    private final float islandBowlDepth;  // how much lower the centre is than the rim
    private final float islandHalfLong;   // half-length along tee→green axis
    private final float islandHalfShort;  // half-width perpendicular

    // ── Cliff / water ─────────────────────────────────────────────────────────

    private final float landBuffer;      // cells of clearance beyond fairway half-width
    private final float cliffWidth;      // horizontal transition width (gentle slope, not a wall)
    private final float waterFloorDepth; // depth below waterLevel at the water floor

    // Superposed sines for irregular shoreline (matches BeachBluffsGenerator approach)
    private final float shoreAmp1, shoreFreq1, shorePhase1;
    private final float shoreAmp2, shoreFreq2, shorePhase2;

    // ── Fairway width/wiggle offsets (same model as generateSegmentedFairway) ─

    private final float wOff1, wOff2;

    // ── Undulation waves (4-component multi-wave noise, links amplitude) ──────

    private final float[] undAngle = new float[4];
    private final float[] undFreq  = new float[4];
    private final float[] undOff   = new float[4];
    private final float   undScale;

    // ── Set by generate(), consumed by placeCornerTrees() ─────────────────────

    private float junctionInnerX;
    private float horizLegStartZ;  // Z where the final (horizontal) leg begins

    private final LevelData    data;
    private final ArchetypeSpec spec;

    // ── Constructor ───────────────────────────────────────────────────────────

    public DoglegRiverGenerator(LevelData data, ArchetypeSpec spec) {
        this.data = data;
        this.spec = spec;

        Random rng = new Random(data.getSeed() ^ 0xD0E67FA3L);

        numLegs         = rng.nextBoolean() ? 2 : 3;
        safeXFrac       = MathUtils.clamp(spec.teeXFraction - 0.02f + rng.nextFloat() * 0.04f, 0.62f, 0.88f);
        fwBaseHalfWidth = 21f + rng.nextFloat() * 9f;   // 21–30

        legEndZFrac = new float[numLegs];
        gapZFrac    = new float[numLegs - 1];
        {
            float finalGap      = 0.022f + rng.nextFloat() * 0.013f;
            float lastLegStartZ = 0.78f  + rng.nextFloat() * 0.05f;  // 0.78–0.83

            if (numLegs == 2) {
                legEndZFrac[0] = lastLegStartZ - finalGap;
                legEndZFrac[1] = 0.85f;
                gapZFrac[0]    = finalGap;
            } else {
                float midGap       = 0.022f + rng.nextFloat() * 0.010f;
                float vertSpan     = lastLegStartZ - 0.05f - midGap - finalGap;
                float half         = vertSpan * 0.5f;
                legEndZFrac[0]     = 0.05f + half;
                gapZFrac[0]        = midGap;
                legEndZFrac[1]     = legEndZFrac[0] + midGap + half;
                gapZFrac[1]        = finalGap;
                legEndZFrac[2]     = 0.85f;
            }
        }

        // ── Island ─────────────────────────────────────────────────────────────
        islandFrac       = 0.52f + rng.nextFloat() * 0.01f;    // 52–53 % from tee
        islandPerpJitter = (rng.nextFloat() - 0.5f) * 20f;     // ±10 units off centre-line
        islandBowlDepth  = 2f + rng.nextFloat() * 2f;           // 2–4 unit centre dip below rim
        islandHalfLong   = 28f + rng.nextFloat() * 8f;          // → 56–72 total length
        islandHalfShort  = 13f + rng.nextFloat() * 4f;          // → 26–34 total width

        // ── Cliff / water ──────────────────────────────────────────────────────
        landBuffer      = 7f  + rng.nextFloat() * 5f;
        cliffWidth      = 18f + rng.nextFloat() * 10f;
        waterFloorDepth = 9f  + rng.nextFloat() * 5f;

        shoreAmp1   = 20f + rng.nextFloat() * 16f;
        shoreFreq1  = 0.006f + rng.nextFloat() * 0.005f;
        shorePhase1 = rng.nextFloat() * MathUtils.PI2;
        shoreAmp2   = 8f  + rng.nextFloat() * 10f;
        shoreFreq2  = 0.018f + rng.nextFloat() * 0.010f;
        shorePhase2 = rng.nextFloat() * MathUtils.PI2;

        wOff1 = rng.nextFloat() * 500f;
        wOff2 = rng.nextFloat() * 500f;

        undScale = 3.5f + rng.nextFloat() * 2.0f;   // 3.5–5.5 units, links-comparable amplitude
        for (int i = 0; i < 4; i++) {
            undAngle[i] = rng.nextFloat() * MathUtils.PI2;
            undFreq[i]  = 0.025f + rng.nextFloat() * 0.020f;  // 0.025–0.045
            undOff[i]   = rng.nextFloat() * 100f;
        }

        junctionInnerX = horizLegStartZ = 0f;
    }

    // ── Main generation ────────────────────────────────────────────────────────

    public void generate(Terrain.TerrainType[][] map, float[][] heights, int greenX, int greenZ) {
        int SIZE_X = map.length, SIZE_Z = map[0].length;
        float water = data.getWaterLevel();

        int teeZ  = (int) (SIZE_Z * 0.05f);
        int safeX = MathUtils.clamp((int) (SIZE_X * safeXFrac),
                (int) fwBaseHalfWidth + 4, SIZE_X - (int) fwBaseHalfWidth - 4);

        // 1 ── Clear any standard fairway tiles
        for (int x = 0; x < SIZE_X; x++)
            for (int z = 0; z < SIZE_Z; z++)
                if (map[x][z] == Terrain.TerrainType.FAIRWAY)
                    map[x][z] = Terrain.TerrainType.ROUGH;

        // 2 ── Compute per-leg endpoints
        int[] legSX = new int[numLegs], legEX = new int[numLegs];
        int[] legSZ = new int[numLegs], legEZ = new int[numLegs];

        legSZ[0] = teeZ;
        for (int i = 0; i < numLegs; i++) {
            legEZ[i] = (int) (SIZE_Z * legEndZFrac[i]);
            if (i < numLegs - 1)
                legSZ[i + 1] = legEZ[i] + (int) (SIZE_Z * gapZFrac[i]);
        }
        legEZ[numLegs - 1] = greenZ;

        for (int i = 0; i < numLegs; i++) {
            legSX[i] = safeX;
            legEX[i] = (i == numLegs - 1) ? greenX : safeX;
        }

        // 3 ── Paint fairway corridors
        for (int i = 0; i < numLegs; i++) {
            float wiggleScale = (i == numLegs - 1) ? 0.45f : 1.0f;
            paintLeg(map, legSX[i], legSZ[i], legEX[i], legEZ[i], SIZE_X, SIZE_Z, wiggleScale);
        }

        // 4 ── Record junction data for placeCornerTrees()
        horizLegStartZ = legSZ[numLegs - 1];
        junctionInnerX = safeX - fwBaseHalfWidth;

        // 5 ── Raise terrain
        for (int x = 0; x < SIZE_X; x++)
            for (int z = 0; z < SIZE_Z; z++)
                heights[x][z] += 9f;

        // 5.5 ── Gentle undulations + progressive tilt (tee→cliff) across land
        applyUndulationsAndTilt(heights, SIZE_X, SIZE_Z, safeX, teeZ, (int) horizLegStartZ);

        // 6 ── Apply smooth slopes to the water floor boundaries
        applyWaterFloor(map, heights, SIZE_X, SIZE_Z, water, safeX, legSZ[numLegs - 1]);

        // 7 ── Apply smooth slopes to the north cliff
        applyNorthCliff(map, heights, SIZE_X, SIZE_Z, water);

        // 8 ── Place the sliver island along tee→green bearing
        int teeX = (int)(SIZE_X * spec.teeXFraction);
        buildIsland(map, heights, SIZE_X, SIZE_Z, water, safeX, teeX, teeZ, greenX, greenZ);

        // 9 ── Force TEE tiles to a consistent flat height
        // Sample the height at the tee centre (noise-suppressed by applyUndulationsAndTilt).
        int teeXc = MathUtils.clamp(safeX, 0, SIZE_X - 1);
        int teeZc = MathUtils.clamp(teeZ,  0, SIZE_Z - 1);
        float teeHeight = heights[teeXc][teeZc];
        for (int x = 0; x < SIZE_X; x++)
            for (int z = 0; z < SIZE_Z; z++)
                if (map[x][z] == Terrain.TerrainType.TEE)
                    heights[x][z] = teeHeight;
    }

    // ── Fairway corridor painting ─────────────────────────────────────────────

    private void paintLeg(Terrain.TerrainType[][] map,
                          int ax, int az, int bx, int bz,
                          int SIZE_X, int SIZE_Z, float wiggleScale) {
        float dX = bx - ax, dZ = bz - az;
        float legLen = (float) Math.sqrt(dX * dX + dZ * dZ);
        if (legLen < 1f) return;

        float uX = dX / legLen, uZ = dZ / legLen;
        float pX = -uZ, pZ = uX;

        float margin = fwBaseHalfWidth + 28f;
        int xLo = MathUtils.clamp((int)(Math.min(ax, bx) - margin),     0, SIZE_X);
        int xHi = MathUtils.clamp((int)(Math.max(ax, bx) + margin) + 1, 0, SIZE_X);
        int zLo = MathUtils.clamp((int)(Math.min(az, bz) - margin),     0, SIZE_Z);
        int zHi = MathUtils.clamp((int)(Math.max(az, bz) + margin) + 1, 0, SIZE_Z);

        final float BREAK_T = 0.2f - (spec.cohesion * 1.5f) + (spec.fairwayWiggle * 0.2f);
        final float MIN_HW  = spec.minFairwayWidth / 2f;

        for (int x = xLo; x < xHi; x++) {
            for (int z = zLo; z < zHi; z++) {
                float along = (x - ax) * uX + (z - az) * uZ;
                float t     = MathUtils.clamp(along / legLen, 0f, 1f);
                float tPos  = t * legLen;

                float wN = MathUtils.sin(tPos * 0.05f + wOff2 * 0.5f)
                        + MathUtils.sin(tPos * 0.09f + wOff1 * 0.3f) * 0.5f;
                float fw = fwBaseHalfWidth
                        * (float) Math.sqrt(1f - Math.pow(
                        1f - MathUtils.clamp((wN - BREAK_T) * 0.4f, 0f, 1f), 2));
                fw = Math.max(fw, MIN_HW);

                float wig = (MathUtils.sin(tPos * 0.022f + wOff1 * 0.3f)
                        + MathUtils.sin(tPos * 0.037f + wOff2 * 0.7f) * 0.5f)
                        * 12f * wiggleScale;

                float cX = ax + t * dX + pX * wig;
                float cZ = az + t * dZ + pZ * wig;

                float distSq = (x - cX) * (x - cX) + (z - cZ) * (z - cZ);
                if (distSq > fw * fw) continue;

                Terrain.TerrainType tt = map[x][z];
                if (tt != Terrain.TerrainType.GREEN && tt != Terrain.TerrainType.FRINGE
                        && tt != Terrain.TerrainType.TEE)
                    map[x][z] = Terrain.TerrainType.FAIRWAY;
            }
        }
    }

    // ── Undulations + tilt ────────────────────────────────────────────────────

    /**
     * Adds gentle rolling undulations (links amplitude) and a progressive height tilt
     * across the whole map.  The tilt rises smoothly from 0 at the tee to +10 units
     * by {@code cliffStartZ}, then stays flat.  The cliff passes that follow will
     * override heights in the water zone, so undulations there don't matter.
     * <p>
     * Noise is radially suppressed within {@code TEE_BLEND_R} cells of the tee centre
     * (teeX, teeZ) so the tee box sits on flat ground.
     */
    private void applyUndulationsAndTilt(float[][] heights, int SIZE_X, int SIZE_Z,
                                         int teeX, int teeZ, int cliffStartZ) {
        final float[] amps   = {1.0f, 0.55f, 0.30f, 0.15f};
        float totalA = 0;
        for (float a : amps) totalA += a;

        float span = Math.max(1, cliffStartZ - teeZ);

        // Radial tee dampening: fully flat within TEE_FLAT_R, full amplitude at TEE_BLEND_R.
        final float TEE_FLAT_R  = 20f;
        final float TEE_BLEND_R = 45f;

        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                // 4-wave multi-directional noise (same pattern as generateMultiWaveNoise)
                float noise = 0;
                for (int i = 0; i < 4; i++) {
                    float coord = (x * MathUtils.cos(undAngle[i]) + z * MathUtils.sin(undAngle[i])) * undFreq[i];
                    noise += MathUtils.sin(coord + undOff[i]) * amps[i];
                }
                noise = (noise / totalA) * undScale;

                // Radial dampening — suppress undulation near the tee centre
                float dx = x - teeX, dz = z - teeZ;
                float dist = (float) Math.sqrt(dx * dx + dz * dz);
                float teeDamp = MathUtils.clamp((dist - TEE_FLAT_R) / (TEE_BLEND_R - TEE_FLAT_R), 0f, 1f);
                teeDamp = teeDamp * teeDamp * (3f - 2f * teeDamp);  // smoothstep
                noise *= teeDamp;

                // Smoothstep tilt: 0 at teeZ, +10 at cliffStartZ, flat beyond
                float t = MathUtils.clamp((z - teeZ) / span, 0f, 1f);
                float tilt = t * t * (3f - 2f * t) * 10f;

                heights[x][z] += noise + tilt;
            }
        }
    }

    // ── Water floor ───────────────────────────────────────────────────────────

    /**
     * Sinks everything past the L-shaped cliff boundary to {@code water - 5}
     * over a smooth 7-tile gradient transition.
     */
// ── Water floor ───────────────────────────────────────────────────────────

    private void applyWaterFloor(Terrain.TerrainType[][] map, float[][] heights,
                                 int SIZE_X, int SIZE_Z, float water,
                                 int safeX, int horizLegStartZ) {
        float floor      = water - waterFloorDepth;
        float baseOffset = fwBaseHalfWidth + landBuffer + 40f;
        float noiseScale = 0.35f;

        float slopeW     = cliffWidth;

        for (int z = 0; z < SIZE_Z; z++) {
            float noiseV     = noiseScale * (shoreAmp1 * MathUtils.sin(z * shoreFreq1 + shorePhase1)
                    + shoreAmp2 * MathUtils.sin(z * shoreFreq2 + shorePhase2));
            float vertCliffX = safeX - baseOffset + noiseV;

            for (int x = 0; x < SIZE_X; x++) {
                Terrain.TerrainType tt = map[x][z];
                if (tt == Terrain.TerrainType.GREEN || tt == Terrain.TerrainType.FRINGE
                        || tt == Terrain.TerrainType.TEE || tt == Terrain.TerrainType.FAIRWAY) continue;

                float noiseH      = noiseScale * (shoreAmp1 * MathUtils.sin(x * shoreFreq1 + shorePhase1 + 1.57f)
                        + shoreAmp2 * MathUtils.sin(x * shoreFreq2 + shorePhase2 + 0.78f));
                float horizCliffZ = horizLegStartZ - baseOffset + noiseH;

                float dX = vertCliffX - x;
                float dZ = horizCliffZ - z;

                float dist;
                if      (dX > 0 && dZ > 0) dist = 0f;
                else if (dX > 0)           dist = -dZ;
                else if (dZ > 0)           dist = -dX;
                else                       dist = (float) Math.sqrt(dX * dX + dZ * dZ);

                // Linear distance ratio [0.0 to 1.0]
                float t = MathUtils.clamp(1f - (dist / slopeW), 0f, 1f);
                if (t <= 0f) continue;

                // Smootherstep (Ken Perlin's C2 continuous curve): 6t^5 - 15t^4 + 10t^3
                float smoothFactor = t * t * t * (t * (t * 6f - 15f) + 10f);

                heights[x][z] = MathUtils.lerp(heights[x][z], floor, smoothFactor);
                if (heights[x][z] <= water) map[x][z] = Terrain.TerrainType.DEEP_ROUGH;
            }
        }
    }

    // ── North cliff ──────────────────────────────────────────────────────────────

    private void applyNorthCliff(Terrain.TerrainType[][] map, float[][] heights,
                                 int SIZE_X, int SIZE_Z, float water) {
        float floor      = water - waterFloorDepth * 0.5f;
        float noiseScale = 0.35f;
        float slopeW     = cliffWidth * 0.5f;

        for (int x = 0; x < SIZE_X; x++) {
            float noise  = noiseScale * (shoreAmp1 * MathUtils.sin(x * shoreFreq1 + shorePhase1 + 2.3f)
                    + shoreAmp2 * MathUtils.sin(x * shoreFreq2 + shorePhase2 + 1.1f));
            float cliffZ = SIZE_Z * 0.93f + noise;

            for (int z = (int)(cliffZ - slopeW); z < SIZE_Z; z++) {
                if (z < 0) continue;
                Terrain.TerrainType tt = map[x][z];
                if (tt == Terrain.TerrainType.GREEN || tt == Terrain.TerrainType.FRINGE
                        || tt == Terrain.TerrainType.TEE || tt == Terrain.TerrainType.FAIRWAY) continue;

                float dist = cliffZ - z;
                float t    = MathUtils.clamp(1f - (dist / slopeW), 0f, 1f);
                if (t <= 0f) continue;

                // Smootherstep
                float smoothFactor = t * t * t * (t * (t * 6f - 15f) + 10f);

                heights[x][z] = MathUtils.lerp(heights[x][z], floor, smoothFactor);
                if (heights[x][z] <= water) map[x][z] = Terrain.TerrainType.DEEP_ROUGH;
            }
        }
    }

    // ── North cliff ──────────────────────────────────────────────────────────────

    /**
     * Sinks terrain beyond the high-Z cliff using a smooth S-curve interpolation.
     */

    // ── Island ────────────────────────────────────────────────────────────────

    /**
     * Places a single rotated-ellipse sliver island whose long axis points along
     * the tee→green bearing.  Centre sits at {@code islandFrac} of that line plus
     * a seeded perpendicular jitter.
     *
     * Height is matched to the land height on the fairway side at the same Z (sampled
     * from {@code safeX}, which is untouched by the water-floor pass).  A parabolic
     * bowl dips the centre {@code islandBowlDepth} units below the rim.  Core tiles
     * become FAIRWAY; the outer fringe smoothly ramps back to the water floor.
     */
    private void buildIsland(Terrain.TerrainType[][] map, float[][] heights,
                             int SIZE_X, int SIZE_Z, float water,
                             int safeX, int teeX, int teeZ, int greenX, int greenZ) {
        // Unit vectors along and perpendicular to the tee→green line
        float dX  = greenX - teeX, dZ = greenZ - teeZ;
        float len = (float) Math.sqrt(dX * dX + dZ * dZ);
        float ux  = dX / len,  uz = dZ / len;   // along
        float px  = -uz,       pz = ux;          // perpendicular (left of travel)

        // Island centre: fraction along the line + lateral jitter
        float cx = teeX + islandFrac * dX + islandPerpJitter * px;
        float cz = teeZ + islandFrac * dZ + islandPerpJitter * pz;

        // Rim height: match land height at this Z on the fairway side (untouched by water-floor pass)
        int czSample = MathUtils.clamp((int) cz, 0, SIZE_Z - 1);
        int sxSample = MathUtils.clamp(safeX,    0, SIZE_X - 1);
        float rimH = Math.max(heights[sxSample][czSample], water + 1.5f);

        float edgeFrac = 5f / islandHalfShort;   // fringe width in normalised ellipse units

        float margin = islandHalfLong + 12f;
        int xLo = Math.max(0,      (int)(cx - margin));
        int xHi = Math.min(SIZE_X, (int)(cx + margin) + 1);
        int zLo = Math.max(0,      (int)(cz - margin));
        int zHi = Math.min(SIZE_Z, (int)(cz + margin) + 1);

        for (int x = xLo; x < xHi; x++) {
            for (int z = zLo; z < zHi; z++) {
                Terrain.TerrainType tt = map[x][z];
                if (tt == Terrain.TerrainType.GREEN || tt == Terrain.TerrainType.FRINGE
                        || tt == Terrain.TerrainType.TEE) continue;

                // Project onto the rotated axes
                float rx = x - cx, rz2 = z - cz;
                float along = rx * ux + rz2 * uz;
                float perp  = rx * px + rz2 * pz;

                float normD = (float) Math.sqrt(
                        (along / islandHalfLong)  * (along / islandHalfLong) +
                        (perp  / islandHalfShort) * (perp  / islandHalfShort));

                if (normD <= 1f) {
                    // Parabolic bowl: rim at rimH, centre dips by islandBowlDepth
                    float bowl = islandBowlDepth * (1f - normD * normD);
                    heights[x][z] = rimH - bowl;
                    map[x][z]     = Terrain.TerrainType.FAIRWAY;
                } else if (normD <= 1f + edgeFrac) {
                    float t      = (normD - 1f) / edgeFrac;
                    float smooth = t * t * (3f - 2f * t);
                    heights[x][z] = MathUtils.lerp(rimH, heights[x][z], smooth);
                }
            }
        }
    }

    // ── Corner tree rows ──────────────────────────────────────────────────────

    public void placeCornerTrees(Terrain.TerrainType[][] map, float[][] heights, List<Tree> trees) {
        int SIZE_X = map.length, SIZE_Z = map[0].length;
        float water = data.getWaterLevel();
        float tallH = data.getTreeHeight() * 1.5f;
        float fR    = data.getFoliageRadius() * 1.05f;
        float tR    = data.getTrunkRadius();
        Tree.TreeScheme scheme = data.getTreeScheme();
        Random rng  = new Random(data.getSeed() ^ 0xC0EE3311L);
        float  rot  = rng.nextFloat() * 360f;

        int xInner = MathUtils.clamp((int) junctionInnerX,                    0, SIZE_X - 1);
        int xOuter = MathUtils.clamp((int)(SIZE_X * 0.3f),                   0, SIZE_X - 1);
        int z1     = MathUtils.clamp((int)(SIZE_Z * 0.25f),                   0, SIZE_Z - 1);
        int z2     = MathUtils.clamp((int)(horizLegStartZ - fwBaseHalfWidth), 0, SIZE_Z - 1);

        for (int z = z1; z <= z2; z += 6 + rng.nextInt(4)) {
            for (int x = xOuter; x <= xInner; x += 6 + rng.nextInt(4)) {
                if (rng.nextFloat() < 0.35f) continue;

                int tx = MathUtils.clamp((int)(x + (rng.nextFloat() - 0.5f) * 16f), 0, SIZE_X - 1);
                int tz = MathUtils.clamp((int)(z + (rng.nextFloat() - 0.5f) * 16f), 0, SIZE_Z - 1);

                Terrain.TerrainType tt = map[tx][tz];
                if (tt == Terrain.TerrainType.FAIRWAY || tt == Terrain.TerrainType.GREEN
                        || tt == Terrain.TerrainType.FRINGE || tt == Terrain.TerrainType.TEE
                        || tt == Terrain.TerrainType.DEEP_ROUGH) continue;

                float wY = heights[tx][tz];
                if (wY < water + 0.2f) continue;

                trees.add(new Tree(
                        tx - (SIZE_X / 2f), wY, tz - (SIZE_Z / 2f),
                        tallH * (0.85f + rng.nextFloat() * 0.3f),
                        tR, fR, scheme, rng, rot));
            }
        }
    }
}