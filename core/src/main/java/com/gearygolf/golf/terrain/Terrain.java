package com.gearygolf.golf.terrain;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.VertexAttributes;
import com.badlogic.gdx.graphics.g3d.*;
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute;
import com.badlogic.gdx.graphics.g3d.utils.MeshPartBuilder;
import com.badlogic.gdx.graphics.g3d.utils.ModelBuilder;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Quaternion;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.math.Vector3;
import com.gearygolf.golf.ball.ShotDifficulty;
import com.gearygolf.golf.terrain.features.PuttingGreenGenerator;
import com.gearygolf.golf.terrain.objects.Monolith;
import com.gearygolf.golf.terrain.objects.TerrainObject;
import com.gearygolf.golf.terrain.objects.Tree;
import com.gearygolf.golf.util.PerfLog;

import java.util.ArrayList;
import java.util.List;

public class Terrain {

    private final int SIZE_X;
    private final int SIZE_Z;
    private final int CHUNK_Z = 64;
    private final int CHUNK_X = 64;
    private final float SCALE = 1f;

    private ModelInstance waterInstance;
    private final List<ModelInstance> chunks = new ArrayList<>();
    private TerrainType[][] terrainMap;
    private float[][] heightMap;

    private final List<TerrainObject> allObjects = new ArrayList<>();
    private final List<Tree> trees = new ArrayList<>();
    private final List<Monolith> monoliths = new ArrayList<>();

    private Vector3 teeCenter;
    private Vector3 holePosition;
    private Hole physicalHole;
    private ModelInstance flagInstance;
    private ModelInstance teeInstance;
    private float holeSize = 0.55f;
    private float waterLevel;
    private float greenMinH = Float.MAX_VALUE, greenMaxH = -Float.MAX_VALUE;

    // Flag pole wobble — damped sinusoidal oscillation triggered on ball impact
    private float wobbleAmplitude = 0f;
    private long  wobbleStartNanos = 0L;
    private static final float WOBBLE_FREQUENCY = 12f; // rad/s (~2 Hz)
    private static final float WOBBLE_DECAY     = 3f;  // e^-3 ≈ 5% after 1 s

    // Flag pole raise — lifts the flag when the ball approaches so it doesn't obstruct the putt
    private float flagRaiseT = 0f;
    private static final float FLAG_RAISE_RADIUS = 6f;  // units — raise begins within this distance
    private static final float FLAG_RAISE_MAX    = 0.75f; // units lifted when fully raised
    private final Vector3 tempFlagBase = new Vector3();

    private final float CELL_SIZE = 10.0f;
    private List<TerrainObject>[][] objectGrid;
    private int gridCols, gridRows;
    private int occlusionCheckIndex = 0;
    private static final int OCCLUSION_CHECKS_PER_FRAME = 20;

    // Reusable buffers for getTreesAt / getMonolithsAt — callers consume immediately via for-each.
    // ArrayList auto-resizes, so these never silently drop items; initial capacities are just hints.
    // The assert in getNearbyObjects fires if a single query returns an unexpectedly large result,
    // which would indicate the generator is placing far too many objects in adjacent grid cells.
    private static final int NEARBY_OVERFLOW_WARN = 200;
    private final List<TerrainObject> nearbyBuffer = new ArrayList<>(50);
    private final List<Tree> treeBuffer = new ArrayList<>(20);
    private final List<Monolith> monolithBuffer = new ArrayList<>(10);

