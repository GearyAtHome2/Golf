package com.gearygolf.golf.terrain.features;

import com.badlogic.gdx.math.MathUtils;
import com.gearygolf.golf.terrain.Terrain;
import com.gearygolf.golf.terrain.TerrainUtils;
import com.gearygolf.golf.terrain.level.LevelData;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Generates the SPIRE_VALLEY hole: a horseshoe-amphitheater valley with stone spires.
 *
 * <h3>Valley shape — single continuous formula</h3>
 * Two parabolic arm ridgelines converge from off-screen at the tee toward the green
 * (quadratic, zero slope at z=gZ).  A semicircular arc of the same radius completes
 * the horseshoe behind the green (zero slope at z=gZ).  Both branches:
 * <ul>
 *   <li>equal {@code amphiR} at z=gZ with the same tangent → no position kink</li>
 *   <li>use an identical {@code FLAT_FRAC} constant → no height kink at z=gZ</li>
 * </ul>
 * Seam proof at z=gZ: approach gives {@code d = |x−gX| − amphiR};
 * backstop gives {@code d = √((x−gX)²+0²) − amphiR = |x−gX| − amphiR}. Identical.
 *
 * <h3>Flat zone geometry</h3>
 * {@code fromRidge = −d / halfW} goes 0→1 from crest toward centre.
 * Flat zone (ridgeContrib = 0) is where fromRidge ≥ FLAT_FRAC, i.e. within
 * {@code halfW * (1 − FLAT_FRAC)} units of centre.
 * With FLAT_FRAC=0.50, the flat zone at z=gZ extends 32 u from centre (> greenR). ✓
 * Terrain type boundaries use the same formula to align colour with height transition.
 *
 * <h3>Undulations</h3>
 * Uses ClassicGenerator's 10-wave multi-wave noise via the same wave arrays passed
 * from the outer ClassicGenerator constructor.  Amplitude = undulation × maxHeight × 2.5
 * (identical to ClassicGenerator's generateHeightMap).  Green surface uses the
 * 4-wave GreenHelper formula + tilt, masked by (1 − d/greenMaskR)⁴.
 */
public class SpireValleyGenerator {

    // ── Constants ─────────────────────────────────────────────────────────────

    /**
     * Flat-floor fraction — identical for BOTH approach arms (z≤gZ) and backstop arc (z>gZ).
     * Flat zone extends {@code halfW * (1−FLAT_FRAC)} units from centre.
     * With FLAT_FRAC=0.50 and amphiR=64: flat zone = 32 u, greenR ≈ 26 u. ✓
     */
    private static final float FLAT_FRAC    = 0.50f;
    /**
     * Back-to-front slope on the green plateau — height added per unit of z offset from gZ.
     * Positive = back is higher than front.  Applied with the same hump mask so the tilt
     * fades smoothly at the edges.  At greenR≈26 u this gives roughly ±1.3 u (2.6 u total
     * front-to-back differential), shallow enough to look natural but enough to help shots
     * land and hold from the front.
     */
    private static final float GREEN_BACK_SLOPE = 0.05f;
    /** Gaussian decay length (units) outside the ridge crest. Steeper = more dramatic walls. */
    private static final float OUTER_DECAY  = 9f;

    private final LevelData data;
    private final Random    rng;

    // ── 10-wave noise arrays (self-contained, same formula as ClassicGenerator) ─
    private final float   off1, off2;
    private final float[] waveAngles  = new float[10];
    private final float[] waveFreqs   = new float[10];
    private final float[] waveAmps    = new float[10];
    private final float[] waveOffsets = new float[10];

    // ── Green surface undulation (4-wave, identical to ClassicGenerator) ──────
    private final float[] greenAngles  = new float[4];
    private final float[] greenOffsets = new float[4];
    private final float[] greenFreqs   = new float[4];
    private final float   greenTiltDx, greenTiltDz;

    // ── Spire tracking ────────────────────────────────────────────────────────
    private final List<float[]> spires = new ArrayList<>();

    // ── Seeded values ─────────────────────────────────────────────────────────
    private final float wallPeak; // ridge crest height above valley floor
    private final float plateauH; // extra elevation of the raised green plateau

    public SpireValleyGenerator(LevelData data) {
        this.data = data;
        this.rng  = new Random(data.getSeed() ^ 0xFABCADE5L);

        // 10-wave undulation arrays — same initialisation as ClassicGenerator,
        // seeded independently so the valley's wave pattern differs from the outer terrain.
        Random wRng = new Random(data.getSeed() ^ 0xA9E7F3B1L);
        this.off1 = wRng.nextFloat() * 1000f;
        this.off2 = wRng.nextFloat() * 1000f;
        for (int i = 0; i < 10; i++) {
            waveAngles[i]  = wRng.nextFloat() * MathUtils.PI2;
            waveFreqs[i]   = 1.0f + wRng.nextFloat() * 1.5f;
            waveAmps[i]    = 1.0f / (i + 1.5f);
            waveOffsets[i] = wRng.nextFloat() * 100f;
        }

        // Green surface undulation — same parameter range as ClassicGenerator
        for (int i = 0; i < 4; i++) {
            greenAngles[i]  = rng.nextFloat() * MathUtils.PI2;
            greenOffsets[i] = rng.nextFloat() * 100f;
            greenFreqs[i]   = 0.32f * (1f + (rng.nextFloat() - 0.5f) * 0.1f);
        }
        float tiltAngle = rng.nextFloat() * MathUtils.PI2;
        float tiltMag   = 0.006f + rng.nextFloat() * 0.009f;
        greenTiltDx = MathUtils.cos(tiltAngle) * tiltMag;
        greenTiltDz = MathUtils.sin(tiltAngle) * tiltMag;

        wallPeak = 22f + rng.nextFloat() * 10f;  // 22–32 u ridge crest
        plateauH = 3f  + rng.nextFloat() * 1f;   // 3–4 u green hump height (user-requested range)
    }

    /** Called from ClassicGenerator.applyPostProcessing. */
    public void apply(Terrain.TerrainType[][] map, float[][] heights, int gX, int gZ) {
        int SIZE_X = map.length;
        int SIZE_Z = map[0].length;

        float teeH   = data.getTeeHeight();
        float greenH = data.getGreenHeight();
        float greenR = data.getGreenRadius();

        // Amplitude matches ClassicGenerator's generateHeightMap exactly.
        float undAmp = data.getUndulation() * data.getMaxHeight() * 2.5f;

        // amphiR: backstop circle radius = ridge half-width at z=gZ.
        // Flat zone = (1-FLAT_FRAC) * amphiR must comfortably exceed greenR + fringe.
        // With FLAT_FRAC=0.50, amphiR=83: flat zone=42 u, giving ~16 u clearance past greenR=26 ✓
        float amphiR    = Math.max(SIZE_X * 0.52f, greenR + 55f);
        float maxHalfW  = SIZE_X * 0.78f;  // arm half-width at z=0 (off-screen)
        float flatZoneR = amphiR * (1f - FLAT_FRAC); // flat zone radius at z=gZ

        // Protection radius for fairway undulation suppression near the green.
        float protRadius = greenR * 3.0f;
        // Hump falloff: flat covers green + fringe (greenR*1.15), then falls to 0 at humpR.
        // humpR is 1.5× rather than 2.0× so the walls are twice as steep.
        float flatR = greenR * 1.15f;
        float humpR = greenR * 1.5f;

        // ── Pass 1: base floor + 10-wave undulation + ridge ──────────────────
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                float floorFrac = Math.min((float) z, (float) gZ) / gZ;
                float floorH    = MathUtils.lerp(teeH, greenH * 0.85f,
                                                 TerrainUtils.smoothstep(floorFrac));
                float teeRamp = TerrainUtils.smoothstep(
                        MathUtils.clamp((float) z / SIZE_Z / 0.14f, 0f, 1f));
                float und = generateMultiWaveNoise(x + off1, z + off2, data.getHillFrequency())
                          * undAmp * teeRamp;
                float halfW = computeHalfW(z, gZ, amphiR, maxHalfW);
                float d     = signedDist(x, z, gX, gZ, halfW, amphiR);
                float ridge = ridgeContrib(d, halfW, wallPeak);
                heights[x][z] = floorH + und + ridge;
            }
        }

        // ── Pass 2: suppress fairway undulations near the green (getFinalRaw) ──
        // Identical to ClassicGenerator.getFinalRaw: lerp toward greenH within
        // protRadius using smoothstep(t)^2. Fairway undulations are zeroed at the
        // green centre and gradually return at protRadius. The hump (Pass 4) is
        // applied separately AFTER green undulations, per the established pattern.
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                if (map[x][z] == Terrain.TerrainType.TEE) continue;
                float dG = (float) Math.sqrt((x - gX) * (x - gX) + (z - gZ) * (z - gZ));
                if (dG >= protRadius) continue;
                float t = MathUtils.clamp(dG / protRadius, 0f, 1f);
                heights[x][z] = MathUtils.lerp(greenH, heights[x][z],
                        (float) Math.pow(TerrainUtils.smoothstep(t), 2));
            }
        }

        // ── Pass 3: green surface undulation ─────────────────────────────────
        // Identical to ClassicGenerator.generateHeightMap lines 199-201.
        // Fixed 94-unit radius and (1 - d/94)^4 mask match ClassicGenerator exactly.
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                if (map[x][z] == Terrain.TerrainType.TEE) continue;
                float distG = (float) Math.sqrt((x - gX) * (x - gX) + (z - gZ) * (z - gZ));
                float mask  = (float) Math.pow(1f - MathUtils.clamp(distG / 94.0f, 0f, 1f), 4f);
                if (mask < 0.001f) continue;
                float tilt = (x - gX) * greenTiltDx + (z - gZ) * greenTiltDz;
                heights[x][z] += (calcGreenUnd(x, z) + tilt) * mask;
            }
        }

        // ── Pass 4: raise green onto hump with radial falloff ─────────────────
        // Flat tabletop at +plateauH inside greenR; smooth falloff to 0 at humpR.
        // A back-to-front slope (GREEN_BACK_SLOPE per z-unit from gZ) is added on top,
        // weighted by the same mask fraction so the tilt fades with the hump.
        // Applied AFTER green undulations so the undulations ride on top of the hump.
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                if (map[x][z] == Terrain.TerrainType.TEE) continue;
                float dG = (float) Math.sqrt((x - gX) * (x - gX) + (z - gZ) * (z - gZ));
                float maskFrac;
                if (dG <= flatR) {
                    maskFrac = 1f;
                } else if (dG < humpR) {
                    float t = (dG - flatR) / (humpR - flatR);           // 0 at flatR, 1 at humpR
                    maskFrac = 1f - TerrainUtils.smoothstep(t);         // smooth falloff
                } else {
                    continue;
                }
                // plateauH lifts the green; back-to-front slope tilts it (front lower, back higher)
                float slope = GREEN_BACK_SLOPE * (z - gZ) * maskFrac;
                heights[x][z] += plateauH * maskFrac + slope;
            }
        }

        // ── Pass 4b: bowl depression — lower green centre, fade to 0 at greenR ─
        // Parabolic profile: depth * (1 − (d/greenR)²).  Edges stay at hump height;
        // centre dips inward, funnelling putts toward the pin.
        final float BOWL_DEPTH = 2.5f;
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                if (map[x][z] != Terrain.TerrainType.GREEN) continue;
                float dG = (float) Math.sqrt((x - gX) * (x - gX) + (z - gZ) * (z - gZ));
                if (dG >= greenR) continue;
                float t = dG / greenR;              // 0 at centre, 1 at rim
                heights[x][z] -= BOWL_DEPTH * (1f - t * t);
            }
        }

        // ── Pass 5: spires ────────────────────────────────────────────────────
        placeSpires(heights, SIZE_X, SIZE_Z, gX, gZ, greenR);

        // ── Pass 6: terrain types ─────────────────────────────────────────────
        applyTerrainTypes(map, SIZE_X, gX, gZ, amphiR, flatZoneR);

        // ── Pass 7: tee-flatten (radial around tee centre) ───────────────────
        // The old rectangular z-strip flattened the entire front width including
        // the valley walls, producing a boxy flat zone with hard edges.  Radial
        // falloff from the tee centre (gX, 0) keeps the wall ridgelines intact
        // while guaranteeing a flat pad where the player actually stands.
        float teeSafety   = teeH + 0.2f;
        float TEE_FLAT_R  = 22f;   // fully flat within this radius
        float TEE_BLEND_R = 55f;   // natural terrain restored at this radius
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                float dx   = x - gX;
                float dist = (float) Math.sqrt(dx * dx + (float) z * z);  // tee at (gX, 0)
                float teeT = MathUtils.clamp((dist - TEE_FLAT_R) / (TEE_BLEND_R - TEE_FLAT_R), 0f, 1f);
                teeT = teeT * teeT * (3f - 2f * teeT);  // smoothstep
                heights[x][z] = MathUtils.lerp(teeSafety, heights[x][z], teeT);
            }
        }

        // ── Pass 8: force TEE tiles perfectly flat ────────────────────────────
        // The lerp above brings the tee zone close but not exact; TEE tiles must
        // be exactly teeSafety so the ball rests level at the tee stance.
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                if (map[x][z] == Terrain.TerrainType.TEE) heights[x][z] = teeSafety;
            }
        }
    }

    // ── Multi-wave noise (identical to FeatureProcessor.generateMultiWaveNoise) ──

    /**
     * Replicates FeatureProcessor.generateMultiWaveNoise using ClassicGenerator's
     * wave arrays. Returns value in [-1, 1].
     */
    private float generateMultiWaveNoise(float x, float z, float bF) {
        float total = 0, totalA = 0;
        for (int i = 0; i < 10; i++) {
            float coord = (x * MathUtils.cos(waveAngles[i]) + z * MathUtils.sin(waveAngles[i]))
                        * (bF * waveFreqs[i]);
            total  += MathUtils.sin(coord + waveOffsets[i]) * waveAmps[i];
            totalA += waveAmps[i];
        }
        return total / totalA;
    }

    // ── Valley geometry ───────────────────────────────────────────────────────

    /**
     * Ridge half-width at depth z.
     * <pre>
     * z ≤ gZ (approach arms):  amphiR + (maxHalfW − amphiR) × ((gZ−z)/gZ)²
     * z > gZ (backstop arc):   √(amphiR² − (z−gZ)²)  [0 when z−gZ ≥ amphiR]
     * </pre>
     * Both equal {@code amphiR} at z=gZ with zero first-derivative → no kink.
     */
    private float computeHalfW(float z, float gZ, float amphiR, float maxHalfW) {
        if (z <= gZ) {
            float t = (gZ - z) / gZ;
            return amphiR + (maxHalfW - amphiR) * t * t;
        } else {
            float dz = z - gZ;
            return (dz >= amphiR) ? 0f : (float) Math.sqrt(amphiR * amphiR - dz * dz);
        }
    }

    /**
     * Signed distance from the nearest ridgeline.
     * Negative = inside valley; positive = outside (wall slope).
     *
     * At z=gZ: approach {@code |x−gX| − amphiR} equals backstop
     * {@code √((x−gX)²+0²) − amphiR}. Identical → no seam. ✓
     */
    private float signedDist(int x, int z, int gX, int gZ, float halfW, float amphiR) {
        if (z <= gZ) {
            return Math.abs(x - gX) - halfW;
        } else {
            float dx = x - gX, dz = z - gZ;
            return (float) Math.sqrt(dx * dx + dz * dz) - amphiR;
        }
    }

    /**
     * Height contribution from the ridge.
     * fromRidge = −d/halfW, goes 0 (crest) → 1 (centre).
     * Flat zone: fromRidge ≥ FLAT_FRAC → contributes 0.
     * Slope zone: fromRidge < FLAT_FRAC → smoothly ramps 0→wallPeak.
     * Outside (d ≥ 0): Gaussian decay.
     */
    private float ridgeContrib(float d, float halfW, float wallPeak) {
        if (d >= 0f) {
            return wallPeak * (float) Math.exp(-d / OUTER_DECAY);
        }
        if (halfW <= 0f) return 0f;
        float fromRidge = Math.min(-d / halfW, 1f); // 0 at crest, 1 at centre
        if (fromRidge >= FLAT_FRAC) return 0f;       // flat valley floor
        float t = fromRidge / FLAT_FRAC;             // 0→1 from crest to flat zone edge
        return wallPeak * (1f - TerrainUtils.smoothstep(t));
    }

    // ── Green noise ───────────────────────────────────────────────────────────

    /** 4-wave green undulation — identical to GreenHelper.calculateUndulation. */
    private float calcGreenUnd(int x, int z) {
        float t = 0f;
        for (int i = 0; i < 4; i++) {
            float c = (x * MathUtils.cos(greenAngles[i]) + z * MathUtils.sin(greenAngles[i]))
                    * greenFreqs[i];
            t += MathUtils.sin(c + greenOffsets[i]);
        }
        return t / 4f;
    }

    // ── Spires ────────────────────────────────────────────────────────────────

    private void placeSpires(float[][] heights, int SIZE_X, int SIZE_Z, int gX, int gZ, float greenR) {
        // First occluding spire — mid-fairway, forces a draw/fade approach
        float occZ   = 150f + rng.nextFloat() * 70f;
        float blockR = greenR * (occZ / gZ);
        float occOff = (rng.nextBoolean() ? 1f : -1f) * blockR * (0.4f + rng.nextFloat() * 0.35f);
        placeSpire(heights, SIZE_X, SIZE_Z, (int)(gX + occOff), (int) occZ);

        // Second occluding spire — nearer the tee, small lateral offset so the player
        // must shape the shot around it from the very start.
        float occ2Z   = 40f + rng.nextFloat() * 80f;
        float occ2Off = (rng.nextBoolean() ? 1f : -1f) * (3f + rng.nextFloat() * 9f);
        placeSpire(heights, SIZE_X, SIZE_Z, (int)(gX + occ2Off), (int) occ2Z);

        int target = 4 + rng.nextInt(3), placed = 0, tries = 0;
        while (placed < target && tries < target * 25) {
            tries++;
            float sz   = 100f + rng.nextFloat() * 150f;
            float bR   = greenR * (sz / gZ);
            float cHalf = SIZE_X * MathUtils.lerp(0.60f, 0.22f, sz / gZ);
            float mn = bR + 4f, mx = cHalf - 3f;
            if (mx <= mn) continue;
            float sx = gX + (rng.nextBoolean() ? 1f : -1f) * (mn + rng.nextFloat() * (mx - mn));
            if (sx >= 5f && sx < SIZE_X - 5f) {
                placeSpire(heights, SIZE_X, SIZE_Z, (int) sx, (int) sz);
                placed++;
            }
        }
    }

    private void placeSpire(float[][] heights, int SIZE_X, int SIZE_Z, int cx, int cz) {
        float footR  = 10f + rng.nextFloat() * 5f;   // tracking/terrain-type radius (unchanged)
        float peakH  = 43f + rng.nextFloat() * 22f;  // was 30–50, now 43–65 (+13 min, +13 centre)
        float visR   = footR * 0.40f;                 // actual visible base radius at ground
        int   ri     = (int) Math.ceil(visR) + 1;    // loop only over the visible footprint
        spires.add(new float[]{cx, cz, visR});         // visR so ROUGH exclusion matches visible base
        for (int x = cx - ri; x <= cx + ri; x++) {
            for (int z = cz - ri; z <= cz + ri; z++) {
                if (x < 0 || x >= SIZE_X || z < 0 || z >= SIZE_Z) continue;
                float r = (float) Math.sqrt((x - cx) * (x - cx) + (z - cz) * (z - cz));
                if (r >= visR) continue;
                heights[x][z] += spireProfile(r, footR, peakH)
                               + (rng.nextFloat() - 0.5f) * peakH * 0.04f;
            }
        }
    }

    private float spireProfile(float r, float footR, float peakH) {
        final float tipR     = 1.5f;
        final float thinBase = footR * 0.40f;    // ground contact radius
        final float bodyR    = thinBase * 0.70f; // top of taper zone; below here body is wide

        // tipR can exceed bodyR for very small footR — guard against that
        float effectiveBodyR = Math.max(bodyR, tipR + 0.5f);

        if (r <= tipR) {
            // Flat-ish tip
            return peakH * MathUtils.lerp(1.0f, 0.88f, r / tipR);
        } else if (r <= effectiveBodyR) {
            // Thick body: gradual taper, stays wide
            float t = (r - tipR) / (effectiveBodyR - tipR);
            return peakH * MathUtils.lerp(0.88f, 0.28f, (float) Math.pow(t, 0.55f));
        } else {
            // Sharp concave taper from body down to thin ground contact
            float t = (r - effectiveBodyR) / (thinBase - effectiveBodyR);
            return peakH * 0.28f * (float) Math.pow(1f - t, 2.2f);
        }
    }

    private boolean isNearSpire(int x, int z) {
        for (float[] s : spires) {
            float dx = x - s[0], dz = z - s[1];
            if (dx * dx + dz * dz < (s[2] * 1.1f) * (s[2] * 1.1f)) return true;
        }
        return false;
    }

    // ── Terrain types ─────────────────────────────────────────────────────────

    /**
     * Assigns FAIRWAY/ROUGH based on the same flat-zone geometry as ridgeContrib.
     * Approach (z ≤ gZ): FAIRWAY when |x−gX| < halfW * (1−FLAT_FRAC).
     * Backstop (z > gZ): FAIRWAY when distFromGreen < amphiR * (1−FLAT_FRAC).
     * This aligns the colour boundary exactly with the height transition boundary,
     * eliminating the "sudden leap" artefact.
     */
    private void applyTerrainTypes(Terrain.TerrainType[][] map, int SIZE_X,
                                   int gX, int gZ, float amphiR, float flatZoneR) {
        int SIZE_Z = map[0].length;

        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                Terrain.TerrainType cur = map[x][z];
                if (cur == Terrain.TerrainType.TEE
                 || cur == Terrain.TerrainType.GREEN
                 || cur == Terrain.TerrainType.FRINGE) continue;

                if (isNearSpire(x, z)) {
                    map[x][z] = Terrain.TerrainType.ROUGH;
                    continue;
                }

                if (z > gZ) {
                    float distG = (float) Math.sqrt((x - gX) * (x - gX) + (z - gZ) * (z - gZ));
                    map[x][z] = (distG < flatZoneR) ? Terrain.TerrainType.FAIRWAY
                                                    : Terrain.TerrainType.ROUGH;
                } else {
                    // Geometrically correct: FAIRWAY inside the flat zone of the ridge.
                    // halfW * (1−FLAT_FRAC) is where ridgeContrib first becomes non-zero.
                    float halfW    = computeHalfW(z, gZ, amphiR, SIZE_X * 0.78f);
                    float fairHalf = halfW * (1f - FLAT_FRAC);
                    map[x][z] = (Math.abs(x - gX) < fairHalf)
                            ? Terrain.TerrainType.FAIRWAY
                            : Terrain.TerrainType.ROUGH;
                }
            }
        }
    }
}
