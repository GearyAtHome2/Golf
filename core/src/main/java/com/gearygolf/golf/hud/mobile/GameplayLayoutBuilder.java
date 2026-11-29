package com.gearygolf.golf.hud.mobile;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.scenes.scene2d.InputEvent;
import com.badlogic.gdx.scenes.scene2d.InputListener;
import com.badlogic.gdx.scenes.scene2d.ui.*;
import com.badlogic.gdx.scenes.scene2d.utils.ChangeListener;
import com.badlogic.gdx.scenes.scene2d.utils.Drawable;
import com.badlogic.gdx.utils.viewport.Viewport;
import com.gearygolf.golf.GameConfig;
import com.gearygolf.golf.hud.HoldButton;
import com.gearygolf.golf.hud.PreShotDebugActor;
import com.gearygolf.golf.hud.SpinIndicator;
import com.gearygolf.golf.hud.UIUtils;
import com.gearygolf.golf.input.GameInputProcessor;
import com.gearygolf.golf.input.MobileInputProcessor;
import com.gearygolf.golf.multiplayer.LiveScoreboardActor;

import static com.gearygolf.golf.hud.UIUtils.createRoundedRectDrawable;
import static com.gearygolf.golf.hud.mobile.MobileUIValues.*;

/** Builds the in-game layout tables: left/right gameplay panels and club-selection arrow row. */
public final class GameplayLayoutBuilder {

    private GameplayLayoutBuilder() {}

