package com.gearygolf.golf.terrain;

import com.badlogic.gdx.math.MathUtils;
import com.gearygolf.golf.terrain.features.FeatureProcessor;
import com.gearygolf.golf.terrain.level.ArchetypeSpec;
import com.gearygolf.golf.terrain.level.LevelData;

import java.util.Random;

/**
 * Applies terrain-type post-processing passes (deep rough, sand, mud, smoothing, chasm walls).
 * Height geometry is not modified here except by {@link #smoothGreenBorders}. Package-private.
 */
final class TerrainPassApplier {

    private final LevelData data;
    private final ArchetypeSpec spec;
    private final FeatureProcessor processor;
    private final Random rng;
    private final float off1, off2;

    TerrainPassApplier(LevelData data, ArchetypeSpec spec, FeatureProcessor processor,
                       Random rng, float off1, float off2) {
        this.data = data;
        this.spec = spec;
        this.processor = processor;
        this.rng = rng;
        this.off1 = off1;
        this.off2 = off2;
    }

    /**
     * Places DEEP_ROUGH as organic patches within ROUGH tiles. Probability ramps from 0 at
     * the fairway edge to full patch probability at FALLOFF_TILES distance.
     */
    void applyDeepRoughPass(Terrain.TerrainType[][] map) {
        if (data.getDeepRoughThreshold() < 0) return;

        int SIZE_X = map.length, SIZE_Z = map[0].length;

        final float PATCH_FREQ     = 0.07f;
        final float PATCH_COVERAGE = 0.15f / data.getRoughDeepCover();
        final float PATCH_FEATHER  = 0.15f;
        final float FALLOFF_TILES  = 5f;
        final int   FALLOFF_RADIUS = (int) Math.ceil(FALLOFF_TILES);

        boolean[][] isPath = new boolean[SIZE_X][SIZE_Z];
        for (int x = 0; x < SIZE_X; x++)
            for (int z = 0; z < SIZE_Z; z++) {
                Terrain.TerrainType t = map[x][z];
                isPath[x][z] = t == Terrain.TerrainType.FAIRWAY || t == Terrain.TerrainType.GREEN || t == Terrain.TerrainType.FRINGE;
            }

        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                if (map[x][z] != Terrain.TerrainType.ROUGH) continue;

                float minDistSq = (FALLOFF_RADIUS + 1f) * (FALLOFF_RADIUS + 1f);
                for (int dx = -FALLOFF_RADIUS; dx <= FALLOFF_RADIUS; dx++) {
                    for (int dz = -FALLOFF_RADIUS; dz <= FALLOFF_RADIUS; dz++) {
                        int nx = x + dx, nz = z + dz;
                        if (nx >= 0 && nx < SIZE_X && nz >= 0 && nz < SIZE_Z && isPath[nx][nz]) {
                            float dSq = dx * dx + dz * dz;
                            if (dSq < minDistSq) minDistSq = dSq;
                        }
                    }
                }

                float distFactor = MathUtils.clamp((float) Math.sqrt(minDistSq) / FALLOFF_TILES, 0f, 1f);
                float n = processor.generateMultiWaveNoise(x + off1, z + off2, PATCH_FREQ);
                float chance = MathUtils.clamp((n - (PATCH_COVERAGE - PATCH_FEATHER)) / (PATCH_FEATHER * 2f), 0f, 1f);
                if (rng.nextFloat() < chance * distFactor) map[x][z] = Terrain.TerrainType.DEEP_ROUGH;
            }
        }
    }

    /**
     * Scatters SAND patches through ROUGH tiles using multi-wave noise.
     * Applied after the deep-rough pass so DEEP_ROUGH areas are not overwritten.
     *
     * @param coverage approximate fraction of eligible ROUGH tiles to convert (0–1)
     */
    void applySandPass(Terrain.TerrainType[][] map, float coverage) {
        int SIZE_X = map.length, SIZE_Z = map[0].length;

        float sOff1 = off1 + 500f;
        float sOff2 = off2 + 700f;

        final float PATCH_FREQ    = 0.050f;
        final float PATCH_FEATHER = 0.12f;
        float threshold = 1f - coverage;

        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                if (map[x][z] != Terrain.TerrainType.ROUGH) continue;
                float n      = processor.generateMultiWaveNoise(x + sOff1, z + sOff2, PATCH_FREQ);
                float chance = MathUtils.clamp((n - (threshold - PATCH_FEATHER)) / (PATCH_FEATHER * 2f), 0f, 1f);
                if (rng.nextFloat() < chance) map[x][z] = Terrain.TerrainType.SAND;
            }
        }
    }

    /** Converts ROUGH/DEEP_ROUGH tiles at or below water + mudHeight into MUD. */
    void applyMudPass(Terrain.TerrainType[][] map, float[][] heights, float water) {
        float ceiling = water + data.getMudHeight();
        int SIZE_X = map.length, SIZE_Z = map[0].length;
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                Terrain.TerrainType t = map[x][z];
                if (t != Terrain.TerrainType.ROUGH && t != Terrain.TerrainType.DEEP_ROUGH) continue;
                if (heights[x][z] <= ceiling) map[x][z] = Terrain.TerrainType.MUD;
            }
        }
    }

    /** Converts all ROUGH tiles to STONE (used by archetypes where spec.roughToStone is set). */
    void applyRoughToStonePass(Terrain.TerrainType[][] map) {
        int SIZE_X = map.length, SIZE_Z = map[0].length;
        for (int x = 0; x < SIZE_X; x++)
            for (int z = 0; z < SIZE_Z; z++)
                if (map[x][z] == Terrain.TerrainType.ROUGH)
                    map[x][z] = Terrain.TerrainType.STONE;
    }

    /** Smooths height values at GREEN/FRINGE border tiles using a 3×3 Gaussian kernel. */
    void smoothGreenBorders(Terrain.TerrainType[][] map, float[][] heights,
                             boolean skipRough, boolean smoothRoughAtGreenBorder) {
        int SIZE_X = map.length, SIZE_Z = map[0].length;
        float[][] buffer = new float[SIZE_X][SIZE_Z];
        float[] kernel = {1 / 16f, 2 / 16f, 1 / 16f, 2 / 16f, 4 / 16f, 2 / 16f, 1 / 16f, 2 / 16f, 1 / 16f};

        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                buffer[x][z] = heights[x][z];
                boolean isGreen = map[x][z] == Terrain.TerrainType.GREEN || map[x][z] == Terrain.TerrainType.FRINGE;
                boolean isIslandRough = !skipRough && smoothRoughAtGreenBorder && map[x][z] == Terrain.TerrainType.ROUGH;
                if ((isGreen || isIslandRough) && isBorderTile(x, z, map)) {
                    float avg = 0;
                    int kIdx = 0;
                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dz = -1; dz <= 1; dz++) {
                            int nx = MathUtils.clamp(x + dx, 0, SIZE_X - 1);
                            int nz = MathUtils.clamp(z + dz, 0, SIZE_Z - 1);
                            avg += heights[nx][nz] * kernel[kIdx++];
                        }
                    }
                    buffer[x][z] = avg;
                }
            }
        }
        for (int x = 0; x < SIZE_X; x++) System.arraycopy(buffer[x], 0, heights[x], 0, SIZE_Z);
    }

    /**
     * Tags path/non-path boundary tiles as STONE. Used after RAISED_FAIRWAY and
     * SUNKEN_FAIRWAY path offsets to create visible chasm walls.
     */
    void tagChasmWalls(Terrain.TerrainType[][] map) {
        int SIZE_X = map.length, SIZE_Z = map[0].length;
        Terrain.TerrainType[][] nextMap = new Terrain.TerrainType[SIZE_X][SIZE_Z];
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                nextMap[x][z] = map[x][z];
                boolean isPath = map[x][z] == Terrain.TerrainType.FAIRWAY
                        || map[x][z] == Terrain.TerrainType.GREEN
                        || map[x][z] == Terrain.TerrainType.FRINGE
                        || map[x][z] == Terrain.TerrainType.TEE;
                boolean neighborIsOpposite = false;
                outer:
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        int nx = x + dx, nz = z + dz;
                        if (nx >= 0 && nx < SIZE_X && nz >= 0 && nz < SIZE_Z) {
                            Terrain.TerrainType t = map[nx][nz];
                            boolean neighborIsPath = t == Terrain.TerrainType.FAIRWAY
                                    || t == Terrain.TerrainType.GREEN
                                    || t == Terrain.TerrainType.FRINGE
                                    || t == Terrain.TerrainType.TEE;
                            if (isPath != neighborIsPath) {
                                neighborIsOpposite = true;
                                break outer;
                            }
                        }
                    }
                }
                if (neighborIsOpposite) nextMap[x][z] = Terrain.TerrainType.STONE;
            }
        }
        for (int x = 0; x < SIZE_X; x++) System.arraycopy(nextMap[x], 0, map[x], 0, SIZE_Z);
    }

    private boolean isBorderTile(int x, int z, Terrain.TerrainType[][] map) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                int nx = x + dx, nz = z + dz;
                if (nx >= 0 && nx < map.length && nz >= 0 && nz < map[0].length && map[nx][nz] != map[x][z])
                    return true;
            }
        }
        return false;
    }
}
