package com.gearygolf.golf.terrain.features;

import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector2;
import com.gearygolf.golf.terrain.Terrain;
import com.gearygolf.golf.terrain.TerrainUtils;
import com.gearygolf.golf.terrain.level.LevelData;

import java.util.Random;

public class ClippertonRockGenerator {
    private static final float ATOLL_RING_THICKNESS = 58.8f;
    private static final float NOISE_STRENGTH = 14.0f;
    private static final float BEACH_TRANSITION = 19.6f;

    /** Radius of the central pit hole (in map cells). */
    private static final float PIT_RADIUS = 10f;
    /** Depth of the central pit below the water surface. */
    private static final float PIT_DEPTH = 60f;

    private static final float TEE_PLINTH_RADIUS = 9.0f;
    private static final float PLINTH_SLOPE_RADIUS = 5.0f;

    private static final float GREEN_SMOOTH_RADIUS = 50.0f;
    private static final float GREEN_PHYSICAL_RADIUS = 25.0f;

    private final LevelData data;
    private final Random rng;
    private final float[] waveAngles, waveFreqs, waveAmps, waveOffsets;

    public ClippertonRockGenerator(LevelData data, Random rng,
                                   float[] waveAngles, float[] waveFreqs, float[] waveAmps, float[] waveOffsets) {
        this.data = data;
        this.rng = rng;
        this.waveAngles = waveAngles;
        this.waveFreqs = waveFreqs;
        this.waveAmps = waveAmps;
        this.waveOffsets = waveOffsets;
    }

