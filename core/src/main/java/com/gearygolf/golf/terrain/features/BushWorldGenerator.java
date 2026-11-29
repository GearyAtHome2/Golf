package com.gearygolf.golf.terrain.features;

import com.gearygolf.golf.terrain.Terrain;
import com.gearygolf.golf.terrain.level.LevelData;
import com.gearygolf.golf.terrain.objects.Tree;

import java.util.List;
import java.util.Random;

/**
 * BushWorld layout.  All distances are in map cells (1 cell = 1 yard).
 * Green is placed at SIZE_Z × 0.925 (see ClassicGenerator) — sits deep in the
 * forest with no fairway apron.  A uniform height drop makes the fringe the
 * natural transition slope into the green pocket.
 *
 * Par 4  (map ~500–555 y)
 *   F1:     260–310 y from tee
 *   Rough:  all remaining gap to green  (~160–220 y)
 *   Green:  forest pocket — reachable iron shot
 *
 * Par 5  (map ~685–720 y)
 *   F1:     260–335 y from tee
 *   Rough1:  110–140 y clear gap
 *   F2 (layup): 120–140 y — wide, easy landing zone
 *   Rough2:  ≥80 y clear gap before green
 *   Green:  forest pocket, ~290 y from F1 tip — rewards a perfect drive
 *
 * Fairway ends are rounded with smooth elliptical caps via roundFairwayTip /
 * roundFairwayStart: halfWidth = hw * sqrt(1 - t²) where t goes 0→1 from the
 * seam to the tip, producing a single smooth oval ending.
 */
public class BushWorldGenerator {

    private final LevelData data;
    private final Random rng;

    // Stored during generate() so placeHotspotTrees() can use them.
    private int storedF1End  = -1;
    private int storedF2End  = -1;   // -1 on par 4
    private int storedGreenCX = -1;
    private int storedGreenCZ = -1;

    public BushWorldGenerator(LevelData data) {
        this.data = data;
        this.rng  = new Random(data.getSeed() ^ 0xB05B00B5L);
    }

    public void generate(Terrain.TerrainType[][] map, float[][] heights) {
        int SIZE_X = map.length;
        int SIZE_Z = map[0].length;

        // ── Find tee and green ────────────────────────────────────────────────
        int teeZ = -1;
        long gSumX = 0, gSumZ = 0, gCount = 0;
        for (int z = 0; z < SIZE_Z; z++) {
            for (int x = 0; x < SIZE_X; x++) {
                if (teeZ < 0 && map[x][z] == Terrain.TerrainType.TEE) teeZ = z;
                if (map[x][z] == Terrain.TerrainType.GREEN) { gSumX += x; gSumZ += z; gCount++; }
            }
        }
        if (teeZ < 0 || gCount == 0) return;
        int greenCX = (int)(gSumX / gCount);
        int greenCZ = (int)(gSumZ / gCount);

        storedGreenCX = greenCX;
        storedGreenCZ = greenCZ;

        // ── F1: 260–310 y from tee (par 4) / 260–335 y (par 5) ──────────────
        int safeGap = (data.getPar() == 5) ? 250 : 160;
        int f1Len   = (data.getPar() == 5) ? (260 + rng.nextInt(76)) : (260 + rng.nextInt(51));
        int f1End   = Math.min(teeZ + f1Len, greenCZ - safeGap);
        storedF1End = f1End;

        // ── Par-specific rough zones ──────────────────────────────────────────
        if (data.getPar() == 5) {
            // Rough1 gap: 110–140 y (increased to ensure visible gap after taper eats ~40 y)
            int rough1Len = 110 + rng.nextInt(31);
            int rough1End = Math.min(f1End + rough1Len, greenCZ - 200);

            int f2Len = 120 + rng.nextInt(21);                         // 120–140 y
            int f2End = Math.min(rough1End + f2Len, greenCZ - 80);     // ≥80 y rough2 gap
            storedF2End = f2End;

            // F1: elliptical cap at its end
            roundFairwayTip(map, SIZE_X, SIZE_Z, f1End);
            // Clear rough1 gap entirely
            flatClear(map, SIZE_X, SIZE_Z, f1End + 1, rough1End);

            if (f2End > rough1End) {
                // F2: elliptical cap at its start and end
                roundFairwayStart(map, SIZE_X, SIZE_Z, rough1End);
                roundFairwayTip(map, SIZE_X, SIZE_Z, f2End);
                // Clear rough2 gap + everything past it (no blob near green)
                flatClear(map, SIZE_X, SIZE_Z, f2End + 1, SIZE_Z - 1);
            } else {
                // F2 couldn't fit — clear everything past rough1End
                flatClear(map, SIZE_X, SIZE_Z, rough1End, SIZE_Z - 1);
            }
        } else {
            // Par 4: elliptical cap at F1 end, then clear all the way to green
            storedF2End = -1;
            roundFairwayTip(map, SIZE_X, SIZE_Z, f1End);
            flatClear(map, SIZE_X, SIZE_Z, f1End + 1, SIZE_Z - 1);
        }

        // ── Green pocket: uniform depth drop on GREEN + FRINGE ────────────────
        applyGreenDepression(map, heights, SIZE_X, SIZE_Z, greenCX, greenCZ);
    }

