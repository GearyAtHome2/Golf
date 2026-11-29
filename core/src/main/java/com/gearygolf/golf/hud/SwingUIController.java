package com.gearygolf.golf.hud;

import com.badlogic.gdx.graphics.Camera;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.glutils.ShapeRenderer;
import com.badlogic.gdx.math.Vector3;
import com.badlogic.gdx.utils.viewport.Viewport;
import com.gearygolf.golf.terrain.Terrain;

/**
 * Owns the swing gesture overlay and exposes all swing-related state to GolfGame and ShotController.
 * Rendering infrastructure (batch, shapeRenderer, font, viewport) is shared with HUD and passed
 * at construction time — they must not be disposed by this class.
 */
public class SwingUIController {

    private final SwingOverlay swingOverlay = new SwingOverlay();

    private final SpriteBatch batch;
    private final ShapeRenderer shapeRenderer;
    private final BitmapFont font;
    private final Viewport viewport;

    public SwingUIController(SpriteBatch batch, ShapeRenderer shapeRenderer,
                              BitmapFont font, Viewport viewport) {
        this.batch = batch;
        this.shapeRenderer = shapeRenderer;
        this.font = font;
        this.viewport = viewport;
    }

    public void update(boolean inSwingView) {
        swingOverlay.setActive(inSwingView);
        swingOverlay.update();
    }

    public void render(Camera gameCamera, Vector3 ballWorldPos) {
        if (!swingOverlay.isActive()) return;
        viewport.apply();
        swingOverlay.render(shapeRenderer, batch, font, viewport, gameCamera, ballWorldPos);
    }

    public void setTerrainType(Terrain.TerrainType type) {
        swingOverlay.setTerrainType(type);
    }

    public void setClubSize(float w, float h) {
        swingOverlay.setClubSize(w, h);
    }

    public void setContactSweetSpot(float sweetSpot) {
        swingOverlay.setContactSweetSpot(sweetSpot);
    }

    public void setDivotEnabled(boolean enabled) {
        swingOverlay.setDivotEnabled(enabled);
    }

    public void setNaturalAttackAngle(float deg, boolean autoPopulate) {
        swingOverlay.setNaturalAttackAngleDeg(deg, autoPopulate);
    }

    public float getCamAimOffset() {
        return swingOverlay.getCamAimOffset();
    }

    public SwingGestureAnalyser getAnalyser() {
        return swingOverlay.getAnalyser();
    }

    public void setBaseTempoWindows(float perfectFraction, float maxFraction) {
        swingOverlay.setBaseTempoWindows(perfectFraction, maxFraction);
    }

    public void setFollowThroughThreshold(float degrees) {
        swingOverlay.setFollowThroughThreshold(degrees);
    }

    public void setFullPowerSpeed(float speed) {
        swingOverlay.setFullPowerSpeed(speed);
    }

    public boolean isActive() {
        return swingOverlay.isActive();
    }

    public boolean isShowingOverview() {
        return swingOverlay.isShowingOverview();
    }

    public SwingResult consumeResult() {
        return swingOverlay.consumeResult();
    }

    public void injectTestResult(SwingResult r) {
        swingOverlay.injectTestResult(r);
    }
}
