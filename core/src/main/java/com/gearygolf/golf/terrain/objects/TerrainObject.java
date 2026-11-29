package com.gearygolf.golf.terrain.objects;

import com.badlogic.gdx.graphics.g3d.Environment;
import com.badlogic.gdx.graphics.g3d.ModelBatch;
import com.badlogic.gdx.math.Vector3;

public abstract class TerrainObject {
    protected final Vector3 pos;
    protected float currentAlpha = 1.0f;
    protected float targetAlpha = 1.0f;

    public TerrainObject(float x, float y, float z) {
        this.pos = new Vector3(x, y, z);
    }

    public abstract void update(float delta);

    public abstract void render(ModelBatch b, Environment e);

    public abstract void dispose();

    /** Returns true if this object lies between camPos and ballPos on the camera→ball ray. */
    public abstract boolean isOccluding(Vector3 camPos, Vector3 ballPos);

    public void setTargetAlpha(float alpha) {
        this.targetAlpha = Math.max(0.1f, alpha);
    }

    public Vector3 getPosition() {
        return pos;
    }
}