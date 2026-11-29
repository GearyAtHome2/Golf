package com.gearygolf.golf.terrain.features;

import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector2;
import com.gearygolf.golf.terrain.Terrain;
import com.gearygolf.golf.terrain.TerrainUtils;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Generates two cenote feature types for PLUNGE_CENOTES maps.
 *
 * Per-map, two values are rolled once at the start of generatePlungeCenotes():
 *
 *   frequency  70–100  Scales total feature count.  At 100 → ~80% of the unscaled
 *                      baseline; at 70 → ~56%.  (scale = frequency / 125)
 *
 *   split      30–70   Cenote share of the total budget.  At split=30: 30% cenotes,
 *                      70% cracks.  At split=70: the reverse.
 *
 * 1. Cracks  (generatePlungeCenotes)
 *    Narrow fissures following fairway edges; 0.5–1.5 unit half-width (1–3 cells).
 *    Drop sharply to water depth with a thin quadratic lip.  STONE inside only.
 *
 * 2. Large cenotes  (generateRoughCenotes)
 *    Irregular sinkholes placed at random positions.  The outer rim and the sand
 *    island boundary both use angular wobble — same style, different frequencies —
 *    to avoid a "perfect circle" look.  Radius 15–30 units.
 */
public class CenoteGenerator {

    private final Random rng;

    private static final float TEE_BUFFER   = 30.0f;
    private static final float GREEN_BUFFER = 50.0f;

    // Set by generatePlungeCenotes(), consumed by generateRoughCenotes().
    private int cenoteCount  = 4;
    private int creviceCount = 4;

    public CenoteGenerator(Random rng) {
        this.rng = rng;
    }

    // ── 1. Cracks ─────────────────────────────────────────────────────────────

    /**
     * Called first by ClassicGenerator.  Rolls frequency + split for this map,
     * writes cenoteCount/creviceCount fields, then places creviceCount cracks.
     */
    public void generatePlungeCenotes(Terrain.TerrainType[][] map, float[][] heights,
                                       float waterLevel, float maxRadius) {
        int SIZE_Z = map[0].length;

        // ── Roll per-map parameters ───────────────────────────────────────────
        int   frequency = 70 + rng.nextInt(31);           // 70–100
        int   split     = 30 + rng.nextInt(41);           // 30–70
        float scale     = frequency / 125f;               // 0.56–0.80

        // Unscaled baseline: SIZE_Z/80 cenotes + SIZE_Z/100 cracks
        float baseline  = SIZE_Z / 80f + SIZE_Z / 100f;
        float budget    = baseline * scale;
        cenoteCount  = Math.max(1, Math.round(budget * split       / 100f));
        creviceCount = Math.max(1, Math.round(budget * (100 - split) / 100f));

        // ── Build edge-seed list ──────────────────────────────────────────────
        int SIZE_X = map.length;
        boolean[][]   edgeMask = new boolean[SIZE_X][SIZE_Z];
        List<Vector2> seeds    = new ArrayList<>();

        for (int x = 1; x < SIZE_X - 1; x++) {
            for (int z = 1; z < SIZE_Z - 1; z++) {
                if (map[x][z] == Terrain.TerrainType.FAIRWAY
                        && isBorderingRough(x, z, map)
                        && !TerrainUtils.isNearProtectedZone(x, z, map, TEE_BUFFER, GREEN_BUFFER)) {
                    edgeMask[x][z] = true;
                    seeds.add(new Vector2(x, z));
                }
            }
        }
        if (seeds.isEmpty()) return;

        for (int i = 0; i < creviceCount; i++) {
            List<Vector2> spine = buildSpine(
                    seeds.get(rng.nextInt(seeds.size())), edgeMask, 20 + rng.nextInt(20));
            if (spine.size() >= 5)
                applyCrack(map, heights, spine, waterLevel - 0.5f);
        }
    }

