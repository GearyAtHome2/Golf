package com.gearygolf.golf.terrain.features;

import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector3;
import com.gearygolf.golf.terrain.Terrain;

public class GreenHelper {

    /**
     * Logic for checking and applying a single tile's type based on green radius.
     * Extracted for ClassicGenerator's mapStandardFeatures loop.
     */
    public static void applySingleTileGreen(Terrain.TerrainType[][] map, int x, int z, int gX, int gZ, float baseRadius, float seedOffset) {
        float dist = Vector3.dst(x, z, 0, gX, gZ, 0);
        float angle = MathUtils.atan2((z - gZ) + 0.00001f, (x - gX) + 0.00001f);//offset prevents discontinuity at Green Center
        float dynamicRadius = baseRadius + (MathUtils.sin(angle * 3 + seedOffset) * 3.1f);
        float fringeWidth = baseRadius / 10f;

        if (dist <= dynamicRadius) {
            map[x][z] = Terrain.TerrainType.GREEN;
        } else if (dist <= dynamicRadius + fringeWidth) {
            map[x][z] = Terrain.TerrainType.FRINGE;
        }
    }

    /**
     * Used for full-map generation (like your new PuttingGreenGenerator).
     * Iterates the whole map and applies the green shape.
     */
    public static void applyGreenShape(Terrain.TerrainType[][] map, int gX, int gZ, float baseRadius, float variation, float seedOffset) {
        int width = map.length;
        int depth = map[0].length;

        for (int x = 0; x < width; x++) {
            for (int z = 0; z < depth; z++) {
                float dist = Vector3.dst(x, z, 0, gX, gZ, 0);
                float angle = MathUtils.atan2(z - gZ, x - gX);
                float dynamicRadius = baseRadius + (MathUtils.sin(angle * 3 + seedOffset) * variation);

                if (dist <= dynamicRadius) {
                    map[x][z] = Terrain.TerrainType.GREEN;
                }
            }
        }
    }

    /**
     * Multi-octave wave interference for green undulation.
     * Each wave has an independent amplitude weight; result is normalized to [-1, 1].
     * Angles should all be within ~60° of each other (call site ensures this) so that
     * no two waves are near-perpendicular — perpendicular same-frequency waves produce
     * a visible grid pattern.
     */
    public static float calculateUndulation(int x, int z, float[] angles, float[] offsets, float[] freqs, float[] amps) {
        float total = 0, totalAmp = 0;
        for (int i = 0; i < angles.length; i++) {
            float coord = (x * MathUtils.cos(angles[i]) + z * MathUtils.sin(angles[i])) * freqs[i];
            total    += MathUtils.sin(coord + offsets[i]) * amps[i];
            totalAmp += amps[i];
        }
        return totalAmp > 0f ? total / totalAmp : 0f;
    }

    /**
     * Backward-compatible overload: equal amplitude weights.
     * Existing callers (PuttingGreenGenerator, TableMountainGenerator) use this until
     * they are migrated to the amplitude-aware version.
     */
    public static float calculateUndulation(int x, int z, float[] angles, float[] offsets, float[] freqs) {
        float[] equalAmps = new float[angles.length];
        java.util.Arrays.fill(equalAmps, 1.0f);
        return calculateUndulation(x, z, angles, offsets, freqs, equalAmps);
    }

}