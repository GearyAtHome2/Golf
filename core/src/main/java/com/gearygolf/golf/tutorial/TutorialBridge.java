package com.gearygolf.golf.tutorial;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.math.Vector3;
import com.gearygolf.golf.Club;
import com.gearygolf.golf.GameConfig;
import com.gearygolf.golf.ball.Ball;
import com.gearygolf.golf.ball.ShotController;
import com.gearygolf.golf.camera.CameraController;
import com.gearygolf.golf.hud.HUD;
import com.gearygolf.golf.input.GameInputProcessor;
import com.gearygolf.golf.scoreBoard.CourseType;
import com.gearygolf.golf.scoreBoard.DailySubmissionCache;
import com.gearygolf.golf.terrain.Terrain;
import com.gearygolf.golf.terrain.level.LevelData;
import com.gearygolf.golf.terrain.level.LevelFactory;
import com.gearygolf.golf.terrain.tutorial.TutorialGenerator;
import com.gearygolf.golf.terrain.tutorial.TutorialGenerator2;
import com.gearygolf.golf.terrain.tutorial.TutorialGenerator3;

/**
 * Owns all tutorial state: the active TutorialSession, pendingTutorial flag,
 * per-frame input dispatch, watch-step transitions, victory advancement, and
 * overlay rendering. GolfGame delegates every tutorial concern here.
 */
public class TutorialBridge {

    // -------------------------------------------------------------------------
    // Listener — callbacks into GolfGame for actions that need game-level state
    // -------------------------------------------------------------------------

    public interface Listener {
        /** Tutorial wants to load the next tutorial level (PLAYING mode). */
        void onLoadTutorialLevel();
        /** Tutorial is fully complete — exit to the main menu. */
        void onTutorialComplete();
        /** STEP_3_INFO: tutorial tells GolfGame to toggle the club-info panel. */
        void onToggleClubInfo();
    }

    // -------------------------------------------------------------------------
    // Fields
    // -------------------------------------------------------------------------

    private final HUD                  hud;
    private final DailySubmissionCache dailyCache;
    private final Listener             listener;

    private TutorialSession session              = null;
    private boolean         pendingTutorial      = false;
    private boolean         completionTapConsumed = false;

    // -------------------------------------------------------------------------
    // Construction
    // -------------------------------------------------------------------------

    public TutorialBridge(HUD hud, DailySubmissionCache dailyCache, Listener listener) {
        this.hud        = hud;
        this.dailyCache = dailyCache;
        this.listener   = listener;
    }

    // -------------------------------------------------------------------------
    // Lifecycle
    // -------------------------------------------------------------------------

    /** Starts a tutorial run. Call from GolfGame.onStartTutorial(). */
    public void start(GameConfig.Difficulty preDifficulty) {
        session         = new TutorialSession(new TutorialController(), preDifficulty);
        pendingTutorial = true;
    }

    /** True when a TutorialSession exists (controller may be active or done). */
    public boolean hasSession() { return session != null; }

    /** True when the tutorial controller is actively running steps. */
    public boolean isActive() { return session != null && session.controller.isActive(); }

    /** Returns the difficulty that was active before the tutorial started. */
    public GameConfig.Difficulty getPreDifficulty() {
        return session != null ? session.preDifficulty : GameConfig.Difficulty.NOVICE;
    }

