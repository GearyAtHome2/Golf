package com.gearygolf.golf.terrain.objects;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.VertexAttributes;
import com.badlogic.gdx.graphics.g3d.Environment;
import com.badlogic.gdx.graphics.g3d.Material;
import com.badlogic.gdx.graphics.g3d.ModelBatch;
import com.badlogic.gdx.graphics.g3d.ModelInstance;
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute;
import com.badlogic.gdx.graphics.g3d.utils.MeshPartBuilder;
import com.badlogic.gdx.graphics.g3d.utils.ModelBuilder;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Matrix4;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.math.Vector3;

public class Tree extends TerrainObject {
    private final ModelInstance trunk, foliage;
    private final float tH, tR;
    public final float fR;
    private final TreeScheme scheme;
    private final float mapRotation;
    private float actualFoliageHeight;
    private final BlendingAttribute trunkBlend, foliageBlend;

    public enum TreeScheme {
        OAK(new Color(0.35f, 0.25f, 0.15f, 1f), new Color(0.45f, 0.35f, 0.25f, 1f), new Color(0.1f, 0.4f, 0.1f, 1f), new Color(0.2f, 0.5f, 0.2f, 1f)),
        BIRCH(new Color(0.85f, 0.85f, 0.85f, 1f), new Color(1f, 1f, 1f, 1f), new Color(0.3f, 0.6f, 0.1f, 1f), new Color(0.5f, 0.8f, 0.2f, 1f)),
        REDWOOD(new Color(0.3f, 0.15f, 0.1f, 1f), new Color(0.5f, 0.2f, 0.15f, 1f), new Color(0.05f, 0.25f, 0.05f, 1f), new Color(0.15f, 0.35f, 0.15f, 1f)),
        FIR(new Color(0.2f, 0.15f, 0.1f, 1f), new Color(0.3f, 0.25f, 0.2f, 1f), new Color(0.05f, 0.2f, 0.05f, 1f), new Color(0.1f, 0.3f, 0.1f, 1f)),
        AUTUMN_MAPLE(new Color(0.25f, 0.2f, 0.15f, 1f), new Color(0.35f, 0.3f, 0.25f, 1f), new Color(0.8f, 0.2f, 0.1f, 1f), new Color(1f, 0.6f, 0.0f, 1f)),
        CHERRY_BLOSSOM(new Color(0.2f, 0.18f, 0.18f, 1f), new Color(0.3f, 0.25f, 0.25f, 1f), new Color(1f, 0.7f, 0.75f, 1f), new Color(1f, 0.85f, 0.9f, 1f)),
        DEAD_GRAY(new Color(0.2f, 0.2f, 0.2f, 1f), new Color(0.4f, 0.4f, 0.4f, 1f), new Color(0.1f, 0.1f, 0.1f, 1f), new Color(0.3f, 0.3f, 0.3f, 1f)),
        GRAPEVINE(new Color(0.30f, 0.22f, 0.18f, 1f), new Color(0.40f, 0.30f, 0.25f, 1f), new Color(0.15f, 0.45f, 0.05f, 1f), new Color(0.25f, 0.55f, 0.15f, 1f)),
        PALM(new Color(0.55f, 0.45f, 0.35f, 1f), new Color(0.65f, 0.55f, 0.45f, 1f), new Color(0.2f, 0.5f, 0.05f, 1f), new Color(0.4f, 0.7f, 0.15f, 1f)),
        CYPRESS(new Color(0.28f, 0.23f, 0.18f, 1f), new Color(0.38f, 0.32f, 0.25f, 1f), new Color(0.05f, 0.22f, 0.15f, 1f), new Color(0.12f, 0.32f, 0.22f, 1f)),
        ACACIA(new Color(0.48f, 0.38f, 0.22f, 1f), new Color(0.62f, 0.50f, 0.32f, 1f), new Color(0.28f, 0.38f, 0.08f, 1f), new Color(0.42f, 0.52f, 0.16f, 1f)),
        // Low-saturation warm-grey bark; very desaturated dark-green needles
        BALD_CYPRESS(new Color(0.38f, 0.33f, 0.27f, 1f), new Color(0.50f, 0.44f, 0.36f, 1f), new Color(0.09f, 0.17f, 0.10f, 1f), new Color(0.14f, 0.25f, 0.14f, 1f));