    public static void buildGameplayLayout(MobileUIFactory.MobileUIPackage ui, MobileInputProcessor input,
                                           SpinIndicator spin, PreShotDebugActor debug,
                                           TextButton.TextButtonStyle style, Viewport viewport,
                                           GameConfig config) {
        ui.gameplayTable.clear();

        float rightEdge = 10f;
        float leftEdge  = 5f;

        float btnW    = getBtnWidth(viewport);
        float btnH    = getBtnHeight(viewport);
        float spacing = getStackSpacing(viewport);
        float hitW    = getHitBtnWidth(viewport);
        float hitH    = getHitBtnHeight(viewport);

        float globalFontScale = FONT_SCALE_GAMEPLAY * 0.5f;

        // ── Left panel ──────────────────────────────────────────────────────────────────────────────
        Table leftStack = new Table();
        leftStack.top().left();
        addActionButton(leftStack, "PAUSE",    style, input, GameInputProcessor.Action.PAUSE,         btnW, btnH, globalFontScale).left().padBottom(spacing).row();
        Cell<TextButton> projCell = addActionButton(leftStack, "PROJECT",  style, input, GameInputProcessor.Action.PROJECTION,    btnW, btnH, globalFontScale);
        ui.projectBtn  = projCell.getActor();
        projCell.left().padBottom(spacing).row();
        Cell<TextButton> distCell = addActionButton(leftStack, "DISTANCE", style, input, GameInputProcessor.Action.SHOW_RANGE,    btnW, btnH, globalFontScale);
        ui.distanceBtn = distCell.getActor();
        distCell.left().padBottom(spacing).row();
        addActionButton(leftStack, "OVERVIEW", style, input, GameInputProcessor.Action.OVERHEAD_VIEW, btnW, btnH, globalFontScale).left().row();

        leftStack.add(debug).width(getDebugWidth(viewport)).height(viewport.getWorldHeight() * 0.18f).left().padTop(spacing).row();

        float spinSize = getSpinSize(viewport);
        Table spinRow = new Table();
        spinRow.add(spin).size(spinSize);
        leftStack.add(spinRow).bottom().left().padTop(spacing);

        // Scoreboard toggle — floats right of the spindicator, only visible in multiplayer.
        ui.scoreboardToggleBtn = new TextButton("SCORES", style);
        ui.scoreboardToggleBtn.getLabel().setFontScale(globalFontScale * 0.42f);
        ui.scoreboardToggleBtn.setVisible(false);
        Table sbBtnWrapper = new Table();
        sbBtnWrapper.setFillParent(true);
        sbBtnWrapper.bottom().left().padLeft(leftEdge + spinSize + spacing).padBottom(spacing);
        sbBtnWrapper.add(ui.scoreboardToggleBtn).width(btnW).height(spinSize * 0.48f);
        ui.stage.addActor(sbBtnWrapper);

        // Live scoreboard panel — separate fillParent table, same anchor.
        ui.liveScoreboard = new LiveScoreboardActor(ui.skin, globalFontScale * 0.84f, () -> {
            ui.liveScoreboard.setVisible(false);
            ui.scoreboardToggleBtn.setVisible(true);
        });
        Table sbWrapper = new Table();
        sbWrapper.setFillParent(true);
        sbWrapper.bottom().left().padLeft(leftEdge + spinSize + spacing).padBottom(spacing);
        sbWrapper.add(ui.liveScoreboard);
        ui.stage.addActor(sbWrapper);

        // ── Right panel ─────────────────────────────────────────────────────────────────────────────
        Table rightStack = new Table();
        rightStack.top().right();

        TextButton.TextButtonStyle maxStyle = new TextButton.TextButtonStyle(style);
        maxStyle.up   = UIUtils.createEmbossedButtonDrawable(COLOR_MAX_UP, RADIUS_HIT, 5);
        maxStyle.down = UIUtils.createInsetButtonDrawable(COLOR_MAX_DOWN, RADIUS_HIT, 5);
        ui.maxHitBtn = createTriggerButton(maxStyle, "MAX", input, GameInputProcessor.Action.MAX_POWER_SHOT, globalFontScale);

        // TEST SWING button — debug only, shown in new swing mode in place of MAX.
        TextButton.TextButtonStyle testStyle = new TextButton.TextButtonStyle(style);
        testStyle.up   = UIUtils.createEmbossedButtonDrawable(new Color(0f, 0.6f, 0.6f, 0.85f), RADIUS_HIT, 5);
        testStyle.down = UIUtils.createInsetButtonDrawable(new Color(0f, 0.4f, 0.4f, 0.85f), RADIUS_HIT, 5);
        ui.testSwingBtn = createTriggerButton(testStyle, "TEST", input, GameInputProcessor.Action.TEST_SWING, globalFontScale);
        ui.testSwingBtn.setVisible(false); // HUD.java toggles both at runtime based on swingModeNew

        // Both buttons share a Stack so neither shifts the layout when hidden.
        Stack topBtnStack = new Stack();
        topBtnStack.add(ui.maxHitBtn);
        topBtnStack.add(ui.testSwingBtn);
        rightStack.add(topBtnStack).width(hitW * 0.8f).height(btnH).right().padBottom(spacing).row();

        TextButton.TextButtonStyle hitStyle = new TextButton.TextButtonStyle(style);
        hitStyle.up   = UIUtils.createEmbossedButtonDrawable(COLOR_HIT_UP, RADIUS_HIT, 5);
        hitStyle.down = UIUtils.createInsetButtonDrawable(COLOR_HIT_DOWN, RADIUS_HIT, 5);
        ui.hitBtn = new TextButton("HIT", hitStyle);
        ui.hitBtn.getLabel().setFontScale(FONT_SCALE_GAMEPLAY * 0.75f);
        ui.hitBtn.addListener(new InputListener() {
            @Override
            public boolean touchDown(InputEvent event, float x, float y, int pointer, int button) {
                if (config.swingModeNew) {
                    input.triggerAction(GameInputProcessor.Action.CHARGE_SHOT);
                } else {
                    input.setActionState(GameInputProcessor.Action.CHARGE_SHOT, true);
                }
                return true;
            }
            @Override
            public void touchUp(InputEvent event, float x, float y, int pointer, int button) {
                if (!config.swingModeNew) {
                    input.setActionState(GameInputProcessor.Action.CHARGE_SHOT, false);
                    boolean releasedOnButton = x >= 0 && x <= ui.hitBtn.getWidth() && y >= 0 && y <= ui.hitBtn.getHeight();
                    if (releasedOnButton) input.triggerAction(GameInputProcessor.Action.STOP_NEEDLE);
                }
            }
        });
        rightStack.add(ui.hitBtn).width(hitW).height(hitH).right().padBottom(spacing).row();

        Drawable holdFill = createRoundedRectDrawable(new Color(0.95f, 0.60f, 0.10f, 0.70f), RADIUS_STD);
        ui.resetBallBtn = new HoldButton("RESET BALL", style, GameInputProcessor.Action.RESET_BALL, input, holdFill);
        ui.resetBallBtn.getLabel().setFontScale(globalFontScale * 0.78f);
        rightStack.add(ui.resetBallBtn).width(btnW).height(btnH).right().padBottom(spacing).row();

        ui.newMapBtn = new HoldButton("NEW MAP", style, GameInputProcessor.Action.NEW_LEVEL, input, holdFill);
        ui.newMapBtn.getLabel().setFontScale(globalFontScale);
        rightStack.add(ui.newMapBtn).width(btnW).height(btnH).right().padBottom(spacing).row();

        ui.infoToggleBtn = new TextButton("INFO", style);
        ui.infoToggleBtn.getLabel().setFontScale(globalFontScale);
        rightStack.add(ui.infoToggleBtn).width(btnW).height(btnH).right();

        ui.leftPanel = leftStack;
        ui.gameplayTable.add(leftStack).expandX().fillY().left().padLeft(leftEdge).padTop(getLeftStackTopPad(viewport));
        ui.gameplayTable.add(rightStack).expandX().fillY().right().padRight(rightEdge).padTop(viewport.getWorldHeight() * (1.0f - MAX_BTN_Y));
    }

