package com.gearygolf.golf.hud.renderer;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.GlyphLayout;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.glutils.ShapeRenderer;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.utils.viewport.Viewport;

/**
 * Developer-only cinematic overlay for Android.
 *
 * <p>Renders pan/height/replay controls anchored to the bottom of the screen.
 * Hidden while the ball is in flight for clean footage.</p>
 *
 * <p>Layout:
 * <pre>
 *   Left d-pad:              Right column:
 *   [   FWD  ]               [ +Y ]  [ REPLAY ]
 *   [ L ][ R ]               [ -Y ]
 *   [  BACK  ]
 * </pre>
 * All touch detection uses viewport.unproject so world-unit rects match correctly.
 * </p>
 */
public class CinematicOverlayRenderer {

    public enum Button {
        PAN_FORWARD, PAN_BACK, PAN_LEFT, PAN_RIGHT,
        HEIGHT_UP, HEIGHT_DOWN,
        REPLAY
    }

    private final Rectangle[] rects = new Rectangle[Button.values().length];
    private final GlyphLayout layout = new GlyphLayout();
    private final Vector2 tempTouch = new Vector2();

    public CinematicOverlayRenderer() {
        for (int i = 0; i < rects.length; i++) rects[i] = new Rectangle();
    }

    // ── Public API ────────────────────────────────────────────────────────────

    /**
     * Returns the button the finger is currently resting on (held-continuous actions).
     * Uses viewport.unproject so coordinates match the world-unit button rects.
     */
    public Button getHeldButton(Viewport viewport) {
        for (int p = 0; p < 5; p++) {
            if (!Gdx.input.isTouched(p)) continue;
            tempTouch.set(Gdx.input.getX(p), Gdx.input.getY(p));
            viewport.unproject(tempTouch);
            for (Button b : Button.values()) {
                if (rects[b.ordinal()].contains(tempTouch.x, tempTouch.y)) return b;
            }
        }
        return null;
    }

    /**
     * Returns the button just tapped this frame (REPLAY).
     * Uses viewport.unproject so coordinates match the world-unit button rects.
     */
    public Button getJustTappedButton(Viewport viewport) {
        if (!Gdx.input.justTouched()) return null;
        tempTouch.set(Gdx.input.getX(), Gdx.input.getY());
        viewport.unproject(tempTouch);
        for (Button b : Button.values()) {
            if (rects[b.ordinal()].contains(tempTouch.x, tempTouch.y)) return b;
        }
        return null;
    }

    /**
     * Renders the overlay. Call every frame when in cinematic mode.
     * When {@code ballInFlight} is true the overlay is fully hidden.
     */
    public void render(SpriteBatch batch, ShapeRenderer shape, BitmapFont font,
                       Viewport viewport, boolean ballInFlight) {
        if (ballInFlight) return;

        float sw  = viewport.getWorldWidth();
        float sh  = viewport.getWorldHeight();
        float btn = sh * 0.11f;
        float gap = btn * 0.18f;
        float pad = btn * 0.40f;

        // ── Layout ───────────────────────────────────────────────────────────

        // Left d-pad (XZ pan)
        float lpX = pad;
        float lpY = pad;
        place(Button.PAN_BACK,    lpX + btn + gap,     lpY,             btn);
        place(Button.PAN_LEFT,    lpX,                 lpY + btn + gap, btn);
        place(Button.PAN_FORWARD, lpX + btn + gap,     lpY + btn + gap, btn);
        place(Button.PAN_RIGHT,   lpX + 2*(btn + gap), lpY + btn + gap, btn);

        // Right column (height + replay)
        float rpRight = sw - pad;
        place(Button.HEIGHT_DOWN, rpRight - btn,         lpY,             btn);
        place(Button.HEIGHT_UP,   rpRight - btn,         lpY + btn + gap, btn);
        place(Button.REPLAY,      rpRight - 2*btn - gap, lpY + btn + gap, btn);

        // ── Background ───────────────────────────────────────────────────────
        Gdx.gl.glEnable(GL20.GL_BLEND);
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA);

        shape.setProjectionMatrix(viewport.getCamera().combined);
        shape.begin(ShapeRenderer.ShapeType.Filled);
        for (Button b : Button.values()) {
            shape.setColor(bgColor(b));
            Rectangle r = rects[b.ordinal()];
            shape.rect(r.x, r.y, r.width, r.height);
        }
        shape.end();

        shape.begin(ShapeRenderer.ShapeType.Line);
        shape.setColor(new Color(1f, 1f, 1f, 0.45f));
        for (Button b : Button.values()) {
            Rectangle r = rects[b.ordinal()];
            shape.rect(r.x, r.y, r.width, r.height);
        }
        shape.end();

        Gdx.gl.glDisable(GL20.GL_BLEND);

        // ── Labels ───────────────────────────────────────────────────────────
        batch.setProjectionMatrix(viewport.getCamera().combined);
        batch.begin();

        font.getData().setScale(btn * 0.018f);
        for (Button b : Button.values()) {
            Rectangle r = rects[b.ordinal()];
            String lbl = label(b);
            font.setColor(textColor(b));
            layout.setText(font, lbl);
            font.draw(batch, lbl,
                    r.x + (r.width  - layout.width)  / 2f,
                    r.y + (r.height + layout.height) / 2f);
        }

        // "CINEMATIC" badge top-left
        font.getData().setScale(btn * 0.013f);
        font.setColor(new Color(1f, 0.85f, 0f, 0.9f));
        font.draw(batch, "CINEMATIC", pad, sh - pad * 0.5f);

        batch.end();
        font.getData().setScale(1f);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private void place(Button b, float x, float y, float size) {
        rects[b.ordinal()].set(x, y, size, size);
    }

    private static Color bgColor(Button b) {
        return switch (b) {
            case REPLAY -> new Color(0.1f, 0.45f, 0.1f, 0.75f);
            default     -> new Color(0.08f, 0.08f, 0.28f, 0.72f);
        };
    }

    private static Color textColor(Button b) {
        return switch (b) {
            case REPLAY -> Color.GREEN;
            default     -> Color.WHITE;
        };
    }

    private static String label(Button b) {
        return switch (b) {
            case PAN_FORWARD  -> "FWD";
            case PAN_BACK     -> "BACK";
            case PAN_LEFT     -> "L";
            case PAN_RIGHT    -> "R";
            case HEIGHT_UP    -> "+Y";
            case HEIGHT_DOWN  -> "-Y";
            case REPLAY       -> "REPLAY";
        };
    }
}
