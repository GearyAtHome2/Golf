package com.gearygolf.golf.terrain.features;

import com.badlogic.gdx.math.MathUtils;
import com.gearygolf.golf.terrain.Terrain;
import com.gearygolf.golf.terrain.level.LevelData;
import com.gearygolf.golf.terrain.objects.Monolith;
import com.gearygolf.golf.terrain.objects.Tree;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Generator for the BUDGIE_DOCKS archetype.
 *
 * The map is divided into named grid zones computed once from the seed:
 *
 *   ── X zones (for park-on-right; mirrored when park-on-left) ──────────────
 *
 *   [0 … innerRoadXL)           building zone (green side)
 *   innerCurbX                  inner curb lip (+0.15u)
 *   [innerRoadXL … innerRoadXR] inner N-S road (12u, camber in X)
 *   [innerPavXL  … innerPavXR]  inner N-S pavement (8u, flat)
 *   [parkXL … parkXR]           park — FAIRWAY in parkStartZ…parkEndZ
 *   [outerPavXL … outerPavXR]   outer N-S pavement
 *   [outerRoadXL … outerRoadXR] outer N-S road (12u, camber in X)
 *   outerCurbX                  outer curb lip
 *   (outerCurbX … SIZE_X)       wall zone (building)
 *
 *   ── Z zones ───────────────────────────────────────────────────────────────
 *
 *   [0 … parkStartZ)            carry zone — E-W cross-streets here
 *   [parkStartZ … parkEndZ]     park zone  — N-S road + FAIRWAY park
 *   (parkEndZ … mainEWZRoadL)   mid zone — continuation
 *   [mainEWZPavStart … mainEWZRoadL) main E-W pavement (8u, flat)
 *   [mainEWZRoadL … mainEWZRoadR]   main E-W road (12u, camber in Z)
 *   (mainEWZRoadR … SIZE_Z)     back zone — next to green
 *
 * Buildings are placed as Monolith objects only — no height-map changes.
 * Placement is grid-derived: buildings fill the rectangular blocks between
 * roads, so overlap is impossible by construction.
 *
 * Tee building: a dedicated Monolith is pre-placed before the normal packing
 * loop runs, covering the full tee tile X range at height teeH − 0.2. The
 * packing loop then skips that X range, so no gap or second building can split
 * the tee coverage.
 */
public class BudgieDocksGenerator {

    private static final int   BASE_HALF     = 24;
    private static final int   PAV_W         = 8;
    private static final int   ROAD_W        = 12;
    private static final int   ROAD_GAP      = 3;  // STONE gap between any road edge and adjacent park/buildings
    private static final int   MIN_GAP       = 30;
    private static final int   BLD_CLR       = 2;
    private static final int   MAX_BLD_DEPTH = 50;
    private static final float UNDERGROUND   = 1.0f;

    private final LevelData data;
    private final Random    rng;

    // Tee tile bounds — set during Stage 1; teeTileXR == -1 means no tee found.
    private int teeTileXL, teeTileXR = -1;
    private int teeTileZL, teeTileZR;
    private int teeTileCX; // centre X of tee tiles

    // Set when the tee was relocated away from a road; -1 if no relocation occurred.
    private int correctedTeeCellX = -1;

    public int getCorrectedTeeCellX() { return correctedTeeCellX; }

    public BudgieDocksGenerator(LevelData data) {
        this.data = data;
        this.rng  = new Random(data.getSeed() ^ 0xC4A1AE1CL);
    }