    public Terrain(ITerrainGenerator generator, float initialWaterLevel, int dynamicSizeZ, int sizeX) {
        this.SIZE_X = sizeX;
        this.SIZE_Z = dynamicSizeZ;
        this.waterLevel = initialWaterLevel;
        this.terrainMap = new TerrainType[SIZE_X][SIZE_Z];
        this.heightMap = new float[SIZE_X][SIZE_Z];
        this.teeCenter = new Vector3();
        this.holePosition = new Vector3();

        long tTotal = PerfLog.now();
        PerfLog.snapshot("Terrain() start  SIZE_X=" + SIZE_X + " SIZE_Z=" + SIZE_Z);

        initializeGrids();

        long tGen = PerfLog.now();
        generator.generate(terrainMap, heightMap, trees, monoliths, teeCenter, holePosition);
        PerfLog.log("generator.generate()", tGen);

        allObjects.addAll(trees);
        allObjects.addAll(monoliths);

        float surfaceY = getSurfaceHeightAt(holePosition.x, holePosition.z);
        this.holePosition.set(holePosition.x, surfaceY, holePosition.z);
        this.physicalHole = new Hole(holePosition, getNormalAt(holePosition.x, holePosition.z), holeSize / 2f);
        this.teeCenter.y = getSurfaceHeightAt(teeCenter.x, teeCenter.z);

        if (generator instanceof ClassicGenerator) {
            this.waterLevel = ((ClassicGenerator) generator).getData().getWaterLevel();
        } else {
            this.waterLevel = -1;
        }

        long tGrid = PerfLog.now();
        populateGrids();
        PerfLog.log("populateGrids()", tGrid);

        long tGreenBounds = PerfLog.now();
        calculateGreenBounds();
        PerfLog.log("calculateGreenBounds()", tGreenBounds);

        long tWater = PerfLog.now();
        createWaterPlane();
        PerfLog.log("createWaterPlane()", tWater);

        int chunkCountX = (int) Math.ceil((float) SIZE_X / CHUNK_X);
        int chunkCountZ = (int) Math.ceil((float) SIZE_Z / CHUNK_Z);
        PerfLog.snapshot("before buildChunks  count=" + chunkCountX * chunkCountZ);
        long tChunks = PerfLog.now();
        for (int x = 0; x < SIZE_X; x += CHUNK_X) {
            for (int z = 0; z < SIZE_Z; z += CHUNK_Z) {
                chunks.add(buildChunk(x, Math.min(x + CHUNK_X, SIZE_X), z, Math.min(z + CHUNK_Z, SIZE_Z)));
            }
        }
        PerfLog.log("buildChunks (all)", tChunks);

        long tFlag = PerfLog.now();
        createFlag(holePosition);
        PerfLog.log("createFlag()", tFlag);

        if (!(generator instanceof PuttingGreenGenerator)) {
            long tTee = PerfLog.now();
            createTee(teeCenter);
            PerfLog.log("createTee()", tTee);
        }

        PerfLog.total("Terrain() constructor TOTAL", tTotal);
    }

    @SuppressWarnings("unchecked")
    private void initializeGrids() {
        gridCols = MathUtils.ceil((SIZE_X * SCALE) / CELL_SIZE);
        gridRows = MathUtils.ceil((SIZE_Z * SCALE) / CELL_SIZE);
        objectGrid = new ArrayList[gridCols][gridRows];

        for (int x = 0; x < gridCols; x++) {
            for (int z = 0; z < gridRows; z++) {
                objectGrid[x][z] = new ArrayList<>();
            }
        }
    }

    private void populateGrids() {
        float offsetX = (SIZE_X * SCALE) / 2f;
        float offsetZ = (SIZE_Z * SCALE) / 2f;

        for (TerrainObject obj : allObjects) {
            if (obj instanceof Monolith) {
                // Register large Monoliths in every grid cell their footprint covers so
                // getNearbyObjects() finds them regardless of where the ball hits.
                Monolith m = (Monolith) obj;
                float minX = m.getPosition().x - m.width  / 2f;
                float maxX = m.getPosition().x + m.width  / 2f;
                float minZ = m.getPosition().z - m.depth  / 2f;
                float maxZ = m.getPosition().z + m.depth  / 2f;
                int gxMin = MathUtils.clamp((int) ((minX + offsetX) / CELL_SIZE), 0, gridCols - 1);
                int gxMax = MathUtils.clamp((int) ((maxX + offsetX) / CELL_SIZE), 0, gridCols - 1);
                int gzMin = MathUtils.clamp((int) ((minZ + offsetZ) / CELL_SIZE), 0, gridRows - 1);
                int gzMax = MathUtils.clamp((int) ((maxZ + offsetZ) / CELL_SIZE), 0, gridRows - 1);
                for (int gx = gxMin; gx <= gxMax; gx++) {
                    for (int gz = gzMin; gz <= gzMax; gz++) {
                        objectGrid[gx][gz].add(obj);
                    }
                }
            } else {
                int gx = MathUtils.clamp((int) ((obj.getPosition().x + offsetX) / CELL_SIZE), 0, gridCols - 1);
                int gz = MathUtils.clamp((int) ((obj.getPosition().z + offsetZ) / CELL_SIZE), 0, gridRows - 1);
                objectGrid[gx][gz].add(obj);
            }
        }
    }