    public static void buildClubSelection(MobileUIFactory.MobileUIPackage ui, MobileInputProcessor input,
                                          TextButton.TextButtonStyle style, Viewport viewport) {
        ui.arrowContainer = new Table();
        Table arrowContainer = ui.arrowContainer;
        ui.stage.addActor(arrowContainer);
        arrowContainer.setFillParent(true);
        arrowContainer.bottom().right()
                .padBottom(viewport.getWorldHeight() * CLUB_ARROW_Y)
                .padRight(getEdgePad(viewport) * 0.5f);

        float innerW   = getArrowWidth(viewport);
        float outerW   = getSmallArrowWidth(viewport);
        float h        = getArrowHeight(viewport);
        float gapInner = viewport.getWorldWidth() * CLUB_ARROW_GAP_INNER_FRAC;
        float gapOuter = viewport.getWorldWidth() * CLUB_ARROW_GAP_OUTER_FRAC;
        float smallFontScale = FONT_SCALE_GAMEPLAY * 0.45f;

        Table arrowRow = new Table();
        addActionButton(arrowRow, "<<", style, input, GameInputProcessor.Action.CLUB_FIRST, outerW, h, smallFontScale).padRight(gapOuter);
        addActionButton(arrowRow, "<",  style, input, GameInputProcessor.Action.CLUB_UP,    innerW, h).padRight(gapInner);
        addActionButton(arrowRow, ">",  style, input, GameInputProcessor.Action.CLUB_DOWN,  innerW, h).padRight(gapOuter);
        addActionButton(arrowRow, ">>", style, input, GameInputProcessor.Action.CLUB_LAST,  outerW, h, smallFontScale);
        arrowContainer.add(arrowRow);
        ui.clubArrowRow = arrowRow;
    }

    // ── Private helpers ──────────────────────────────────────────────────────────────────────────────

    private static Cell<TextButton> addActionButton(Table table, String text,
                                                     TextButton.TextButtonStyle style,
                                                     MobileInputProcessor input,
                                                     GameInputProcessor.Action action,
                                                     float w, float h) {
        return addActionButton(table, text, style, input, action, w, h, FONT_SCALE_GAMEPLAY * 0.6f);
    }

    private static Cell<TextButton> addActionButton(Table table, String text,
                                                     TextButton.TextButtonStyle style,
                                                     MobileInputProcessor input,
                                                     GameInputProcessor.Action action,
                                                     float w, float h, float fontScale) {
        TextButton btn = new TextButton(text, style);
        btn.getLabel().setFontScale(fontScale);
        if (input != null && action != null) {
            btn.addListener(new ChangeListener() {
                @Override
                public void changed(ChangeEvent event, com.badlogic.gdx.scenes.scene2d.Actor actor) {
                    if (action == GameInputProcessor.Action.OVERHEAD_VIEW) input.setActionState(action, btn.isChecked());
                    else input.triggerAction(action);
                }
            });
        }
        return table.add(btn).width(w).height(h);
    }

    private static TextButton createTriggerButton(TextButton.TextButtonStyle style, String text,
                                                   MobileInputProcessor input,
                                                   GameInputProcessor.Action action,
                                                   float fontScale) {
        TextButton btn = new TextButton(text, style);
        btn.getLabel().setFontScale(fontScale);
        btn.addListener(new InputListener() {
            @Override
            public boolean touchDown(InputEvent event, float x, float y, int pointer, int button) {
                input.setActionState(action, true);
                return true;
            }
            @Override
            public void touchUp(InputEvent event, float x, float y, int pointer, int button) {
                input.setActionState(action, false);
                if (action == GameInputProcessor.Action.CHARGE_SHOT) {
                    boolean releasedOnButton = x >= 0 && x <= btn.getWidth() && y >= 0 && y <= btn.getHeight();
                    if (releasedOnButton) input.triggerAction(GameInputProcessor.Action.STOP_NEEDLE);
                }
            }
        });
        return btn;
    }
}