        private final Color barkMin, barkMax, leafMin, leafMax;

        TreeScheme(Color bMin, Color bMax, Color lMin, Color lMax) {
            this.barkMin = bMin;
            this.barkMax = bMax;
            this.leafMin = lMin;
            this.leafMax = lMax;
        }

        public Color getRandomBark() {
            return barkMin.cpy().lerp(barkMax, MathUtils.random());
        }

        public Color getRandomFoliage() {
            return leafMin.cpy().lerp(leafMax, MathUtils.random());
        }
    }

    public Tree(float x, float y, float z, float th, float tr, float fr, TreeScheme scheme, java.util.Random rng, float mapRotation) {
        super(x, y, z);
        this.tH = th;
        this.tR = tr;
        this.fR = fr;
        this.scheme = scheme;
        this.mapRotation = mapRotation;

        this.trunkBlend = new BlendingAttribute(true, 1.0f);
        this.foliageBlend = new BlendingAttribute(true, 1.0f);

        ModelBuilder mb = new ModelBuilder();
        Material barkMat = new Material(ColorAttribute.createDiffuse(scheme.getRandomBark()), trunkBlend);
        Material leafMat = new Material(ColorAttribute.createDiffuse(scheme.getRandomFoliage()), foliageBlend);

        mb.begin();
        long attributes = VertexAttributes.Usage.Position | VertexAttributes.Usage.Normal;
        MeshPartBuilder part = mb.part("trunk", GL20.GL_TRIANGLES, attributes, barkMat);
        part.cylinder(tr * 2, th, tr * 2, 16);

        if (scheme == TreeScheme.GRAPEVINE) {
            float armWidth = fr * 3.0f;
            float armThickness = tr * 1.4f;
            Matrix4 transform = new Matrix4();
            transform.translate(0, th / 2f, 0).rotate(0, 0, 1, 90);
            part.setVertexTransform(transform);
            part.cylinder(armThickness, armWidth, armThickness, 12);
            part.setVertexTransform(null);
        }

        trunk = new ModelInstance(mb.end());
        trunk.transform.setToTranslation(x, y + th / 2, z);
        trunk.transform.rotate(0, 1, 0, mapRotation);

        if (scheme == TreeScheme.FIR || scheme == TreeScheme.CYPRESS) {
            float skirtMultiplier = 0.6f + (rng.nextFloat() * 0.31f);
            this.actualFoliageHeight = (th * skirtMultiplier) + (fr * 2);
            foliage = new ModelInstance(mb.createCone(fr * 2.5f, actualFoliageHeight, fr * 2.5f, 16, leafMat, attributes));
            foliage.transform.setToTranslation(x, y + th + (fr * 2) - (actualFoliageHeight / 2f), z);
        } else if (scheme == TreeScheme.BALD_CYPRESS) {
            // Same cone silhouette as FIR but 30% wider at the base
            float skirtMultiplier = 0.35f + (rng.nextFloat() * 0.31f);
            this.actualFoliageHeight = (th * skirtMultiplier) + (fr * 2);
            foliage = new ModelInstance(mb.createCone(fr * 3.25f, actualFoliageHeight, fr * 3.25f, 16, leafMat, attributes));
            foliage.transform.setToTranslation(x, y + th + (fr * 2) - (actualFoliageHeight / 2f), z);
        } else if (scheme == TreeScheme.GRAPEVINE) {
            float vineWidth = fr * 3.0f * (0.9f + (rng.nextFloat() * 0.3f));
            float vineHeight = tr * 1.6f * (0.8f + (rng.nextFloat() * 0.4f));
            this.actualFoliageHeight = vineHeight;
            foliage = new ModelInstance(mb.createBox(vineWidth, vineHeight, tr * 2.2f, leafMat, attributes));
            foliage.transform.setToTranslation(x, y + th + (vineHeight / 2f), z);
        } else if (scheme == TreeScheme.ACACIA) {
            this.actualFoliageHeight = fr * 1.6f;
            foliage = new ModelInstance(mb.createSphere(fr * 4.0f, fr * 1.6f, fr * 4.0f, 16, 8, leafMat, attributes));
            foliage.transform.setToTranslation(x, y + th + fr * 0.8f, z);
        } else {
            this.actualFoliageHeight = fr * 2;
            foliage = new ModelInstance(mb.createSphere(fr * 2, fr * 2, fr * 2, 16, 16, leafMat, attributes));
            foliage.transform.setToTranslation(x, y + th + fr / 4f, z);
        }
        foliage.transform.rotate(0, 1, 0, mapRotation);
    }

