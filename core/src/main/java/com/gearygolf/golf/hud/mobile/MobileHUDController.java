package com.gearygolf.golf.hud.mobile;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.graphics.g2d.SpriteBatch;
import com.badlogic.gdx.math.Rectangle;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.math.Vector3;
import com.badlogic.gdx.scenes.scene2d.Actor;
import com.badlogic.gdx.scenes.scene2d.Stage;
import com.badlogic.gdx.scenes.scene2d.Touchable;
import com.badlogic.gdx.scenes.scene2d.ui.Skin;
import com.badlogic.gdx.scenes.scene2d.ui.Table;
import com.badlogic.gdx.scenes.scene2d.ui.TextButton;
import com.badlogic.gdx.scenes.scene2d.utils.ChangeListener;
import com.badlogic.gdx.utils.viewport.Viewport;
import com.gearygolf.golf.Club;
import com.gearygolf.golf.GameConfig;
import com.gearygolf.golf.ball.ShotController;
import com.gearygolf.golf.gameManagers.MenuManager;
import com.gearygolf.golf.hud.PreShotDebugActor;
import com.gearygolf.golf.hud.SpinIndicator;
import com.gearygolf.golf.hud.SwingUIController;
import com.gearygolf.golf.hud.renderer.MainMenuRenderer;
import com.gearygolf.golf.input.GameInputProcessor;
import com.gearygolf.golf.input.MobileInputProcessor;
import com.gearygolf.golf.multiplayer.LiveScoreboardActor;
import com.gearygolf.golf.scoreBoard.DailySubmissionCache;
import com.gearygolf.golf.session.CompetitiveSessions;
import com.gearygolf.golf.session.GameSession;
import com.gearygolf.golf.tutorial.TutorialController;

import java.util.List;

/**
 * Owns all Android-specific gameplay UI: the MobileUIPackage lifecycle, per-frame
 * button state updates, tutorial button blocking, and info-panel toggle logic.
 * Rendering infrastructure (viewport, batch, font) is shared from HUD and must not
 * be disposed by this class.
 */
public class MobileHUDController {

    private final Viewport viewport;
    private final SpriteBatch batch;
    private final BitmapFont font;
    private final GameConfig config;
    private final SpinIndicator spinIndicator;
    private final SwingUIController swingUI;

    private MobileUIFactory.MobileUIPackage pkg;
    private boolean initialized = false;
    private MainMenuRenderer.MenuState lastMenuState = null;
    private boolean showInfoDisplay = false;
    private boolean infoJustToggled = false;
    private TextButton infoToggleBtn;
    private TextButton scoreboardToggleBtn;
    private final Vector3 tempV3 = new Vector3();

    public MobileHUDController(Viewport viewport, SpriteBatch batch, BitmapFont font,
                                GameConfig config, SpinIndicator spinIndicator,
                                SwingUIController swingUI) {
        this.viewport = viewport;
        this.batch = batch;
        this.font = font;
        this.config = config;
        this.spinIndicator = spinIndicator;
        this.swingUI = swingUI;
    }

    public void setup(MobileInputProcessor input, PreShotDebugActor preShotDebugActor) {
        if (initialized) return;
        pkg = MobileUIFactory.create(viewport, batch, font, config, input, spinIndicator, preShotDebugActor);
        infoToggleBtn = pkg.infoToggleBtn;
        scoreboardToggleBtn = pkg.scoreboardToggleBtn;

        infoToggleBtn.addListener(new ChangeListener() {
            @Override
            public void changed(ChangeEvent event, Actor actor) {
                showInfoDisplay = !showInfoDisplay;
                infoToggleBtn.setVisible(!showInfoDisplay);
                infoJustToggled = true;
            }
        });

        if (scoreboardToggleBtn != null) {
            scoreboardToggleBtn.addListener(new ChangeListener() {
                @Override
                public void changed(ChangeEvent event, Actor actor) {
                    if (pkg.liveScoreboard != null) pkg.liveScoreboard.setVisible(true);
                    scoreboardToggleBtn.setVisible(false);
                }
            });
        }

        initialized = true;
    }

