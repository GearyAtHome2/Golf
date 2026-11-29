package com.gearygolf.golf.terrain.features;

import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector2;
import com.gearygolf.golf.terrain.Terrain;
import com.gearygolf.golf.terrain.level.LevelData;

import java.util.Random;

/**
 * Applies table-top mountain shaping to an in-progress ClassicGenerator map.
 * Called from ClassicGenerator.applyPostProcessing — all standard pipeline steps
 * (stone detection, deep rough, bunkers, trees, green undulation) run afterwards
 * through the normal ClassicGenerator path.
 *
 * Layout: Tee (low) → rough flats → steep cliff walls → skewed plateau with ascending
 *         steppes (FAIRWAY) → steep cliff walls → rough flats → green (low)
 *
 * Skew: the mountain is tilted 0–17° so one lateral edge is always closer to the tee
 * (≤190 yards), giving the player a reachable landing zone without a perfect shot.
 *
 * Steppes: 2–4 flat terraces running LEFT-RIGHT (x-direction) across the plateau.
 * Steppes ascend from x=0 toward x=SIZE_X regardless of skew direction, so which
 * end is lower relative to the tee varies per map. colSteppeH is computed per x-column so the steppe cliff walls
 * run continuously from the front mountain face to the back face — these steep x-direction
 * gradients are auto-converted to STONE by applySlopeBasedStone.
 */
public class TableMountainGenerator {

    private final LevelData data;
    private final Random rng;

    // ── Seeded mountain parameters ────────────────────────────────────────────
    private final float plateauH;        // plateau nominal top height: 45–55
    private final float baseH;           // base ground height: 1–5
    private final float wallWidth;       // cliff slope width in cells: 12–16
    private final float mtnCenterDelta;  // raw lateral offset from 42% of SIZE_Z: ±50 cells
                                         // clamped in apply() to enforce 190-yd near-edge limit
    private final float mtnHalfLen;      // half the mountain depth: 56–84 cells

    // Low-frequency wall-edge wobble (per column X)
    private final float wobAmp;
    private final float wobFront1, wobFront2;
    private final float wobPhiFront1, wobPhiFront2, wobPhiBack1, wobPhiBack2;

    // High-frequency cliff-edge detail
    private final float wobHighFreq, wobHighAmp, wobHighPhiFront, wobHighPhiBack;

    // Flat-area undulation — 4 stacked sinusoids
    private final float[] flatFreqs = new float[4];
    private final float[] flatAmps  = new float[4];
    private final float[] flatPhiX  = new float[4];
    private final float[] flatPhiZ  = new float[4];

    // Plateau undulation — 3 stacked sinusoids (smaller amplitude)
    private final float[] platFreqs = new float[3];
    private final float[] platAmps  = new float[3];
    private final float[] platPhiX  = new float[3];
    private final float[] platPhiZ  = new float[3];

    // Green-area undulation (same algorithm as ClassicGenerator)
    private final float[] greenWaveAngles  = new float[4];
    private final float[] greenWaveOffsets = new float[4];
    private final float[] greenWaveFreqs   = new float[4];
    private final float   greenTiltDx, greenTiltDz;

    // Fairway apron shape seed (independent of the green shape)
    private final float apronSeedOff;

    // ── Skew ─────────────────────────────────────────────────────────────────
    // Shifts the mountain forward/back in Z as a linear function of X, so one
    // lateral edge is always closer to the tee. Magnitude 0.1–0.3 cells/cell,
    // direction (which side is near) is random.
    private final float skewPerCell;

    // ── Steppes ───────────────────────────────────────────────────────────────
    // 2–4 flat terraces running LEFT-RIGHT (x-direction) across the plateau.
    // colSteppeH is computed per x-column outside the z-loop, so the cliff
    // walls run continuously from the front mountain face to the back.
    // Lowest steppe is on the near (tee-side, skew-determined) edge.
    // Height differences of ≥4 units over 4–7-cell cliff widths produce slopes
    // well above the 0.35 applySlopeBasedStone threshold → auto STONE.
    private final int     steppeCount;
    private final float[] steppeH;        // absolute height of each steppe [0=near, last=far]
    private final float   steppeCliffWidth;
    private final float[] steppeStartNorm; // cumulative steppe start fractions, length steppeCount+1

