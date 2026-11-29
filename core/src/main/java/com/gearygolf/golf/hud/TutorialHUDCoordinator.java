package com.gearygolf.golf.hud;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.glutils.ShapeRenderer;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.math.Vector3;
import com.badlogic.gdx.utils.viewport.Viewport;
import com.gearygolf.golf.Platform;
import com.gearygolf.golf.hud.mobile.MobileHUDController;
import com.gearygolf.golf.tutorial.TutorialController;
import com.gearygolf.golf.tutorial.TutorialOverlayRenderer;

/**
 * Owns the tutorial overlay renderer and all tutorial-specific HUD coordination.
 * Delegates Android button blocking and highlight bounds to MobileHUDController.
 */
class TutorialHUDCoordinator {
    private final TutorialOverlayRenderer tutorialOverlayRenderer = new TutorialOverlayRenderer();
    private final SpriteBatch batch;
    private final ShapeRenderer shapeRenderer;
    private final BitmapFont font;
    private final Viewport viewport;
    private final MobileHUDController mobileHUD;
    private final Vector3 tempTouch = new Vector3();

    TutorialHUDCoordinator(SpriteBatch batch, ShapeRenderer shapeRenderer, BitmapFont font,
                            Viewport viewport, MobileHUDController mobileHUD) {
        this.batch = batch;
        this.shapeRenderer = shapeRenderer;
        this.font = font;
        this.viewport = viewport;
        this.mobileHUD = mobileHUD;
    }

    void renderOverlay(TutorialController.Step step, Vector3 wind, float aimYawDelta,
                       Rectangle highlightBounds, Rectangle rangeBounds) {
        tutorialOverlayRenderer.render(batch, shapeRenderer, font, viewport, step,
                highlightBounds, wind, aimYawDelta, rangeBounds);
    }

    boolean isNextButtonHit() {
        if (!Gdx.input.justTouched()) return false;
        Rectangle btnBounds = tutorialOverlayRenderer.getLastNextButtonBounds();
        if (btnBounds == null || btnBounds.width == 0) return false;
        tempTouch.set(Gdx.input.getX(), Gdx.input.getY(), 0);
        viewport.unproject(tempTouch);
        return btnBounds.contains(tempTouch.x, tempTouch.y);
    }

    Rectangle getTutorialHighlightBounds(TutorialController.Step step, Rectangle clubNameBounds) {
        if (!Platform.isAndroid()) return null;
        return mobileHUD.getTutorialHighlightBounds(step, clubNameBounds);
    }

    void applyTutorialButtonBlock(TutorialController.Step step) {
        if (Platform.isAndroid()) mobileHUD.applyTutorialButtonBlock(step);
    }

    void clearTutorialBlock() {
        if (Platform.isAndroid()) mobileHUD.clearTutorialBlock();
    }
}