    // ── Fairway end caps ──────────────────────────────────────────────────────

    /**
     * Tapers the end of a fairway section to zero by following the existing fairway
     * centre and reducing the width parabolically: w = hw[z] * (1 - t²), t=0 at seam, t=1 at tip.
     *
     * Crucially, the centre cx[z] and base half-width hw[z] are sampled from the EXISTING
     * fairway at each row BEFORE clearing, so the taper follows the corridor's natural path.
     */
    private void roundFairwayTip(Terrain.TerrainType[][] map, int SIZE_X, int SIZE_Z, int zTip) {
        float[] seedInfo = fairwayInfo(map, zTip, SIZE_X, -1);
        int     tLen     = Math.max(15, Math.min(40, (int)(seedInfo[1] * 1.5f)));
        int     zSeam    = zTip - tLen;

        // 1. Sample the existing fairway at every row in the taper zone BEFORE clearing.
        float[] cxArr = new float[tLen];
        float[] hwArr = new float[tLen];
        for (int i = 0; i < tLen; i++) {
            int z = zSeam + i;
            if (z >= SIZE_Z) break;
            int minX = -1, maxX = -1;
            for (int x = 0; x < SIZE_X; x++) {
                if (map[x][z] == Terrain.TerrainType.FAIRWAY) {
                    if (minX < 0) minX = x;
                    maxX = x;
                }
            }
            cxArr[i] = (minX >= 0) ? (minX + maxX) / 2f : seedInfo[0];
            hwArr[i] = (minX >= 0) ? (maxX - minX) / 2f : seedInfo[1];
        }

        // 2. Clear the taper zone.
        for (int z = zSeam; z <= zTip && z < SIZE_Z; z++)
            for (int x = 0; x < SIZE_X; x++)
                if (map[x][z] == Terrain.TerrainType.FAIRWAY)
                    map[x][z] = Terrain.TerrainType.ROUGH;

        // 3. Repaint following the sampled centre, reducing width by (1 - t²).
        //    t=0 at seam → full width; t=1 at tip → zero.
        //    Width sequence ≈ 100%, 99%, 96%, 91%, 84%, 75%, 64%, 51%, 36%, 19%, 0%.
        for (int i = 0; i < tLen; i++) {
            int z = zSeam + i;
            if (z >= SIZE_Z) break;
            float t = (float) i / tLen;
            float w = hwArr[i] * (1f - t * t * t);
            if (w < 0.5f) continue;
            for (int x = Math.max(0, (int)(cxArr[i] - w)); x <= Math.min(SIZE_X - 1, (int)(cxArr[i] + w)); x++)
                map[x][z] = Terrain.TerrainType.FAIRWAY;
        }
    }

