package com.gearygolf.golf.terrain;

import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector2;
import com.gearygolf.golf.terrain.features.BunkerGenerator;
import com.gearygolf.golf.terrain.features.CypressBayouGenerator;
import com.gearygolf.golf.terrain.level.ArchetypeSpec;
import com.gearygolf.golf.terrain.level.LevelData;
import com.gearygolf.golf.terrain.objects.Tree;

import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Places trees on a generated map using the strategy specified by
 * {@link ArchetypeSpec#treeStrategy}. Package-private — only {@link ClassicGenerator} uses it.
 */
final class TreePlacer {

    private static final float SCALE = 1.0f;

    private final Random rng;
    private final LevelData data;
    private final ArchetypeSpec spec;
    private final List<ClassicGenerator.CraterRecord> craters;
    private final List<BunkerGenerator.BunkerRecord> bunkerRecords;
    private final CypressBayouGenerator cypressBayouGenerator;

    TreePlacer(Random rng, LevelData data, ArchetypeSpec spec,
               List<ClassicGenerator.CraterRecord> craters,
               List<BunkerGenerator.BunkerRecord> bunkerRecords,
               CypressBayouGenerator cypressBayouGenerator) {
        this.rng = rng;
        this.data = data;
        this.spec = spec;
        this.craters = craters;
        this.bunkerRecords = bunkerRecords;
        this.cypressBayouGenerator = cypressBayouGenerator;
    }

    void place(Terrain.TerrainType[][] map, float[][] heights, List<Tree> trees,
               int teeZ, int teeX, float water, int gX, int gZ) {
        switch (spec.treeStrategy) {
            case VINEYARD -> placeVineyardTrees(map, heights, trees, teeZ, teeX, water);
            case OASIS    -> placeOasisTrees(map, heights, trees, teeZ, teeX, water, gX, gZ);
            default       -> placeRandomTrees(map, heights, trees, teeZ, teeX, water, gX, gZ);
        }
    }

    private void placeVineyardTrees(Terrain.TerrainType[][] map, float[][] heights,
                                     List<Tree> trees, int teeZ, int teeX, float water) {
        int SIZE_X = map.length, SIZE_Z = map[0].length;
        float cliffDelta = Math.abs(data.getTeeHeight() - data.getGreenHeight());
        float maxSlopeForFlatness = 0.05f;
        float mapBaseRotation = (rng.nextFloat() - 0.5f) * 10f;

        for (int tx = 4; tx < SIZE_X - 4; tx += 4) {
            for (int tz = 4; tz < SIZE_Z - 4; tz += 10) {
                float worldY = heights[tx][tz];

                if (worldY < water + 0.1f || (map[tx][tz] != Terrain.TerrainType.ROUGH && map[tx][tz] != Terrain.TerrainType.DEEP_ROUGH)) continue;
                if (tz <= teeZ + 40 && Math.abs(tx - teeX) < 30) continue;

                float zNorm = (float) tz / (SIZE_Z - 1);
                float probability = 1.0f;
                if (zNorm < 0.15f) {
                    probability = MathUtils.clamp((zNorm - 0.05f) / 0.10f, 0f, 1f);
                } else if (zNorm > 0.75f) {
                    probability = MathUtils.clamp(1.0f - (zNorm - 0.75f) / 0.10f, 0f, 1f);
                }

                if (rng.nextFloat() > (probability * probability)) continue;

                float dx = heights[tx + 1][tz] - worldY;
                float dz = heights[tx][tz + 1] - worldY;
                float slopeMag = (float) Math.sqrt(dx * dx + dz * dz);

                if (slopeMag < maxSlopeForFlatness) {
                    float offsetX = (rng.nextFloat() - 0.5f) * 0.5f;
                    float offsetZ = (rng.nextFloat() - 0.5f) * 1.0f;
                    float tH = (spec.useCliffElevation ? cliffDelta : data.getTreeHeight()) * (0.9f + rng.nextFloat() * 0.2f);
                    trees.add(new Tree(
                            (tx + offsetX) * SCALE - (SIZE_X * SCALE / 2f),
                            worldY,
                            (tz + offsetZ) * SCALE - (SIZE_Z * SCALE / 2f),
                            tH, data.getTrunkRadius(), data.getFoliageRadius(),
                            data.getTreeScheme(), rng, mapBaseRotation));
                }
            }
        }
    }

    private void placeRandomTrees(Terrain.TerrainType[][] map, float[][] heights,
                                   List<Tree> trees, int teeZ, int teeX,
                                   float water, int gX, int gZ) {
        int SIZE_X = map.length, SIZE_Z = map[0].length;
        float cliffDelta = Math.abs(data.getTeeHeight() - data.getGreenHeight());
        int treeCount = (int) (SIZE_Z * data.getTreeDensity() * 2.5f);
        float mapBaseRotation = rng.nextFloat() * 360f;
        Set<Long> occupied = new HashSet<>();

        for (int i = 0; i < treeCount; i++) {
            int tx = rng.nextInt(SIZE_X - 1), tz = rng.nextInt(SIZE_Z - 1);
            if (!occupied.add(CypressBayouGenerator.packCell(tx, tz))) continue;
            float worldY = heights[tx][tz];

            if (tz <= teeZ + spec.teeTreeBufferZ && Math.abs(tx - teeX) < spec.teeTreeBufferX) continue;

            // Gap cell exclusion (e.g. CypressBayou water crossing zones)
            if (spec.excludeFeatureGapCells && cypressBayouGenerator.getGapCells().contains(
                    CypressBayouGenerator.packCell(tx, tz))) continue;

            if (spec.deepRoughTreesOnly) {
                if (map[tx][tz] != Terrain.TerrainType.DEEP_ROUGH || worldY < water + 0.1f) continue;
            } else {
                boolean validType = map[tx][tz] == Terrain.TerrainType.ROUGH
                        || map[tx][tz] == Terrain.TerrainType.DEEP_ROUGH
                        || (spec.allowMudTrees && map[tx][tz] == Terrain.TerrainType.MUD);
                if (!validType || worldY < water + spec.treeWaterWading) continue;
            }

            float slope = (float) Math.sqrt(Math.pow(heights[tx + 1][tz] - worldY, 2) + Math.pow(heights[tx][tz + 1] - worldY, 2));
            if (slope > 1.2f) continue;

            float treeChance = 1.0f;
            for (ClassicGenerator.CraterRecord crater : craters) {
                float dist = (float) Math.sqrt(Math.pow(tx - crater.x(), 2) + Math.pow(tz - crater.z(), 2));
                if (dist < crater.radius()) {
                    treeChance = 0;
                    break;
                } else if (dist < crater.radius() * 2.0f) {
                    treeChance = Math.min(treeChance, (dist - crater.radius()) / crater.radius());
                }
            }

            for (BunkerGenerator.BunkerRecord br : bunkerRecords) {
                if (Vector2.dst(tx, tz, br.x(), br.z()) < br.radius()) {
                    treeChance = 0;
                    break;
                }
            }

            if (spec.bushDensityFalloff) {
                // Density falls off with distance from the green: full density at dist=0,
                // ~10% at dist=200. A ±30-unit jitter keeps the boundary organic.
                float distToGreen = Vector2.dst(tx, tz, gX, gZ);
                float jitteredDist = distToGreen + (rng.nextFloat() - 0.5f) * 60f;
                float bushFalloff = MathUtils.clamp(0.1f + 0.9f * Math.max(0f, 1f - jitteredDist / 200f), 0.1f, 1.0f);
                treeChance *= bushFalloff;
            }

            if (rng.nextFloat() > treeChance) continue;

            float treeScale = spec.treeScaleMin + rng.nextFloat() * (spec.treeScaleMax - spec.treeScaleMin);
            float tH = (spec.useCliffElevation ? cliffDelta : data.getTreeHeight()) * treeScale;
            float fR = data.getFoliageRadius() * treeScale;
            boolean placeCypress = spec.useCliffElevation && rng.nextFloat() < 0.2f;
            Tree.TreeScheme scheme = placeCypress ? Tree.TreeScheme.CYPRESS : data.getTreeScheme();
            float finalTH = placeCypress ? tH * 0.6f : tH;

            trees.add(new Tree(
                    (tx * SCALE) - (SIZE_X * SCALE / 2f), worldY, (tz * SCALE) - (SIZE_Z * SCALE / 2f),
                    finalTH, data.getTrunkRadius(), fR,
                    scheme, rng, mapBaseRotation));
        }

        // ── Forced obstacle tree for CYPRESS_BAYOU par-3 holes ───────────────
        // One tree is always placed on the straight tee-to-green line so the
        // player must decide whether to carry it or shape the shot around it.
        if (spec.terrainFeature == ArchetypeSpec.TerrainFeature.CYPRESS_BAYOU) {
            int ox = cypressBayouGenerator.getObstructionTreeX();
            int oz = cypressBayouGenerator.getObstructionTreeZ();
            if (ox >= 0 && oz >= 0) {
                float worldY = heights[ox][oz];
                if (worldY >= water + spec.treeWaterWading) {
                    float treeScale = spec.treeScaleMin + rng.nextFloat() * (spec.treeScaleMax - spec.treeScaleMin);
                    float tH = data.getTreeHeight() * treeScale;
                    trees.add(new Tree(
                            (ox * SCALE) - (SIZE_X * SCALE / 2f), worldY, (oz * SCALE) - (SIZE_Z * SCALE / 2f),
                            tH, data.getTrunkRadius(), data.getFoliageRadius(),
                            data.getTreeScheme(), rng, mapBaseRotation));
                }
            }
        }
    }

    private void placeOasisTrees(Terrain.TerrainType[][] map, float[][] heights,
                                  List<Tree> trees, int teeZ, int teeX, float water,
                                  int gX, int gZ) {
        int SIZE_X = map.length, SIZE_Z = map[0].length;
        float mapBaseRotation = rng.nextFloat() * 360f;
        float roughProb = data.getTreeDensity() * 0.03f;  // sparse barrier around oasis shore
        float sandProb  = data.getTreeDensity() * 0.002f; // occasional scrub on dunes
        float foliageRatio = data.getFoliageRadius() / Math.max(data.getTreeHeight(), 0.1f);

        // Find the front edge of the oasis (min Z of any water tile) so we can
        // suppress trees on the tee-side shore — giving the player a clear approach view.
        int oasisFrontZ = SIZE_Z;
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = teeZ; z < SIZE_Z; z++) {
                if (heights[x][z] < water + 0.1f) { oasisFrontZ = Math.min(oasisFrontZ, z); break; }
            }
        }

        for (int tx = 1; tx < SIZE_X - 1; tx++) {
            for (int tz = 1; tz < SIZE_Z - 1; tz++) {
                if (tz <= teeZ + 8 && Math.abs(tx - teeX) < 15) continue;
                if (heights[tx][tz] < water + 0.1f) continue;

                // No trees on the tee-side shore — keep the approach view clear.
                boolean isRough = map[tx][tz] == Terrain.TerrainType.ROUGH || map[tx][tz] == Terrain.TerrainType.DEEP_ROUGH;
                if (isRough && tz < oasisFrontZ) continue;

                float prob;
                if (isRough) {
                    prob = roughProb;
                } else if (map[tx][tz] == Terrain.TerrainType.SAND) {
                    prob = sandProb;
                } else {
                    continue;
                }

                if (rng.nextFloat() > prob) continue;

                float slope = (float) Math.sqrt(
                        Math.pow(heights[tx + 1][tz] - heights[tx][tz], 2) +
                        Math.pow(heights[tx][tz + 1] - heights[tx][tz], 2));
                if (slope > 1.2f) continue;

                // Variable size: mix of small scrub and tall palms.
                // Foliage radius is tied to trunk height so proportions stay sensible.
                float sizeScale = 0.3f + rng.nextFloat() * 1.4f;
                float tH = data.getTreeHeight() * sizeScale;
                float fR = tH * foliageRatio * (0.7f + rng.nextFloat() * 0.6f);
                trees.add(new Tree(
                        (tx * SCALE) - (SIZE_X * SCALE / 2f), heights[tx][tz],
                        (tz * SCALE) - (SIZE_Z * SCALE / 2f),
                        tH, data.getTrunkRadius(), fR,
                        data.getTreeScheme(), rng, mapBaseRotation));
            }
        }

        // ── Guarantee 1–2 obstacle trees on the tee→green sightline ─────────
        // Sample SAND tiles in the approach zone (20–35 cells in front of the green)
        // but only within ±20 cells of the tee→green sightline X, so the trees are
        // squarely on the approach path and not off to the side.
        int zMin = gZ - 35, zMax = gZ - 20;
        // Sightline X at the midpoint of the approach zone
        int approachMidZ = (zMin + zMax) / 2;
        float sightFrac = (float)(approachMidZ - teeZ) / Math.max(gZ - teeZ, 1);
        int sightlineX = teeX + Math.round((gX - teeX) * sightFrac);
        int xMin = Math.max(2, sightlineX - 20);
        int xMax = Math.min(SIZE_X - 2, sightlineX + 20);

        int[] resX = new int[2], resZ = new int[2];
        int reservoir = 0;
        for (int tx = xMin; tx < xMax; tx++) {
            for (int tz = Math.max(1, zMin); tz < Math.min(SIZE_Z - 1, zMax); tz++) {
                if (map[tx][tz] == Terrain.TerrainType.GREEN) continue;
                if (heights[tx][tz] < water + 0.1f) continue;
                reservoir++;
                if (reservoir <= 2) {
                    resX[reservoir - 1] = tx;
                    resZ[reservoir - 1] = tz;
                } else if (rng.nextInt(reservoir) < 2) {
                    int slot = rng.nextInt(2);
                    resX[slot] = tx;
                    resZ[slot] = tz;
                }
            }
        }
        int obstacleCount = Math.min(1 + rng.nextInt(2), reservoir); // 1 or 2
        for (int i = 0; i < obstacleCount; i++) {
            int tx = resX[i], tz = resZ[i];
            float sizeScale2 = 0.7f + rng.nextFloat() * 0.8f; // medium-to-tall for visibility
            float tH2 = data.getTreeHeight() * sizeScale2;
            float fR2 = tH2 * foliageRatio * (0.8f + rng.nextFloat() * 0.4f);
            trees.add(new Tree(
                    (tx * SCALE) - (SIZE_X * SCALE / 2f), heights[tx][tz],
                    (tz * SCALE) - (SIZE_Z * SCALE / 2f),
                    tH2, data.getTrunkRadius(), fR2,
                    data.getTreeScheme(), rng, mapBaseRotation));
        }
    }
}