    public void generateClippertonRock(Terrain.TerrainType[][] map, float[][] heights, int gX, int gZ, float water) {
        int SX = map.length;
        int SZ = map[0].length;

        Vector2 teePos = new Vector2(SX / 2f, SZ * 0.05f);
        Vector2 greenPos = new Vector2(gX, gZ);
        float actualGreenH = data.getGreenHeight();

        Vector2 center = new Vector2().set(teePos).add(greenPos).scl(0.5f);
        float distTeeToGreen = teePos.dst(greenPos);

        float axisY = distTeeToGreen / 2f;
        float axisX = Math.min(axisY, SX * 0.38f);

        float totalPlinthBounds = TEE_PLINTH_RADIUS + PLINTH_SLOPE_RADIUS;

        for (int x = 0; x < SX; x++) {
            for (int z = 0; z < SZ; z++) {
                if (TerrainUtils.isUnmodifiable(map[x][z])) continue;

                float dx = x - center.x;
                float dz = z - center.y;
                float noise = generateMultiWaveNoise(x * 0.4f, z * 0.4f, 0.15f) * NOISE_STRENGTH;

                float angle = MathUtils.atan2(dz, dx);
                float shapeWobble = MathUtils.sin(angle * 2f + waveOffsets[0]) * 0.07f
                                  + MathUtils.sin(angle * 3f + waveOffsets[1]) * 0.04f;
                float rawEllipticalDist = (float) Math.sqrt((dx * dx) / (axisX * axisX) + (dz * dz) / (axisY * axisY));
                float ellipticalDist = rawEllipticalDist / (1f + shapeWobble);
                float distToRing = Math.abs(ellipticalDist - 1.0f) * axisX;
                float adjustedRingDist = distToRing + noise;

                // 1. Height / type for void areas (lagoon inside the ring, or open water outside)
                float currentH;
                Terrain.TerrainType currentType = Terrain.TerrainType.SAND;

                boolean insideRing = rawEllipticalDist < 1.0f;
                float distFromCenter = Vector2.dst(x, z, center.x, center.y);
                if (insideRing && adjustedRingDist >= ATOLL_RING_THICKNESS) {
                    // Lagoon floor just below water, with a pit at the centre and a short lip rounding
                    float pitLipWidth = 4f;
                    if (distFromCenter <= PIT_RADIUS - pitLipWidth) {
                        currentH = water - PIT_DEPTH;
                    } else if (distFromCenter <= PIT_RADIUS) {
                        float t = 1f - ((distFromCenter - (PIT_RADIUS - pitLipWidth)) / pitLipWidth);
                        t = TerrainUtils.smoothstep(t);
                        currentH = MathUtils.lerp(water - 1f, water - PIT_DEPTH, t);
                    } else {
                        currentH = water - 1f;
                    }
                    currentType = Terrain.TerrainType.DEEP_ROUGH;
                } else {
                    // Outside the ring: gentle slope into open water
                    float slopeOut = Math.max(0, (adjustedRingDist - ATOLL_RING_THICKNESS) / 15f);
                    currentH = water - (slopeOut * 5f);
                }

                // 2. Land Generation
                if (adjustedRingDist < ATOLL_RING_THICKNESS) {
                    float t = 1.0f - (adjustedRingDist / ATOLL_RING_THICKNESS);
                    currentH = water + (t * 1.8f) + (noise * 0.1f);

                    if (adjustedRingDist > ATOLL_RING_THICKNESS - BEACH_TRANSITION) {
                        currentType = Terrain.TerrainType.SAND;
                    } else {
                        // Terrain painting logic — low frequency for larger fairway patches (~3× bigger)
                        float pNoise = generateMultiWaveNoise(x * 0.27f, z * 0.27f, 0.1f);

                        // Rock Distribution Logic
                        float rockNoise = generateMultiWaveNoise(x * 1.2f, z * 1.2f, 0.2f);
                        float distToTee = Vector2.dst(x, z, teePos.x, teePos.y);

                        // Lower threshold + wider zone near tee for larger, taller rocks
                        float rockThreshold = (distToTee > TEE_PLINTH_RADIUS && distToTee < TEE_PLINTH_RADIUS + 50f) ? 0.15f : 0.55f;
                        float rockHeightMult = (distToTee < TEE_PLINTH_RADIUS + 50f) ? 3.5f : 1.5f;

                        if (rockNoise > rockThreshold) {
                            currentType = Terrain.TerrainType.STONE;
                            currentH += Math.abs(rockNoise) * rockHeightMult;
                        } else if (pNoise > 0.2f) {
                            currentType = Terrain.TerrainType.FAIRWAY;
                        } else {
                            currentType = Terrain.TerrainType.ROUGH;
                        }
                    }
                }

                // 3. Green Smoothing
                float distToGreen = Vector2.dst(x, z, greenPos.x, greenPos.y);
                if (distToGreen < GREEN_PHYSICAL_RADIUS + GREEN_SMOOTH_RADIUS) {
                    if (distToGreen <= GREEN_PHYSICAL_RADIUS) {
                        currentH = actualGreenH;
                    } else {
                        float blendT = 1.0f - ((distToGreen - GREEN_PHYSICAL_RADIUS) / GREEN_SMOOTH_RADIUS);
                        blendT = MathUtils.clamp(blendT, 0f, 1f);
                        blendT = TerrainUtils.smoothstep(blendT);
                        currentH = MathUtils.lerp(currentH, actualGreenH, blendT);
                    }
                }

                // 4. Tee Plinth (Final override for the actual tee box area)
                float distToTee = Vector2.dst(x, z, teePos.x, teePos.y);
                if (distToTee < totalPlinthBounds) {
                    float plinthH;
                    Terrain.TerrainType plinthType;
                    float jitter = (rng.nextFloat() - 0.5f) * 0.5f;

                    if (distToTee <= TEE_PLINTH_RADIUS) {
                        plinthH = data.getTeeHeight() + jitter;
                        plinthType = Terrain.TerrainType.TEE;
                    } else {
                        float t = 1.0f - ((distToTee - TEE_PLINTH_RADIUS) / PLINTH_SLOPE_RADIUS);
                        plinthH = MathUtils.lerp(water - 1.0f, data.getTeeHeight(), t) + jitter;
                        plinthType = Terrain.TerrainType.STONE;
                    }

                    if (plinthH > currentH) {
                        currentH = plinthH;
                        currentType = plinthType;
                    }
                }

                heights[x][z] = currentH;
                map[x][z] = currentType;
            }
        }
    }

    private float generateMultiWaveNoise(float x, float z, float bF) {
        float total = 0, totalA = 0;
        for (int i = 0; i < 10; i++) {
            float coord = (x * MathUtils.cos(waveAngles[i]) + z * MathUtils.sin(waveAngles[i])) * (bF * waveFreqs[i]);
            total += MathUtils.sin(coord + waveOffsets[i]) * waveAmps[i];
            totalA += waveAmps[i];
        }
        return total / totalA;
    }
}