    /**
     * Returns a LevelCreationResult if the tutorial currently wants a specific level
     * (consuming the request), or null to let normal level generation proceed.
     * Also calls hud.resetShots() when a tutorial level is returned.
     * Call at the top of generateLevelResult().
     */
    public LevelFactory.LevelCreationResult consumePendingLevelRequest() {
        if (pendingTutorial) {
            pendingTutorial = false;
            hud.resetShots();
            LevelData data = new LevelData();
            data.setWind(new Vector3(-4f, 0f, 0f)); // gentle right-to-left crosswind
            data.setWaterLevel(-1f);
            data.setPar(3);
            data.setDistance(250);
            data.setMapWidth(160);
            return new LevelFactory.LevelCreationResult(new TutorialGenerator(), data, Club.DRIVER, -1f, 250);
        }
        if (session != null) {
            TutorialController.Step ts = session.controller.getCurrentStep();
            if (ts == TutorialController.Step.STEP_L2_1_SPINDICATOR) {
                hud.resetShots();
                LevelData data = new LevelData();
                data.setWind(new Vector3(4.5f, 0f, 7.8f)); // ~9 m/s from back-right, blowing left
                data.setWaterLevel(-1f);
                data.setPar(4);
                data.setDistance(700);
                data.setMapWidth(160);
                return new LevelFactory.LevelCreationResult(new TutorialGenerator2(), data, Club.DRIVER, -1f, 700);
            }
            if (ts == TutorialController.Step.STEP_L3_1_SPINDICATOR) {
                hud.resetShots();
                LevelData data = new LevelData();
                data.setWind(new Vector3(0f, 0f, -8f)); // 8 m/s pure headwind
                data.setWaterLevel(-10f);
                data.setPar(4);
                data.setDistance(700);
                data.setMapWidth(160);
                return new LevelFactory.LevelCreationResult(new TutorialGenerator3(), data, Club.DRIVER, -10f, 700);
            }
        }
        return null;
    }

    // -------------------------------------------------------------------------
    // Per-frame input (gameplay)
    // -------------------------------------------------------------------------

    /**
     * Handles per-frame tutorial input during gameplay.
     * Call from handleGameplayInput() when isActive().
     * No early return — club changes and other normal input continue after this.
     */
    public void handleInput(CameraController cam, GameInputProcessor input,
                            ShotController shot, Club club, LevelData levelData) {
        if (session == null || !session.controller.isActive()) return;
        switch (session.controller.getCurrentStep()) {
            case STEP_1_DISTANCE:
                if (input.isActionJustPressed(GameInputProcessor.Action.SHOW_RANGE)) {
                    session.controller.advance(); // → STEP_2_AIM
                    session.aimStartYaw = (cam != null) ? cam.getYaw() : Float.NaN;
                }
                break;

            case STEP_2_AIM:
                if (cam != null && !Float.isNaN(session.aimStartYaw)) {
                    float delta = cam.getYaw() - session.aimStartYaw;
                    while (delta >  180f) delta -= 360f;
                    while (delta < -180f) delta += 360f;
                    Vector3 aimWind = (levelData != null) ? levelData.getWind() : null;
                    // Tighter aim window: must have rotated at least 4.5° but no more than 15°
                    // in the correct direction. Also require the player to have released
                    // (DRAG_X ≈ 0) so we don't advance mid-pan.
                    final float AIM_MIN = 4.5f;
                    final float AIM_MAX = 6f; // must match TutorialOverlayRenderer.AIM_ZONE_MAX
                    boolean notDragging = !Gdx.input.isTouched();
                    boolean aimed;
                    if (aimWind != null && aimWind.len() >= 0.3f
                            && Math.abs(aimWind.x) >= Math.abs(aimWind.z)) {
                        // Lateral wind: must rotate toward the correct side, within AIM_MIN..AIM_MAX
                        aimed = aimWind.x > 0
                                ? (delta > AIM_MIN && delta < AIM_MAX)
                                : (delta < -AIM_MIN && delta > -AIM_MAX);
                    } else {
                        // Straight/calm wind: any small rotation in either direction counts
                        aimed = Math.abs(delta) > AIM_MIN && Math.abs(delta) < AIM_MAX;
                    }
                    if (aimed && notDragging) {
                        session.controller.advance(); // → STEP_3_INFO
                    }
                }
                break;

            case STEP_3_INFO:
                if (input.isActionJustPressed(GameInputProcessor.Action.HELP)) {
                    listener.onToggleClubInfo(); // allow the club info panel to open normally
                    session.controller.advance(); // → STEP_4_CLUB
                } else if (hud.consumeInfoToggled()) {
                    session.controller.advance();
                }
                break;

            case STEP_4_CLUB:
                if (club == Club.IRON_8) {
                    session.controller.advance();
                }
                break;

            case STEP_5_POWER:
                // Advance once the shot controller starts charging (MAX was triggered)
                if (shot.isCharging()) {
                    session.controller.advance(); // → STEP_6_HIT
                }
                break;

            case STEP_8_PUTTER:
                if (club == Club.PUTTER) {
                    session.controller.advance();
                }
                break;

            case STEP_9_PROJECT:
                if (input.isActionJustPressed(GameInputProcessor.Action.PROJECTION)) {
                    session.controller.advance();
                }
                break;

            // --- Level 2 ---
            case STEP_L2_1_SPINDICATOR:
                if (hud.isSpinBigMode()) {
                    session.controller.advance(); // → STEP_L2_1B_AIM
                }
                break;

            case STEP_L2_1B_AIM:
                hud.setSpinBigMode(true);
                {
                    com.badlogic.gdx.math.Vector2 spin = hud.getSpinOffset();
                    if (spin.x < -0.2f && spin.y < -0.2f) {
                        session.controller.advance(); // → STEP_L2_2_HIT
                    }
                }
                break;

            case STEP_L2_2_HIT:
            case STEP_L2_4_APPROACH:
                // Overlay disappears as soon as the player starts charging their shot
                if (shot.isCharging()) {
                    session.controller.advance();
                }
                break;

            // --- Level 3 ---
            case STEP_L3_1_SPINDICATOR:
                if (hud.isSpinBigMode()) {
                    session.controller.advance(); // → STEP_L3_2_WATCH
                }
                break;

            case STEP_L3_3_LIE:
            case STEP_L3_4_TIP:
            case STEP_L3_4B_WIND_TIP:
                if (hud.isNextButtonHit() || input.isActionJustPressed(GameInputProcessor.Action.NEW_LEVEL)) {
                    session.controller.advance();
                }
                break;

            default:
                break;
        }
    }