    public boolean isInitialized() { return initialized; }
    public Stage getStage()          { return pkg != null ? pkg.stage : null; }
    public Stage getStartMenuStage() { return pkg != null ? pkg.startMenuStage : null; }
    public Stage getPauseMenuStage() { return pkg != null ? pkg.pauseMenuStage : null; }
    public Skin getSkin()            { return pkg != null ? pkg.skin : null; }
    public Table getStartMenuTable() { return pkg != null ? pkg.startMenuTable : null; }
    public MobileUIFactory.MobileUIPackage getPackage() { return pkg; }

    public void updateButtonStates(Club currentClub, GameSession session, ShotController shotController) {
        if (pkg == null) return;
        boolean inCompetitive = session != null;
        pkg.newMapBtn.setDisabled(inCompetitive);
        pkg.newMapBtn.getLabel().setColor(inCompetitive ? Color.GRAY : Color.WHITE);
        pkg.newMapBtn.setColor(inCompetitive ? Color.DARK_GRAY : Color.WHITE);

        if (pkg.difficultyBtn != null) {
            pkg.difficultyBtn.setDisabled(inCompetitive);
            pkg.difficultyBtn.getLabel().setColor(inCompetitive ? Color.GRAY : Color.WHITE);
            pkg.difficultyBtn.setColor(inCompetitive ? Color.GRAY : Color.WHITE);
            pkg.difficultyBtn.setText("DIFFICULTY: " + config.difficulty.name());
        }

        if (!config.difficulty.hasClubInfo()) showInfoDisplay = false;
        if (infoToggleBtn != null) {
            boolean hasInfo = config.difficulty.hasClubInfo();
            infoToggleBtn.setVisible(!showInfoDisplay);
            infoToggleBtn.setDisabled(!hasInfo);
            infoToggleBtn.getLabel().setColor(hasInfo ? Color.WHITE : Color.GRAY);
            infoToggleBtn.setColor(hasInfo ? Color.WHITE : Color.DARK_GRAY);
        }

        boolean isMultiplayer = session != null && session.getMode() == GameSession.GameMode.MULTIPLAYER_9;
        if (scoreboardToggleBtn != null) {
            boolean sbShowing = pkg.liveScoreboard != null && pkg.liveScoreboard.isVisible();
            scoreboardToggleBtn.setVisible(isMultiplayer && !sbShowing);
        }

        setUtilityButtonState(pkg.projectBtn, config.difficulty.hasShotProjection());
        setUtilityButtonState(pkg.distanceBtn, config.difficulty.hasRangeFinder());

        if (pkg.maxHitBtn != null) pkg.maxHitBtn.setVisible(!config.swingModeNew);
        if (pkg.hitBtn != null) {
            boolean swingActive = config.swingModeNew && shotController.isCharging();
            pkg.hitBtn.setColor(swingActive ? Color.YELLOW : Color.WHITE);
            pkg.hitBtn.setText(config.swingModeNew && swingUI.isActive() ? "QUIT" : "HIT");
        }

        if (config.swingModeNew && swingUI.isActive()) {
            if (pkg.leftPanel != null)       pkg.leftPanel.setVisible(false);
            if (pkg.arrowContainer != null)  pkg.arrowContainer.setVisible(false);
            if (pkg.resetBallBtn != null)    pkg.resetBallBtn.setVisible(false);
            if (pkg.newMapBtn != null)       pkg.newMapBtn.setVisible(false);
            if (infoToggleBtn != null)       infoToggleBtn.setVisible(false);
            if (scoreboardToggleBtn != null) scoreboardToggleBtn.setVisible(false);
        } else if (config.swingModeNew) {
            if (pkg.leftPanel != null)      pkg.leftPanel.setVisible(true);
            if (pkg.arrowContainer != null) pkg.arrowContainer.setVisible(true);
            if (pkg.resetBallBtn != null)   pkg.resetBallBtn.setVisible(true);
            if (pkg.newMapBtn != null)      pkg.newMapBtn.setVisible(true);
        }
    }

    public void syncStartMenu(MenuManager menuManager, MenuManager.MenuHandler callback,
                               CompetitiveSessions sessions, DailySubmissionCache dailyCache,
                               com.gearygolf.golf.glamour.SoundManager soundManager) {
        if (pkg == null || pkg.startMenuTable == null) return;
        if (lastMenuState == menuManager.getCurrentMenuState()) return;
        MobileUIFactory.buildStartMenuButtons(pkg.startMenuTable, menuManager, callback,
                sessions, dailyCache, viewport, font, soundManager);
        lastMenuState = menuManager.getCurrentMenuState();
    }

