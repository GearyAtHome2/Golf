package com.gearygolf.golf.scoreBoard;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.scenes.scene2d.InputEvent;
import com.badlogic.gdx.scenes.scene2d.Stage;
import com.badlogic.gdx.scenes.scene2d.Touchable;
import com.badlogic.gdx.scenes.scene2d.ui.*;
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener;
import com.badlogic.gdx.scenes.scene2d.utils.Drawable;
import com.badlogic.gdx.utils.Align;

/**
 * Simple popup showing a player's full (untruncated) name and available stats.
 * Used for leaderboard rows that have no hole-by-hole scorecard data —
 * i.e. 1-hole par entries, and standard entries submitted without scorecard.
 * Tap anywhere outside the card to dismiss.
 */
public class PlayerInfoPopup {

    private final Table dimLayer;
    private final Table card;

    public PlayerInfoPopup(Stage stage, Skin skin, HighscoreService.HighscoreEntry entry, boolean isOneHole) {
        float stageW = stage.getWidth();
        float stageH = stage.getHeight();
        float pad    = stageH * 0.025f;
        float scale  = stageH * 0.00105f;

        dimLayer = new Table();
        dimLayer.setFillParent(true);
        dimLayer.setTouchable(Touchable.enabled);
        dimLayer.addListener(new ClickListener() {
            @Override public void clicked(InputEvent event, float x, float y) { dismiss(stage); }
        });

        card = new Table(skin);
        card.setTouchable(Touchable.enabled);
        card.addListener(new ClickListener() {}); // swallow touches so they don't reach dimLayer
        card.setBackground(com.gearygolf.golf.hud.UIUtils.createGoldBorderedPanel(
                new Color(0.08f, 0.08f, 0.08f, 1f), 4));
        card.pad(pad);

        float cardW = Math.min(stageW * 0.55f, 480f);

        // Name (full, untruncated)
        Label nameLabel = makeLabel(skin, entry.name.toUpperCase(), scale * 1.35f, Color.GOLD);
        nameLabel.setWrap(true);
        card.add(nameLabel).width(cardW).left().row();

        // Divider
        addDivider(skin, card, cardW);

        // Stats table
        Table stats = new Table();
        float labelW = cardW * 0.48f;
        float valueW = cardW * 0.48f;

        if (isOneHole && entry.difficulty != null && !entry.difficulty.isEmpty()) {
            addRow(stats, skin, "Difficulty", entry.difficulty, labelW, valueW, scale, pad * 0.4f);
        }
        addRow(stats, skin, "Strokes", String.valueOf(entry.score), labelW, valueW, scale, pad * 0.4f);
        if (isOneHole && entry.elapsedTime > 0) {
            addRow(stats, skin, "Time", formatElapsed(entry.elapsedTime), labelW, valueW, scale, pad * 0.4f);
        }
        if (entry.date != null) {
            addRow(stats, skin, "Submitted", formatDate(entry.date), labelW, valueW, scale, pad * 0.4f);
        }

        card.add(stats).padTop(pad * 0.5f).left().row();

        card.pack();
        card.setPosition(
            Math.round((stageW - card.getWidth()) / 2f),
            Math.round((stageH - card.getHeight()) / 2f)
        );

        stage.addActor(dimLayer);
        stage.addActor(card);
    }

    private static void addRow(Table t, Skin skin, String label, String value,
                                float labelW, float valueW, float scale, float pad) {
        t.add(makeLabel(skin, label, scale * 0.85f, new Color(0.65f, 0.65f, 0.65f, 1f)))
         .width(labelW).left().pad(pad);
        t.add(makeLabel(skin, value, scale * 0.85f, Color.WHITE))
         .width(valueW).left().pad(pad);
        t.row();
    }

    private static void addDivider(Skin skin, Table parent, float width) {
        if (skin.has("white", Drawable.class)) {
            parent.add(new Image(skin.newDrawable("white", Color.DARK_GRAY)))
                .width(width).height(1f).padTop(4).padBottom(4).row();
        }
    }

    private static Label makeLabel(Skin skin, String text, float fontScale, Color color) {
        Label lbl = new Label(text, skin, "default");
        lbl.setFontScale(fontScale);
        lbl.setColor(color);
        lbl.setAlignment(Align.left);
        return lbl;
    }

    private static String formatElapsed(float seconds) {
        int total  = (int) seconds;
        int tenths = (int) (seconds * 10) % 10;
        return String.format("%02d:%02d.%d", total / 60, total % 60, tenths);
    }

    private static String formatDate(String date) {
        if (date != null && date.contains("T")) {
            try { return date.split("T")[1].substring(0, 5); } catch (Exception ignored) {}
        }
        return date != null ? date : "--:--";
    }

    public void dismiss(Stage stage) {
        dimLayer.remove();
        card.remove();
    }
}