    @Override
    public void update(float delta) {
        if (Math.abs(currentAlpha - targetAlpha) > 0.001f) {
            currentAlpha = MathUtils.lerp(currentAlpha, targetAlpha, delta * 6f);
        } else {
            currentAlpha = targetAlpha;
        }
        trunkBlend.opacity = currentAlpha;
        foliageBlend.opacity = currentAlpha;
        trunk.materials.get(0).set(trunkBlend);
        foliage.materials.get(0).set(foliageBlend);
    }

    /**
     * Mirrors this tree across the world X=0 plane. Updates both the physics position and all
     * render transforms. The current foliage Y is preserved by reading it from the transform matrix
     * so all foliage variants (sphere, cone, ellipsoid, etc.) are handled without extra state.
     */
    public void flipX() {
        float trunkY   = trunk.transform.val[Matrix4.M13];
        float foliageY = foliage.transform.val[Matrix4.M13];
        pos.x = -pos.x;
        trunk.transform.setToTranslation(pos.x, trunkY, pos.z);
        trunk.transform.rotate(0, 1, 0, mapRotation);
        foliage.transform.setToTranslation(pos.x, foliageY, pos.z);
        foliage.transform.rotate(0, 1, 0, mapRotation);
    }

    public boolean checkTrunkCollision(Vector3 ballPos, float ballRadius) {
        float collisionRadius = tR + ballRadius;
        float distSq = Vector2.dst2(ballPos.x, ballPos.z, pos.x, pos.z);
        if (distSq < (collisionRadius * collisionRadius)) {
            if (ballPos.y < pos.y + tH && ballPos.y > pos.y) return true;
        }
        return false;
    }

    public boolean isInsideFoliage(Vector3 ballPos, float ballRadius) {
        if (scheme == TreeScheme.FIR || scheme == TreeScheme.CYPRESS) {
            float foliageBottom = pos.y + tH + (fR * 2) - actualFoliageHeight;
            float foliageTop = pos.y + tH + (fR * 2);

            if (ballPos.y < foliageBottom || ballPos.y > foliageTop) return false;

            float heightPercent = 1.0f - ((ballPos.y - foliageBottom) / actualFoliageHeight);
            float coneRadiusAtHeight = (fR * 2.5f / 2f) * heightPercent;

            float distSq = Vector2.dst2(ballPos.x, ballPos.z, pos.x, pos.z);
            return distSq < Math.pow(coneRadiusAtHeight + ballRadius, 2);
        }

        if (scheme == TreeScheme.BALD_CYPRESS) {
            float foliageBottom = pos.y + tH + (fR * 2) - actualFoliageHeight;
            float foliageTop = pos.y + tH + (fR * 2);

            if (ballPos.y < foliageBottom || ballPos.y > foliageTop) return false;

            float heightPercent = 1.0f - ((ballPos.y - foliageBottom) / actualFoliageHeight);
            float coneRadiusAtHeight = (fR * 3.25f / 2f) * heightPercent;

            float distSq = Vector2.dst2(ballPos.x, ballPos.z, pos.x, pos.z);
            return distSq < Math.pow(coneRadiusAtHeight + ballRadius, 2);
        }

        if (scheme == TreeScheme.ACACIA) {
            float halfW = fR * 2.0f + ballRadius;
            float halfH = fR * 0.8f + ballRadius;
            float centerY = pos.y + tH + fR * 0.8f;
            float dx = (ballPos.x - pos.x) / halfW;
            float dy = (ballPos.y - centerY) / halfH;
            float dz = (ballPos.z - pos.z) / halfW;
            return (dx * dx + dy * dy + dz * dz) < 1.0f;
        }

        if (scheme == TreeScheme.GRAPEVINE) {
            float halfW = (fR * 3.0f) / 2f;
            float halfH = actualFoliageHeight / 2f;
            float halfD = (tR * 2.2f) / 2f;
            float centerY = pos.y + tH + halfH;

            return Math.abs(ballPos.x - pos.x) < (halfW + ballRadius) &&
                    Math.abs(ballPos.y - centerY) < (halfH + ballRadius) &&
                    Math.abs(ballPos.z - pos.z) < (halfD + ballRadius);
        }

        return ballPos.dst(pos.x, pos.y + tH + fR / 4f, pos.z) < (fR + ballRadius);
    }