    public void onVictoryShown(boolean isTutorial, GameSession session, boolean uploadDone) {
        if (pkg == null) return;
        if (pkg.gameplayTable != null)  pkg.gameplayTable.setVisible(false);
        if (infoToggleBtn != null)      infoToggleBtn.setVisible(false);
        if (pkg.victoryTable != null)   pkg.victoryTable.setVisible(true);
        if (pkg.arrowContainer != null) pkg.arrowContainer.setVisible(false);

        boolean isFinished   = session != null && session.isFinished();
        boolean isDaily      = session != null && isDailyMode(session.getMode());
        boolean isStandard18 = session != null && session.getMode() == GameSession.GameMode.STANDARD_18;
        pkg.nextLevelBtn.setVisible(!isTutorial && !isFinished);
        pkg.submitScoreBtn.setVisible(!isTutorial && isFinished && isDaily);
        pkg.uploadScoreBtn.setVisible(!isTutorial && isFinished && isStandard18 && !uploadDone);
        pkg.mainMenuBtn.setVisible(!isTutorial && isFinished);
    }

    public void resetForNewHole() {
        if (pkg == null) return;
        if (pkg.gameplayTable != null)   pkg.gameplayTable.setVisible(true);
        if (pkg.victoryTable != null)    pkg.victoryTable.setVisible(false);
        if (pkg.arrowContainer != null)  pkg.arrowContainer.setVisible(true);
        showInfoDisplay = false;
        if (infoToggleBtn != null)       infoToggleBtn.setVisible(true);
        if (scoreboardToggleBtn != null) scoreboardToggleBtn.setVisible(false);
        if (pkg.liveScoreboard != null)  pkg.liveScoreboard.setVisible(false);
    }

    public boolean isShowingInfo() { return showInfoDisplay; }

    public boolean consumeInfoToggled() {
        boolean v = infoJustToggled;
        infoJustToggled = false;
        return v;
    }

    public void handleInfoClick(GameInputProcessor input) {
        if (!Gdx.input.justTouched()) return;
        tempV3.set(Gdx.input.getX(), Gdx.input.getY(), 0);
        viewport.unproject(tempV3);
        if (isTouchInsideClubInfo(tempV3.x, tempV3.y)) {
            showInfoDisplay = false;
            if (infoToggleBtn != null) infoToggleBtn.setVisible(true);
            if (input instanceof MobileInputProcessor mobileInput) mobileInput.consumeCurrentTouch();
        }
    }

    public boolean isTouchInsideClubInfo(float x, float y) {
        float width  = viewport.getWorldWidth()  * 0.22f;
        float height = viewport.getWorldHeight() * 0.18f;
        float boxX   = viewport.getWorldWidth()  - width - viewport.getWorldWidth() * 0.016f;
        float boxY   = viewport.getWorldHeight() * 0.22f;
        return x >= boxX && x <= boxX + width && y >= boxY && y <= boxY + height;
    }

    public void setClubInfoVisible(boolean visible) {
        if (infoToggleBtn != null) infoToggleBtn.setVisible(!visible);
    }

    public void invalidateMenuState() {
        lastMenuState = null;
    }

    public void updateLiveScoreboard(List<LiveScoreboardActor.ScoreEntry> entries) {
        if (pkg == null || pkg.liveScoreboard == null) return;
        pkg.liveScoreboard.update(entries);
    }

    public void applyTutorialButtonBlock(TutorialController.Step step) {
        if (pkg == null) return;
        if (step == null || !step.isBlockingInput()) {
            setGameplayButtonsTouchable(Touchable.enabled);
            return;
        }
        setGameplayButtonsTouchable(Touchable.disabled);
        switch (step) {
            case STEP_1_DISTANCE:
                if (pkg.distanceBtn != null)  pkg.distanceBtn.setTouchable(Touchable.enabled);
                break;
            case STEP_3_INFO:
                if (infoToggleBtn != null) infoToggleBtn.setTouchable(Touchable.enabled);
                break;
            case STEP_L2_1_SPINDICATOR:
            case STEP_L2_1B_AIM:
                break;
            case STEP_4_CLUB:
            case STEP_8_PUTTER:
                if (pkg.arrowContainer != null) pkg.arrowContainer.setTouchable(Touchable.childrenOnly);
                break;
            case STEP_5_POWER:
                if (pkg.maxHitBtn != null) pkg.maxHitBtn.setTouchable(Touchable.enabled);
                break;
            case STEP_6_HIT:
            case STEP_10_AIM:
                if (pkg.hitBtn != null) pkg.hitBtn.setTouchable(Touchable.enabled);
                break;
            case STEP_9_PROJECT:
                if (pkg.projectBtn != null) pkg.projectBtn.setTouchable(Touchable.enabled);
                break;
        }
    }

