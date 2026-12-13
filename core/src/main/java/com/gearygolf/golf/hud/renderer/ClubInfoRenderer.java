package com.gearygolf.golf.hud.renderer;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.gearygolf.golf.Platform;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.Texture;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.GlyphLayout;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.graphics.glutils.ShapeRenderer;
import com.badlogic.gdx.utils.viewport.Viewport;
import com.gearygolf.golf.hud.ClubInfoManager;
import com.gearygolf.golf.rogue.GauntletClub;

public class ClubInfoRenderer {
    private final GlyphLayout layout = new GlyphLayout();

    public void render(SpriteBatch batch, ShapeRenderer shape, BitmapFont font, Viewport viewport,
                       String name, String desc, String dist, String power, String loft,
                       String spin, String diff) {

        boolean isAndroid = Platform.isAndroid();

        // --- COMPACT SIZING RATIOS ---
        float widthRatio = isAndroid ? 0.22f : 0.25f;
        float heightRatio = isAndroid ? 0.18f : 0.25f;

        // Increased from 0.12f to 0.15f to move it up slightly and clear the "DRIVER" text
        float yRatio = isAndroid ? 0.22f : 0.175f;

        float width = viewport.getWorldWidth() * widthRatio;
        float height = viewport.getWorldHeight() * heightRatio;

        if (isAndroid) {
            width = Math.max(width, 220f);
            height = Math.max(height, 120f);
        } else {
            width = Math.max(width, 280f);
            height = Math.max(height, 180f);
        }

        float x = viewport.getWorldWidth() - width - 20;
        float y = viewport.getWorldHeight() * yRatio;

        font.getRegion().getTexture().setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear);
        float oldScaleX = font.getScaleX();
        float oldScaleY = font.getScaleY();