    private void calculateGreenBounds() {
        List<Float> greenHeights = new ArrayList<>();
        float sum = 0;
        for (int x = 0; x < SIZE_X; x++) {
            for (int z = 0; z < SIZE_Z; z++) {
                if (terrainMap[x][z] == TerrainType.GREEN) {
                    float h = heightMap[x][z];
                    greenHeights.add(h);
                    sum += h;
                }
            }
        }
        if (greenHeights.isEmpty()) {
            greenMinH = 0;
            greenMaxH = 10;
            return;
        }
        float averageHeight = sum / greenHeights.size();
        float threshold = 5.0f;
        greenMinH = Float.MAX_VALUE;
        greenMaxH = -Float.MAX_VALUE;
        boolean validFound = false;
        for (float h : greenHeights) {
            if (Math.abs(h - averageHeight) > threshold) continue;
            greenMinH = Math.min(greenMinH, h);
            greenMaxH = Math.max(greenMaxH, h);
            validFound = true;
        }
        if (!validFound) {
            greenMinH = averageHeight - 1;
            greenMaxH = averageHeight + 1;
        }
    }

    public void render(ModelBatch batch, Environment env) {
        for (ModelInstance chunk : chunks) {
            batch.render(chunk, env);
        }
        batch.flush();

        if (waterInstance != null) {
            Gdx.gl.glEnable(GL20.GL_POLYGON_OFFSET_FILL);
            Gdx.gl.glPolygonOffset(-0.1f, -0.002f);
            Gdx.gl.glDepthFunc(GL20.GL_LEQUAL);

            batch.render(waterInstance, env);
            batch.flush();

            Gdx.gl.glDisable(GL20.GL_POLYGON_OFFSET_FILL);
            Gdx.gl.glDepthFunc(GL20.GL_LESS);
        }

        for (TerrainObject obj : allObjects) obj.render(batch, env);
        if (physicalHole != null) physicalHole.render(batch, env);
        if (flagInstance != null) batch.render(flagInstance, env);
        if (teeInstance != null) batch.render(teeInstance, env);
    }

    public void updateCameraOcclusion(Vector3 cameraPos, Vector3 ballPos, float delta) {
        int total = allObjects.size();
        if (total > 0) {
            int count = Math.min(OCCLUSION_CHECKS_PER_FRAME, total);
            for (int i = 0; i < count; i++) {
                TerrainObject obj = allObjects.get((occlusionCheckIndex + i) % total);
                obj.setTargetAlpha(obj.isOccluding(cameraPos, ballPos) ? 0.3f : 1.0f);
            }
            occlusionCheckIndex = (occlusionCheckIndex + count) % total;
        }
        for (TerrainObject obj : allObjects) obj.update(delta);
    }

    public List<Tree> getTreesAt(float worldX, float worldZ) {
        treeBuffer.clear();
        for (TerrainObject obj : getNearbyObjects(worldX, worldZ)) {
            if (obj instanceof Tree) treeBuffer.add((Tree) obj);
        }
        return treeBuffer;
    }

    public List<Monolith> getMonolithsAt(float worldX, float worldZ) {
        monolithBuffer.clear();
        for (TerrainObject obj : getNearbyObjects(worldX, worldZ)) {
            if (obj instanceof Monolith) monolithBuffer.add((Monolith) obj);
        }
        return monolithBuffer;
    }