    /**
     * Paints a narrow crack along the spine:
     *   • Core  (dist < crackR)         → straight down to depth, STONE.
     *   • Lip   (crackR .. crackR+lipW) → steep quadratic drop to meet the wall.
     */
    private void applyCrack(Terrain.TerrainType[][] map, float[][] heights,
                             List<Vector2> spine, float depth) {
        float crackR = 0.5f + rng.nextFloat() * 1.0f;  // 0.5–1.5 unit half-width → 1–3 cells wide
        float lipW   = 0.8f;

        int[] b = TerrainUtils.getSpineBounds(spine, map.length, map[0].length, (int) crackR + 2);
        for (int x = b[0]; x <= b[1]; x++) {
            for (int z = b[2]; z <= b[3]; z++) {
                if (TerrainUtils.isUnmodifiable(map[x][z])) continue;
                float dist = TerrainUtils.getDistanceAndProgress((float) x, (float) z, spine)[0];

                if (dist < crackR) {
                    heights[x][z] = depth;
                    map[x][z]     = Terrain.TerrainType.STONE;
                } else if (dist < crackR + lipW) {
                    float t = (dist - crackR) / lipW;
                    heights[x][z] = MathUtils.lerp(depth, heights[x][z], t * t);
                }
            }
        }
    }

    // ── 2. Large cenotes ──────────────────────────────────────────────────────

    /**
     * Called second by ClassicGenerator.  Uses cenoteCount computed above.
     * Places cenotes at random positions across the full map width.
     */
    public void generateRoughCenotes(Terrain.TerrainType[][] map, float[][] heights,
                                     float waterLevel) {
        int   SIZE_X     = map.length;
        int   SIZE_Z     = map[0].length;
        float floorDepth = waterLevel - 0.5f;
        float sandHeight = waterLevel + 0.3f;
        int   edgePad    = 10;
        int   maxTries   = cenoteCount * 6;

        int placed = 0;
        for (int attempt = 0; attempt < maxTries && placed < cenoteCount; attempt++) {
            int cx = edgePad + rng.nextInt(Math.max(1, SIZE_X - edgePad * 2));
            int cz = edgePad + rng.nextInt(Math.max(1, SIZE_Z - edgePad * 2));

            if (TerrainUtils.isNearProtectedZone(cx, cz, map, TEE_BUFFER, GREEN_BUFFER))
                continue;

            float radius = 15f + rng.nextFloat() * 15f;
            applyLargeCenote(map, heights, cx, cz, radius, floorDepth, sandHeight);
            placed++;
        }
    }

    /**
     * Paints a single large cenote centred at (cx, cz).
     *
     * Both the outer rim and the sand island use independent angular wobble so
     * neither boundary is a perfect circle:
     *
     *   Rim wobble  (frequencies 4, 7) — controls where the cliff starts.
     *   Sand wobble (frequencies 3, 5) — controls the sand island boundary.
     *
     *   • Outside effective rim  → untouched.
     *   • Cliff zone (outer 35%) → smoothstep height lerp down to floor, STONE.
     *   • Flat floor (inner 65%) → STONE at floor depth (water renders above).
     *   • Sand island (inner 80% of floor, after sand wobble) → SAND at sandHeight.
     */
    private void applyLargeCenote(Terrain.TerrainType[][] map, float[][] heights,
                                   int cx, int cz, float radius,
                                   float floorDepth, float sandHeight) {
        final float CLIFF_FRAC = 0.35f;
        final float SAND_FRAC  = 0.80f;

        float rimPhase  = rng.nextFloat() * MathUtils.PI2;
        float sandPhase = rng.nextFloat() * MathUtils.PI2;

        float cliffEdge = radius * (1f - CLIFF_FRAC);
        float sandR     = cliffEdge * SAND_FRAC;

        int scan = (int) radius + 3;
        for (int x = Math.max(0, cx - scan); x <= Math.min(map.length - 1, cx + scan); x++) {
            for (int z = Math.max(0, cz - scan); z <= Math.min(map[0].length - 1, cz + scan); z++) {
                if (TerrainUtils.isUnmodifiable(map[x][z])) continue;

                float dx    = x - cx, dz = z - cz;
                float dist  = (float) Math.sqrt(dx * dx + dz * dz);
                float angle = MathUtils.atan2(dz, dx);

                // Wobbly outer rim — same style as the sand island.
                float rimWobble = 1f + 0.04f * MathUtils.sin(angle * 4f + rimPhase)
                                      + 0.02f * MathUtils.sin(angle * 7f + rimPhase * 1.6f);
                float effectiveRadius    = radius    * rimWobble;
                float effectiveCliffEdge = cliffEdge * rimWobble;

                if (dist >= effectiveRadius) continue;

                if (dist >= effectiveCliffEdge) {
                    // ── Cliff slope ──────────────────────────────────────────
                    float t      = (dist - effectiveCliffEdge) / (effectiveRadius - effectiveCliffEdge);
                    float smooth = t * t * (3f - 2f * t);
                    heights[x][z] = MathUtils.lerp(floorDepth, heights[x][z], smooth);
                    if (t < 0.65f && map[x][z] != Terrain.TerrainType.FAIRWAY)
                        map[x][z] = Terrain.TerrainType.STONE;
                } else {
                    // ── Flat cenote floor ─────────────────────────────────────
                    float sandWobble = 1f + 0.15f * MathUtils.sin(angle * 3f + sandPhase)
                                          + 0.08f * MathUtils.sin(angle * 5f + sandPhase * 1.4f);
                    if (dist < sandR * sandWobble) {
                        heights[x][z] = sandHeight;
                        map[x][z]     = Terrain.TerrainType.SAND;
                    } else {
                        heights[x][z] = floorDepth;
                        map[x][z]     = Terrain.TerrainType.STONE;
                    }
                }
            }
        }
    }

