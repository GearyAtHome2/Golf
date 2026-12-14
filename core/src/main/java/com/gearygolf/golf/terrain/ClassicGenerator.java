package com.gearygolf.golf.terrain;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector3;
import com.gearygolf.golf.terrain.features.*;
import com.gearygolf.golf.terrain.level.ArchetypeSpec;
import com.gearygolf.golf.terrain.level.LevelData;
import com.gearygolf.golf.terrain.objects.Monolith;
import com.gearygolf.golf.terrain.objects.Tree;
import com.gearygolf.golf.util.PerfLog;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public class ClassicGenerator implements ITerrainGenerator {

    private final float SCALE = 1.0f;
    private final LevelData data;
    private final ArchetypeSpec spec;
    private final Random rng;
    private final FeatureProcessor processor;
    private final CenoteGenerator cenoteGenerator;
    private final CoastlineGenerator coastlineGenerator;
    private final BeachBluffsGenerator beachBluffsGenerator;
    private final WhistlingIslesGenerator whistlingIslesGenerator;
    private final CraterGenerator craterGenerator;
    private final VineyardsGenerator vineyardsGenerator;
    private final BunkerGenerator bunkerGenerator;
    private final ClippertonRockGenerator clippertonRockGenerator;
    private final OasisDunesGenerator oasisDunesGenerator;
    private final ForestEdgeGenerator woodlandEdgeGenerator;
    private final StoneRunGenerator stoneRunGenerator;
    private final CypressBayouGenerator cypressBayouGenerator;
    private final BadlandsGenerator badlandsGenerator;
    private final TableMountainGenerator tableMountainGenerator;
    private final GoldsmithBowlGenerator goldsmithBowlGenerator;
    private final DoglegRiverGenerator doglegRiverGenerator;
    private final SpireValleyGenerator spireValleyGenerator;
    private final BudgieDocksGenerator budgieDocksGenerator;
    private final BushWorldGenerator bushWorldGenerator;
    private final TreePlacer treePlacer;
    private final TerrainPassApplier terrainPassApplier;

    private final float MONOLITH_UNDERGROUND_OFFSET = 1.0f;
    private final float MONOLITH_SPAWN_CHANCE = 0.033f;

    /** True when the map was horizontally mirrored this generation (BUDGIE_DOCKS / DOGLEG_RIVER). */
    private boolean mapWasFlipped = false;

    private final float off1, off2;
    private final float[] waveAngles = new float[10];
    private final float[] waveFreqs = new float[10];
    private final float[] waveAmps = new float[10];
    private final float[] waveOffsets = new float[10];

    private final float[] greenWaveAngles  = new float[4];
    private final float[] greenWaveOffsets = new float[4];
    private final float[] greenWaveFreqs   = new float[4];
    private final float[] greenWaveAmps    = new float[4];
    private float greenTiltDx, greenTiltDz;
    /** Overall undulation height scale for this green. Randomised per hole: 1.0–3.0 units peak-to-trough. */
    private float greenUndulationScale;
    /** Set by flattenGreenSurface when tiers are applied; causes applyGreenUndulations to halve the scale. */
    private boolean greenIsTiered;
    /** Raw slope magnitude sampled at greenRadius × 1.0 BEFORE getFinalRaw flattening. */
    private float preFlattenSlopeMag;
    /** Number of green tiers chosen from the pre-flatten slope: 1 = flat, 2 = two tiers, 3 = three tiers. */
    private int greenTierCount = 1;

    private List<CraterRecord> craters = new ArrayList<>();
    private List<BunkerGenerator.BunkerRecord> bunkerRecords = new ArrayList<>();

    public static record CraterRecord(float x, float z, float radius) {}

    public ClassicGenerator(LevelData data) {
        this.data = data;
        this.spec = data.getArchetype().spec();
        this.rng = new Random(data.getSeed());
        this.off1 = rng.nextFloat() * 1000f;
        this.off2 = rng.nextFloat() * 1000f;

        for (int i = 0; i < 10; i++) {
            if (spec.cardinalWaveAngles) {
                float baseAngle = rng.nextBoolean() ? MathUtils.PI * 0.5f : MathUtils.PI * 1.5f;
                float variation = (rng.nextFloat() - 0.5f) * (MathUtils.PI / 6f);
                waveAngles[i] = baseAngle + variation;
            } else {
                waveAngles[i] = rng.nextFloat() * MathUtils.PI * 2;
            }
            waveFreqs[i]   = 1.0f + (rng.nextFloat() * 1.5f);
            waveAmps[i]    = 1.0f / (i + 1.5f);
            waveOffsets[i] = rng.nextFloat() * 100f;
        }

        // Multi-octave green undulation.
        //
        // Angle strategy:
        //   The streaking/grid artefact depends on frequency: waves at the SAME frequency
        //   that are near-perpendicular create a grid; waves at DIFFERENT frequencies can
        //   be at any angle safely. So:
        //   - Wave 0 (large) and wave 1 (medium) get independent random angles.
        //     They are at different frequencies so perpendicularity is fine.
        //   - Wave 2 (fine) and wave 3 (finest) also get independent random angles.
        //   This gives the green a primary break direction (wave 0), a secondary cross-break
        //   (wave 1 at a different angle), and fine surface texture at any orientation.
        //   Streaking is prevented because no two waves share both a similar frequency AND
        //   a similar angle.
        //
        // Character randomisation:
        //   "largeWeight" controls how dominant the broad single-direction break is.
        //   High largeWeight → clean readable single break.
        //   Low largeWeight → more complex multi-break surface.
        //   Frequencies are randomised ±20% around base octave values so every green
        //   has a slightly different spatial character.

        // Frequencies: base octaves with ±20% per-wave jitter
        float[] BASE_FREQS = { 0.04f, 0.09f, 0.24f, 0.52f };
        for (int i = 0; i < 4; i++) {
            greenWaveFreqs[i] = BASE_FREQS[i] * (0.80f + rng.nextFloat() * 0.40f);
        }

        // Angles: waves 0+1 fully independent, waves 2+3 fully independent.
        // No clustering — different frequencies mean any angle pairing is safe.
        for (int i = 0; i < 4; i++) {
            greenWaveAngles[i] = rng.nextFloat() * MathUtils.PI * 2f;
        }

        // Offsets: wide range for variety
        for (int i = 0; i < 4; i++) {
            greenWaveOffsets[i] = rng.nextFloat() * 500f;
        }

        // Amplitudes: randomised character — every green lands somewhere on the
        // spectrum from "clean dominant break" to "complex multi-direction surface".
        // largeWeight ∈ [0.5, 1.0]: how much the large-scale wave dominates.
        // fineWeight  ∈ [0.1, 0.4]: fine-scale texture strength, independent of large.
        float largeWeight = 0.5f + rng.nextFloat() * 0.5f;
        float fineWeight  = 0.10f + rng.nextFloat() * 0.30f;
        greenWaveAmps[0] = largeWeight;
        greenWaveAmps[1] = largeWeight * (0.30f + rng.nextFloat() * 0.40f); // 30–70% of large
        greenWaveAmps[2] = fineWeight;
        greenWaveAmps[3] = fineWeight  * (0.40f + rng.nextFloat() * 0.40f); // 40–80% of fine
        float tiltAngle = rng.nextFloat() * MathUtils.PI * 2;
        float tiltMag   = 0.006f + rng.nextFloat() * 0.009f;
        greenTiltDx = MathUtils.cos(tiltAngle) * tiltMag;
        greenTiltDz = MathUtils.sin(tiltAngle) * tiltMag;

        // Overall undulation amplitude scale: randomised per hole so greens range from
        // gentle (easy to putt) to dramatic (reading breaks is part of the challenge).
        // Range 1.0–3.0: multiplied onto the normalised [-1,1] calculateUndulation result,
        // giving peak-to-trough surface variation of roughly 2–6 units across the green.
        greenUndulationScale = 1.0f + rng.nextFloat() * 2.0f;

        this.processor          = new FeatureProcessor(data, rng, off1, off2, waveAngles, waveFreqs, waveAmps, waveOffsets);
        this.cenoteGenerator    = new CenoteGenerator(rng);
        this.coastlineGenerator = new CoastlineGenerator();
        this.beachBluffsGenerator    = new BeachBluffsGenerator(data, rng, waveAngles, waveFreqs, waveAmps, waveOffsets);
        this.craterGenerator         = new CraterGenerator(rng);
        this.whistlingIslesGenerator = new WhistlingIslesGenerator(data, rng, waveAngles, waveFreqs, waveAmps, waveOffsets);
        this.vineyardsGenerator      = new VineyardsGenerator();
        this.bunkerGenerator         = new BunkerGenerator(rng);
        this.clippertonRockGenerator = new ClippertonRockGenerator(data, rng, waveAngles, waveFreqs, waveAmps, waveOffsets);
        this.oasisDunesGenerator     = new OasisDunesGenerator(data);
        this.woodlandEdgeGenerator   = new ForestEdgeGenerator(data);
        this.stoneRunGenerator       = new StoneRunGenerator(data);
        this.cypressBayouGenerator   = new CypressBayouGenerator(data, rng, waveAngles, waveFreqs, waveAmps, waveOffsets);
        this.badlandsGenerator       = (spec.terrainFeature == ArchetypeSpec.TerrainFeature.BADLANDS)
                ? new BadlandsGenerator(data) : null;
        this.tableMountainGenerator  = (spec.terrainFeature == ArchetypeSpec.TerrainFeature.TABLE_MOUNTAIN)
                ? new TableMountainGenerator(data) : null;
        this.goldsmithBowlGenerator  = (spec.terrainFeature == ArchetypeSpec.TerrainFeature.GOLDSMITH_BOWL)
                ? new GoldsmithBowlGenerator(data) : null;
        this.doglegRiverGenerator    = (spec.terrainFeature == ArchetypeSpec.TerrainFeature.DOGLEG_RIVER)
                ? new DoglegRiverGenerator(data, spec) : null;
        this.spireValleyGenerator    = (spec.terrainFeature == ArchetypeSpec.TerrainFeature.SPIRE_VALLEY)
                ? new SpireValleyGenerator(data) : null;
        this.budgieDocksGenerator    = (spec.terrainFeature == ArchetypeSpec.TerrainFeature.BUDGIE_DOCKS)
                ? new BudgieDocksGenerator(data) : null;
        this.bushWorldGenerator      = (spec.terrainFeature == ArchetypeSpec.TerrainFeature.BUSH_WORLD)
                ? new BushWorldGenerator(data) : null;

        this.treePlacer         = new TreePlacer(rng, data, spec, craters, bunkerRecords, cypressBayouGenerator);
        this.terrainPassApplier = new TerrainPassApplier(data, spec, processor, rng, off1, off2);
    }

    public LevelData getData() {
        return data;
    }

    @Override
    public void generate(Terrain.TerrainType[][] map, float[][] heights, List<Tree> trees, List<Monolith> monoliths, Vector3 teePos, Vector3 holePos) {
        int SIZE_X = map.length;
        int SIZE_Z = map[0].length;
        craters.clear();
        bunkerRecords.clear();
        monoliths.clear();

        boolean isPathDependent = data.getTerrainAlgorithm() == LevelData.TerrainAlgorithm.RAISED_FAIRWAY
                || data.getTerrainAlgorithm() == LevelData.TerrainAlgorithm.SUNKEN_FAIRWAY;

        // BUDGIE_DOCKS places the green 65 units from the back wall.
        // BUSH_WORLD uses 92.5% — tighter map sizes leave only ~5% dead space behind the green.
        // All others use 85%.
        int greenCenterZ = (spec.terrainFeature == ArchetypeSpec.TerrainFeature.BUDGIE_DOCKS)
                ? SIZE_Z - 65
                : (spec.terrainFeature == ArchetypeSpec.TerrainFeature.BUSH_WORLD)
                ? (int) (SIZE_Z * 0.925f)
                : (int) (SIZE_Z * 0.85f);
        float greenOffset = spec.greenXFraction >= 0
                ? (spec.greenXFraction * SIZE_X - SIZE_X / 2f)
                : (rng.nextFloat() - 0.5f) * (SIZE_X * spec.greenXOffsetMax * 2f);
        int greenCenterX = MathUtils.clamp((int) (SIZE_X / 2 + greenOffset), 20, SIZE_X - 20);

        long tTotal = PerfLog.now();
        PerfLog.snapshot("ClassicGenerator.generate() start  arch=" + data.getArchetype().name() + " dist=" + data.getDistance());

        long t1 = PerfLog.now();
        mapStandardFeatures(map, heights, greenCenterX, greenCenterZ, spec.islandCoastline);
        PerfLog.log("mapStandardFeatures", t1);

        if (spec.useMogulNoise) {
            processor.buildDistanceCache(map);
        }

        long t2 = PerfLog.now();
        boolean[][] isPathMask = getPathMask(map);
        boolean[][] greenBuffer = createGreenBuffer(map);
        PerfLog.log("getPathMask + createGreenBuffer", t2);

        long t3 = PerfLog.now();
        generateHeightMap(map, heights, greenCenterX, greenCenterZ, isPathMask, greenBuffer, isPathDependent);
        if (spec.fairwayNoiseSuppression < 1.0f) {
            int passes = Math.round((1.0f - spec.fairwayNoiseSuppression) * 10f);
            smoothFairwayArea(heights, isPathMask, 8, passes);
        }
        PerfLog.log("generateHeightMap", t3);

        long t4 = PerfLog.now();
        applyPostProcessing(map, heights, monoliths, trees, greenCenterX, greenCenterZ, teePos, holePos, greenBuffer, isPathDependent);
        PerfLog.log("applyPostProcessing", t4);

        PerfLog.total("ClassicGenerator.generate() TOTAL", tTotal);

        Gdx.app.log("GENERATOR", String.format("Map: %s length: %s par: %s", data.getArchetype().name(), data.getDistance(), data.getPar()));
    }

    private void generateHeightMap(Terrain.TerrainType[][] map, float[][] heights, int gCX, int gCZ, boolean[][] pathMask, boolean[][] greenBuf, boolean isPathDependent) {
        int SIZE_X = map.length;
        int SIZE_Z = map[0].length;
        float teeSafety = data.getTeeHeight() + 0.2f;
        float teeFlatBufferZ = 0.12f;

        // ── Sample raw slope before getFinalRaw flattens the green, then pick tier count ──
        if (spec.flattenGreen) {
            float sampleR = data.getGreenRadius();
            float rawSlopeX = 0f, rawSlopeZ = 0f;
            for (int i = 0; i < 8; i++) {
                float ang = i * MathUtils.PI / 4f;
                int sx = MathUtils.clamp((int)(gCX + MathUtils.cos(ang) * sampleR), 0, SIZE_X - 1);
                int sz = MathUtils.clamp((int)(gCZ + MathUtils.sin(ang) * sampleR), 0, SIZE_Z - 1);
                float zNorm = sz / (float)(SIZE_Z - 1);
                boolean isElevated = pathMask[sx][sz] || greenBuf[sx][sz];
                float rawH = calculateBaseElevation(zNorm, teeFlatBufferZ, teeSafety, isElevated, spec.useCliffElevation);
                float hillRamp = TerrainUtils.smoothstep(MathUtils.clamp((zNorm - teeFlatBufferZ) / 0.1f, 0f, 1f));
                rawH += calculateNoise(sx, sz, pathMask, spec.useMogulNoise) * hillRamp;
                rawSlopeX += MathUtils.cos(ang) * rawH;
                rawSlopeZ += MathUtils.sin(ang) * rawH;
            }
            rawSlopeX /= 8f;
            rawSlopeZ /= 8f;
            preFlattenSlopeMag = (float) Math.sqrt(rawSlopeX * rawSlopeX + rawSlopeZ * rawSlopeZ);

            int maxTiers = preFlattenSlopeMag >= 0.7f ? 3 : preFlattenSlopeMag >= 0.3f ? 2 : 1;
            greenTierCount = rng.nextInt(maxTiers) + 1;
        } else {
            preFlattenSlopeMag = 0f;
            greenTierCount = 1;
        }

        long tCellLoop = PerfLog.now();
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                float zNorm = z / (float) (SIZE_Z - 1);
                boolean isElevated = pathMask[x][z] || greenBuf[x][z];

                float baseElevation = calculateBaseElevation(zNorm, teeFlatBufferZ, teeSafety, isElevated, spec.useCliffElevation);
                float noise = calculateNoise(x, z, pathMask, spec.useMogulNoise);

                float hillRamp = MathUtils.clamp((zNorm - teeFlatBufferZ) / 0.1f, 0f, 1f);
                hillRamp = TerrainUtils.smoothstep(hillRamp);

                float currentHeight = baseElevation + (noise * hillRamp);

                if (spec.islandCoastline) {
                    currentHeight = coastlineGenerator.applyIslandCoastline(x, z, zNorm, currentHeight, map[x][z], data.getWaterLevel(), off1, off2);
                }

                float distGreen = Vector3.dst(x, z, 0, gCX, gCZ, 0);
                float greenRadius = SIZE_Z * spec.greenHmapRadiusFraction;
                float protectedHeight = (isPathDependent && !isElevated) ? currentHeight : getFinalRaw(distGreen, greenRadius, currentHeight, greenTierCount);

                float greenEffectMask = (float) Math.pow(1.0f - MathUtils.clamp(distGreen / 94.0f, 0f, 1f), 4.0f);
                float tilt = (x - gCX) * greenTiltDx + (z - gCZ) * greenTiltDz;
                protectedHeight += (GreenHelper.calculateUndulation(x, z, greenWaveAngles, greenWaveOffsets, greenWaveFreqs, greenWaveAmps) * greenUndulationScale + tilt) * greenEffectMask;

                float teeT = MathUtils.clamp(zNorm / 0.15f, 0f, 1f);
                heights[x][z] = MathUtils.lerp(teeSafety, protectedHeight, TerrainUtils.smoothstep(teeT));
            }
        }
        if (spec.useMogulNoise) {
            PerfLog.log("generateHeightMap cell loop [" + SIZE_X + "x" + SIZE_Z + "=" + (SIZE_X * SIZE_Z) + " cells, mogul getDistToPath r=18 per cell]", tCellLoop);
        }
        ensureGreenAboveWater(heights, greenBuf, gCX, gCZ);
    }

    /**
     * Post-generation check: if any part of the green sits below the water level,
     * flatten the undulations (blending toward the mean green height) and raise the
     * entire green area until it clears the water surface.
     *
     * Large undulation scales can cause wave troughs to constructively interfere and
     * dip below water on maps like Whistling Isles (waterLevel=0) or Crater Fields.
     */
    private void ensureGreenAboveWater(float[][] heights, boolean[][] greenBuf, int gCX, int gCZ) {
        int SIZE_X = heights.length, SIZE_Z = heights[0].length;
        float waterThreshold = data.getWaterLevel() + 0.05f;

        float minGreenH = Float.MAX_VALUE;
        float sumGreenH = 0f;
        int greenCount = 0;
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                if (greenBuf[x][z]) {
                    float h = heights[x][z];
                    if (h < minGreenH) minGreenH = h;
                    sumGreenH += h;
                    greenCount++;
                }
            }
        }
        if (greenCount == 0 || minGreenH >= waterThreshold) return;

        float meanGreenH = sumGreenH / greenCount;
        float deficit = waterThreshold - minGreenH;

        // Flatten aggressiveness scales with deficit: gentle flattening for small issues,
        // stronger for large deficits (caps at ~65% reduction in peak-to-trough variation).
        float flattenT = MathUtils.clamp(deficit * 0.4f, 0f, 0.65f);

        Gdx.app.log("GENERATOR", String.format(
            "Green below water (min=%.2f threshold=%.2f deficit=%.2f flattenT=%.2f) — correcting",
            minGreenH, waterThreshold, deficit, flattenT));

        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                float distGreen = Vector3.dst(x, z, 0, gCX, gCZ, 0);
                float outerMask = (float) Math.pow(1.0f - MathUtils.clamp(distGreen / 94.0f, 0f, 1f), 4.0f);
                if (outerMask < 0.001f) continue;
                // Full correction strength inside the green boundary, fading with the
                // standard undulation mask outside — prevents a hard seam at the green edge.
                float correctionMask = greenBuf[x][z] ? 1.0f : outerMask;
                // Flatten: blend undulating surface toward the mean green height
                heights[x][z] = MathUtils.lerp(heights[x][z], meanGreenH, flattenT * correctionMask);
                // Lift: raise above water level
                heights[x][z] += deficit * correctionMask;
            }
        }
    }

    /**
     * Blurs heights within the fairway path and a surrounding buffer zone.
     * Multiple passes of 3x3 box blur create a smooth gradient from flattened
     * fairway into the surrounding rough — no cliff edges.
     */
    private void smoothFairwayArea(float[][] heights, boolean[][] pathMask, int bufferRadius, int passes) {
        int W = heights.length, H = heights[0].length;

        // Mark zone: all pathMask cells + cells within bufferRadius of one
        boolean[][] zone = new boolean[W][H];
        for (int x = 0; x < W; x++) {
            for (int z = 0; z < H; z++) {
                if (!pathMask[x][z]) continue;
                for (int dx = -bufferRadius; dx <= bufferRadius; dx++) {
                    int nx = x + dx;
                    if (nx < 0 || nx >= W) continue;
                    for (int dz = -bufferRadius; dz <= bufferRadius; dz++) {
                        int nz = z + dz;
                        if (nz >= 0 && nz < H) zone[nx][nz] = true;
                    }
                }
            }
        }

        float[][] temp = new float[W][H];
        for (int p = 0; p < passes; p++) {
            for (int x = 0; x < W; x++) {
                for (int z = 0; z < H; z++) {
                    if (!zone[x][z]) { temp[x][z] = heights[x][z]; continue; }
                    float sum = 0f; int count = 0;
                    for (int dx = -1; dx <= 1; dx++) {
                        int nx = x + dx;
                        if (nx < 0 || nx >= W) continue;
                        for (int dz = -1; dz <= 1; dz++) {
                            int nz = z + dz;
                            if (nz >= 0 && nz < H) { sum += heights[nx][nz]; count++; }
                        }
                    }
                    temp[x][z] = sum / count;
                }
            }
            for (int x = 0; x < W; x++) System.arraycopy(temp[x], 0, heights[x], 0, H);
        }
    }

    private float calculateBaseElevation(float zNorm, float buffer, float safety, boolean isElevated, boolean useCliffElevation) {
        if (zNorm <= buffer) return safety;

        float climbNorm = (zNorm - buffer) / (1.0f - buffer);
        float slopedElevation;

        if (useCliffElevation) {
            float sigmoid = 1f / (1f + (float) Math.exp(-100.0f * (climbNorm - 0.005f)));
            slopedElevation = MathUtils.lerp(safety, data.getGreenHeight(), sigmoid);
        } else {
            float curveStep = 1.0f - (float) Math.pow(1.0f - climbNorm, 2.5f);
            slopedElevation = MathUtils.lerp(safety, data.getGreenHeight(), curveStep);
        }

        boolean isPathDependent = data.getTerrainAlgorithm() == LevelData.TerrainAlgorithm.RAISED_FAIRWAY
                || data.getTerrainAlgorithm() == LevelData.TerrainAlgorithm.SUNKEN_FAIRWAY;
        return isPathDependent ? (isElevated ? slopedElevation : safety) : slopedElevation;
    }

    private float calculateNoise(int x, int z, boolean[][] pathMask, boolean useMogulNoise) {
        if (useMogulNoise) {
            return processor.calculateMogulNoise(x, z, SCALE, off1, off2, data.getHillFrequency(), data.getUndulation(), data.getMaxHeight());
        }
        return calculateHeightNoise(x, z, data.getHillFrequency(), data.getUndulation(), data.getMaxHeight(), data.getTerrainAlgorithm());
    }

    private void applyPostProcessing(Terrain.TerrainType[][] map, float[][] h, List<Monolith> m, List<Tree> t,
                                      int gX, int gZ, Vector3 teeP, Vector3 holeP,
                                      boolean[][] gBuf, boolean isPathDependent) {
        int SIZE_X = map.length;
        int SIZE_Z = map[0].length;

        if (!Float.isNaN(spec.waterLevelOverride)) {
            data.setWaterLevel(spec.waterLevelOverride);
        }

        long tArch = PerfLog.now();
        switch (spec.terrainFeature) {
            case TABLE_MOUNTAIN:
                tableMountainGenerator.apply(map, h, gX, gZ);
                break;
            case BADLANDS:
                badlandsGenerator.apply(map, h);
                break;
            case CRATERS:
                this.craters = craterGenerator.generateCraterField(map, h,
                        (int) (SIZE_Z * spec.craterDensityPerLength) + rng.nextInt(spec.craterCountVariance));
                break;
            case BEACH_BLUFFS:
                beachBluffsGenerator.generateBeachBLuffs(map, h, gX, gZ, -2f);
                break;
            case WHISTLING_ISLES:
                whistlingIslesGenerator.generateWhistlingIsles(map, h, gX, gZ, data.getWaterLevel());
                break;
            case CENOTES:
                cenoteGenerator.generatePlungeCenotes(map, h, data.getWaterLevel(), 30.0f);
                cenoteGenerator.generateRoughCenotes(map, h, data.getWaterLevel());
                break;
            case VINEYARDS:
                vineyardsGenerator.generateVineyards(h, map, rng, data.getTeeHeight() + 2.0f, 4.0f, 0.12f);
                break;
            case CLIPPERTON_ROCK:
                clippertonRockGenerator.generateClippertonRock(map, h, gX, gZ, data.getWaterLevel());
                break;
            case OASIS_DUNES:
                oasisDunesGenerator.generateOasisDunes(map, h, gX, gZ,
                        (int)(SIZE_X * spec.teeXFraction), (int)(SIZE_Z * 0.05f));
                break;
            case FOREST_EDGE:
                woodlandEdgeGenerator.generate(map, h, teeP, holeP);
                break;
            case STONE_RUN:
                stoneRunGenerator.generateStoneRun(map, h);
                break;
            case CYPRESS_BAYOU:
                cypressBayouGenerator.generateCypressBayou(map, h, gX, gZ, data.getWaterLevel());
                break;
            case GOLDSMITH_BOWL:
                goldsmithBowlGenerator.generateBowl(map, h, gX, gZ);
                break;
            case DOGLEG_RIVER:
                doglegRiverGenerator.generate(map, h, gX, gZ);
                doglegRiverGenerator.placeCornerTrees(map, h, t);
                break;
            case SPIRE_VALLEY:
                spireValleyGenerator.apply(map, h, gX, gZ);
                break;
            case BUDGIE_DOCKS:
                budgieDocksGenerator.apply(map, h, gX, gZ, m, t);
                break;
            case BUSH_WORLD:
                bushWorldGenerator.generate(map, h);
                break;
            case NONE:
            default:
                break;
        }
        PerfLog.log("archetype-specific generator", tArch);

        // ── 50/50 horizontal flip for maps with fixed-orientation generators ──────
        // BUDGIE_DOCKS and DOGLEG_RIVER are always generated in one canonical orientation
        // (green right / tee right respectively). A seed-deterministic flip mirrors the
        // entire map so both handedness variants appear without duplicating generator logic.
        mapWasFlipped = false;
        if (spec.terrainFeature == ArchetypeSpec.TerrainFeature.BUDGIE_DOCKS ||
                spec.terrainFeature == ArchetypeSpec.TerrainFeature.DOGLEG_RIVER) {
            if (new Random(data.getSeed() ^ 0x52F14A0BL).nextBoolean()) {
                flipMapHorizontal(map, h, m, t, SIZE_X, SIZE_Z);
                gX = SIZE_X - 1 - gX;
                mapWasFlipped = true;
            }
        }

        float water = data.getWaterLevel();

        long tBunker = PerfLog.now();
        if (spec.terrainFeature == ArchetypeSpec.TerrainFeature.TABLE_MOUNTAIN
                || spec.terrainFeature == ArchetypeSpec.TerrainFeature.BADLANDS) {
            bunkerGenerator.setGreensideBunkerRatio(1.0f);
        }
        bunkerGenerator.generateBunkers(map, h, data.getnBunkers(), data.getBunkerDepth(), gX, gZ, teeP, bunkerRecords, water);
        PerfLog.log("generateBunkers", tBunker);

        if (data.getTerrainAlgorithm() == LevelData.TerrainAlgorithm.RAISED_FAIRWAY) {
            long tOffset = PerfLog.now();
            applyPathOffset(map, h, 25.0f, gBuf);
            terrainPassApplier.tagChasmWalls(map);
            PerfLog.log("applyPathOffset+tagChasmWalls (RAISED)", tOffset);
        } else if (data.getTerrainAlgorithm() == LevelData.TerrainAlgorithm.SUNKEN_FAIRWAY) {
            long tOffset = PerfLog.now();
            applyPathOffset(map, h, -40.0f, gBuf);
            terrainPassApplier.tagChasmWalls(map);
            water = (Math.min(data.getTeeHeight() + 0.2f, data.getGreenHeight()) - 35.0f) - 10.0f;
            data.setWaterLevel(water);
            PerfLog.log("applyPathOffset+tagChasmWalls (SUNKEN)", tOffset);
        }

        long tSmooth = PerfLog.now();
        terrainPassApplier.smoothGreenBorders(map, h, isPathDependent, spec.smoothRoughAtGreenBorder);
        PerfLog.log("smoothGreenBorders", tSmooth);

        long tCoast = PerfLog.now();
        // BUDGIE_DOCKS: park sits at plazaH=0 with water at -0.5; the buffer would
        // convert all park FAIRWAY cells to rough, so skip it for this archetype.
        if (spec.terrainFeature != ArchetypeSpec.TerrainFeature.BUDGIE_DOCKS) {
            coastlineGenerator.applyFairwayWaterBuffer(map, h, water, 3.0f);
        }
        PerfLog.log("applyFairwayWaterBuffer", tCoast);

        long tStone = PerfLog.now();
        coastlineGenerator.applySlopeBasedStone(map, h, 0.35f);
        PerfLog.log("applySlopeBasedStone", tStone);

        long tDeepRough = PerfLog.now();
        terrainPassApplier.applyDeepRoughPass(map);
        PerfLog.log("applyDeepRoughPass", tDeepRough);

        if (spec.sandPassCoverage > 0f) {
            long tSand = PerfLog.now();
            terrainPassApplier.applySandPass(map, spec.sandPassCoverage);
            PerfLog.log("applySandPass", tSand);
        }

        if (spec.roughToStone) {
            long tRock = PerfLog.now();
            terrainPassApplier.applyRoughToStonePass(map);
            PerfLog.log("roughToStone", tRock);
        }

        if (data.getMudHeight() > -99f) {
            long tMud = PerfLog.now();
            terrainPassApplier.applyMudPass(map, h, water);
            PerfLog.log("applyMudPass", tMud);
        }

        if (spec.flattenGreen) {
            long tFlatten = PerfLog.now();
            greenIsTiered = greenTierCount >= 2;
            if (greenIsTiered) {
                // Slope direction re-detected on partially-preserved terrain (getFinalRaw ran with reduced strength).
                float[] slope = detectGreenSlope(h, gX, gZ, data.getGreenRadius());
                applyTieredGreen(map, h, gX, gZ, slope[1], slope[2], greenTierCount);
                Gdx.app.log("GreenTiers", greenTierCount + " tiers (pre-flatten slopeMag=" + String.format("%.3f", preFlattenSlopeMag) + ")");
            } else {
                flattenGreenSurface(map, h, gX, gZ);
                Gdx.app.log("GreenTiers", "Flat (pre-flatten slopeMag=" + String.format("%.3f", preFlattenSlopeMag) + ")");
            }
            applyGreenUndulations(map, h, gX, gZ);
            PerfLog.log("greenFlatten+undulations", tFlatten);
        }

        if (spec.terrainFeature == ArchetypeSpec.TerrainFeature.CENOTES) {
            cenoteGenerator.applyCenoteGreen(map, h, gX, gZ, data.getGreenRadius(), data.getWaterLevel());
        }

        long tTrees = PerfLog.now();
        finalizePositionsAndTrees(map, h, teeP, holeP, t, m, gX, gZ, water);
        PerfLog.log("finalizePositionsAndTrees", tTrees);

        if (spec.spawnMonoliths) {
            long tMono = PerfLog.now();
            generateMonolithPlains(map, h, m, gX, gZ);
            PerfLog.log("generateMonolithPlains", tMono);
        }
    }

    private void finalizePositionsAndTrees(Terrain.TerrainType[][] map, float[][] heights,
                                            Vector3 teeP, Vector3 holeP,
                                            List<Tree> trees, List<Monolith> monoliths,
                                            int gX, int gZ, float water) {
        int SIZE_X = map.length, SIZE_Z = map[0].length;
        int teeZ = (int) (SIZE_Z * 0.05f);
        int rawTeeCell = (budgieDocksGenerator != null && budgieDocksGenerator.getCorrectedTeeCellX() >= 0)
                ? budgieDocksGenerator.getCorrectedTeeCellX()
                : (int)(SIZE_X * spec.teeXFraction);
        int teeX = mapWasFlipped ? SIZE_X - 1 - rawTeeCell : rawTeeCell;
        teeP.set((teeX * SCALE) - (SIZE_X * SCALE / 2f), heights[teeX][teeZ] + 0.2f, (teeZ * SCALE) - (SIZE_Z * SCALE / 2f));

        final float MAX_PIN_SLOPE = 0.03f;
        final int   PIN_ATTEMPTS  = 10;

        // For CYPRESS_BAYOU par-3: bias the pin toward the direction from the tee
        // through the obstruction tree, so the flag is "tucked behind" the tree
        // rather than sitting in a direct straight-line fairway shot.
        float preferredPinAngle = Float.NaN;
        if (spec.terrainFeature == ArchetypeSpec.TerrainFeature.CYPRESS_BAYOU && data.getPar() == 3) {
            int ox = cypressBayouGenerator.getObstructionTreeX();
            int oz = cypressBayouGenerator.getObstructionTreeZ();
            if (ox >= 0 && oz >= 0) {
                // Angle from tee toward the obstruction tree in the XZ grid plane
                preferredPinAngle = MathUtils.atan2(oz - teeZ, ox - teeX);
            }
        }

        int   bestFlagX = gX, bestFlagZ = gZ;
        float bestSlope = Float.MAX_VALUE;

        for (int attempt = 0; attempt < PIN_ATTEMPTS; attempt++) {
            float angle;
            if (Float.isNaN(preferredPinAngle)) {
                angle = rng.nextFloat() * MathUtils.PI * 2;
            } else if (attempt == 0) {
                // Seed the first candidate exactly on the tee→tree sightline so there
                // is always at least one guaranteed-occluded position in the pool.
                angle = preferredPinAngle;
            } else {
                // ±25° spread — the lateral offset at the green stays within the
                // foliage shadow (radius 7.2 cells) of the obstruction tree at all
                // valid par-3 Cypress Bayou distances (230–268 yards).
                angle = preferredPinAngle + (rng.nextFloat() - 0.5f) * MathUtils.degRad * 50f;
            }
            float dist  = rng.nextFloat() * (data.getGreenRadius() * spec.maxHoleFraction);
            int   cx    = MathUtils.clamp(gX + (int)(MathUtils.cos(angle) * dist), 1, SIZE_X - 2);
            int   cz    = MathUtils.clamp(gZ + (int)(MathUtils.sin(angle) * dist), 1, SIZE_Z - 2);

            // Central-difference gradient magnitude (height units per cell = % slope)
            float gx    = (heights[cx + 1][cz] - heights[cx - 1][cz]) * 0.5f;
            float gz    = (heights[cx][cz + 1] - heights[cx][cz - 1]) * 0.5f;
            float slope = (float) Math.sqrt(gx * gx + gz * gz);

            if (slope < bestSlope) {
                bestSlope = slope;
                bestFlagX = cx;
                bestFlagZ = cz;
            }
            if (slope <= MAX_PIN_SLOPE) {
                Gdx.app.log("PinPlacement", "Legal pin on attempt " + (attempt + 1) + ", slope=" + String.format("%.3f", slope));
                break;
            }
        }

        if (bestSlope > MAX_PIN_SLOPE) {
            Gdx.app.log("PinPlacement", "No legal pin after " + PIN_ATTEMPTS + " attempts, flattest slope=" + String.format("%.3f", bestSlope));
        }

        holeP.set((bestFlagX * SCALE) - (SIZE_X * SCALE / 2f), heights[bestFlagX][bestFlagZ], (bestFlagZ * SCALE) - (SIZE_Z * SCALE / 2f));

        treePlacer.place(map, heights, trees, teeZ, teeX, water, gX, gZ);
        if (bushWorldGenerator != null) {
            bushWorldGenerator.placeHotspotTrees(map, heights, trees, teeX);
        }
    }

    private void generateMonolithPlains(Terrain.TerrainType[][] map, float[][] heights, List<Monolith> monoliths, int gX, int gZ) {
        int SIZE_X = map.length, SIZE_Z = map[0].length;
        int spawnAttempts = (int) (SIZE_Z * 2.5f);
        float maxDist = (float) Math.sqrt(Math.pow(SIZE_X, 2) + Math.pow(SIZE_Z, 2));

        for (int i = 0; i < spawnAttempts; i++) {
            int x = rng.nextInt(SIZE_X), z = rng.nextInt(SIZE_Z);
            if (map[x][z] == Terrain.TerrainType.GREEN || map[x][z] == Terrain.TerrainType.FRINGE || map[x][z] == Terrain.TerrainType.TEE) continue;

            float distToGreen = Vector3.dst(x, z, 0, gX, gZ, 0);
            float p = MathUtils.clamp(1.0f - (distToGreen / maxDist), 0f, 1f);
            float prob = TerrainUtils.smoothstep(p);

            if (rng.nextFloat() < (prob * MONOLITH_SPAWN_CHANCE)) {
                monoliths.add(new Monolith((x * SCALE) - (SIZE_X * SCALE / 2f), heights[x][z] - MONOLITH_UNDERGROUND_OFFSET, (z * SCALE) - (SIZE_Z * SCALE / 2f), 2.0f, 18.0f, 8.0f, rng.nextFloat() * 360f));
            }
        }
    }

    /**
     * Mirrors the map, heights, monoliths, and trees horizontally (across the centre X axis).
     * Called for BUDGIE_DOCKS and DOGLEG_RIVER to produce two handedness variants from a
     * single canonical generator orientation. All subsequent passes (bunkers, trees, etc.)
     * run on the already-flipped terrain so they naturally land in the correct positions.
     */
    private void flipMapHorizontal(Terrain.TerrainType[][] map, float[][] heights,
                                    List<Monolith> monoliths, List<Tree> trees,
                                    int SIZE_X, int SIZE_Z) {
        for (int x = 0; x < SIZE_X / 2; x++) {
            int mx = SIZE_X - 1 - x;
            for (int z = 0; z < SIZE_Z; z++) {
                Terrain.TerrainType tmp = map[x][z]; map[x][z] = map[mx][z]; map[mx][z] = tmp;
                float th = heights[x][z]; heights[x][z] = heights[mx][z]; heights[mx][z] = th;
            }
        }
        // Mirror world X of all objects placed by the archetype generator.
        // Each class rebuilds its ModelInstance.transform so the rendered mesh moves too.
        for (Monolith mo : monoliths) mo.flipX();
        for (Tree    tr : trees)     tr.flipX();
    }

    private void applyPathOffset(Terrain.TerrainType[][] map, float[][] heights, float amount, boolean[][] greenBuffer) {
        int SIZE_X = map.length, SIZE_Z = map[0].length;
        boolean[][] isPathMask = getPathMask(map);
        final float RAMP_WIDTH = 12.0f;

        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                if (isPathMask[x][z] || greenBuffer[x][z]) heights[x][z] += amount;
            }
        }

        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                if (!isPathMask[x][z] && !greenBuffer[x][z]) {
                    float dist = getDistanceToPath(x, z, isPathMask, RAMP_WIDTH);
                    if (dist < RAMP_WIDTH) {
                        float targetDroppedHeight = heights[x][z];
                        float closestDistSq = Float.MAX_VALUE;
                        int range = (int) RAMP_WIDTH + 1;

                        for (int ix = x - range; ix <= x + range; ix++) {
                            for (int iz = z - range; iz <= z + range; iz++) {
                                if (ix >= 0 && ix < SIZE_X && iz >= 0 && iz < SIZE_Z && isPathMask[ix][iz]) {
                                    float dSq = (x - ix) * (x - ix) + (z - iz) * (z - iz);
                                    if (dSq < closestDistSq) {
                                        closestDistSq = dSq;
                                        targetDroppedHeight = heights[ix][iz];
                                    }
                                }
                            }
                        }
                        float t = MathUtils.clamp(dist / RAMP_WIDTH, 0f, 1f);
                        float smoothT = TerrainUtils.smoothstep(t);
                        heights[x][z] = MathUtils.lerp(targetDroppedHeight, heights[x][z], smoothT);
                    }
                }
            }
        }
    }

    private boolean[][] createGreenBuffer(Terrain.TerrainType[][] map) {
        int SIZE_X = map.length, SIZE_Z = map[0].length;
        boolean[][] buffer = new boolean[SIZE_X][SIZE_Z];
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                if (map[x][z] == Terrain.TerrainType.GREEN || map[x][z] == Terrain.TerrainType.FRINGE) {
                    for (int dx = -2; dx <= 2; dx++) {
                        for (int dz = -2; dz <= 2; dz++) {
                            int nx = x + dx, nz = z + dz;
                            if (nx >= 0 && nx < SIZE_X && nz >= 0 && nz < SIZE_Z && map[nx][nz] != Terrain.TerrainType.GREEN && map[nx][nz] != Terrain.TerrainType.FRINGE) {
                                buffer[nx][nz] = true;
                            }
                        }
                    }
                }
            }
        }
        return buffer;
    }

    private float getFinalRaw(float dG, float pR, float rH, int tierCount) {
        float t = MathUtils.clamp(dG / pR, 0f, 1f);
        float blend = (float) Math.pow(TerrainUtils.smoothstep(t), 2);
        // flattenStrength=1 → full pull to greenHeight (flat green); lower values preserve natural slope for tiers.
        float flattenStrength = tierCount == 3 ? 0.15f : tierCount == 2 ? 0.35f : 1.0f;
        float fullyFlattened = MathUtils.lerp(data.getGreenHeight(), rH, blend);
        return MathUtils.lerp(fullyFlattened, rH, 1f - flattenStrength);
    }

    private boolean[][] getPathMask(Terrain.TerrainType[][] map) {
        int SIZE_X = map.length, SIZE_Z = map[0].length;
        boolean[][] mask = new boolean[SIZE_X][SIZE_Z];
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                Terrain.TerrainType t = map[x][z];
                mask[x][z] = (t == Terrain.TerrainType.FAIRWAY || t == Terrain.TerrainType.GREEN || t == Terrain.TerrainType.FRINGE || t == Terrain.TerrainType.TEE);
            }
        }
        return mask;
    }

    private float getDistanceToPath(int x, int z, boolean[][] mask, float maxDist) {
        float minDistSq = maxDist * maxDist;
        int range = (int) maxDist + 1;
        for (int ix = x - range; ix <= x + range; ix++) {
            for (int iz = z - range; iz <= z + range; iz++) {
                if (ix >= 0 && ix < mask.length && iz >= 0 && iz < mask[0].length && mask[ix][iz]) {
                    float dSq = (x - ix) * (x - ix) + (z - iz) * (z - iz);
                    if (dSq < minDistSq) minDistSq = dSq;
                }
            }
        }
        return (float) Math.sqrt(minDistSq);
    }

    private void mapStandardFeatures(Terrain.TerrainType[][] map, float[][] heights, int gX, int gZ, boolean isIsland) {
        int SIZE_X = map.length, SIZE_Z = map[0].length;
        int teeCenterX = (int)(SIZE_X * spec.teeXFraction), teeCenterZ = (int) (SIZE_Z * 0.05f);
        float fWidth = data.getMaxFairwayWidth();
        for (int z = 0; z < SIZE_Z; z++) {
            for (int x = 0; x < SIZE_X; x++) {
                map[x][z] = Terrain.TerrainType.ROUGH;
                if (Math.abs(x - teeCenterX) < 7 && Math.abs(z - teeCenterZ) < 6) map[x][z] = Terrain.TerrainType.TEE;
                else {
                    GreenHelper.applySingleTileGreen(map, x, z, gX, gZ, data.getGreenRadius(), off1);
                }
            }
        }
        if (!spec.skipFairway) {
            if (data.getMinFairwayWidth() <= 0) processor.generateSegmentedFairway(map, gX, gZ, fWidth);
            else processor.generateContinuousFairway(map, gX, gZ, fWidth, data.getMinFairwayWidth(), data.getFairwayWiggle(), isIsland, data.getTerrainAlgorithm() == LevelData.TerrainAlgorithm.SUNKEN_FAIRWAY);
        }
    }

    private float calculateHeightNoise(int x, int z, float freq, float und, float maxH, LevelData.TerrainAlgorithm algo) {
        float wX = x * SCALE + off1, wZ = z * SCALE + off2;
        return switch (algo) {
            case MULTI_WAVE -> processor.generateMultiWaveNoise(wX, wZ, freq) * und * maxH * 2.5f;
            case TERRACED ->
                    Math.signum(processor.generateMultiWaveNoise(wX, wZ, freq)) * (float) Math.pow(Math.abs(processor.generateMultiWaveNoise(wX, wZ, freq)), 0.4f) * und * maxH * 2.5f;
            case MOUNDS ->
                    (float) Math.pow(Math.abs(processor.generateMultiWaveNoise(wX, wZ, freq)), 1.5f) * und * maxH * 4.0f;
            case RAISED_FAIRWAY, SUNKEN_FAIRWAY ->
                    processor.generateMultiWaveNoise(wX, wZ, freq * 0.5f) * und * maxH * 1.5f;
            case CRAGGY_RIDGES -> {
                float noise = processor.generateMultiWaveNoise(wX, wZ, freq);
                yield (1.0f - Math.abs(noise)) * und * maxH * 3.0f;
            }
            case DUNES -> {
                float noise = processor.generateMultiWaveNoise(wX, wZ, freq);
                yield Math.signum(noise) * (noise * noise) * und * maxH * 3.5f;
            }
            case ROLLING_DUNES -> {
                float slowFreq = freq * 0.3f;
                float noise = processor.generateMultiWaveNoise(wX, wZ, slowFreq);
                yield Math.signum(noise) * (float) Math.pow(Math.abs(noise), 1.5f) * und * maxH * 3.5f;
            }
            case PLATEAU -> {
                float noise = processor.generateMultiWaveNoise(wX, wZ, freq);
                float shelf = MathUtils.clamp(noise * 2.0f, -0.5f, 0.5f);
                yield shelf * und * maxH * 4.0f;
            }
            default -> (MathUtils.sin(wX * freq) * 2.0f + MathUtils.cos(wZ * freq * 0.6f) * 1.7f) * und * maxH;
        };
    }

    /** Samples 8 compass points at {@code sampleR} from the green centre to find the dominant hillside direction. */
    private float[] detectGreenSlope(float[][] h, int gX, int gZ, float sampleR) {
        int   SIZE_X  = h.length, SIZE_Z = h[0].length;
        float slopeX = 0f, slopeZ = 0f;
        for (int i = 0; i < 8; i++) {
            float ang = i * MathUtils.PI / 4f;
            int sx = MathUtils.clamp((int)(gX + MathUtils.cos(ang) * sampleR), 0, SIZE_X - 1);
            int sz = MathUtils.clamp((int)(gZ + MathUtils.sin(ang) * sampleR), 0, SIZE_Z - 1);
            slopeX += MathUtils.cos(ang) * h[sx][sz];
            slopeZ += MathUtils.sin(ang) * h[sx][sz];
        }
        slopeX /= 8f;
        slopeZ /= 8f;
        float slopeMag = (float) Math.sqrt(slopeX * slopeX + slopeZ * slopeZ);
        float nx = slopeMag > 0.01f ? slopeX / slopeMag : 1f;
        float nz = slopeMag > 0.01f ? slopeZ / slopeMag : 0f;
        return new float[]{ slopeMag, nx, nz };
    }

    /** Standard single-level flatten: snaps GREEN cells to greenH, blends surroundings back to natural terrain. */
    private void flattenGreenSurface(Terrain.TerrainType[][] map, float[][] h, int gX, int gZ) {
        float greenH      = data.getGreenHeight();
        float greenR      = data.getGreenRadius();
        float falloffEdge = greenR * 2.0f;
        int   SIZE_X      = map.length, SIZE_Z = map[0].length;
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                if (map[x][z] == Terrain.TerrainType.GREEN) {
                    h[x][z] = greenH;
                } else {
                    float dist = (float) Math.sqrt((x - gX) * (x - gX) + (z - gZ) * (z - gZ));
                    if (dist < falloffEdge) {
                        float t = TerrainUtils.smoothstep(MathUtils.clamp((dist - greenR) / greenR, 0f, 1f));
                        h[x][z] = MathUtils.lerp(greenH, h[x][z], t);
                    }
                }
            }
        }
    }

    /**
     * Carves GREEN cells into N flat terraces that follow the natural hillside.
     *
     * Unlike flattenGreenSurface, the surrounding terrain is left completely untouched.
     * Tier heights are derived from the actual average heights of the green cells in each
     * tier zone, so the platforms sit naturally on the hillside rather than fighting it.
     * A smoothstep ramp with an organic sine-warped boundary connects adjacent tiers.
     * A small radial fade in the outer 15% of the green eases the edge into natural terrain.
     */
    private void applyTieredGreen(Terrain.TerrainType[][] map, float[][] h,
                                   int gX, int gZ, float nx, float nz, int tiers) {
        float greenR         = data.getGreenRadius();
        final float TRANS_W  = 7.0f;
        final float WARP_AMP = 5.5f;
        final float WARP_FREQ = 0.11f;
        int SIZE_X = map.length, SIZE_Z = map[0].length;

        float[] warpPhases = new float[tiers - 1];
        for (int i = 0; i < warpPhases.length; i++) warpPhases[i] = rng.nextFloat() * MathUtils.PI2;

        // ── Pass 1: find projection range of all GREEN cells ──────────────
        float minProj = Float.MAX_VALUE, maxProj = -Float.MAX_VALUE;
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                if (map[x][z] != Terrain.TerrainType.GREEN) continue;
                float proj = (x - gX) * nx + (z - gZ) * nz;
                if (proj < minProj) minProj = proj;
                if (proj > maxProj) maxProj = proj;
            }
        }
        if (maxProj - minProj < 1f) return;

        // Evenly-spaced tier boundaries along the slope direction.
        float[] boundaries = new float[tiers - 1];
        for (int i = 0; i < boundaries.length; i++)
            boundaries[i] = minProj + (maxProj - minProj) * (i + 1f) / tiers;

        // ── Pass 2: average height per tier (excluding transition zones) ──
        float[] tierSum = new float[tiers];
        int[]   tierCnt = new int[tiers];
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                if (map[x][z] != Terrain.TerrainType.GREEN) continue;
                float proj = (x - gX) * nx + (z - gZ) * nz;
                float perp = (x - gX) * (-nz) + (z - gZ) * nx;
                int tier = getTierIndex(proj, perp, boundaries, WARP_AMP, WARP_FREQ, warpPhases, TRANS_W);
                if (tier >= 0) { tierSum[tier] += h[x][z]; tierCnt[tier]++; }
            }
        }
        float[] tierHeights = new float[tiers];
        for (int i = 0; i < tiers; i++)
            tierHeights[i] = tierCnt[i] > 0 ? tierSum[i] / tierCnt[i] : data.getGreenHeight();

        // Log raw averages before any adjustment (useful for diagnosing floor/gap behaviour).
        StringBuilder rawSb = new StringBuilder("raw tier averages: ");
        for (int i = 0; i < tiers; i++) rawSb.append(String.format("%.2f", tierHeights[i])).append(i < tiers-1 ? " / " : "");
        Gdx.app.log("GreenTiers", rawSb.toString());

        // ── Water floor: lift all tiers uniformly so the lowest is never within 2 units of water.
        // This guards against undulations (halved scale ≈ ±1.5 max) pulling the bottom tier under.
        float minTierH = Float.MAX_VALUE;
        for (float th : tierHeights) minTierH = Math.min(minTierH, th);
        float waterFloor = data.getWaterLevel() + 2.0f;
        if (minTierH < waterFloor) {
            float lift = waterFloor - minTierH;
            for (int i = 0; i < tiers; i++) tierHeights[i] += lift;
        }

        // ── Gap clamping: anchor-lower pass (bottom-to-top), only the upper tier moves.
        // The mid-point approach used previously moved both endpoints, causing each
        // subsequent pair correction to re-expand the gap in the already-fixed pair above.
        final float MIN_TIER_GAP = 0.5f;
        final float MAX_TIER_GAP = 1.0f;
        for (int i = 0; i < tiers - 1; i++) {
            float gap  = tierHeights[i + 1] - tierHeights[i];
            float sign = gap >= 0 ? 1f : -1f;
            tierHeights[i + 1] = tierHeights[i] + sign * MathUtils.clamp(Math.abs(gap), MIN_TIER_GAP, MAX_TIER_GAP);
        }

        StringBuilder sb = new StringBuilder(tiers + " tiers — heights: ");
        for (int i = 0; i < tiers; i++) sb.append(String.format("%.2f", tierHeights[i])).append(i < tiers-1 ? " / " : "");
        Gdx.app.log("GreenTiers", sb.toString());

        // ── Pass 3 + 4: unified distance-based height blend ──────────────────
        // Both FRINGE cells and adjacent outer (ROUGH/FAIRWAY/SAND) cells use the
        // same metric — distance to nearest GREEN cell, normalised by totalBlend —
        // so the blend is continuous across the fringe/outer boundary (no cliff/moat).
        //
        // totalBlend controls how far the transition extends beyond the green edge:
        //   fringeW        ≈ greenR/10 — the strict FRINGE band
        //   greenR * 0.4f  — additional blend into adjacent rough/fairway
        // At minDistToGreen=0 (green boundary): edgeFade=0 → fully tierH
        // At minDistToGreen=totalBlend (outer edge): edgeFade=1 → fully natural
        float fringeW    = greenR / 10f;
        float totalBlend = greenR * 1.0f;   // total transition radius (fringe + outer blend)
        int   searchR    = (int)(totalBlend + 2);

        // Pass 3: GREEN and FRINGE cells
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                boolean isGreen  = map[x][z] == Terrain.TerrainType.GREEN;
                boolean isFringe = map[x][z] == Terrain.TerrainType.FRINGE;
                if (!isGreen && !isFringe) continue;

                float proj  = (x - gX) * nx + (z - gZ) * nz;
                float perp  = (x - gX) * (-nz) + (z - gZ) * nx;
                float tierH = computeBlendedTierHeight(proj, perp, boundaries, tierHeights,
                                                       WARP_AMP, WARP_FREQ, warpPhases, TRANS_W);
                if (isGreen) {
                    h[x][z] = tierH;
                } else {
                    // Find distance to nearest GREEN cell; cap at totalBlend.
                    float minDist = totalBlend;
                    outer:
                    for (int dx = -searchR; dx <= searchR; dx++) {
                        for (int dz = -searchR; dz <= searchR; dz++) {
                            int sx = x + dx, sz = z + dz;
                            if (sx < 0 || sx >= SIZE_X || sz < 0 || sz >= SIZE_Z) continue;
                            if (map[sx][sz] == Terrain.TerrainType.GREEN) {
                                float d = (float) Math.sqrt(dx * dx + dz * dz);
                                if (d < minDist) { minDist = d; }
                                if (minDist <= 1f) break outer;
                            }
                        }
                    }
                    float edgeFade = TerrainUtils.smoothstep(MathUtils.clamp(minDist / totalBlend, 0f, 1f));
                    h[x][z] = MathUtils.lerp(tierH, h[x][z], edgeFade);
                }
            }
        }

        // Pass 4: outer non-green cells within totalBlend of the green boundary.
        // Same formula as the FRINGE branch above — minDistToGreen / totalBlend —
        // so there is no step at the fringe/outer seam.
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                if (map[x][z] == Terrain.TerrainType.GREEN || map[x][z] == Terrain.TerrainType.FRINGE) continue;
                float dist = (float) Math.sqrt((x - gX) * (x - gX) + (z - gZ) * (z - gZ));
                // Generous early-out: actual smooth cutoff is minDistToGreen >= totalBlend below.
                // The extra fringeW margin ensures irregular green shapes don't get clipped.
                if (dist >= greenR + totalBlend + fringeW + 2) continue;

                float minDistToGreen = totalBlend;
                outerSearch:
                for (int dx = -searchR; dx <= searchR; dx++) {
                    for (int dz = -searchR; dz <= searchR; dz++) {
                        int sx = x + dx, sz = z + dz;
                        if (sx < 0 || sx >= SIZE_X || sz < 0 || sz >= SIZE_Z) continue;
                        if (map[sx][sz] == Terrain.TerrainType.GREEN) {
                            float d = (float) Math.sqrt(dx * dx + dz * dz);
                            if (d < minDistToGreen) {
                                minDistToGreen = d;
                                if (minDistToGreen <= 1f) break outerSearch;
                            }
                        }
                    }
                }
                if (minDistToGreen >= totalBlend) continue;

                float proj  = (x - gX) * nx + (z - gZ) * nz;
                float perp  = (x - gX) * (-nz) + (z - gZ) * nx;
                float tierH = computeBlendedTierHeight(proj, perp, boundaries, tierHeights, WARP_AMP, WARP_FREQ, warpPhases, TRANS_W);
                float edgeFade = TerrainUtils.smoothstep(MathUtils.clamp(minDistToGreen / totalBlend, 0f, 1f));
                h[x][z] = MathUtils.lerp(tierH, h[x][z], edgeFade);
            }
        }
    }

    /** Returns the tier index (0..N-1) for a cell, or -1 if the cell is in a transition zone. */
    private int getTierIndex(float proj, float perp, float[] boundaries,
                              float warpAmp, float warpFreq, float[] warpPhases, float transW) {
        float half = transW * 0.5f;
        int tier = 0;
        for (int i = 0; i < boundaries.length; i++) {
            float wb = boundaries[i] + warpAmp * MathUtils.sin(perp * warpFreq + warpPhases[i]);
            if (proj < wb - half) break;      // clearly below this boundary — stay in current tier
            if (proj < wb + half) return -1;  // in transition zone
            tier = i + 1;                     // clearly above — advance to next tier
        }
        return tier;
    }

    /** Returns the smoothly-blended height for a cell, handling N-tier transitions with organic warped boundaries. */
    private float computeBlendedTierHeight(float proj, float perp, float[] boundaries,
                                            float[] tierHeights, float warpAmp, float warpFreq,
                                            float[] warpPhases, float transW) {
        float half = transW * 0.5f;
        for (int i = 0; i < boundaries.length; i++) {
            float wb = boundaries[i] + warpAmp * MathUtils.sin(perp * warpFreq + warpPhases[i]);
            if (proj < wb - half) return tierHeights[i];
            if (proj < wb + half) {
                float t = TerrainUtils.smoothstep((proj - (wb - half)) / transW);
                return MathUtils.lerp(tierHeights[i], tierHeights[i + 1], t);
            }
        }
        return tierHeights[tierHeights.length - 1];
    }

    /**
     * Re-applies the green surface undulations (4-wave interference + tilt) to GREEN cells only,
     * after the flatten pass has reset them to a level base. The same wave parameters used in
     * generateHeightMap are reused so the surface texture is consistent with the surrounding fringe.
     */
    private void applyGreenUndulations(Terrain.TerrainType[][] map, float[][] h, int gX, int gZ) {
        float scale = greenIsTiered ? greenUndulationScale * 0.5f : greenUndulationScale;
        for (int x = 0; x < map.length; x++) {
            for (int z = 0; z < map[0].length; z++) {
                if (map[x][z] != Terrain.TerrainType.GREEN) continue;
                float distGreen = (float) Math.sqrt((x - gX) * (x - gX) + (z - gZ) * (z - gZ));
                float mask = (float) Math.pow(1.0f - MathUtils.clamp(distGreen / 94.0f, 0f, 1f), 4.0f);
                float tilt = (x - gX) * greenTiltDx + (z - gZ) * greenTiltDz;
                h[x][z] += (GreenHelper.calculateUndulation(x, z, greenWaveAngles, greenWaveOffsets, greenWaveFreqs, greenWaveAmps) * scale + tilt) * mask;
            }
        }
    }

    /** Logs min/max/spread of heights on GREEN cells — used to verify the flatten pass. */
    private void logGreenHeights(String tag, Terrain.TerrainType[][] map, float[][] h) {
        float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
        int count = 0;
        for (int x = 0; x < map.length; x++) {
            for (int z = 0; z < map[0].length; z++) {
                if (map[x][z] == Terrain.TerrainType.GREEN) {
                    if (h[x][z] < min) min = h[x][z];
                    if (h[x][z] > max) max = h[x][z];
                    count++;
                }
            }
        }
        Gdx.app.log("GREEN_FLATTEN", String.format("[%s] cells=%d  min=%.2f  max=%.2f  spread=%.2f  greenH=%.2f",
                tag, count, min, max, max - min, data.getGreenHeight()));
    }
}