        // --- SHAPE RENDERING ---
        Gdx.gl.glEnable(GL20.GL_BLEND);
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA);

        shape.setProjectionMatrix(viewport.getCamera().combined);
        shape.begin(ShapeRenderer.ShapeType.Filled);
        shape.setColor(0, 0, 0, 0.6f);
        shape.rect(x, y, width, height);
        shape.end();

        shape.begin(ShapeRenderer.ShapeType.Line);
        shape.setColor(Color.GOLD);
        shape.rect(x, y, width, height);
        shape.end();

        Gdx.gl.glDisable(GL20.GL_BLEND);

        // --- TEXT RENDERING ---
        batch.setProjectionMatrix(viewport.getCamera().combined);
        batch.begin();

        float padding = width * 0.06f;

        if (isAndroid) {
            // Scale so each line is ~27% of box height, then centre the 3-line block
            float nativeLineH = font.getData().lineHeight;
            float scale = (height * 0.27f) / nativeLineH;
            font.getData().setScale(scale);
            float lineH       = font.getLineHeight();
            float lineSpacing = lineH * 1.05f;
            float blockH      = lineSpacing * 2 + lineH;
            float startY      = y + (height + blockH) / 2f;

            String distClean = dist.replace(" yds", "");
            font.setColor(Color.CYAN);
            font.draw(batch, "Dist: " + distClean, x + padding, startY);

            String pVal = power.toLowerCase().contains("power") ? power.substring(power.indexOf(":") + 1).trim() : power;
            font.setColor(new Color(0.2f, 0.8f, 1.0f, 1f));
            font.draw(batch, "Pwr: " + pVal, x + padding, startY - lineSpacing);

            String lVal = loft.toLowerCase().contains("loft") ? loft.substring(loft.indexOf(":") + 1).trim() : loft;
            font.setColor(Color.WHITE);
            font.draw(batch, "Loft: " + lVal, x + padding, startY - (lineSpacing * 2));

        } else {
            float currentY = y + height - padding;

            font.getData().setScale(0.5f);
            font.setColor(Color.GOLD);
            font.draw(batch, name.replace("_", " ").toUpperCase(), x + padding, currentY);
            currentY -= (height * 0.15f);

            font.getData().setScale(0.4f);
            font.setColor(Color.CYAN);
            font.draw(batch, dist, x + padding, currentY);
            font.draw(batch, power, x + width / 2f, currentY);
            currentY -= (height * 0.12f);

            font.setColor(Color.WHITE);
            font.draw(batch, loft, x + padding, currentY);
            currentY -= (height * 0.15f);

            font.getData().setScale(0.35f);
            font.setColor(Color.LIGHT_GRAY);
            layout.setText(font, desc, Color.LIGHT_GRAY, width - (padding * 2), 0, true);
            font.draw(batch, layout, x + padding, currentY);
        }

        batch.end();
        font.getData().setScale(oldScaleX, oldScaleY);
    }

    /**
     * Gauntlet-only expanded club detail panel.
     *
     * Same vertical position and height as the normal info box, stretched ~80% of
     * screen width left from the same right-side anchor.
     * Left section: art box, club name, augment slots.
     * Right section: stats in the same 3-row 2-column layout as the normal box,
     * using the same scale formula so the font size matches exactly.
     */
    public void renderGauntletDetail(SpriteBatch batch, ShapeRenderer shape, BitmapFont font,
                                     Viewport viewport, GauntletClub club) {
        boolean isAndroid = Platform.isAndroid();

        // Identical sizing to normal box — just wider
        float heightRatio = isAndroid ? 0.21f : 0.25f;
        float yRatio      = isAndroid ? 0.22f : 0.175f;

        float screenW = viewport.getWorldWidth();
        float screenH = viewport.getWorldHeight();

        float panelH = Math.max(screenH * heightRatio, isAndroid ? 130f : 180f);
        float panelW = screenW * 0.55f;
        float panelX = screenW - panelW - 20f;  // same right edge as normal box
        float panelY = screenH * yRatio;

        font.getRegion().getTexture().setFilter(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear);
        float oldScaleX = font.getScaleX();
        float oldScaleY = font.getScaleY();

        // ── Background ───────────────────────────────────────────────────────
        Gdx.gl.glEnable(GL20.GL_BLEND);
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA);

        shape.setProjectionMatrix(viewport.getCamera().combined);
        shape.begin(ShapeRenderer.ShapeType.Filled);
        shape.setColor(0f, 0f, 0f, 0.6f);
        shape.rect(panelX, panelY, panelW, panelH);
        shape.end();

        shape.begin(ShapeRenderer.ShapeType.Line);
        shape.setColor(Color.GOLD);
        shape.rect(panelX, panelY, panelW, panelH);
        shape.end();

        Gdx.gl.glDisable(GL20.GL_BLEND);

        // ── Layout: left art section | right stats section ───────────────────
        float pad     = panelW * 0.03f;
        float artSize = panelH * 0.56f;
        float artX    = panelX + pad;
        float artY    = panelY + (panelH - artSize) / 2f;
        // Stats start right of art box with a small gap
        float statX   = artX + artSize + pad;

        // ── Text ─────────────────────────────────────────────────────────────
        batch.setProjectionMatrix(viewport.getCamera().combined);
        batch.begin();

        // Same scale formula as the normal box — guarantees identical font size
        float nativeLineH = font.getData().lineHeight;
        float scale       = (panelH * 0.22f) / nativeLineH;
        font.getData().setScale(scale);
        float lineH       = font.getLineHeight();
        float lineSpacing = lineH * 1.1f;
        float blockH      = lineSpacing * 2 + lineH;
        float startY      = panelY + (panelH + blockH) / 2f;

        // Stats area: same 3-row 2-col layout as the normal box.
        // col2 is halfway across the available stats width.
        float statsAreaW  = (panelX + panelW - pad) - statX;
        float col2X       = statX + statsAreaW * 0.50f;

        // Estimated carry (linear power ratio)
        int baseCarry = ClubInfoManager.getBaseCarryYards(club.getBase());
        int estCarry  = Math.round(baseCarry * (club.getPowerMult() / club.getBase().getPowerMult()));
        font.setColor(Color.CYAN);
        font.draw(batch, String.format("Dist: ~%d yds", estCarry), statX, startY);

        font.setColor(new Color(0.2f, 0.8f, 1.0f, 1f));
        font.draw(batch, String.format("Pwr: %.1f", club.getPowerMult()), statX, startY - lineSpacing);
        font.setColor(new Color(0.5f, 1.0f, 0.5f, 1f));
        font.draw(batch, String.format("Spin: %.2f", club.getSpinMult()), col2X, startY - lineSpacing);

        font.setColor(Color.WHITE);
        font.draw(batch, String.format("Loft: %.1f", club.getLoft()), statX, startY - lineSpacing * 2f);
        font.setColor(new Color(0.2f, 0.75f, 0.35f, 1f));
        font.draw(batch, String.format("Diff: %.1f", club.getBaseDifficulty()), col2X, startY - lineSpacing * 2f);

        // Club name above art box
        font.getData().setScale(scale * 0.90f);
        font.setColor(Color.GOLD);
        font.draw(batch, club.getDisplayName().toUpperCase(), artX, panelY + panelH - pad * 0.3f);

        // Augment slots label below art box
        font.getData().setScale(scale * 0.60f);
        font.setColor(new Color(0.6f, 0.6f, 0.6f, 1f));
        font.draw(batch, "AUGMENT SLOTS", artX, artY - pad * 0.2f);

        // Art placeholder label
        font.getData().setScale(scale * 0.55f);
        font.setColor(new Color(0.45f, 0.45f, 0.45f, 1f));
        font.draw(batch, "[ART]", artX + artSize * 0.28f, artY + artSize * 0.58f);

        batch.end();

        // ── Art box + augment slot outlines ──────────────────────────────────
        Gdx.gl.glEnable(GL20.GL_BLEND);
        Gdx.gl.glBlendFunc(GL20.GL_SRC_ALPHA, GL20.GL_ONE_MINUS_SRC_ALPHA);

        shape.begin(ShapeRenderer.ShapeType.Line);
        shape.setColor(new Color(0.4f, 0.4f, 0.4f, 0.7f));
        shape.rect(artX, artY, artSize, artSize);

        float slotSize = panelH * 0.12f;
        float slotGap  = slotSize * 0.35f;
        float slotY    = panelY + pad * 0.3f;
        shape.setColor(new Color(0.5f, 0.5f, 0.5f, 0.8f));
        for (int i = 0; i < club.maxSlots; i++) {
            shape.rect(artX + i * (slotSize + slotGap), slotY, slotSize, slotSize);
        }
        shape.end();

        Gdx.gl.glDisable(GL20.GL_BLEND);
        font.getData().setScale(oldScaleX, oldScaleY);
    }
}