    private List<TerrainObject> getNearbyObjects(float worldX, float worldZ) {
        int gx = MathUtils.clamp((int) ((worldX + (SIZE_X * SCALE / 2f)) / CELL_SIZE), 0, gridCols - 1);
        int gz = MathUtils.clamp((int) ((worldZ + (SIZE_Z * SCALE / 2f)) / CELL_SIZE), 0, gridRows - 1);
        nearbyBuffer.clear();
        int radius = 2;
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                int nx = gx + x, nz = gz + z;
                if (nx >= 0 && nx < gridCols && nz >= 0 && nz < gridRows) {
                    nearbyBuffer.addAll(objectGrid[nx][nz]);
                }
            }
        }
        assert nearbyBuffer.size() <= NEARBY_OVERFLOW_WARN
                : "nearbyBuffer unexpectedly large (" + nearbyBuffer.size() + "); check generator object density";
        return nearbyBuffer;
    }

    public float getSurfaceHeightAt(float worldX, float worldZ) {
        float localX = worldX + (SIZE_X * SCALE / 2f);
        float localZ = worldZ + (SIZE_Z * SCALE / 2f);
        int ix = MathUtils.clamp((int) (localX / SCALE), 0, SIZE_X - 2);
        int iz = MathUtils.clamp((int) (localZ / SCALE), 0, SIZE_Z - 2);
        float fx = (localX / SCALE) - ix;
        float fz = (localZ / SCALE) - iz;
        float h00 = heightMap[ix][iz], h10 = heightMap[ix + 1][iz];
        float h01 = heightMap[ix][iz + 1], h11 = heightMap[ix + 1][iz + 1];
        return MathUtils.lerp(MathUtils.lerp(h00, h10, fx), MathUtils.lerp(h01, h11, fx), fz);
    }

    public float getHeightAt(float worldX, float worldZ) {
        float baseHeight = getSurfaceHeightAt(worldX, worldZ);
        float distToHole = Vector2.dst(worldX, worldZ, holePosition.x, holePosition.z);
        float rimRadius = holeSize / 2.0f;
        float floorBoundary = rimRadius * 0.8f;
        float outerBoundary = rimRadius * 1.2f;
        float targetDepth = 0.4f;
        if (distToHole <= floorBoundary) return baseHeight - targetDepth;
        if (distToHole < outerBoundary) {
            float t = (distToHole - floorBoundary) / (outerBoundary - floorBoundary);
            return baseHeight - (targetDepth * (1.0f - t));
        }
        return baseHeight;
    }

    public Vector3 getNormalAt(float worldX, float worldZ) {
        return getNormalAt(worldX, worldZ, true);
    }

    public Vector3 getNormalAt(float worldX, float worldZ, boolean forPhysics) {
        float rimRadius = holeSize / 2.0f;
        float sampleEps = 0.005f;
        float distToHole = Vector2.dst(worldX, worldZ, holePosition.x, holePosition.z);
        float hL = getHeightAt(worldX - sampleEps, worldZ), hR = getHeightAt(worldX + sampleEps, worldZ);
        float hD = getHeightAt(worldX, worldZ - sampleEps), hU = getHeightAt(worldX, worldZ + sampleEps);
        float yWeight = 2.0f;
        if (forPhysics && distToHole < rimRadius * 1.2f && distToHole > rimRadius * 0.8f) yWeight = 1.5f;
        Vector3 normal = new Vector3(hL - hR, yWeight * sampleEps, hD - hU).nor();
        normal.set(
            Float.intBitsToFloat(Float.floatToRawIntBits(normal.x) & 0xFFFFFFE0),
            Float.intBitsToFloat(Float.floatToRawIntBits(normal.y) & 0xFFFFFFE0),
            Float.intBitsToFloat(Float.floatToRawIntBits(normal.z) & 0xFFFFFFE0));
        if (forPhysics && distToHole <= rimRadius * 0.8f) {
            float bL = getSurfaceHeightAt(worldX - sampleEps, worldZ), bR = getSurfaceHeightAt(worldX + sampleEps, worldZ);
            float bD = getSurfaceHeightAt(worldX, worldZ - sampleEps), bU = getSurfaceHeightAt(worldX, worldZ + sampleEps);
            normal.set(bL - bR, 2.0f * sampleEps, bD - bU).nor();
            normal.set(
                Float.intBitsToFloat(Float.floatToRawIntBits(normal.x) & 0xFFFFFFE0),
                Float.intBitsToFloat(Float.floatToRawIntBits(normal.y) & 0xFFFFFFE0),
                Float.intBitsToFloat(Float.floatToRawIntBits(normal.z) & 0xFFFFFFE0));
        }
        return normal;
    }

    private ModelInstance buildChunk(int xStart, int xEnd, int zStart, int zEnd) {
        ModelBuilder builder = new ModelBuilder();
        builder.begin();
        MeshPartBuilder meshBuilder = builder.part("terrain_chunk", GL20.GL_TRIANGLES,
                VertexAttributes.Usage.Position | VertexAttributes.Usage.Normal | VertexAttributes.Usage.ColorPacked,
                new Material());
        for (int x = xStart; x < xEnd && x < SIZE_X - 1; x++) {
            for (int z = zStart; z < zEnd && z < SIZE_Z - 1; z++) {
                Vector3 v00 = vertex(x, z), v10 = vertex(x + 1, z), v01 = vertex(x, z + 1), v11 = vertex(x + 1, z + 1);
                TerrainType type = terrainMap[x][z];
                TerrainMeshHelper.buildTriangle(meshBuilder, v00, v10, v11, type, greenMinH, greenMaxH);
                TerrainMeshHelper.buildTriangle(meshBuilder, v00, v11, v01, type, greenMinH, greenMaxH);
            }
        }
        ModelInstance instance = new ModelInstance(builder.end());
        instance.transform.setToTranslation(-SIZE_X * SCALE / 2f, 0, -SIZE_Z * SCALE / 2f);
        return instance;
    }

    private Vector3 vertex(int x, int z) {
        return new Vector3(x * SCALE, heightMap[x][z], z * SCALE);
    }

    private void createFlag(Vector3 pos) {
        ModelBuilder mb = new ModelBuilder();
        mb.begin();
        mb.part("pole", GL20.GL_TRIANGLES, VertexAttributes.Usage.Position | VertexAttributes.Usage.Normal,
                new Material(ColorAttribute.createDiffuse(Color.WHITE))).cylinder(0.1f, 5f, 0.1f, 8);
        Material flagMat = new Material(ColorAttribute.createDiffuse(Color.RED));
        flagMat.set(new com.badlogic.gdx.graphics.g3d.attributes.IntAttribute(com.badlogic.gdx.graphics.g3d.attributes.IntAttribute.CullFace, 0));
        mb.part("flag", GL20.GL_TRIANGLES, VertexAttributes.Usage.Position | VertexAttributes.Usage.Normal, flagMat)
                .rect(0.1f, 1.5f, 0f, 0.1f, 2.5f, 0f, 1.6f, 2.5f, 0f, 1.6f, 1.5f, 0f, 0f, 0f, 1f);
        flagInstance = new ModelInstance(mb.end());
        updateFlagTransform(pos, 1.0f, 0f, 0f, 0f);
    }

    private void updateFlagTransform(Vector3 pos, float scale, float rotationY, float wobbleDegrees, float yOffset) {
        if (flagInstance == null) return;
        flagInstance.transform.setToTranslation(pos.x, pos.y + yOffset, pos.z);
        flagInstance.transform.rotate(Vector3.Y, rotationY);
        // Tilt around X pivoting at the pole base — translate(0, 2.5) keeps base grounded
        flagInstance.transform.rotate(Vector3.X, wobbleDegrees);
        flagInstance.transform.scale(scale, scale, scale);
        flagInstance.transform.translate(0, 2.5f, 0);
    }

    private void createTee(Vector3 pos) {
        ModelBuilder mb = new ModelBuilder();
        Model teeModel = mb.createCylinder(0.03f, 0.15f, 0.03f, 8,
                new Material(ColorAttribute.createDiffuse(Color.WHITE)),
                VertexAttributes.Usage.Position | VertexAttributes.Usage.Normal);
        teeInstance = new ModelInstance(teeModel);
        teeInstance.transform.setToTranslation(pos.x, pos.y + 0.075f, pos.z);
    }

    public void updateFlag(Vector3 cameraPosition, Vector3 ballPosition) {
        if (flagInstance == null) return;
        float dist = cameraPosition.dst(holePosition);
        float distFactor = Math.max(0, dist - 50f);
        // Base scale stays at 1.0 on all platforms (matches collision geometry).
        // UI_SCALE only amplifies the distance-driven growth, so Android stays
        // readable at range without widening the pole at close range.
        float scale = 1.0f + (float) Math.sqrt(distFactor) * 0.15f * com.gearygolf.golf.hud.HUD.UI_SCALE;
        Vector3 dir = new Vector3(cameraPosition).sub(holePosition);
        float angle = MathUtils.atan2(dir.x, dir.z) * MathUtils.radiansToDegrees;

        float t = (System.nanoTime() - wobbleStartNanos) / 1_000_000_000f;
        float wobble = wobbleAmplitude * (float) Math.exp(-WOBBLE_DECAY * t) * MathUtils.sin(WOBBLE_FREQUENCY * t);

        float ballDist = ballPosition.dst(holePosition);
        flagRaiseT = MathUtils.clamp(1f - (ballDist / FLAG_RAISE_RADIUS), 0f, 1f);

        updateFlagTransform(holePosition, scale, angle, wobble, flagRaiseT * FLAG_RAISE_MAX);
    }

    /**
     * Returns the effective flag pole base position accounting for the current raise,
     * computed directly from the ball's live position. Safe to call during physics
     * sub-steps — does not rely on the cached per-frame flagRaiseT.
     */
    public Vector3 getFlagPoleBase(Vector3 ballPosition) {
        float ballDist = ballPosition.dst(holePosition);
        float raiseT = MathUtils.clamp(1f - (ballDist / FLAG_RAISE_RADIUS), 0f, 1f);
        return tempFlagBase.set(holePosition.x, holePosition.y + raiseT * FLAG_RAISE_MAX, holePosition.z);
    }

    /** Called by ball physics when the ball strikes the flag pole. */
    public void triggerFlagWobble(float impactSpeed) {
        wobbleAmplitude = Math.min(impactSpeed * 1.5f, 20f); // degrees, capped at 20
        wobbleStartNanos = System.nanoTime();
    }

    private void createWaterPlane() {
        ModelBuilder builder = new ModelBuilder();
        float w = SIZE_X * SCALE, h = SIZE_Z * SCALE;
        float safeWaterY = waterLevel;

        Material waterMaterial = new Material(
                ColorAttribute.createDiffuse(new Color(0.3f, 0.47f, 0.9f, 0.7f)),
                new BlendingAttribute(0.97f)
        );

        Model water = builder.createRect(
                0, safeWaterY, h,
                w, safeWaterY, h,
                w, safeWaterY, 0,
                0, safeWaterY, 0,
                0, 1, 0,
                waterMaterial,
                VertexAttributes.Usage.Position | VertexAttributes.Usage.Normal);

        waterInstance = new ModelInstance(water);
        waterInstance.transform.setToTranslation(-w / 2f, 0, -h / 2f);
    }

    public void dispose() {
        for (ModelInstance c : chunks) c.model.dispose();
        if (waterInstance != null) waterInstance.model.dispose();
        for (TerrainObject obj : allObjects) obj.dispose();
        if (physicalHole != null) physicalHole.dispose();
        if (flagInstance != null) flagInstance.model.dispose();
        if (teeInstance != null) teeInstance.model.dispose();
    }

    public TerrainType getTerrainTypeAt(float worldX, float worldZ) {
        int ix = MathUtils.clamp((int) ((worldX + SIZE_X * SCALE / 2f) / SCALE), 0, SIZE_X - 1);
        int iz = MathUtils.clamp((int) ((worldZ + SIZE_Z * SCALE / 2f) / SCALE), 0, SIZE_Z - 1);
        return terrainMap[ix][iz];
    }

    public ShotDifficulty getShotDifficulty(float x, float z, Vector3 aimDir) {
        ShotDifficulty diff = new ShotDifficulty();
        diff.terrainDifficulty = getTerrainTypeAt(x, z).difficulty;
        Vector3 n = getNormalAt(x, z);
        float sideHill = Math.abs(n.dot(new Vector3(aimDir).crs(Vector3.Y).nor()));
        diff.slopeDifficulty = 1.0f + ((1f - n.y) * 2.0f) + (sideHill * 1.5f);
        return diff;
    }

    public void setHolePosition(Vector3 newPos) {
        this.holePosition.set(newPos.x, getSurfaceHeightAt(newPos.x, newPos.z), newPos.z);
        if (physicalHole != null) physicalHole.dispose();
        this.physicalHole = new Hole(holePosition, getNormalAt(holePosition.x, holePosition.z, false), holeSize / 2f);
        if (flagInstance != null) updateFlagTransform(holePosition, 1.0f, 0f, 0f, 0f);
    }

    public void setTeePosition(Vector3 newPos) {
        this.teeCenter.set(newPos.x, getSurfaceHeightAt(newPos.x, newPos.z), newPos.z);
        if (teeInstance != null) teeInstance.transform.setToTranslation(teeCenter.x, teeCenter.y + 0.075f, teeCenter.z);
    }

    public Vector3 getTeePosition() {
        return teeCenter;
    }

    public Vector3 getHolePosition() {
        return holePosition;
    }

    public float getHoleSize() {
        return holeSize;
    }

    public float getWaterLevel() {
        return waterLevel;
    }

    public float getMaxDistanceX() {
        return (SIZE_X * SCALE) / 2f;
    }

    public float getMaxDistanceZ() {
        return (SIZE_Z * SCALE) / 2f;
    }

    public boolean isPointOutOfBounds(float worldX, float worldZ) {
        return Math.abs(worldX) > getMaxDistanceX() || Math.abs(worldZ) > getMaxDistanceZ();
    }

    public List<Tree> getTrees() {
        return trees;
    }

    public List<Monolith> getMonoliths() {
        return monoliths;
    }

    public enum TerrainType {
        //                    kf     rr     rf     sm    diff  soft  rest  tempoDiff tempSev  color
        // tempoDifficulty: how hard it is to achieve good tempo (1.0 = fairway baseline; higher = tighter window needed).
        // tempoSeverity:   how punishing a timing miss is once it happens (1.0 = fairway baseline; higher = worse outcome).
        // rollingFriction: deceleration coefficient once rolling (separate from kineticFriction which governs skid/slip grip).
        //   Real stimp-10 green ≈ 0.05 → ~0.46 m/s². Fairway ≈ 0.10. Rough/sand/mud kept high via rr term too.
        //                  kf     rr     rf     sm     diff   soft   rest  cAbs  tempoDiff tempoSev  color
        TEE       (0.4f,  2.0f,  0.12f, 1.1f,  0.75f, 0.20f, 0.45f, 1.00f, 0.6f, 0.5f,  new Color(0.2f,  0.5f,  0.2f,  1f)),
        FAIRWAY   (0.32f, 0.08f, 0.10f, 1.05f, 1.0f,  0.245f,0.38f, 1.00f, 1.0f, 1.0f,  new Color(0.1f,  0.4f,  0.1f,  1f)),
        // Fringe: transition band between fairway and rough — moderate slow, slight spin penalty.
        FRINGE    (0.27f, 0.07f, 0.12f, 1.05f, 0.95f, 0.245f,0.40f, 0.95f, 1.1f, 0.85f, new Color(0.22f, 0.50f, 0.13f, 1f)),
        // Rough: harder to time cleanly, but grass absorbs some of the punishment — fat/thin are forgiving.
        ROUGH     (1.2f,  4.5f,  0.36f, 1.5f,  2.1f,  0.63f, 0.22f, 0.65f, 1.5f, 0.75f, new Color(0.02f, 0.15f, 0.02f, 1f)),
        // Deep rough: very hard to time, ball buried — punishment is consistent and severe.
        DEEP_ROUGH(1.8f,  8.0f,  0.54f, 1.8f,  3.2f,  0.78f, 0.11f, 0.45f, 2.0f, 1.0f,  new Color(0.01f, 0.08f, 0.01f, 1f)),
        // Sand: requires hitting behind the ball (different technique) — fat is partially correct so severity is low.
        SAND      (1.4f,  12.0f, 0.42f, 2.5f,  4.6f,  0.90f, 0.11f, 0.30f, 1.3f, 0.65f, new Color(0.85f, 0.8f,  0.5f,  1f)),
        GREEN     (0.16f, 0.012f,0.08f, 1.05f, 0.9f,  0.275f,0.35f, 1.00f, 0.8f, 0.8f,  new Color(0.1f,  0.6f,  0.1f,  1f)),
        // Stone: ball sits up perfectly so timing is easy, but club deflects badly when fat — high severity.
        STONE     (0.1f,  0.02f, 0.03f, 1.05f, 1.5f,  0.01f, 0.70f, 1.00f, 0.6f, 1.8f,  new Color(0.18f, 0.18f, 0.2f,  1f)),
        // Mud: hard to judge lie depth, and a miss collapses power completely — high difficulty and severity.
        // Shot penalty is applied separately in ShotController — only 20% of spin carries
        // through and power is reduced by 20%. See ShotController.executeShot().
        MUD       (2.0f,  16.0f, 0.60f, 2.5f,  4.0f,  0.95f, 0.05f, 0.55f, 1.8f, 1.4f,  new Color(0.18f, 0.10f, 0.03f, 0.82f));

        public final float kineticFriction, rollingResistance, rollingFriction, staticMultiplier, difficulty, softness, restitution;
        /** Fraction of horizontal (tangential) energy retained per bounce contact.
         *  1.0 = firm surface (fairway, green, stone); lower = material absorbs horizontal energy
         *  during the contact phase (grass drag, sand collapse). Rough ≈ 0.65, sand ≈ 0.30. */
        public final float contactAbsorption;
        /** How hard it is to achieve good tempo from this lie (1.0 = fairway baseline; higher = tighter window). */
        public final float tempoDifficulty;
        /** How punishing a timing miss is from this lie (1.0 = fairway baseline; higher = worse outcome). */
        public final float tempoSeverity;
        public final Color color;

        TerrainType(float kf, float rr, float rf, float sm, float diff, float softness, float rest,
                    float contactAbsorption, float tempoDifficulty, float tempoSeverity, Color col) {
            this.kineticFriction   = kf;
            this.rollingResistance = rr;
            this.rollingFriction   = rf;
            this.staticMultiplier  = sm;
            this.difficulty        = diff;
            this.softness          = softness;
            this.restitution       = rest;
            this.contactAbsorption = contactAbsorption;
            this.tempoDifficulty   = tempoDifficulty;
            this.tempoSeverity     = tempoSeverity;
            this.color             = col;
        }
    }

    public static class Hole {
        private final ModelInstance cupInstance;

        public Hole(Vector3 pos, Vector3 surfaceNormal, float radius) {
            ModelBuilder mb = new ModelBuilder();
            Model discModel = mb.createCylinder(radius * 2f, 0.01f, radius * 2f, 24,
                    new Material(ColorAttribute.createDiffuse(new Color(0.02f, 0.02f, 0.02f, 1f))),
                    VertexAttributes.Usage.Position | VertexAttributes.Usage.Normal);
            cupInstance = new ModelInstance(discModel);
            cupInstance.transform.idt();
            Quaternion q = new Quaternion();
            q.setFromCross(Vector3.Y, surfaceNormal);
            cupInstance.transform.rotate(q);
            Vector3 finalPos = new Vector3(pos).add(new Vector3(surfaceNormal).scl(0.005f));
            cupInstance.transform.setTranslation(finalPos);
        }

        public void render(ModelBatch b, Environment e) {
            b.render(cupInstance, e);
        }

        public void dispose() {
            cupInstance.model.dispose();
        }
    }
}