    /**
     * Symmetric counterpart to roundFairwayTip: parabolic start cap for F2.
     * t = 0 at the seam (far end, full width), t = 1 at zStart (tip, zero width).
     */
    private void roundFairwayStart(Terrain.TerrainType[][] map, int SIZE_X, int SIZE_Z, int zStart) {
        float[] seedInfo = fairwayInfo(map, zStart, SIZE_X, +1);
        int     tLen     = Math.max(15, Math.min(40, (int)(seedInfo[1] * 1.5f)));
        int     zSeam    = zStart + tLen;

        // 1. Sample before clearing (index 0 = zStart = tip, index tLen-1 = just before seam).
        float[] cxArr = new float[tLen];
        float[] hwArr = new float[tLen];
        for (int i = 0; i < tLen; i++) {
            int z = zStart + i;
            if (z >= SIZE_Z) break;
            int minX = -1, maxX = -1;
            for (int x = 0; x < SIZE_X; x++) {
                if (map[x][z] == Terrain.TerrainType.FAIRWAY) {
                    if (minX < 0) minX = x;
                    maxX = x;
                }
            }
            cxArr[i] = (minX >= 0) ? (minX + maxX) / 2f : seedInfo[0];
            hwArr[i] = (minX >= 0) ? (maxX - minX) / 2f : seedInfo[1];
        }

        // 2. Clear up to but NOT including zSeam — the seam row already has the correct
        //    full-width fairway from ClassicGenerator and must be left intact.
        for (int z = zStart; z < zSeam && z < SIZE_Z; z++)
            for (int x = 0; x < SIZE_X; x++)
                if (map[x][z] == Terrain.TerrainType.FAIRWAY)
                    map[x][z] = Terrain.TerrainType.ROUGH;

        // 3. Repaint: t = distance from seam / tLen, so t=0 at seam and t=1 at tip.
        for (int i = 0; i < tLen; i++) {
            int z = zStart + i;
            if (z >= SIZE_Z) break;
            float t = 1f - (float) i / tLen;   // i=0 → t=1 (tip), i=tLen-1 → t≈0 (seam)
            float w = hwArr[i] * (1f - t * t * t);
            if (w < 0.5f) continue;
            for (int x = Math.max(0, (int)(cxArr[i] - w)); x <= Math.min(SIZE_X - 1, (int)(cxArr[i] + w)); x++)
                map[x][z] = Terrain.TerrainType.FAIRWAY;
        }
    }

    /** Converts all FAIRWAY tiles in [zFrom, zTo] to ROUGH. */
    private void flatClear(Terrain.TerrainType[][] map, int SIZE_X, int SIZE_Z, int zFrom, int zTo) {
        for (int z = zFrom; z <= zTo && z < SIZE_Z; z++) {
            for (int x = 0; x < SIZE_X; x++) {
                if (map[x][z] == Terrain.TerrainType.FAIRWAY)
                    map[x][z] = Terrain.TerrainType.ROUGH;
            }
        }
    }

    // ── Green pocket depression ───────────────────────────────────────────────

    /**
     * Uniformly lowers all GREEN and FRINGE tiles by a fixed depth (1–2 units).
     * The fringe naturally becomes the transition slope since it sits between the
     * depressed green and the unchanged surrounding rough — no additional code needed.
     */
    private void applyGreenDepression(Terrain.TerrainType[][] map, float[][] heights,
                                      int SIZE_X, int SIZE_Z, int greenCX, int greenCZ) {
        float depth  = 1.0f + rng.nextFloat();          // 1.0–2.0 units
        float searchR = data.getGreenRadius() + 8f;

        int xMin = Math.max(0,        greenCX - (int) searchR - 2);
        int xMax = Math.min(SIZE_X-1, greenCX + (int) searchR + 2);
        int zMin = Math.max(0,        greenCZ - (int) searchR - 2);
        int zMax = Math.min(SIZE_Z-1, greenCZ + (int) searchR + 2);

        for (int z = zMin; z <= zMax; z++) {
            for (int x = xMin; x <= xMax; x++) {
                Terrain.TerrainType t = map[x][z];
                if (t == Terrain.TerrainType.GREEN || t == Terrain.TerrainType.FRINGE) {
                    heights[x][z] -= depth;
                }
            }
        }
    }