    @Override
    public boolean isOccluding(Vector3 cam, Vector3 ball) {
        return rayHitsTrunk(cam, ball) || rayHitsFoliage(cam, ball);
    }

    private boolean rayHitsTrunk(Vector3 cam, Vector3 ball) {
        // Ray vs vertical cylinder: XZ center = pos, radius = tR, Y range [pos.y, pos.y + tH]
        float dx = ball.x - cam.x, dz = ball.z - cam.z;
        float fx = cam.x - pos.x, fz = cam.z - pos.z;
        float a = dx * dx + dz * dz;
        if (a < 1e-6f) return false; // nearly vertical ray
        float b = 2 * (fx * dx + fz * dz);
        float c = fx * fx + fz * fz - tR * tR;
        float disc = b * b - 4 * a * c;
        if (disc < 0) return false;
        float sq = (float) Math.sqrt(disc);
        float t1 = (-b - sq) / (2 * a), t2 = (-b + sq) / (2 * a);
        if (t2 < 0 || t1 > 1) return false; // entirely outside segment
        float tA = Math.max(t1, 0), tB = Math.min(t2, 1);
        float dy = ball.y - cam.y;
        float yA = cam.y + tA * dy, yB = cam.y + tB * dy;
        return Math.max(yA, yB) >= pos.y && Math.min(yA, yB) <= pos.y + tH;
    }

    private boolean rayHitsFoliage(Vector3 cam, Vector3 ball) {
        // Bounding sphere around foliage — center matches the existing hit-detection anchor
        float cy = pos.y + tH + fR / 4f;
        float dx = ball.x - cam.x, dy = ball.y - cam.y, dz = ball.z - cam.z;
        float fx = cam.x - pos.x, fy = cam.y - cy, fz = cam.z - pos.z;
        float a = dx * dx + dy * dy + dz * dz;
        if (a < 1e-6f) return fx * fx + fy * fy + fz * fz < fR * fR;
        float b = 2 * (fx * dx + fy * dy + fz * dz);
        float c = fx * fx + fy * fy + fz * fz - fR * fR;
        float disc = b * b - 4 * a * c;
        if (disc < 0) return false;
        float sq = (float) Math.sqrt(disc);
        float t1 = (-b - sq) / (2 * a), t2 = (-b + sq) / (2 * a);
        return t2 >= 0 && t1 <= 1;
    }

    @Override
    public void render(ModelBatch b, Environment e) {
        b.render(trunk, e);
        b.render(foliage, e);
    }

    @Override
    public void dispose() {
        trunk.model.dispose();
        foliage.model.dispose();
    }

    public float getTrunkHeight() {
        return tH;
    }

    public float getTrunkRadius() {
        return tR;
    }

    public TreeScheme getScheme() {
        return scheme;
    }
}