    // Per-boundary cliff path wobble. Each boundary has independent phases so cliffs
    // look different from each other. Cliff sits at the CENTRE of its steppe's allowed
    // range so it can shift freely left or right without clipping.
    private static final float PHI = 1.6180339f;
    private final float[]   cliffWobFreq;
    private final float[]   cliffWobAmp;
    private final float[][] cliffWobPhi;   // [boundaryIndex][octave]

    // Cliff face roughness — 2D angled noise that looks like rock strata.
    private final float[] faceFreqX;
    private final float[] faceFreqZ;
    private final float[] faceAmp;
    private final float[] facePhi;

    public TableMountainGenerator(LevelData data) {
        this.data = data;
        this.rng  = new Random(data.getSeed());

        plateauH         = 39f + rng.nextFloat() * 10f;
        baseH            = 1f  + rng.nextFloat() * 4f;
        wallWidth        = 12f + rng.nextFloat() * 4f;
        mtnCenterDelta   = (rng.nextFloat() * 2f - 1f) * 50f;
        mtnHalfLen       = 70f * (0.8f + rng.nextFloat() * 0.4f);  // 56–84 cells

        // parabolaStrength consumed from rng to preserve seed sequence; no longer
        // applied — steppes replace the dome shape.
        /*parabolaStrength =*/ rng.nextFloat();  // was: 3f + rng.nextFloat() * 6f

        wobAmp       = 8f    + rng.nextFloat() * 4f;
        wobFront1    = 0.04f + rng.nextFloat() * 0.03f;
        wobFront2    = 0.07f + rng.nextFloat() * 0.04f;
        wobPhiFront1 = rng.nextFloat() * MathUtils.PI2;
        wobPhiFront2 = rng.nextFloat() * MathUtils.PI2;
        wobPhiBack1  = rng.nextFloat() * MathUtils.PI2;
        wobPhiBack2  = rng.nextFloat() * MathUtils.PI2;

        float flatTotalAmp = 0.8f + rng.nextFloat() * 0.6f;
        for (int i = 0; i < 4; i++) {
            flatFreqs[i] = 0.018f + rng.nextFloat() * 0.025f;
            flatAmps[i]  = flatTotalAmp / 4f;
            flatPhiX[i]  = rng.nextFloat() * MathUtils.PI2;
            flatPhiZ[i]  = rng.nextFloat() * MathUtils.PI2;
        }

        float platTotalAmp = 0.6f + rng.nextFloat() * 0.7f;
        for (int i = 0; i < 3; i++) {
            platFreqs[i] = 0.022f + rng.nextFloat() * 0.022f;
            platAmps[i]  = platTotalAmp / 3f;
            platPhiX[i]  = rng.nextFloat() * MathUtils.PI2;
            platPhiZ[i]  = rng.nextFloat() * MathUtils.PI2;
        }

        // consume the rng slot that was greenXOffset in the old standalone generator
        rng.nextFloat();

        for (int i = 0; i < 4; i++) {
            greenWaveAngles[i]  = rng.nextFloat() * MathUtils.PI2;
            greenWaveOffsets[i] = rng.nextFloat() * 100f;
            greenWaveFreqs[i]   = 0.32f * (1f + (rng.nextFloat() - 0.5f) * 0.1f);
        }
        float tiltAngle = rng.nextFloat() * MathUtils.PI2;
        float tiltMag   = 0.006f + rng.nextFloat() * 0.009f;
        greenTiltDx = MathUtils.cos(tiltAngle) * tiltMag;
        greenTiltDz = MathUtils.sin(tiltAngle) * tiltMag;

        wobHighFreq     = 0.18f + rng.nextFloat() * 0.10f;
        wobHighAmp      = 2.0f  + rng.nextFloat() * 2.0f;
        wobHighPhiFront = rng.nextFloat() * MathUtils.PI2;
        wobHighPhiBack  = rng.nextFloat() * MathUtils.PI2;

        apronSeedOff = rng.nextFloat() * MathUtils.PI2;

        // ── Skew ─────────────────────────────────────────────────────────────
        // magnitude 0.10–0.30 cells/cell, random direction
        skewPerCell = (0.10f + rng.nextFloat() * 0.20f) * (rng.nextBoolean() ? 1f : -1f);

        // ── Steppes ──────────────────────────────────────────────────────────
        steppeCount      = 2 + rng.nextInt(3);   // 2, 3, or 4
        steppeH          = new float[steppeCount];
        steppeCliffWidth = 3f + rng.nextFloat() * 1f;  // 3–4 cells

        // Ascending heights: lowest steppe on near side, each step rises 4–9 units.
        // Minimum 4-unit rise ensures slope > 0.35 threshold across a 4-7 cell cliff.
        steppeH[0] = plateauH - 6f - rng.nextFloat() * 6f;  // 6–12 below plateauH
        for (int i = 1; i < steppeCount; i++) {
            float rise = 4f + rng.nextFloat() * 5f;
            steppeH[i] = Math.min(steppeH[i - 1] + rise, plateauH + 8f);
        }

        // Uneven steppe widths — random fractions summing to 1 (added after steppeH to preserve seed sequence)
        steppeStartNorm = new float[steppeCount + 1];
        steppeStartNorm[0] = 0f;
        float[] tempFrac = new float[steppeCount];
        float fracTotal = 0f;
        for (int i = 0; i < steppeCount; i++) {
            tempFrac[i] = 0.5f + rng.nextFloat();  // 0.5–1.5, ensuring no steppe is too thin
            fracTotal += tempFrac[i];
        }
        for (int i = 0; i < steppeCount; i++) {
            steppeStartNorm[i + 1] = steppeStartNorm[i] + tempFrac[i] / fracTotal;
        }

        // Cliff path wobble — 4-octave fBm, frequencies at golden-ratio intervals so the
        // pattern never repeats at any humanly-visible period.
        cliffWobFreq = new float[4];
        cliffWobAmp  = new float[4];
        float wobBase = 0.018f + rng.nextFloat() * 0.012f;  // 0.018–0.030 cycles/cell
        float wobA0   = 2.5f  + rng.nextFloat() * 1.0f;    // 2.5–3.5 cells base amplitude
        for (int i = 0; i < 4; i++) {
            cliffWobFreq[i] = wobBase * (float) Math.pow(PHI, i);
            cliffWobAmp[i]  = wobA0  / (float) Math.pow(PHI, i);
        }
        int numBounds = Math.max(1, steppeCount - 1);
        cliffWobPhi = new float[numBounds][4];
        for (int b = 0; b < numBounds; b++)
            for (int i = 0; i < 4; i++)
                cliffWobPhi[b][i] = rng.nextFloat() * MathUtils.PI2;

        // Cliff face roughness — two 2D sine waves at non-axis-aligned angles.
        faceFreqX = new float[2];
        faceFreqZ = new float[2];
        faceAmp   = new float[2];
        facePhi   = new float[2];
        for (int i = 0; i < 2; i++) {
            faceFreqX[i] = 0.09f + rng.nextFloat() * 0.06f;
            faceFreqZ[i] = 0.09f + rng.nextFloat() * 0.06f;
            faceAmp[i]   = 0.18f + rng.nextFloat() * 0.12f;
            facePhi[i]   = rng.nextFloat() * MathUtils.PI2;
        }
    }