    // ── Tree hotspot booster ──────────────────────────────────────────────────

    /**
     * Adds a density spike of trees at three strategic Z positions — just beyond F1,
     * just beyond F2 (par 5 only), and around the green — using a Gaussian falloff
     * so density is highest at the hotspot and tapers off over ~40 yards either side.
     * Called by ClassicGenerator after the main tree-placement pass.
     */
    public void placeHotspotTrees(Terrain.TerrainType[][] map, float[][] heights,
                                  List<Tree> trees, int teeX) {
        if (storedGreenCZ < 0) return;
        int SIZE_X = map.length, SIZE_Z = map[0].length;
        float mapRot = rng.nextFloat() * 360f;
        float water  = data.getWaterLevel();

        int greenFrontEdge = storedGreenCZ - (int) data.getGreenRadius();
        int[] hotspots;
        if (data.getPar() == 5 && storedF2End > 0) {
            hotspots = new int[]{ storedF1End + 30, storedF2End + 30, greenFrontEdge };
        } else {
            hotspots = new int[]{ storedF1End + 30, greenFrontEdge };
        }

        int teeZApprox = (int)(SIZE_Z * 0.05f);
        float sigma    = 22f;                   // Gaussian spread: ~40 y effective width
        float peakProb = 0.035f;                // extra placement chance at hotspot centre

        for (int hz : hotspots) {
            int bandMin = Math.max(0,        hz - 55);
            int bandMax = Math.min(SIZE_Z-1, hz + 55);

            for (int tz = bandMin; tz <= bandMax; tz++) {
                float dz   = tz - hz;
                float prob = peakProb * (float) Math.exp(-(dz * dz) / (2f * sigma * sigma));

                for (int tx = 1; tx < SIZE_X - 1; tx++) {
                    Terrain.TerrainType tt = map[tx][tz];
                    if (tt != Terrain.TerrainType.ROUGH && tt != Terrain.TerrainType.DEEP_ROUGH) continue;
                    if (heights[tx][tz] < water + 0.1f) continue;
                    if (tz <= teeZApprox + 40 && Math.abs(tx - teeX) < 30) continue;
                    if (rng.nextFloat() > prob) continue;

                    float scale = 0.5f + rng.nextFloat() * 0.5f;
                    float tH    = data.getTreeHeight() * scale;
                    float fR    = data.getFoliageRadius() * scale;
                    trees.add(new Tree(
                            tx - SIZE_X / 2f, heights[tx][tz], tz - SIZE_Z / 2f,
                            tH, data.getTrunkRadius(), fR,
                            data.getTreeScheme(), rng, mapRot));
                }
            }
        }
    }

    // ── Utility ───────────────────────────────────────────────────────────────

    /**
     * Walks outward from z in direction dir (−1 toward tee, +1 toward green)
     * until it finds a row with FAIRWAY tiles and returns [centreX, halfWidth].
     * Falls back to map centre / spec max width if none is found.
     */
    private float[] fairwayInfo(Terrain.TerrainType[][] map, int z, int SIZE_X, int dir) {
        for (int dz = 0; dz < 20; dz++) {
            int sz = z + dir * dz;
            if (sz < 0 || sz >= map[0].length) break;
            int minX = -1, maxX = -1;
            for (int x = 0; x < SIZE_X; x++) {
                if (map[x][sz] == Terrain.TerrainType.FAIRWAY) {
                    if (minX < 0) minX = x;
                    maxX = x;
                }
            }
            if (minX >= 0) return new float[]{ (minX + maxX) / 2f, (maxX - minX) / 2f };
        }
        return new float[]{ SIZE_X / 2f, data.getMaxFairwayWidth() / 2f };
    }
}