    // ── 3. Green-in-cenote ────────────────────────────────────────────────────

    /**
     * Called after all terrain passes, just before flag placement.
     *
     * Zones are measured as distance from the nearest GREEN cell (BFS), so the
     * moat and cliff follow the actual irregular green boundary rather than a
     * perfect circle:
     *
     *   distFromGreen == 0            GREEN bowl  — shift + 0–0.7 lift centre-to-edge.
     *   distFromGreen ∈ [0, FRINGE_W) FRINGE ring — pizza crust: peaks just past the green,
     *                                               smoothsteps down to moat floor.
     *   distFromGreen ∈ [FW, FW+MW)  STONE moat  — waterLevel−0.5 (water renders above).
     *   distFromGreen ∈ [FW+MW, …)   STONE cliff — smoothstep up to terrain height + 0.4 lip.
     *
     * Pass 1 shifts ALL cells within greenRadius (not just GREEN/FRINGE) so non-green
     * cells inside the circle don't spike up after the green is lowered.
     */
    public void applyCenoteGreen(Terrain.TerrainType[][] map, float[][] heights,
                                  int gX, int gZ, float greenRadius, float waterLevel) {
        int SIZE_X = map.length, SIZE_Z = map[0].length;

        final float BOWL_AMP   = 0.7f;
        final float FRINGE_W   = 3.0f;
        final float MOAT_W     = 1.5f + rng.nextFloat() * 1.5f;
        final float CLIFF_W    = 2.5f;
        final float LIP_H      = 0.4f;
        float moatFloor = waterLevel - 0.5f;

        int xMin = Math.max(0, gX - (int)(greenRadius + FRINGE_W + MOAT_W + CLIFF_W + 4));
        int xMax = Math.min(SIZE_X - 1, gX + (int)(greenRadius + FRINGE_W + MOAT_W + CLIFF_W + 4));
        int zMin = Math.max(0, gZ - (int)(greenRadius + FRINGE_W + MOAT_W + CLIFF_W + 4));
        int zMax = Math.min(SIZE_Z - 1, gZ + (int)(greenRadius + FRINGE_W + MOAT_W + CLIFF_W + 4));
        int W = xMax - xMin + 1, H = zMax - zMin + 1;

        // ── BFS from all GREEN cells → distFromGreen map ──────────────────────
        // Gives accurate distance regardless of the green's irregular shape.
        float[][] distFromGreen = new float[W][H];
        for (float[] row : distFromGreen) java.util.Arrays.fill(row, Float.MAX_VALUE);

        ArrayDeque<int[]> queue = new ArrayDeque<>();
        for (int x = xMin; x <= xMax; x++) {
            for (int z = zMin; z <= zMax; z++) {
                if (map[x][z] == Terrain.TerrainType.GREEN) {
                    distFromGreen[x - xMin][z - zMin] = 0f;
                    queue.add(new int[]{x - xMin, z - zMin});
                }
            }
        }
        while (!queue.isEmpty()) {
            int[] cur = queue.poll();
            float cur_d = distFromGreen[cur[0]][cur[1]];
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) continue;
                    int nx = cur[0] + dx, nz = cur[1] + dz;
                    if (nx < 0 || nx >= W || nz < 0 || nz >= H) continue;
                    float step = (dx != 0 && dz != 0) ? 1.414f : 1f;
                    float nd   = cur_d + step;
                    if (nd < distFromGreen[nx][nz]) {
                        distFromGreen[nx][nz] = nd;
                        queue.add(new int[]{nx, nz});
                    }
                }
            }
        }

        // ── Pass 1 + 2: bowl shape with undulations preserved ────────────────────
        // getFinalRaw() bakes a radial gradient into green cell heights (greenH at
        // centre → roughH at edges), dwarfing the ±1 undulations.  We strip that
        // gradient by computing a per-radial-band average, then treating each cell's
        // deviation from its band average as its undulation signal.  That signal is
        // added back onto the target bowl shape.
        //
        // greenBase is set so that even a worst-case undulation dip of −1.0 at the
        // centre stays above waterLevel:  greenBase − 1.0 ≥ waterLevel + 0.2
        //                                 → greenBase = waterLevel + 1.2
        final int   NUM_BINS = 12;
        float[] binSum   = new float[NUM_BINS];
        int[]   binCount = new int[NUM_BINS];
        for (int x = xMin; x <= xMax; x++) {
            for (int z = zMin; z <= zMax; z++) {
                if (map[x][z] != Terrain.TerrainType.GREEN) continue;
                float dx = x - gX, dz = z - gZ;
                float d  = (float) Math.sqrt(dx * dx + dz * dz);
                int bin = Math.min(NUM_BINS - 1, (int)(d / greenRadius * NUM_BINS));
                binSum[bin]   += heights[x][z];
                binCount[bin] ++;
            }
        }
        float[] binAvg = new float[NUM_BINS];
        // Fill gaps (bins with no green cells) using the global mean as fallback.
        float globalMean = 0f; int gc = 0;
        for (int i = 0; i < NUM_BINS; i++) if (binCount[i] > 0) { globalMean += binSum[i]; gc += binCount[i]; }
        globalMean = gc > 0 ? globalMean / gc : 0f;
        for (int i = 0; i < NUM_BINS; i++)
            binAvg[i] = binCount[i] > 0 ? binSum[i] / binCount[i] : globalMean;

        float greenBase = waterLevel + 1.2f;  // bowl centre target; undulations keep ≥ waterLevel+0.2
        for (int x = xMin; x <= xMax; x++) {
            for (int z = zMin; z <= zMax; z++) {
                float dx = x - gX, dz = z - gZ;
                float dSq = dx * dx + dz * dz;
                if (map[x][z] == Terrain.TerrainType.GREEN) {
                    float d          = (float) Math.sqrt(dSq);
                    // Interpolate between adjacent bins to avoid discrete ring artefacts
                    float binF       = d / greenRadius * NUM_BINS;
                    int   binLo      = Math.min(NUM_BINS - 1, (int) binF);
                    int   binHi      = Math.min(NUM_BINS - 1, binLo + 1);
                    float frac       = binF - binLo;
                    float avgInterp  = MathUtils.lerp(binAvg[binLo], binAvg[binHi], frac);
                    float undulation = heights[x][z] - avgInterp;   // deviation from radial mean
                    float bowl       = BOWL_AMP * MathUtils.clamp(d / greenRadius, 0f, 1f);
                    heights[x][z] = Math.max(waterLevel + 0.1f, greenBase + bowl + undulation);
                } else if (dSq <= greenRadius * greenRadius) {
                    // Non-GREEN fill inside circle (GreenHelper's natural FRINGE border etc.)
                    // Apply bowl height so they blend with the green surface — no flat shelf.
                    float d = (float) Math.sqrt(dSq);
                    heights[x][z] = greenBase + BOWL_AMP * MathUtils.clamp(d / greenRadius, 0f, 1f);
                }
            }
        }

        // Fringe profile: outer green rim height at the green boundary, drops smoothly to
        // moat floor.  Simple and clean — the bowl's outer lip slopes into the water.
        float outerGreenH = greenBase + BOWL_AMP;   // −6.1  for waterLevel=−8

        // ── Pass 3: zones outside GREEN, keyed on distFromGreen ──────────────
        float moatZoneEnd  = FRINGE_W + MOAT_W;
        float cliffZoneEnd = moatZoneEnd + CLIFF_W;

        for (int x = xMin; x <= xMax; x++) {
            for (int z = zMin; z <= zMax; z++) {
                // Skip all cells inside the nominal circle — handled by Pass 1+2.
                float dxC = x - gX, dzC = z - gZ;
                if ((dxC * dxC + dzC * dzC) <= greenRadius * greenRadius) continue;

                float dg = distFromGreen[x - xMin][z - zMin];
                if (dg == Float.MAX_VALUE) continue;  // outside scan range

                if (dg < FRINGE_W) {
                    // Fringe: smooth ramp from outer green rim down to moat floor.
                    float t      = dg / FRINGE_W;
                    float smooth = t * t * (3f - 2f * t);
                    heights[x][z] = MathUtils.lerp(outerGreenH, moatFloor, smooth);
                    map[x][z]     = Terrain.TerrainType.FRINGE;

                } else if (dg < moatZoneEnd) {
                    // Water moat
                    heights[x][z] = moatFloor;
                    map[x][z]     = Terrain.TerrainType.STONE;

                } else if (dg < cliffZoneEnd) {
                    // Cliff: rises from moat floor to original terrain height + lip
                    float originalH = heights[x][z];
                    float t         = (dg - moatZoneEnd) / CLIFF_W;
                    float smooth    = t * t * (3f - 2f * t);
                    heights[x][z] = MathUtils.lerp(moatFloor, originalH, smooth) + LIP_H * (1f - smooth);
                    map[x][z]     = Terrain.TerrainType.STONE;  // entire cliff wall = STONE
                }
            }
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private boolean isBorderingRough(int x, int z, Terrain.TerrainType[][] map) {
        return map[x + 1][z] == Terrain.TerrainType.ROUGH
            || map[x - 1][z] == Terrain.TerrainType.ROUGH
            || map[x][z + 1] == Terrain.TerrainType.ROUGH
            || map[x][z - 1] == Terrain.TerrainType.ROUGH;
    }

    private List<Vector2> buildSpine(Vector2 start, boolean[][] mask, int maxLen) {
        List<Vector2> spine   = new ArrayList<>();
        boolean[][] visited   = new boolean[mask.length][mask[0].length];
        Vector2 cur = start.cpy();
        spine.add(cur);
        visited[(int) cur.x][(int) cur.y] = true;
        for (int i = 0; i < maxLen; i++) {
            Vector2 next = null;
            search:
            for (int dx = -1; dx <= 1; dx++)
                for (int dz = -1; dz <= 1; dz++) {
                    int nx = (int) cur.x + dx, nz = (int) cur.y + dz;
                    if (nx >= 0 && nx < mask.length && nz >= 0 && nz < mask[0].length
                            && mask[nx][nz] && !visited[nx][nz]) {
                        next = new Vector2(nx, nz);
                        break search;
                    }
                }
            if (next == null) break;
            spine.add(next);
            visited[(int) next.x][(int) next.y] = true;
            cur = next;
        }
        return spine;
    }
}