    public void clearTutorialBlock() {
        if (pkg == null) return;
        setGameplayButtonsTouchable(Touchable.enabled);
    }

    public Rectangle getTutorialHighlightBounds(TutorialController.Step step, Rectangle clubNameBounds) {
        if (pkg == null || step == null) return null;

        if (step == TutorialController.Step.STEP_4_CLUB && pkg.clubArrowRow != null) {
            Vector2 aPos = new Vector2(0, 0);
            pkg.clubArrowRow.localToStageCoordinates(aPos);
            Rectangle arrowBounds = new Rectangle(aPos.x, aPos.y,
                    pkg.clubArrowRow.getWidth(), pkg.clubArrowRow.getHeight());
            if (clubNameBounds != null) {
                float x1 = Math.min(arrowBounds.x, clubNameBounds.x);
                float y1 = Math.min(arrowBounds.y, clubNameBounds.y);
                float x2 = Math.max(arrowBounds.x + arrowBounds.width,  clubNameBounds.x + clubNameBounds.width);
                float y2 = Math.max(arrowBounds.y + arrowBounds.height, clubNameBounds.y + clubNameBounds.height);
                return new Rectangle(x1, y1, x2 - x1, y2 - y1);
            }
            return arrowBounds;
        }

        Actor actor = switch (step) {
            case STEP_1_DISTANCE               -> pkg.distanceBtn;
            case STEP_3_INFO                   -> infoToggleBtn;
            case STEP_5_POWER                  -> pkg.maxHitBtn;
            case STEP_6_HIT, STEP_10_AIM       -> pkg.hitBtn;
            case STEP_8_PUTTER                 -> pkg.clubArrowRow;
            case STEP_9_PROJECT                -> pkg.projectBtn;
            case STEP_L2_1_SPINDICATOR, STEP_L3_1_SPINDICATOR -> spinIndicator;
            default                            -> null;
        };
        if (actor == null) return null;

        Vector2 pos = new Vector2(0, 0);
        actor.localToStageCoordinates(pos);
        return new Rectangle(pos.x, pos.y, actor.getWidth(), actor.getHeight());
    }

    private boolean isDailyMode(GameSession.GameMode mode) {
        return mode == GameSession.GameMode.DAILY_18
            || mode == GameSession.GameMode.DAILY_9
            || mode == GameSession.GameMode.DAILY_PAR3
            || mode == GameSession.GameMode.DAILY_PAR4
            || mode == GameSession.GameMode.DAILY_PAR5;
    }

    private void setGameplayButtonsTouchable(Touchable t) {
        if (pkg == null) return;
        if (pkg.hitBtn != null)        pkg.hitBtn.setTouchable(t);
        if (pkg.maxHitBtn != null)     pkg.maxHitBtn.setTouchable(t);
        if (pkg.distanceBtn != null)   pkg.distanceBtn.setTouchable(t);
        if (infoToggleBtn != null)     infoToggleBtn.setTouchable(t);
        if (pkg.projectBtn != null)    pkg.projectBtn.setTouchable(t);
        if (pkg.resetBallBtn != null)  pkg.resetBallBtn.setTouchable(t);
        if (pkg.newMapBtn != null)     pkg.newMapBtn.setTouchable(t);
        if (pkg.arrowContainer != null) {
            pkg.arrowContainer.setTouchable(
                t == Touchable.disabled ? Touchable.disabled : Touchable.childrenOnly
            );
        }
    }

    private void setUtilityButtonState(TextButton btn, boolean available) {
        if (btn == null) return;
        btn.setDisabled(!available);
        btn.getLabel().setColor(available ? Color.WHITE : Color.GRAY);
        btn.setColor(available ? Color.WHITE : Color.DARK_GRAY);
    }
}
