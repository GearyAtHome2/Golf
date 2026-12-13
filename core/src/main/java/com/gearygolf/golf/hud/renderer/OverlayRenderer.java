package com.gearygolf.golf.hud.renderer;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.gearygolf.golf.Platform;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.glutils.ShapeRenderer;
import com.badlogic.gdx.math.Vector3;
import com.badlogic.gdx.utils.viewport.Viewport;
import com.gearygolf.golf.Club;
import com.gearygolf.golf.GameConfig;
import com.gearygolf.golf.hud.ClubInfoManager;
import com.gearygolf.golf.input.GameInputProcessor;
import com.gearygolf.golf.rogue.GauntletClub;

public class OverlayRenderer {
    private final InstructionRenderer instructionRenderer = new InstructionRenderer();
    private final CameraConfigRenderer cameraConfigRenderer = new CameraConfigRenderer();
    private final ClubInfoRenderer clubInfoRenderer = new ClubInfoRenderer();
    private final Vector3 touchPoint = new Vector3();

    public void renderInstructions(SpriteBatch batch, ShapeRenderer shapeRenderer, BitmapFont font, Viewport viewport, GameInputProcessor input, Runnable onClose) {
        if (Platform.isAndroid() && Gdx.input.justTouched()) {
            if (isClickOutside(viewport, instructionRenderer::isClickInside)) {
                onClose.run();
            }
        }

        batch.begin();
        instructionRenderer.render(batch, shapeRenderer, font, viewport, input);
        batch.end();
    }

    public void renderCameraConfig(SpriteBatch batch, ShapeRenderer shapeRenderer, BitmapFont font, Viewport viewport, GameConfig config, GameInputProcessor input, Runnable onClose) {
        if (Platform.isAndroid() && Gdx.input.justTouched()) {
            if (isClickOutside(viewport, cameraConfigRenderer::isClickInside)) {
                onClose.run();
            }
        }

        batch.begin();
        cameraConfigRenderer.render(batch, shapeRenderer, font, viewport, config, input);
        batch.end();
    }

    public void renderClubInfo(SpriteBatch batch, ShapeRenderer shapeRenderer, BitmapFont font, Viewport viewport, Club club) {
        if (batch.isDrawing()) batch.end();
        if (shapeRenderer.isDrawing()) shapeRenderer.end();

        clubInfoRenderer.render(
                batch,
                shapeRenderer,
                font,
                viewport,
                club.name(),
                ClubInfoManager.getClubDescription(club),
                ClubInfoManager.getCarryDistanceInfo(club),
                ClubInfoManager.getPowerInfo(club),
                ClubInfoManager.getLoftInfo(club),
                ClubInfoManager.getSpinInfo(club),
                ClubInfoManager.getDifficultyInfo(club)
        );
    }

    /** Gauntlet-only: larger lower-half info box showing name, art placeholder, stats, and augment slots. */
    public void renderGauntletDetail(SpriteBatch batch, ShapeRenderer shapeRenderer, BitmapFont font, Viewport viewport, GauntletClub club) {
        if (batch.isDrawing()) batch.end();
        if (shapeRenderer.isDrawing()) shapeRenderer.end();
        clubInfoRenderer.renderGauntletDetail(batch, shapeRenderer, font, viewport, club);
    }

    private boolean isClickOutside(Viewport viewport, ClickChecker checker) {
        touchPoint.set(Gdx.input.getX(), Gdx.input.getY(), 0);
        viewport.unproject(touchPoint);
        return !checker.isInside(touchPoint.x, touchPoint.y);
    }

    private interface ClickChecker {
        boolean isInside(float x, float y);
    }

    public void resetScrolls() {
        instructionRenderer.resetScroll();
        cameraConfigRenderer.resetScroll();
    }

    public InstructionRenderer getInstructionRenderer() {
        return instructionRenderer;
    }

    public CameraConfigRenderer getCameraConfigRenderer() {
        return cameraConfigRenderer;
    }
}