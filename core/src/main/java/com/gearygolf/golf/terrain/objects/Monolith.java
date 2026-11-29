package com.gearygolf.golf.terrain.objects;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.VertexAttributes;
import com.badlogic.gdx.graphics.g3d.Environment;
import com.badlogic.gdx.graphics.g3d.Material;
import com.badlogic.gdx.graphics.g3d.ModelBatch;
import com.badlogic.gdx.graphics.g3d.ModelInstance;
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute;
import com.badlogic.gdx.graphics.g3d.utils.ModelBuilder;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector3;

public class Monolith extends TerrainObject {
    private final ModelInstance instance;
    public final float width, height, depth;
    private final float rotationY;
    private final BlendingAttribute blend;

    public Monolith(float x, float y, float z, float w, float h, float d, float rotation) {
        super(x, y, z);
        this.width = w;
        this.height = h;
        this.depth = d;
        this.rotationY = rotation;
        this.blend = new BlendingAttribute(true, 1.0f);

        ModelBuilder mb = new ModelBuilder();
        Material mat = new Material(ColorAttribute.createDiffuse(new Color(0.15f, 0.15f, 0.16f, 1f)), blend);
        instance = new ModelInstance(mb.createBox(w, h, d, mat, VertexAttributes.Usage.Position | VertexAttributes.Usage.Normal));
        instance.transform.setToTranslation(pos.x, pos.y + height / 2f, pos.z);
        instance.transform.rotate(Vector3.Y, rotationY);
    }

    @Override
    public void update(float delta) {
        if (Math.abs(currentAlpha - targetAlpha) > 0.01f) {
            currentAlpha = MathUtils.lerp(currentAlpha, targetAlpha, delta * 6f);
            blend.opacity = currentAlpha;
            instance.materials.get(0).set(blend);
        }
    }

    @Override
    public boolean isOccluding(Vector3 cam, Vector3 ball) {
        // Transform cam and ball into the box's local space (rotate by -rotationY around pos XZ)
        float cosR = MathUtils.cosDeg(-rotationY), sinR = MathUtils.sinDeg(-rotationY);
        float camDx = cam.x - pos.x, camDz = cam.z - pos.z;
        float ballDx = ball.x - pos.x, ballDz = ball.z - pos.z;
        // Local positions relative to box centre (pos.x, pos.y + height/2, pos.z)
        float p0x = camDx * cosR - camDz * sinR;
        float p0y = cam.y - (pos.y + height / 2f);
        float p0z = camDx * sinR + camDz * cosR;
        float p1x = ballDx * cosR - ballDz * sinR;
        float p1y = ball.y - (pos.y + height / 2f);
        float p1z = ballDx * sinR + ballDz * cosR;
        // Slab test against AABB with half-extents (width/2, height/2, depth/2)
        float hx = width / 2f, hy = height / 2f, hz = depth / 2f;
        float dx = p1x - p0x, dy = p1y - p0y, dz = p1z - p0z;
        float tMin = 0, tMax = 1;
        // X slab
        if (Math.abs(dx) < 1e-6f) { if (p0x < -hx || p0x > hx) return false; }
        else { float t1 = (-hx - p0x) / dx, t2 = (hx - p0x) / dx;
            if (t1 > t2) { float tmp = t1; t1 = t2; t2 = tmp; }
            tMin = Math.max(tMin, t1); tMax = Math.min(tMax, t2); if (tMin > tMax) return false; }
        // Y slab
        if (Math.abs(dy) < 1e-6f) { if (p0y < -hy || p0y > hy) return false; }
        else { float t1 = (-hy - p0y) / dy, t2 = (hy - p0y) / dy;
            if (t1 > t2) { float tmp = t1; t1 = t2; t2 = tmp; }
            tMin = Math.max(tMin, t1); tMax = Math.min(tMax, t2); if (tMin > tMax) return false; }
        // Z slab
        if (Math.abs(dz) < 1e-6f) { if (p0z < -hz || p0z > hz) return false; }
        else { float t1 = (-hz - p0z) / dz, t2 = (hz - p0z) / dz;
            if (t1 > t2) { float tmp = t1; t1 = t2; t2 = tmp; }
            tMin = Math.max(tMin, t1); tMax = Math.min(tMax, t2); if (tMin > tMax) return false; }
        return true;
    }

    @Override
    public void render(ModelBatch b, Environment e) {
        b.render(instance, e);
    }

    @Override
    public void dispose() {
        if (instance.model != null) instance.model.dispose();
    }

    public float getWidth() {
        return width;
    }

    public float getHeight() {
        return height;
    }

    public float getDepth() {
        return depth;
    }

    public float getRotationY() {
        return rotationY;
    }

    /** Mirrors this monolith across the world X=0 plane. Updates both the physics position and the render transform. */
    public void flipX() {
        pos.x = -pos.x;
        instance.transform.setToTranslation(pos.x, pos.y + height / 2f, pos.z);
        instance.transform.rotate(Vector3.Y, rotationY);
    }
}