    public void apply(Terrain.TerrainType[][] map, float[][] heights, int gX, int gZ,
                      List<Monolith> monoliths, List<Tree> trees) {
        correctedTeeCellX = -1;
        final int   SIZE_X    = map.length;
        final int   SIZE_Z    = map[0].length;
        final float plazaH    = 0f;
        final float teeH      = data.getTeeHeight();
        final float teeSafety = teeH + 0.02f;
        // Water sits well below the green depression (-1.25) so green undulations can't
        // accidentally go underwater.  applyFairwayWaterBuffer is skipped for this archetype
        // in ClassicGenerator so the park FAIRWAY cells are unaffected.
        final float pondWater = -3f;
        data.setWaterLevel(pondWater);

        // ── Stage 1: flat STONE base; track tee tile bounds ───────────────────
        teeTileXL = SIZE_X; teeTileXR = -1;
        teeTileZL = SIZE_Z; teeTileZR = -1;
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                Terrain.TerrainType cur = map[x][z];
                if (cur == Terrain.TerrainType.TEE) {
                    heights[x][z] = teeSafety;
                    if (x < teeTileXL) teeTileXL = x;
                    if (x > teeTileXR) teeTileXR = x;
                    if (z < teeTileZL) teeTileZL = z;
                    if (z > teeTileZR) teeTileZR = z;
                } else if (cur == Terrain.TerrainType.GREEN || cur == Terrain.TerrainType.FRINGE) {
                    // Leave heights unchanged — preserves the undulations written by generateHeightMap()
                    // before this method is called. Setting them to plazaH here would flatten the green.
                } else {
                    heights[x][z] = plazaH;
                    map[x][z] = Terrain.TerrainType.STONE;
                }
            }
        }
        if (teeTileXR >= 0) teeTileCX = (teeTileXL + teeTileXR) / 2;

        // ── Compute grid zones ────────────────────────────────────────────────

        final int parkHalfW   = BASE_HALF + 2 + rng.nextInt(4);
        final int maxShift    = Math.max(1, (int)(SIZE_X * 0.10f));
        final int shift       = rng.nextInt(maxShift);
        final boolean parkRight = gX < SIZE_X / 2;
        final int parkCenterX = parkRight
                ? (int)(SIZE_X * 0.78f) - shift
                : (int)(SIZE_X * 0.22f) + shift;

        // ── X zone boundaries ─────────────────────────────────────────────────
        final int parkXL = parkCenterX - parkHalfW;
        final int parkXR = parkCenterX + parkHalfW;

        final int innerPavXL, innerPavXR;
        final int innerRoadXL, innerRoadXR;
        final int innerCurbX;
        final int outerPavXL, outerPavXR;
        final int outerRoadXL, outerRoadXR;
        final int outerCurbX;

        if (parkRight) {
            innerPavXR  = parkXL;     innerPavXL  = parkXL - PAV_W;
            innerRoadXR = innerPavXL; innerRoadXL = innerPavXL - ROAD_W;
            innerCurbX  = innerRoadXL - 1;
            outerPavXL  = parkXR;     outerPavXR  = parkXR + PAV_W;
            outerRoadXL = outerPavXR; outerRoadXR = outerPavXR + ROAD_W;
            outerCurbX  = outerRoadXR + 1;
        } else {
            innerPavXL  = parkXR;     innerPavXR  = parkXR + PAV_W;
            innerRoadXL = innerPavXR; innerRoadXR = innerPavXR + ROAD_W;
            innerCurbX  = innerRoadXR + 1;
            outerPavXR  = parkXL;     outerPavXL  = parkXL - PAV_W;
            outerRoadXR = outerPavXL; outerRoadXL = outerPavXL - ROAD_W;
            outerCurbX  = outerRoadXL - 1;
        }

        // ── Relocate tee if it overlaps the inner N-S road ───────────────────
        // The tee is placed at the map centre by default (teeXFraction=0.5), but the
        // inner road can encroach on that range depending on the seed.  Move the tee
        // into the green-side building zone so a building can always be placed under it.
        if (teeTileXR >= 0) {
            final int TEE_ROAD_MARGIN = 5;
            boolean teeOnRoad = (teeTileXL - TEE_ROAD_MARGIN <= innerRoadXR && teeTileXR + TEE_ROAD_MARGIN >= innerRoadXL)
                             || (teeTileXL - TEE_ROAD_MARGIN <= outerRoadXR && teeTileXR + TEE_ROAD_MARGIN >= outerRoadXL);
            if (teeOnRoad) {
                int halfW   = (teeTileXR - teeTileXL) / 2;
                // Green-side building zone (no road, no park)
                int safeXL  = parkRight ? BLD_CLR : innerRoadXR + 2 + BLD_CLR;
                int safeXR  = parkRight ? innerRoadXL - 2 - BLD_CLR : SIZE_X - 1 - BLD_CLR;
                int newCX   = (safeXL + safeXR) / 2;
                newCX = Math.max(newCX, safeXL + halfW + 1);
                newCX = Math.min(newCX, safeXR - halfW - 1);
                // Clear old TEE cells
                for (int x = teeTileXL; x <= teeTileXR; x++) {
                    for (int z = teeTileZL; z <= teeTileZR; z++) {
                        if (map[x][z] == Terrain.TerrainType.TEE) map[x][z] = Terrain.TerrainType.STONE;
                        heights[x][z] = plazaH;
                    }
                }
                // Stamp new TEE cells
                teeTileXL = newCX - halfW;
                teeTileXR = newCX + halfW;
                teeTileCX = newCX;
                for (int x = teeTileXL; x <= teeTileXR; x++) {
                    for (int z = teeTileZL; z <= teeTileZR; z++) {
                        map[x][z] = Terrain.TerrainType.TEE;
                        heights[x][z] = teeSafety;
                    }
                }
                correctedTeeCellX = newCX;
            }
        }

        // ── Z zone boundaries ─────────────────────────────────────────────────
        final int teeZ       = (int)(SIZE_Z * 0.05f);
        final int parkStartZ = teeZ + (int)(SIZE_Z * 0.40f);
        final int parkEndZ   = teeZ + (int)(SIZE_Z * 0.667f);

        final int greenClear      = (int) data.getGreenRadius() + 8;
        final int mainEWZRoadR    = gZ - greenClear;
        final int mainEWZRoadL    = mainEWZRoadR - ROAD_W;
        final int mainEWZPavStart = mainEWZRoadL - PAV_W;

        // ── E-W roads: equally spaced in carry zone ───────────────────────────
        final int carryZoneStart = teeZ + MIN_GAP;
        final int carryZoneEnd   = parkStartZ - ROAD_W - MIN_GAP;
        final int nExtra         = 2 + rng.nextInt(2);
        final int slotSize       = (carryZoneEnd - carryZoneStart) / (nExtra + 1);

        List<int[]> carryRoads = new ArrayList<>();
        for (int i = 0; i < nExtra; i++) {
            int zL = carryZoneStart + slotSize * (i + 1);
            carryRoads.add(new int[]{ zL, zL + ROAD_W });
        }
        int[] mainRoad = new int[]{ mainEWZRoadL, mainEWZRoadR };

        // Extend the park south to absorb the strip of buildings between the last
        // carry road and the original parkStartZ — that strip becomes part of the park.
        final int extParkStartZ = carryRoads.isEmpty() ? parkStartZ
                : carryRoads.get(carryRoads.size() - 1)[1] + 1;

        List<int[]> ewRoads = new ArrayList<>(carryRoads);
        ewRoads.add(mainRoad);

        // ── Junction zones ────────────────────────────────────────────────────
        List<int[]> junctions = new ArrayList<>();
        for (int[] road : ewRoads) {
            int zL = road[0], zR = road[1];
            junctions.add(new int[]{ innerRoadXL - 1, innerRoadXR + 1, zL - 1, zR + 1 });
            junctions.add(new int[]{ outerRoadXL - 1, outerRoadXR + 1, zL - 1, zR + 1 });
        }

        // ── Paint terrain using zones ─────────────────────────────────────────
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                Terrain.TerrainType cur = map[x][z];
                if (cur == Terrain.TerrainType.TEE   ||
                    cur == Terrain.TerrainType.GREEN  ||
                    cur == Terrain.TerrainType.FRINGE) continue;

                // E-W roads — camberT=0 at crown (plazaH), 1 at gutter (plazaH−0.4)
                boolean paintedEW = false;
                for (int[] road : ewRoads) {
                    int zL = road[0], zR = road[1];
                    if (z >= zL && z <= zR) {
                        float midZ    = zL + ROAD_W / 2f;
                        float distZ   = Math.abs(z - midZ);
                        float camberT = distZ / (ROAD_W / 2f);
                        heights[x][z] = plazaH - 0.4f * camberT;
                        paintedEW = true;
                        break;
                    }
                }
                if (paintedEW) continue;

                if (z >= mainEWZPavStart && z < mainEWZRoadL) {
                    heights[x][z] = plazaH;
                    continue;
                }

                if (x >= parkXL && x <= parkXR && z >= extParkStartZ && z <= parkEndZ) {
                    map[x][z]     = Terrain.TerrainType.FAIRWAY;
                    heights[x][z] = plazaH;
                    continue;
                }

                // Inner N-S road — camberT=0 at crown, 1 at gutter
                if (x >= innerRoadXL && x <= innerRoadXR) {
                    float midX    = innerRoadXL + ROAD_W / 2f;
                    float distX   = Math.abs(x - midX);
                    float camberT = distX / (ROAD_W / 2f);
                    heights[x][z] = plazaH - 0.4f * camberT;
                    continue;
                }

                // Outer N-S road — camberT=0 at crown, 1 at gutter
                if (x >= outerRoadXL && x <= outerRoadXR) {
                    float midX    = outerRoadXL + ROAD_W / 2f;
                    float distX   = Math.abs(x - midX);
                    float camberT = distX / (ROAD_W / 2f);
                    heights[x][z] = plazaH - 0.4f * camberT;
                    continue;
                }

                if (x == innerCurbX || x == outerCurbX) {
                    heights[x][z] = plazaH + 0.15f;
                }
            }
        }

        // ── Building zone X boundaries ────────────────────────────────────────
        final int gsZoneXL, gsZoneXR;
        final int wsZoneXL, wsZoneXR;
        if (parkRight) {
            gsZoneXL = 0;               gsZoneXR = innerRoadXL - 2;
            wsZoneXL = outerRoadXR + 2; wsZoneXR = SIZE_X - 1;
        } else {
            gsZoneXL = innerRoadXR + 2; gsZoneXR = SIZE_X - 1;
            wsZoneXL = 0;               wsZoneXR = outerRoadXL - 2;
        }

        // ── Compute Z strips ──────────────────────────────────────────────────
        // The first strip starts from teeTileZL-2 (not teeZ) so the row's Z extent
        // already covers the tee tiles — no separate tee building needed.
        int teeStripStart = (teeTileXR >= 0) ? Math.max(0, teeTileZL - 4) : teeZ;
        List<int[]> strips = computeStrips(carryRoads, mainRoad,
                                           teeStripStart, extParkStartZ, parkEndZ, SIZE_Z, gZ, greenClear);

        boolean csOnGreenSide = (gsZoneXR - gsZoneXL) >= (wsZoneXR - wsZoneXL);
        float greenRadius = data.getGreenRadius();
        // Building is sunk UNDERGROUND below plazaH, so add UNDERGROUND to reach teeH.
        // Tee surface = teeH+0.02, so building top (teeH) is exactly 0.02 below tee surface.
        final float teeBldH = teeH + UNDERGROUND;

        for (int si = 0; si < strips.size(); si++) {
            int[] strip        = strips.get(si);
            boolean isBackZone  = (si == strips.size() - 1);
            boolean isParkFlank = (strip[0] == extParkStartZ);
            // Near-green strip: between the main road and the post-green zone — cap height to avoid
            // skyscrapers looming over the green approach.
            boolean isNearGreen = strip[0] >= mainEWZRoadR && strip[1] < gZ + greenClear + 2;
            // Post-green strip: behind the green clearance — small houses only.
            boolean isPostGreen = strip[0] >= gZ + greenClear + 2;
            // Mid zone: between park and main E-W road — cap same as tee strip to avoid skyscrapers.
            boolean isMidZone   = strip[0] >= parkEndZ + 1 && strip[1] <= mainEWZRoadL - 1;
            // gsMaxH: green-side (gs) zone cap — raised slightly for taller flanking buildings near green.
            // wsMaxH: wrong/park-side (ws) zone cap — kept lower so the park side doesn't block chip shots.
            // parkBandMaxH: park-corridor (parkXL…parkXR) cap — lowest to keep the chip line clear.
            float gsMaxH, wsMaxH, parkBandMaxH;
            if (si == 0) {
                gsMaxH = wsMaxH = parkBandMaxH = teeBldH;
            } else if (isNearGreen) {
                gsMaxH       = 30f;
                wsMaxH       = 30f;
                parkBandMaxH = 10f;   // park corridor — lowest for a clear chip line to the green
            } else if (isPostGreen) {
                gsMaxH = wsMaxH = 20f;
                parkBandMaxH = 12f;
            } else if (isMidZone) {
                gsMaxH = wsMaxH = 18f;
                parkBandMaxH = 16f;
            } else {
                gsMaxH = wsMaxH = parkBandMaxH = Float.MAX_VALUE;
            }

            // skipParkBand: suppress buildings in the park X corridor for the mid-zone only —
            // the corridor becomes a FAIRWAY lane up to the road.  Strips past the road
            // (isNearGreen / isPostGreen) keep their park-band buildings so the zone
            // between the road and the green remains built-up.
            boolean skipParkBand = strip[0] >= extParkStartZ && !isNearGreen && !isPostGreen;

            fillZoneStrip(monoliths, trees, map, heights, gsZoneXL, gsZoneXR, strip[0], strip[1],
                          SIZE_X, SIZE_Z, plazaH,
                          isBackZone && csOnGreenSide, isParkFlank, false,
                          gX, gZ, greenRadius, gsMaxH, teeBldH);
            fillZoneStrip(monoliths, trees, map, heights, wsZoneXL, wsZoneXR, strip[0], strip[1],
                          SIZE_X, SIZE_Z, plazaH,
                          isBackZone && !csOnGreenSide, isParkFlank, false,
                          gX, gZ, greenRadius, wsMaxH, teeBldH);

            if (!skipParkBand) {
                fillZoneStrip(monoliths, trees, map, heights, parkXL, parkXR, strip[0], strip[1],
                              SIZE_X, SIZE_Z, plazaH,
                              false, false, true,
                              gX, gZ, greenRadius, parkBandMaxH, teeBldH);
            }
        }

        // ── Extend park FAIRWAY corridor to the green ─────────────────────────
        // Repaint the park-width X band as FAIRWAY from extParkStartZ up to the green
        // clearance zone.  E-W road cells (already camber-painted) are skipped so
        // the road crossing remains visible.  This overwrites any STONE that was
        // placed by the building pass in the mid zone within the park corridor.
        for (int x = parkXL; x <= parkXR; x++) {
            if (x < 0 || x >= SIZE_X) continue;
            for (int z = extParkStartZ; z < gZ - greenClear; z++) {
                if (z < 0 || z >= SIZE_Z) continue;
                Terrain.TerrainType cur = map[x][z];
                if (cur == Terrain.TerrainType.TEE   ||
                    cur == Terrain.TerrainType.GREEN  ||
                    cur == Terrain.TerrainType.FRINGE) continue;
                // Leave ROAD_GAP cells of STONE on each side of every E-W road
                // (carry roads and the main road) — both the road itself and its margins.
                boolean nearRoad = false;
                for (int[] road : ewRoads) {
                    if (z >= road[0] - ROAD_GAP && z <= road[1] + ROAD_GAP) { nearRoad = true; break; }
                }
                if (nearRoad) continue;
                map[x][z] = Terrain.TerrainType.FAIRWAY;
                heights[x][z] = plazaH;
            }
        }

        // ── Park square features ──────────────────────────────────────────────
        // Use a dedicated RNG so section selection is not affected by the variable
        // number of RNG calls consumed during building placement above.
        Random parkRng = new Random(data.getSeed() ^ 0xFEED0FFFL);
        applyParkFeatures(map, heights, trees,
                parkXL, parkXR, extParkStartZ, mainEWZPavStart - 1,
                plazaH, pondWater, SIZE_X, SIZE_Z, parkRng);

        // ── DEBUG: solid road borders ─────────────────────────────────────────
        placeGutterPatches(map,
                innerRoadXL, innerRoadXR,
                outerRoadXL, outerRoadXR,
                0, SIZE_Z - 1,
                ewRoads, junctions,
                SIZE_X, SIZE_Z);

        // ── Green depression + inward funnel ──────────────────────────────────
        // Sink the green and fringe slightly below plaza level, then slope the
        // surrounding STONE collar smoothly inward so the ball funnels toward the cup.
        // funnelRadius is 1u inside the building exclusion zone (greenRadius+5)
        // so no Monolith footprint can be inside the sloped region.
        final float greenDepth   = -1.5f;
        final float funnelRadius = greenRadius + 4f;

        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                Terrain.TerrainType cur = map[x][z];
                if (cur == Terrain.TerrainType.TEE) continue;

                float dx   = x - gX;
                float dz   = z - gZ;
                float dist = (float) Math.sqrt(dx * dx + dz * dz);

                if (cur == Terrain.TerrainType.GREEN || cur == Terrain.TerrainType.FRINGE) {
                    // Shift existing undulation heights down by the depression amount.
                    heights[x][z] += greenDepth;
                } else if (dist < funnelRadius) {
                    // Smooth inward slope: plazaH at the funnel edge → greenDepth at centre.
                    float t      = 1f - dist / funnelRadius;   // 0 at edge, 1 at centre
                    float smooth = t * t * (3f - 2f * t);      // smoothstep
                    heights[x][z] = plazaH + smooth * greenDepth;
                }
            }
        }
    }

    // ── Z strip computation ───────────────────────────────────────────────────

    private List<int[]> computeStrips(List<int[]> carryRoads, int[] mainRoad,
                                      int firstStripStart, int parkStartZ, int parkEndZ, int SIZE_Z,
                                      int gZ, int greenClear) {
        final int MIN_STRIP = 10;
        List<int[]> strips = new ArrayList<>();

        int prev = firstStripStart;
        for (int[] road : carryRoads) {
            int sEnd = road[0] - 1;
            if (sEnd - prev >= MIN_STRIP) strips.add(new int[]{ prev, sEnd });
            prev = road[1] + 1;
        }
        if (parkStartZ - 1 - prev >= MIN_STRIP) strips.add(new int[]{ prev, parkStartZ - 1 });

        if (parkEndZ - parkStartZ >= MIN_STRIP) strips.add(new int[]{ parkStartZ, parkEndZ });

        int midStart = parkEndZ + 1;
        int midEnd   = mainRoad[0] - 1;
        if (midEnd - midStart >= MIN_STRIP) strips.add(new int[]{ midStart, midEnd });

        // Near-green strip: from the main road to the edge of the green clearance zone.
        // Buildings here are far from gX (greenExclude prevents anything close), so we just
        // cap their height to avoid looming skyscrapers near the green approach.
        int nearGreenStart = mainRoad[1] + 1;
        int nearGreenEnd   = gZ + greenClear + 1;
        if (nearGreenEnd - nearGreenStart >= MIN_STRIP) strips.add(new int[]{ nearGreenStart, nearGreenEnd });

        // Post-green strip: entirely behind the green clearance zone. Buildings here can
        // appear directly behind the green since they're safely past the exclusion radius.
        int postGreenStart = gZ + greenClear + 2;
        int postGreenEnd   = SIZE_Z - 1;
        if (postGreenEnd - postGreenStart >= MIN_STRIP) strips.add(new int[]{ postGreenStart, postGreenEnd });

        return strips;
    }

    // ── Building placement ────────────────────────────────────────────────────

    private void fillZoneStrip(List<Monolith> monoliths, List<Tree> trees,
                                Terrain.TerrainType[][] map, float[][] heights,
                                int zoneXL, int zoneXR, int stripZL, int stripZR,
                                int SIZE_X, int SIZE_Z, float plazaH,
                                boolean canadaSquare, boolean skyscraper, boolean centerBuilding,
                                int gX, int gZ, float greenRadius, float maxH, float teeBldH) {
        if (zoneXR - zoneXL < 4) return;

        int rawDepth = (stripZR - BLD_CLR) - (stripZL + BLD_CLR) + 1;
        if (rawDepth < 4) return;

        if (rawDepth <= MAX_BLD_DEPTH) {
            fillBuildingRow(monoliths, trees, map, heights, zoneXL, zoneXR,
                            stripZL + BLD_CLR, stripZR - BLD_CLR,
                            SIZE_X, SIZE_Z, plazaH,
                            canadaSquare, skyscraper, centerBuilding,
                            gX, gZ, greenRadius, maxH, teeBldH);
        } else {
            final int ALLEY = 4;
            int nSubs    = (int) Math.ceil(rawDepth / (float) MAX_BLD_DEPTH);
            int subDepth = (rawDepth - (nSubs - 1) * ALLEY) / nSubs;
            if (subDepth < 4) return;

            int subZL = stripZL + BLD_CLR;
            for (int si = 0; si < nSubs; si++) {
                int subZR = subZL + subDepth - 1;
                fillBuildingRow(monoliths, trees, map, heights, zoneXL, zoneXR, subZL, subZR,
                                SIZE_X, SIZE_Z, plazaH,
                                canadaSquare && si == 0, skyscraper, centerBuilding,
                                gX, gZ, greenRadius, maxH, teeBldH);
                subZL = subZR + 1 + ALLEY;
            }
        }
    }

    /**
     * Places a row of buildings from [bzL, bzR] in Z, packed left-to-right across [zoneXL, zoneXR].
     *
     * Tee building: if this zone's X range overlaps the tee tile X range and the row overlaps the
     * tee Z range, a dedicated tee building is pre-placed covering the full tee tile X span at
     * exactly teeBldH before the normal packing loop runs. The loop then skips that X range.
     */
    private void fillBuildingRow(List<Monolith> monoliths, List<Tree> trees,
                                  Terrain.TerrainType[][] map, float[][] heights,
                                  int zoneXL, int zoneXR, int bzL, int bzR,
                                  int SIZE_X, int SIZE_Z, float plazaH,
                                  boolean canadaSquare, boolean skyscraper, boolean centerBuilding,
                                  int gX, int gZ, float greenRadius, float maxH, float teeBldH) {
        float bd     = bzR - bzL + 1;
        float worldZ = (bzL + bzR) / 2f - SIZE_Z / 2f;
        float gWX    = gX - SIZE_X / 2f;
        float gWZ    = gZ - SIZE_Z / 2f;
        float greenExclude = (greenRadius + 5f) * (greenRadius + 5f);

        boolean isTeeRow = teeTileXR >= 0
                && zoneXL <= teeTileXR && zoneXR >= teeTileXL
                && bzL <= teeTileZR && bzR >= teeTileZL;

        // Pre-place one building that fully contains the tee tiles (5-unit margin each side).
        // The normal packing loop then fills buildings on either side of this one.
        final int TEE_BLD_MARGIN = 5;
        boolean teePlaced = false;
        int teeBldXL = 0, teeBldXR = -1;
        if (isTeeRow) {
            teeBldXL = Math.max(zoneXL + BLD_CLR, teeTileXL - TEE_BLD_MARGIN);
            teeBldXR = Math.min(zoneXR - BLD_CLR, teeTileXR + TEE_BLD_MARGIN);
            if (teeBldXR - teeBldXL >= 3) {
                float tw  = teeBldXR - teeBldXL + 1;
                float twx = (teeBldXL + teeBldXR) / 2f - SIZE_X / 2f;
                float nearX = MathUtils.clamp(gWX, twx - tw / 2f, twx + tw / 2f);
                float nearZ = MathUtils.clamp(gWZ, worldZ - bd / 2f, worldZ + bd / 2f);
                float ddx = nearX - gWX, ddz = nearZ - gWZ;
                if (ddx * ddx + ddz * ddz >= greenExclude) {
                    monoliths.add(new Monolith(twx, plazaH - UNDERGROUND, worldZ, tw, teeBldH, bd, 0f));
                    teePlaced = true;
                }
            }
        }

        boolean firstBuilding = true;
        int bxL = zoneXL + BLD_CLR;

        while (bxL + 4 <= zoneXR - BLD_CLR) {
            // Jump past the pre-placed tee building when we reach its X range.
            if (teePlaced && bxL >= teeBldXL) {
                bxL = teeBldXR + 1 + (3 + rng.nextInt(4));
                teePlaced = false; // only jump once
                continue;
            }

            // Cap available width so normal buildings don't reach into the tee building's space.
            int limit = (teePlaced) ? teeBldXL - 1 - BLD_CLR : zoneXR - BLD_CLR;
            int avail = limit - bxL + 1;
            if (avail < 4) {
                if (teePlaced) { bxL = teeBldXR + 1 + (3 + rng.nextInt(4)); teePlaced = false; continue; }
                break;
            }
            int w = Math.min(20 + rng.nextInt(21), avail);
            if (w < 4) {
                if (teePlaced) { bxL = teeBldXR + 1 + (3 + rng.nextInt(4)); teePlaced = false; continue; }
                break;
            }
            int bxR = bxL + w - 1;

            float buildH = buildingHeight(canadaSquare && firstBuilding, skyscraper, centerBuilding);
            buildH = Math.min(buildH, maxH);
            int gap = 3 + rng.nextInt(4);

            float worldX = (bxL + bxR) / 2f - SIZE_X / 2f;

            float nearX = MathUtils.clamp(gWX, worldX - w / 2f, worldX + w / 2f);
            float nearZ = MathUtils.clamp(gWZ, worldZ - bd / 2f, worldZ + bd / 2f);
            float dx = nearX - gWX, dz = nearZ - gWZ;
            boolean overlapsGreen = dx * dx + dz * dz < greenExclude;

            if (!overlapsGreen) {
                monoliths.add(new Monolith(worldX, plazaH - UNDERGROUND, worldZ, w, buildH, bd, 0f));
                if (rng.nextFloat() < 0.05f) {
                    float buildTopY = (plazaH - UNDERGROUND) + buildH;
                    int gardenType = rng.nextInt(3); // 0=LAWN, 1=TREES, 2=SAND
                    placeRooftopGarden(map, heights, trees, bxL, bxR, bzL, bzR,
                                       buildTopY, SIZE_X, SIZE_Z, gardenType);
                }
                firstBuilding = false;
            }

            bxL = bxR + 1 + gap;
        }
    }

    /**
     * Stamps one of three rooftop garden types onto the building's cell footprint.
     * All garden cells are raised to buildTopY + 0.03 so the terrain mesh renders
     * just above the building's top face.
     *
     * type 0 — LAWN:  1-cell bare border, 1-cell DEEP_ROUGH apron, FAIRWAY interior.
     * type 1 — TREES: 1-cell bare border, 1-cell DEEP_ROUGH apron, ROUGH interior
     *                 with ~20% DEEP_ROUGH patches, high-density small trees inside.
     * type 2 — SAND:  no bare border, 2-cell ROUGH fringe, SAND interior,
     *                 a few small trees on the fringe.
     */
    private void placeRooftopGarden(Terrain.TerrainType[][] map, float[][] heights,
                                     List<Tree> trees,
                                     int bxL, int bxR, int bzL, int bzR,
                                     float buildTopY, int SIZE_X, int SIZE_Z, int type) {
        // BORDER must be ≥1 for all types: the outermost BORDER cells stay at plazaH so the
        // height step up to rooftop level is fully inside the building walls and invisible.
        final int BORDER = 1;
        final int APRON  = (type == 2) ? 2 : 1; // fringe/apron thickness in cells

        int gardenXL = bxL + BORDER;
        int gardenXR = bxR - BORDER;
        int gardenZL = bzL + BORDER;
        int gardenZR = bzR - BORDER;

        // Need room for the apron ring plus at least one interior cell on each axis
        if (gardenXR - gardenXL < 2 * APRON + 1 || gardenZR - gardenZL < 2 * APRON + 1) return;

        float gardenH = buildTopY + 0.03f;
        float gardenBaseRotation = rng.nextFloat() * 360f;
        float treeH   = data.getTreeHeight() * (0.45f + rng.nextFloat() * 0.2f);
        float foliageR = data.getFoliageRadius() * 0.6f;

        for (int x = gardenXL; x <= gardenXR; x++) {
            if (x < 0 || x >= SIZE_X) continue;
            for (int z = gardenZL; z <= gardenZR; z++) {
                if (z < 0 || z >= SIZE_Z) continue;
                // Never overwrite the tee surface
                if (map[x][z] == Terrain.TerrainType.TEE) continue;

                boolean isApron = x < gardenXL + APRON || x > gardenXR - APRON
                               || z < gardenZL + APRON || z > gardenZR - APRON;

                switch (type) {
                    case 0: // LAWN
                        map[x][z] = isApron ? Terrain.TerrainType.DEEP_ROUGH : Terrain.TerrainType.FAIRWAY;
                        break;
                    case 1: // TREES
                        if (isApron) {
                            map[x][z] = Terrain.TerrainType.DEEP_ROUGH;
                        } else {
                            map[x][z] = (rng.nextFloat() < 0.20f)
                                    ? Terrain.TerrainType.DEEP_ROUGH : Terrain.TerrainType.ROUGH;
                        }
                        break;
                    case 2: // SAND
                        map[x][z] = isApron ? Terrain.TerrainType.ROUGH : Terrain.TerrainType.SAND;
                        break;
                }
                heights[x][z] = gardenH;
            }
        }

        // Tree placement (interior only — not on the apron)
        int innerXL = gardenXL + APRON;
        int innerXR = gardenXR - APRON;
        int innerZL = gardenZL + APRON;
        int innerZR = gardenZR - APRON;

        if (type == 1) {
            // TREES — high density, placed on interior cells
            for (int x = innerXL; x <= innerXR; x++) {
                if (x < 0 || x >= SIZE_X) continue;
                for (int z = innerZL; z <= innerZR; z++) {
                    if (z < 0 || z >= SIZE_Z) continue;
                    if (rng.nextFloat() < 0.06f) {
                        float wx = (x + rng.nextFloat()) - SIZE_X / 2f;
                        float wz = (z + rng.nextFloat()) - SIZE_Z / 2f;
                        trees.add(new Tree(wx, gardenH, wz,
                                treeH, data.getTrunkRadius(), foliageR,
                                data.getTreeScheme(), rng, gardenBaseRotation));
                    }
                }
            }
        } else if (type == 2) {
            // SAND — a few trees on the ROUGH fringe (the apron band)
            int treeCount = 2 + rng.nextInt(4);
            for (int i = 0; i < treeCount; i++) {
                // Pick a random fringe cell
                int rx = gardenXL + rng.nextInt(gardenXR - gardenXL + 1);
                int rz = gardenZL + rng.nextInt(gardenZR - gardenZL + 1);
                // Re-roll until we land on a fringe cell (max a few tries)
                for (int attempt = 0; attempt < 8; attempt++) {
                    boolean onFringe = rx < gardenXL + APRON || rx > gardenXR - APRON
                                    || rz < gardenZL + APRON || rz > gardenZR - APRON;
                    if (onFringe) break;
                    rx = gardenXL + rng.nextInt(gardenXR - gardenXL + 1);
                    rz = gardenZL + rng.nextInt(gardenZR - gardenZL + 1);
                }
                if (rx >= 0 && rx < SIZE_X && rz >= 0 && rz < SIZE_Z) {
                    float wx = (rx + rng.nextFloat()) - SIZE_X / 2f;
                    float wz = (rz + rng.nextFloat()) - SIZE_Z / 2f;
                    trees.add(new Tree(wx, gardenH, wz,
                            treeH, data.getTrunkRadius(), foliageR,
                            data.getTreeScheme(), rng, gardenBaseRotation));
                }
            }
        }
    }

    private float buildingHeight(boolean isCanadaSquare, boolean skyscraper, boolean center) {
        if (isCanadaSquare) return 55f + rng.nextFloat() * 10f;
        if (center)         return 3f  + rng.nextFloat() * Math.max(1f, data.getTeeHeight() / 2f - 3f);
        if (skyscraper)     return 80f + rng.nextFloat() * 20f;
        return                      10f + rng.nextFloat() * 55f;
    }

    // ── Park formal garden layout ─────────────────────────────────────────────

    /**
     * Paints the park as a formal London-square garden:
     *
     *   [ROUGH border 3–4u] [STONE perimeter path 3–4u] [FAIRWAY + clustered trees]
     *              [STONE cardinal paths N/S/E/W 3u wide]
     *                    [STONE pond ring 2u] [circular pond STONE floor]
     *
     * Zone priority (outer → inner):
     *   1. ROUGH border       — outer ring, trees ~7%
     *   2. Pond interior      — STONE floor depressed to pondWater−0.15 (renders as water)
     *   3. Pond border ring   — STONE at plazaH (2-cell rim around pond)
     *   4. Perimeter path     — STONE immediately inside the rough border
     *   5. Cardinal paths     — STONE N-S and E-W bands through the centre
     *   6. FAIRWAY            — remainder, clustered trees via Gaussian blobs
     *
     * Tree clusters: the FAIRWAY interior is divided into 4 quadrants by the cardinal
     * paths.  Each quadrant gets 1–2 clusters (par 4: 3–5 total; par 5: 5–7 total).
     * Each cluster has a Gaussian density falloff producing a roughly circular blob.
     * Trees are only ever placed on FAIRWAY tiles — stone paths and rough are unaffected.
     */
    private void applyParkFeatures(Terrain.TerrainType[][] map, float[][] heights,
                                   List<Tree> trees,
                                   int parkXL, int parkXR, int parkStartZ, int parkEndZ,
                                   float plazaH, float pondWater, int SIZE_X, int SIZE_Z,
                                   Random parkRng) {
        final int roughBorder  = 3 + parkRng.nextInt(2);  // 3–4 cells
        final int perimPathW   = 3 + parkRng.nextInt(2);  // 3–4 cells
        final int pondRadius   = 12;
        final int pondRingW    = 2;
        final int cardHalfW    = 1;  // ±1 = 3 cells wide

        final int cX = (parkXL + parkXR) / 2;
        final int cZ = (parkStartZ + parkEndZ) / 2;
        final float pondFloor  = pondWater - 0.15f;

        final float treeH    = data.getTreeHeight() * 0.75f;   // slightly smaller than border trees
        final float foliageR = data.getFoliageRadius() * 0.75f;
        final float baseRot  = parkRng.nextFloat() * 360f;

        // ── Generate cluster centres for the FAIRWAY tree blobs ───────────────
        // Total clusters: par 4 → 3–5, par 5 → 5–7.  Distributed across 4 quadrants
        // (1–2 per quadrant) so the blobs feel spread out, not bunched.
        final int totalClusters = (data.getPar() == 5)
                ? (5 + parkRng.nextInt(3))   // 5–7
                : (3 + parkRng.nextInt(3));   // 3–5

        // Interior bounds (inside rough border + perimeter path)
        final int intXL = parkXL     + roughBorder + perimPathW;
        final int intXR = parkXR     - roughBorder - perimPathW;
        final int intZL = parkStartZ + roughBorder + perimPathW;
        final int intZR = parkEndZ   - roughBorder - perimPathW;
        final int cardClear = cardHalfW + 4;         // cluster centres stay away from paths
        final int pondClear = pondRadius + pondRingW + 4;  // and away from the pond

        // Quadrant safe zones [xL, xR, zL, zR] for cluster centre placement
        int[][] quads = {
            { intXL,          cX - cardClear, intZL,          cZ - cardClear },  // top-left
            { cX + cardClear, intXR,          intZL,          cZ - cardClear },  // top-right
            { intXL,          cX - cardClear, cZ + cardClear, intZR          },  // bottom-left
            { cX + cardClear, intXR,          cZ + cardClear, intZR          },  // bottom-right
        };

        // Distribute totalClusters: each quadrant gets a base count, extras go to randomly
        // chosen quadrants so no quadrant ever gets more than 2.
        int[] perQuad = new int[4];
        int   base    = totalClusters / 4;
        int   extra   = totalClusters % 4;
        for (int q = 0; q < 4; q++) perQuad[q] = base;
        // Hand out extras to random distinct quadrants (Fisher-Yates partial shuffle)
        int[] qOrder = { 0, 1, 2, 3 };
        for (int i = 0; i < extra; i++) {
            int j = i + parkRng.nextInt(4 - i);
            int tmp = qOrder[i]; qOrder[i] = qOrder[j]; qOrder[j] = tmp;
            perQuad[qOrder[i]]++;
        }

        int[]   clCX    = new int[totalClusters];
        int[]   clCZ    = new int[totalClusters];
        float[] clSigma = new float[totalClusters];
        float[] clPeak  = new float[totalClusters];
        int     numCl   = 0;

        for (int q = 0; q < 4; q++) {
            int[] qb = quads[q];
            int   qxW = qb[1] - qb[0];
            int   qzW = qb[3] - qb[2];
            if (qxW < 3 || qzW < 3) continue;

            for (int ic = 0; ic < perQuad[q]; ic++) {
                // Rejection-sample a point that clears the pond
                int cx_ = -1, cz_ = -1;
                for (int attempt = 0; attempt < 15; attempt++) {
                    int tx = qb[0] + parkRng.nextInt(qxW);
                    int tz = qb[2] + parkRng.nextInt(qzW);
                    float ddx = tx - cX, ddz = tz - cZ;
                    if (ddx * ddx + ddz * ddz > (float) pondClear * pondClear) {
                        cx_ = tx; cz_ = tz; break;
                    }
                }
                if (cx_ < 0) continue;
                clCX[numCl]    = cx_;
                clCZ[numCl]    = cz_;
                clSigma[numCl] = 8f + parkRng.nextFloat() * 5f;    // 8–13 cell hard radius
                clPeak[numCl]  = 0.15f + parkRng.nextFloat() * 0.10f; // 15–25% flat density
                numCl++;
            }
        }
        final int NUM_CLUSTERS = numCl;

        // ── Main paint loop ───────────────────────────────────────────────────
        for (int x = parkXL; x <= parkXR; x++) {
            if (x < 0 || x >= SIZE_X) continue;
            for (int z = parkStartZ; z <= parkEndZ; z++) {
                if (z < 0 || z >= SIZE_Z) continue;
                Terrain.TerrainType cur = map[x][z];
                if (cur == Terrain.TerrainType.TEE   ||
                    cur == Terrain.TerrainType.GREEN  ||
                    cur == Terrain.TerrainType.FRINGE) continue;

                int   distEdge   = Math.min(Math.min(x - parkXL, parkXR - x),
                                            Math.min(z - parkStartZ, parkEndZ - z));
                float dx         = x - cX;
                float dz         = z - cZ;
                float distCenter = (float) Math.sqrt(dx * dx + dz * dz);

                if (distEdge < roughBorder) {
                    // ── Outer rough border ────────────────────────────────────
                    map[x][z]     = Terrain.TerrainType.ROUGH;
                    heights[x][z] = plazaH;
                    if (parkRng.nextFloat() < 0.07f) {
                        float wx = (x + parkRng.nextFloat()) - SIZE_X / 2f;
                        float wz = (z + parkRng.nextFloat()) - SIZE_Z / 2f;
                        trees.add(new Tree(wx, plazaH, wz, data.getTreeHeight(),
                                data.getTrunkRadius(), data.getFoliageRadius(),
                                data.getTreeScheme(), parkRng, baseRot));
                    }
                } else if (distCenter < pondRadius) {
                    // ── Pond interior — STONE floor, water plane renders above ─
                    map[x][z]     = Terrain.TerrainType.STONE;
                    heights[x][z] = pondFloor;
                } else if (distCenter < pondRadius + pondRingW) {
                    // ── Pond border ring ──────────────────────────────────────
                    map[x][z]     = Terrain.TerrainType.STONE;
                    heights[x][z] = plazaH;
                } else if (distEdge < roughBorder + perimPathW) {
                    // ── Perimeter stone path ──────────────────────────────────
                    map[x][z]     = Terrain.TerrainType.STONE;
                    heights[x][z] = plazaH;
                } else if (Math.abs(dx) <= cardHalfW || Math.abs(dz) <= cardHalfW) {
                    // ── Cardinal N-S / E-W paths ──────────────────────────────
                    map[x][z]     = Terrain.TerrainType.STONE;
                    heights[x][z] = plazaH;
                } else {
                    // ── FAIRWAY interior — Gaussian cluster trees ─────────────
                    map[x][z]     = Terrain.TerrainType.FAIRWAY;
                    heights[x][z] = plazaH;
                    // Flat-top circle: uniform density inside the radius, 2-cell soft edge.
                    // Clusters don't stack — take the max contribution so overlaps don't
                    // artificially double the density.
                    float prob = 0f;
                    final float EDGE = 2f;
                    for (int i = 0; i < NUM_CLUSTERS; i++) {
                        float cdx  = x - clCX[i], cdz = z - clCZ[i];
                        float dist = (float) Math.sqrt(cdx * cdx + cdz * cdz);
                        float r    = clSigma[i];
                        if (dist <= r + EDGE) {
                            float t = dist <= r ? 1f : 1f - (dist - r) / EDGE;
                            prob = Math.max(prob, clPeak[i] * t);
                        }
                    }
                    if (parkRng.nextFloat() < prob) {
                        float wx = (x + parkRng.nextFloat()) - SIZE_X / 2f;
                        float wz = (z + parkRng.nextFloat()) - SIZE_Z / 2f;
                        trees.add(new Tree(wx, plazaH, wz, treeH, data.getTrunkRadius(),
                                foliageR, data.getTreeScheme(), parkRng, baseRot));
                    }
                }
            }
        }
    }

    // ── Gutter / road-border pass ─────────────────────────────────────────────

    private void placeGutterPatches(Terrain.TerrainType[][] map,
                                    int innerRoadXL, int innerRoadXR,
                                    int outerRoadXL, int outerRoadXR,
                                    int nsZStart,    int nsZEnd,
                                    List<int[]> ewRoads,
                                    List<int[]> junctions,
                                    int SIZE_X,      int SIZE_Z) {
        int[] nsXBorders = {
            innerRoadXL - 1, innerRoadXR + 1,
            outerRoadXL - 1, outerRoadXR + 1
        };
        for (int bx : nsXBorders) {
            if (bx < 0 || bx >= SIZE_X) continue;
            for (int z = nsZStart; z <= nsZEnd; z++) {
                if (inJunction(junctions, bx, z)) continue;
                if (map[bx][z] == Terrain.TerrainType.STONE)
                    map[bx][z] = Terrain.TerrainType.DEEP_ROUGH;
            }
        }

        for (int[] road : ewRoads) {
            int[] ewZBorders = { road[0] - 1, road[1] + 1 };
            for (int bz : ewZBorders) {
                if (bz < 0 || bz >= SIZE_Z) continue;
                for (int x = 0; x < SIZE_X; x++) {
                    if (inJunction(junctions, x, bz)) continue;
                    if (map[x][bz] == Terrain.TerrainType.STONE)
                        map[x][bz] = Terrain.TerrainType.DEEP_ROUGH;
                }
            }
        }
    }

    private static boolean inJunction(List<int[]> junctions, int x, int z) {
        for (int[] j : junctions) {
            if (x >= j[0] && x <= j[1] && z >= j[2] && z <= j[3]) return true;
        }
        return false;
    }
}