    /**
     * Called from ClassicGenerator.applyPostProcessing.
     * Overrides the height map with the skewed, stepped mountain shape, then sets
     * terrain types (plateau → FAIRWAY, everything else → ROUGH, preserving TEE/GREEN/FRINGE).
     * All subsequent ClassicGenerator pipeline steps (stone, deep rough, bunkers,
     * trees) then run normally on the corrected map.
     */
    public void apply(Terrain.TerrainType[][] map, float[][] heights, int gX, int gZ) {
        int SIZE_X = map.length;
        int SIZE_Z = map[0].length;

        // ── Constrain mtnCenterDelta so the front face is always reachable with a super 5-iron (~229 yd) ──
        // Anchor to centre-x (no skew benefit) and subtract worst-case wall wobble,
        // so frontTop at centre-x ≤ teeZ + 140 yd even after max positive wobble.
        // Mountain is kept deliberately close so its taller profile blocks flat driver trajectories.
        float wobbleMax = wobAmp + wobHighAmp;
        float maxDelta = 155f - SIZE_Z * 0.37f + mtnHalfLen - wallWidth - wobbleMax;
        // minDelta: ensures the front plateau edge is never more than 250 yards from the green.
        // gap = SIZE_Z*0.43 - delta + mtnHalfLen - wallWidth; solving gap ≤ 250 gives:
        float minDelta = SIZE_Z * 0.43f + mtnHalfLen - wallWidth - 250f;
        float delta = MathUtils.clamp(mtnCenterDelta, minDelta, maxDelta);

        float mtnCenter = SIZE_Z * 0.42f + delta;
        float mtnStart  = mtnCenter - mtnHalfLen;
        float mtnEnd    = mtnCenter + mtnHalfLen;
        float greenInfluenceR = data.getGreenRadius() * 4.5f;

        // Pre-compute per-column wall wobble offsets
        float[] wF = new float[SIZE_X];
        float[] wB = new float[SIZE_X];
        for (int x = 0; x < SIZE_X; x++) {
            wF[x] = wobAmp * (MathUtils.sin(x * wobFront1 + wobPhiFront1) * 0.6f
                            + MathUtils.sin(x * wobFront2 + wobPhiFront2) * 0.4f)
                    + wobHighAmp * MathUtils.sin(x * wobHighFreq + wobHighPhiFront);
            wB[x] = wobAmp * (MathUtils.sin(x * wobFront1 + wobPhiBack1) * 0.6f
                            + MathUtils.sin(x * wobFront2 + wobPhiBack2) * 0.4f)
                    + wobHighAmp * MathUtils.sin(x * wobHighFreq + wobHighPhiBack);
        }

        // ── Height map ────────────────────────────────────────────────────────
        // colSteppeH is computed per x-column (outside the z-loop): steppes run
        // left-right (x-direction), ascending from x=0 regardless of skew direction.
        // The steppe cliff walls run continuously across the full mountain
        // depth — front face, plateau top, and back face all step together.
        for (int x = 0; x < SIZE_X; x++) {
            float skewOffset = skewPerCell * (x - SIZE_X * 0.5f);
            float frontFoot = mtnStart + wF[x] + skewOffset;
            float frontTop  = frontFoot + wallWidth;
            float backFoot  = mtnEnd   + wB[x] + skewOffset;
            float backTop   = backFoot - wallWidth;
            if (backTop < frontTop) backTop = frontTop;  // guard degenerate case

            for (int z = 0; z < SIZE_Z; z++) {
                float effX      = x + skewPerCell * (z - mtnCenter);
                float effXNorm  = effX / SIZE_X;
                float effXLocal = MathUtils.clamp(effXNorm * SIZE_X, 0f, SIZE_X - 0.001f);

                int si = steppeCount - 1;
                for (int i = 0; i < steppeCount - 1; i++) {
                    if (effXLocal < steppeStartNorm[i + 1] * SIZE_X) { si = i; break; }
                }
                float thisH       = steppeH[si];
                float nextH       = (si < steppeCount - 1) ? steppeH[si + 1] : thisH;
                float steppeStart = steppeStartNorm[si] * SIZE_X;
                float steppeWidth = (steppeStartNorm[si + 1] - steppeStartNorm[si]) * SIZE_X;
                float xWithin     = effXLocal - steppeStart;
                // Cliff centred in the allowed range so wobble has equal room both directions.
                float cliffMid    = (steppeWidth - steppeCliffWidth) * 0.5f;
                float wobble      = (si < steppeCount - 1) ? steppeCliffWobble(si, z) : 0f;
                float cliffStart  = MathUtils.clamp(cliffMid + wobble, 0f, steppeWidth - steppeCliffWidth);

                float colSteppeH;
                if (si < steppeCount - 1 && cliffStart > 0f && xWithin >= cliffStart) {
                    float cliffT = MathUtils.clamp((xWithin - cliffStart) / steppeCliffWidth, 0f, 1f);
                    // faceNoise only within the cliff transition; zero it out past cliffT=1
                    // to avoid a height seam at steppe boundaries (faceNoise vs no faceNoise).
                    float faceN  = cliffT < 1f ? cliffFaceNoise(x, z) * (nextH - thisH) * 0.2f : 0f;
                    colSteppeH   = MathUtils.lerp(thisH, nextH, smoothstep(cliffT)) + faceN;
                } else {
                    colSteppeH = thisH;
                }

                float flat = flatNoise(x, z);
                float plat = plateauNoise(x, z);
                float h;

                if (z <= frontFoot) {
                    h = baseH + flat;
                } else if (z <= frontTop) {
                    // Front cliff wall — rises to this column's steppe height
                    float wallT = (z - frontFoot) / wallWidth;
                    h = MathUtils.lerp(baseH + flat, colSteppeH + plat, smoothstep(wallT));
                } else if (z <= backTop) {
                    // Plateau — flat steppe with minor undulation
                    h = colSteppeH + plat;
                } else if (z <= backFoot) {
                    // Back cliff wall — descends from this column's steppe height
                    float wallT = (z - backTop) / wallWidth;
                    h = MathUtils.lerp(colSteppeH + plat, baseH + flat, smoothstep(wallT));
                } else {
                    h = baseH + flat;
                }

                // Smooth tee approach to flat baseH
                float zNorm = z / (float)(SIZE_Z - 1);
                h = MathUtils.lerp(baseH, h, smoothstep(MathUtils.clamp(zNorm / 0.12f, 0f, 1f)));

                // Green-area undulation (replicates ClassicGenerator's green wave pass)
                float distGreen = Vector2.dst(x, z, gX, gZ);
                float gMask = (float) Math.pow(1f - MathUtils.clamp(distGreen / greenInfluenceR, 0f, 1f), 4f);
                float tilt  = (x - gX) * greenTiltDx + (z - gZ) * greenTiltDz;
                h += (GreenHelper.calculateUndulation(x, z, greenWaveAngles, greenWaveOffsets, greenWaveFreqs) + tilt) * gMask;

                heights[x][z] = h;
            }
        }

        // ── Terrain types: plateau → FAIRWAY; clear stray winding fairway ────
        float greenRadius = data.getGreenRadius();
        for (int x = 0; x < SIZE_X; x++) {
            float skewOffset = skewPerCell * (x - SIZE_X * 0.5f);
            float frontTop = mtnStart + wF[x] + skewOffset + wallWidth;
            float backFoot = mtnEnd   + wB[x] + skewOffset;
            float backTop  = backFoot - wallWidth;
            if (backTop < frontTop) backTop = frontTop;

            for (int z = 0; z < SIZE_Z; z++) {
                Terrain.TerrainType t = map[x][z];
                if (t == Terrain.TerrainType.TEE
                        || t == Terrain.TerrainType.GREEN
                        || t == Terrain.TerrainType.FRINGE) continue;

                if (z > frontTop && z < backTop) {
                    float platFrac = Math.min(z - frontTop, backTop - z) / 15f;
                    map[x][z] = (platFrac > 0.5f) ? Terrain.TerrainType.FAIRWAY : Terrain.TerrainType.ROUGH;
                } else {
                    map[x][z] = Terrain.TerrainType.ROUGH;
                }
            }
        }

        // ── Steppe cliff zones → STONE ────────────────────────────────────────────
        // Per-cell effectiveX matches the skew so cliff lines tilt with the mountain.
        for (int x = 0; x < SIZE_X; x++) {
            float skewOffset = skewPerCell * (x - SIZE_X * 0.5f);
            float frontFoot2 = mtnStart + wF[x] + skewOffset;
            float frontTop2  = frontFoot2 + wallWidth;
            float backFoot2  = mtnEnd   + wB[x] + skewOffset;
            float backTop2   = backFoot2 - wallWidth;
            if (backTop2 < frontTop2) backTop2 = frontTop2;

            for (int z = 0; z < SIZE_Z; z++) {
                Terrain.TerrainType t = map[x][z];
                if (t == Terrain.TerrainType.TEE || t == Terrain.TerrainType.GREEN
                        || t == Terrain.TerrainType.FRINGE) continue;
                // Extend through full mountain depth (walls + plateau) so steppe cliff
                // STONE bands connect seamlessly to the front and back cliff walls.
                if (!(z > frontFoot2 && z < backFoot2)) continue;

                float effX2      = x + skewPerCell * (z - mtnCenter);
                float effXNorm2  = effX2 / SIZE_X;
                float effXLocal2 = MathUtils.clamp(effXNorm2 * SIZE_X, 0f, SIZE_X - 0.001f);

                int si2 = steppeCount - 1;
                for (int i = 0; i < steppeCount - 1; i++) {
                    if (effXLocal2 < steppeStartNorm[i + 1] * SIZE_X) { si2 = i; break; }
                }
                if (si2 >= steppeCount - 1) continue;

                float steppeStart2 = steppeStartNorm[si2] * SIZE_X;
                float steppeWidth2 = (steppeStartNorm[si2 + 1] - steppeStartNorm[si2]) * SIZE_X;
                float xWithin2     = effXLocal2 - steppeStart2;
                float cliffMid2    = (steppeWidth2 - steppeCliffWidth) * 0.5f;
                float cliffStart2  = MathUtils.clamp(cliffMid2 + steppeCliffWobble(si2, z), 0f, steppeWidth2 - steppeCliffWidth);
                if (cliffStart2 <= 0f || xWithin2 < cliffStart2 || xWithin2 >= cliffStart2 + steppeCliffWidth) continue;

                map[x][z] = Terrain.TerrainType.STONE;
            }
        }

        // Dense DEEP_ROUGH at the mountain base for tree cover.
        // Height filter keeps this off the walls and plateau — only base-level cells.
        float baseAltCeiling = baseH + (plateauH - baseH) * 0.25f;
        float baseRoughDepth = 35f;
        for (int x = 0; x < SIZE_X; x++) {
            float skewOffset = skewPerCell * (x - SIZE_X * 0.5f);
            float frontFoot = mtnStart + wF[x] + skewOffset;
            float backFoot  = mtnEnd   + wB[x] + skewOffset;
            for (int z = 0; z < SIZE_Z; z++) {
                if (map[x][z] != Terrain.TerrainType.ROUGH) continue;
                if (heights[x][z] > baseAltCeiling) continue;
                float distToFront = Math.abs(z - frontFoot);
                float distToBack  = Math.abs(z - backFoot);
                if (Math.min(distToFront, distToBack) < baseRoughDepth) {
                    map[x][z] = Terrain.TerrainType.DEEP_ROUGH;
                }
            }
        }

        // Organic fairway apron around the green
        float greenSeedOff = (float)(data.getSeed() & 0xFFFFF);
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                Terrain.TerrainType t = map[x][z];
                if (t == Terrain.TerrainType.GREEN || t == Terrain.TerrainType.FRINGE
                        || t == Terrain.TerrainType.TEE) continue;
                float d     = Vector2.dst(x, z, gX, gZ);
                float angle = MathUtils.atan2((z - gZ) + 0.00001f, (x - gX) + 0.00001f);
                float dynR  = greenRadius * 1.55f
                        + MathUtils.sin(angle * 4 + apronSeedOff) * (greenRadius * 0.28f)
                        + MathUtils.sin(angle * 7 + apronSeedOff * 1.3f) * (greenRadius * 0.10f);
                if (d < dynR) map[x][z] = Terrain.TerrainType.FAIRWAY;
            }
        }
    }

    // ── Noise helpers ─────────────────────────────────────────────────────────

    private float flatNoise(int x, int z) {
        float s = 0f;
        for (int i = 0; i < 4; i++)
            s += flatAmps[i] * (MathUtils.sin(x * flatFreqs[i] + flatPhiX[i])
                              + MathUtils.sin(z * flatFreqs[i] + flatPhiZ[i]));
        return s * 0.5f;
    }

    private float plateauNoise(int x, int z) {
        float s = 0f;
        for (int i = 0; i < 3; i++)
            s += platAmps[i] * (MathUtils.sin(x * platFreqs[i] + platPhiX[i])
                              + MathUtils.sin(z * platFreqs[i] + platPhiZ[i]));
        return s * 0.5f;
    }

    /**
     * Per-boundary cliff wobble: independent phases per boundary so each cliff has a
     * distinct path. 4 octaves at golden-ratio frequency spacing: never visibly repeats.
     * Cliff sits at centre of its steppe so wobble has equal room in both directions.
     */
    private float steppeCliffWobble(int boundaryIdx, float z) {
        float total = 0f;
        for (int i = 0; i < 4; i++)
            total += cliffWobAmp[i] * MathUtils.sin(z * cliffWobFreq[i] + cliffWobPhi[boundaryIdx][i]);
        return total;
    }

    /**
     * 2D angled noise for cliff face texture.
     * X and Z frequencies are independent, so iso-lines run diagonally — resembling
     * angled rock strata rather than horizontal banding.
     */
    private float cliffFaceNoise(int x, int z) {
        float n = 0f;
        for (int i = 0; i < 2; i++)
            n += faceAmp[i] * MathUtils.sin(x * faceFreqX[i] + z * faceFreqZ[i] + facePhi[i]);
        return n;
    }

    private static float smoothstep(float t) {
        t = MathUtils.clamp(t, 0f, 1f);
        return t * t * (3f - 2f * t);
    }
}