    // -------------------------------------------------------------------------
    // Game events
    // -------------------------------------------------------------------------

    /**
     * Called after a shot is fired from updateShotLogic().
     * Advances the tutorial past steps that require a shot to have been fired.
     */
    public void onShotFired() {
        if (session == null) return;
        TutorialController.Step ts = session.controller.getCurrentStep();
        if (ts == TutorialController.Step.STEP_6_HIT
                || ts == TutorialController.Step.STEP_10_AIM) {
            session.controller.advance();
        }
    }

    /**
     * Called from triggerVictory() after the ball holes out.
     * Advances the controller past any hint-only steps that should be skipped on victory.
     */
    public void onVictory() {
        if (session == null) return;
        TutorialController.Step cur;
        do {
            session.controller.advance();
            cur = session.controller.getCurrentStep();
        } while (cur == TutorialController.Step.STEP_L3_3_LIE
              || cur == TutorialController.Step.STEP_L3_4_TIP
              || cur == TutorialController.Step.STEP_L3_4B_WIND_TIP
              || cur == TutorialController.Step.STEP_L3_5_WAIT_HOLE);
    }

    /**
     * Handles ball-state-based watch-step transitions. Call from updateLogic()
     * after ball.update() when the tutorial is active.
     */
    public void updateWatchSteps(Ball ball, Terrain terrain) {
        if (session == null || ball == null) return;

        // L1: once ball is stationary on the green, prompt the putt
        if (session.controller.getCurrentStep() == TutorialController.Step.STEP_7_WATCH
                && ball.getState() == Ball.State.STATIONARY) {
            if (terrain.getTerrainTypeAt(ball.getPosition().x, ball.getPosition().z)
                    == Terrain.TerrainType.GREEN) {
                session.controller.advance();
            }
        }

        // L2/L3: tee shot landed anywhere except green/tee
        if (ball.getState() == Ball.State.STATIONARY) {
            TutorialController.Step watchStep = session.controller.getCurrentStep();
            if (watchStep == TutorialController.Step.STEP_L2_3_WATCH
                    || watchStep == TutorialController.Step.STEP_L3_2_WATCH) {
                Terrain.TerrainType type =
                        terrain.getTerrainTypeAt(ball.getPosition().x, ball.getPosition().z);
                if (type != Terrain.TerrainType.GREEN && type != Terrain.TerrainType.TEE) {
                    session.controller.advance();
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // Victory input
    // -------------------------------------------------------------------------

    /**
     * Handles victory-screen input for the tutorial. Returns true if the tutorial
     * consumed the input (caller should return immediately without normal victory handling).
     * May call listener.onLoadTutorialLevel() or listener.onTutorialComplete().
     */
    public boolean handleVictoryInput(GameInputProcessor input) {
        if (session == null) return false;
        TutorialController.Step ts = session.controller.getCurrentStep();
        if (!session.controller.isActive()) {
            TutorialPrefs.markComplete();
            listener.onTutorialComplete();
            return true;
        }
        if (ts.isCompletionStep()) {
            // All completion steps use the NEXT button — require a deliberate tap.
            boolean advance = input.isActionJustPressed(GameInputProcessor.Action.NEW_LEVEL)
                    || hud.isNextButtonHit();
            if (advance) {
                session.controller.advance();
                TutorialController.Step next = session.controller.getCurrentStep();
                if (next.isNewLevelStep()) {
                    listener.onLoadTutorialLevel();
                } else if (next == TutorialController.Step.STEP_L3_7_DAILY_PROMPT
                        && dailyCache.hasSubmitted(CourseType.HOLES_1_PAR3)) {
                    // Daily 1-hole already submitted today — skip the prompt
                    session.controller.advance(); // → DONE
                    TutorialPrefs.markComplete();
                    listener.onTutorialComplete();
                } else if (!session.controller.isActive()) {
                    TutorialPrefs.markComplete();
                    listener.onTutorialComplete();
                }
            }
            return true; // completion step always consumes input
        }
        return true; // active but not a completion step — also block victory input
    }

    // -------------------------------------------------------------------------
    // Rendering
    // -------------------------------------------------------------------------

    /**
     * Applies tutorial button blocking through the HUD. Call from renderUI().
     * Safe to call even when session is null.
     */
    public void applyButtonBlock() {
        if (session == null) return;
        hud.applyTutorialButtonBlock(
                session.controller.isActive() ? session.controller.getCurrentStep() : null);
    }

    /**
     * Renders the tutorial overlay for the current step if one should be shown.
     * Call from renderUI() unconditionally (guards internally).
     */
    public void renderOverlay(CameraController cam, LevelData levelData) {
        if (session == null) return;
        TutorialController.Step step = session.controller.getCurrentStep();
        if (!step.isOverlayVisible()) return;

        Vector3 wind = (levelData != null) ? levelData.getWind() : null;
        float aimYawDelta = Float.NaN;
        if (step == TutorialController.Step.STEP_2_AIM
                && cam != null && !Float.isNaN(session.aimStartYaw)) {
            float delta = cam.getYaw() - session.aimStartYaw;
            // Normalise to ±180° to handle yaw wrap-around
            while (delta >  180f) delta -= 360f;
            while (delta < -180f) delta += 360f;
            aimYawDelta = delta;
        }
        hud.renderTutorialOverlay(step, wind, aimYawDelta);
    }

    // -------------------------------------------------------------------------
    // Menu exit cleanup
    // -------------------------------------------------------------------------

    /**
     * Restores the pre-tutorial difficulty and clears all tutorial state.
     * Call from exitToMainMenu() when hasSession(). Does nothing if no session exists.
     */
    public void resetForMenuExit(GameConfig config) {
        if (session == null) return;
        config.setDifficulty(session.preDifficulty);
        session               = null;
        pendingTutorial       = false;
        completionTapConsumed = false;
        hud.clearTutorialBlock();
        hud.invalidateMobileMenuState();
    }

    // -------------------------------------------------------------------------
    // Inner class
    // -------------------------------------------------------------------------

    /** Holds all per-tutorial-run state so the fields can be replaced by a single nullable reference. */
    private static final class TutorialSession {
        final TutorialController    controller;
        final GameConfig.Difficulty preDifficulty;
        float aimStartYaw = Float.NaN;

        TutorialSession(TutorialController controller, GameConfig.Difficulty preDifficulty) {
            this.controller    = controller;
            this.preDifficulty = preDifficulty;
        }
    }
}
