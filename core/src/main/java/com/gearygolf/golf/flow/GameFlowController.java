package com.gearygolf.golf.flow;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.math.Vector3;
import com.gearygolf.golf.Club;
import com.gearygolf.golf.GameConfig;
import com.gearygolf.golf.Platform;
import com.gearygolf.golf.auth.AuthService;
import com.gearygolf.golf.auth.UserSession;
import com.gearygolf.golf.ball.Ball;
import com.gearygolf.golf.ball.ShotController;
import com.gearygolf.golf.camera.CameraController;
import com.gearygolf.golf.gameManagers.MenuManager;
import com.gearygolf.golf.session.SessionManager;
import com.gearygolf.golf.hud.HUD;
import com.gearygolf.golf.input.GameInputProcessor;
import com.gearygolf.golf.multiplayer.MultiplayerCoordinator;
import com.gearygolf.golf.scoreBoard.CourseType;
import com.gearygolf.golf.scoreBoard.DailySubmissionCache;
import com.gearygolf.golf.scoreBoard.RoundHistoryService;
import com.gearygolf.golf.scoreBoard.SkillRatingStore;
import com.gearygolf.golf.scoreBoard.SubmissionCoordinator;
import com.gearygolf.golf.session.GameSession;
import com.gearygolf.golf.terrain.Terrain;
import com.gearygolf.golf.terrain.level.LevelData;
import com.gearygolf.golf.tutorial.TutorialBridge;

import com.gearygolf.golf.glamour.SoundManager;

/**
 * Owns the game's top-level state machine (currentState/previousState), all input
 * dispatch (handleInput and sub-handlers), state-change side effects (sound, cursor,
 * camera-pause), score-upload operations, and the enterX() helpers.
 *
 * GolfGame retains: LibGDX lifecycle, setupInputProcessor, field wiring,
 * updateGameplaySystems, renderScene, renderUI, triggerVictory.
 */
public class GameFlowController {

    // -------------------------------------------------------------------------
    // Host — callbacks into GolfGame for things that stay there
    // -------------------------------------------------------------------------

    public interface Host {
        /** Call GolfGame.setupInputProcessor(). */
        void onSetupInputProcessor();
        /** Update cameraController.setPaused(paused) — may be a no-op if cam is null. */
        void onCameraSetPaused(boolean paused);
        /** Null out GolfGame.cameraController (called from exitToMainMenu). */
        void onCameraSetNull();
        /** Reset GolfGame.loginScreen (called from onLogout). */
        void onLoginReset();
    }

    // -------------------------------------------------------------------------
    // Constructor deps
    // -------------------------------------------------------------------------

    private final HUD hud;
    private final SoundManager soundManager;
    private final LevelLifecycleManager levelLifecycle;
    private final SubmissionCoordinator submissionCoordinator;
    private final MenuManager menuManager;
    private final SessionManager sessionManager;
    private final TutorialBridge tutorialBridge;
    private final MultiplayerCoordinator mpCoordinator;
    private final GameConfig config;
    private final ShotController shotController;
    private final AuthService authService;
    private final UserSession userSession;
    private final DailySubmissionCache dailySubmissionCache;
    /** The MenuManager.MenuHandler impl (= GolfGame). Used where MenuManager needs the handler. */
    private final MenuManager.MenuHandler menuHandler;
    private final Host host;

    // -------------------------------------------------------------------------
    // Owned state (moved from GolfGame)
    // -------------------------------------------------------------------------

    private GameState currentState  = GameState.LOGIN;
    private GameState previousState = GameState.START;
    private boolean isVictory              = false;
    private boolean showClubInfo           = false;
    private boolean standard18UploadDone        = false;
    private boolean standard18UploadInProgress  = false;

    // Scratch vectors — moved here from GolfGame
    private final Vector3 tempV3     = new Vector3();
    private final Vector2 stageTouch = new Vector2();

    // -------------------------------------------------------------------------
    // Construction
    // -------------------------------------------------------------------------

    public GameFlowController(
            HUD hud,
            SoundManager soundManager,
            LevelLifecycleManager levelLifecycle,
            SubmissionCoordinator submissionCoordinator,
            MenuManager menuManager,
            SessionManager sessionManager,
            TutorialBridge tutorialBridge,
            MultiplayerCoordinator mpCoordinator,
            GameConfig config,
            ShotController shotController,
            AuthService authService,
            UserSession userSession,
            DailySubmissionCache dailySubmissionCache,
            MenuManager.MenuHandler menuHandler,
            Host host) {
        this.hud                  = hud;
        this.soundManager         = soundManager;
        this.levelLifecycle       = levelLifecycle;
        this.submissionCoordinator = submissionCoordinator;
        this.menuManager          = menuManager;
        this.sessionManager       = sessionManager;
        this.tutorialBridge       = tutorialBridge;
        this.mpCoordinator        = mpCoordinator;
        this.config               = config;
        this.shotController       = shotController;
        this.authService          = authService;
        this.userSession          = userSession;
        this.dailySubmissionCache = dailySubmissionCache;
        this.menuHandler          = menuHandler;
        this.host                 = host;
    }

    // -------------------------------------------------------------------------
    // State accessors
    // -------------------------------------------------------------------------

    public GameState getCurrentState()              { return currentState; }
    public GameState getPreviousState()             { return previousState; }
    public boolean   isVictory()                    { return isVictory; }
    public boolean   isShowClubInfo()               { return showClubInfo; }
    public boolean   isStandard18UploadDone()       { return standard18UploadDone; }
    public boolean   isStandard18UploadInProgress() { return standard18UploadInProgress; }
    public void      setVictory(boolean v)          { isVictory = v; }

    // -------------------------------------------------------------------------
    // State machine
    // -------------------------------------------------------------------------

    public void changeState(GameState newState) {
        if (this.currentState == newState) return;
        Gdx.app.log("STATE_CHANGE", currentState + " -> " + newState);

        GameState oldState = this.currentState;

        if (oldState == GameState.PROFILE_SCREEN) refreshSkillRatingDisplay();

        // Sound: exiting old state
        if (soundManager != null) {
            if (oldState == GameState.START) soundManager.onMenuExit();
            else if (isGameplayState(oldState) && (newState == GameState.LOADING || newState == GameState.START))
                soundManager.onHoleExit();
        }

        if (isGameplayState(newState)) levelLifecycle.setGameplayState(newState);
        if (!isOverlayState(this.currentState)) this.previousState = this.currentState;

        this.currentState = newState;

        // Sound: entering new state
        if (soundManager != null) {
            if (newState == GameState.START) soundManager.onMenuEnter();
            else if (oldState == GameState.LOADING && isGameplayState(newState))
                soundManager.onHoleEnter(false); // TODO: pass true for canyon/reverb maps
        }

        if (newState == GameState.START && oldState != GameState.LOGIN) {
            hud.refreshLeaderboard();
        }

        switch (newState) {
            case LOGIN:
            case START:
            case PAUSED:
            case INSTRUCTIONS:
            case CAMERA_CONFIG:
            case SOUND_SETTINGS:
            case PROFILE_SCREEN:
            case RANK_INFO:
            case MULTIPLAYER_LOBBY:
                Gdx.input.setCursorCatched(false);
                break;
            default:
                Gdx.input.setCursorCatched(!(isVictory || submissionCoordinator.isSubmissionInProgress()));
                break;
        }

        host.onCameraSetPaused(newState == GameState.PAUSED || newState == GameState.START || isOverlayState(newState));
        host.onSetupInputProcessor();
    }

    // -------------------------------------------------------------------------
    // Input dispatch
    // -------------------------------------------------------------------------

    /**
     * Main input handler — call from GolfGame.render() each frame.
     * Pass nullable ball/terrain/cam; sub-handlers null-check as needed.
     */
    public void handleInput(Ball ball, Terrain terrain, CameraController cam,
                            GameInputProcessor inputProcessor, LevelData currentLevelData, Club currentClub) {
        if (currentState == GameState.LOADING) return;
        if (hud.wasMainMenuRequested()) {
            exitToMainMenu();
            return;
        }
        if (submissionCoordinator.isSubmissionInProgress()) return;

        switch (currentState) {
            case LOGIN -> {
            } // input handled by login stage via the multiplexer
            case START -> {
                if (levelLifecycle.isShowImportRetryPrompt()) {
                    if (inputProcessor.isActionJustPressed(GameInputProcessor.Action.IMPORT_SHOT)) {
                        menuHandler.onImportShot();
                    } else if (inputProcessor.isActionJustPressed(GameInputProcessor.Action.CANCEL_MENU)) {
                        levelLifecycle.dismissImportOverlay();
                    }
                    break;
                }
                menuManager.handleInput(inputProcessor, menuHandler, sessionManager.getCompetitiveSessions(), dailySubmissionCache);
                // Badge click — opens rank info overlay (desktop + Android)
                if (Gdx.input.justTouched()
                        && menuManager.getCurrentMenuState() == com.gearygolf.golf.hud.renderer.MainMenuRenderer.MenuState.MAIN) {
                    tempV3.set(Gdx.input.getX(), Gdx.input.getY(), 0);
                    hud.getStage().getViewport().unproject(tempV3);
                    if (hud.isBadgeTouched(tempV3.x, tempV3.y)) {
                        changeState(GameState.RANK_INFO);
                        break;
                    }
                }
                // Android: tap the right half of the screen to go back from any sub-menu
                if (Platform.isAndroid()
                        && menuManager.getCurrentMenuState() != com.gearygolf.golf.hud.renderer.MainMenuRenderer.MenuState.MAIN
                        && Gdx.input.justTouched()) {
                    stageTouch.set(Gdx.input.getX(), Gdx.input.getY());
                    hud.getStartMenuStage().getViewport().unproject(stageTouch);
                    if (stageTouch.x > hud.getStartMenuStage().getViewport().getWorldWidth() / 2f) {
                        menuManager.navigateBack();
                    }
                }
            }
            case INSTRUCTIONS, CAMERA_CONFIG, SOUND_SETTINGS, PROFILE_SCREEN, RANK_INFO ->
                handleOverlayInput(inputProcessor);
            case PAUSED ->
                handlePauseInput(inputProcessor);
            default ->
                handleGameplayInput(ball, terrain, cam, inputProcessor, currentLevelData, currentClub);
        }
    }

    private void handleGameplayInput(Ball ball, Terrain terrain, CameraController cam,
                                     GameInputProcessor inputProcessor, LevelData currentLevelData, Club currentClub) {
        if (isVictory) {
            handleVictoryInput(inputProcessor);
            return;
        }

        // Shot replay: waiting for launch trigger before normal gameplay begins
        if (levelLifecycle.getGameplayState() == GameState.SHOT_REPLAY
                && levelLifecycle.isShotReplayReady()
                && levelLifecycle.getPendingShotReplay() != null) {
            boolean fire = inputProcessor.isActionJustPressed(GameInputProcessor.Action.CHARGE_SHOT)
                    || (Platform.isAndroid() && Gdx.input.justTouched());
            if (fire && ball != null) {
                com.gearygolf.golf.shot.ShotExportPacket.ShotReplayData replay = levelLifecycle.getPendingShotReplay();
                ball.launchReplay(replay.vx, replay.vy, replay.vz, replay.wx, replay.wy, replay.wz);
                // Note: hazardManager.setBallHit and sound are handled in updateShotLogic in GolfGame
                levelLifecycle.setShotReplayReady(false);
                if (soundManager != null) {
                    // currentClub is available as a param here — same sound logic as before
                    String cat = currentClub == Club.DRIVER ? "driver"
                            : currentClub == Club.PUTTER ? "putter"
                            : currentClub.name().contains("WEDGE") ? "wedge" : "iron";
                    soundManager.playBallStrike(cat, 1.0f);
                    soundManager.startFlightSound(com.gearygolf.golf.ball.MinigameResult.Rating.GREAT);
                }
            }
            if (inputProcessor.isActionJustPressed(GameInputProcessor.Action.PAUSE)) changeState(GameState.PAUSED);
            return;
        }

        if (tutorialBridge.isActive()) {
            tutorialBridge.handleInput(cam, inputProcessor, shotController, currentClub, currentLevelData);
            // No early return — club/normal input continue.
        }

        if (inputProcessor.isActionJustPressed(GameInputProcessor.Action.PAUSE)) {
            changeState(GameState.PAUSED);
            return;
        }

        if (!shotController.isCharging()
                && !inputProcessor.isActionPressed(GameInputProcessor.Action.SECONDARY_ACTION)) {
            // Club scroll — returned via currentClub param; NOTE: caller must update currentClub
            // We signal the club index change via a callback-free approach: we can't mutate
            // GolfGame.currentClub here. Instead, return the requested index via host?
            // For now: leave club-change logic in GolfGame (it reads inputProcessor itself).
            // This is the one case that requires GolfGame to duplicate the scroll read.
            // TODO Step 5: move currentClub ownership here.
        }

        if (inputProcessor.isActionJustPressed(GameInputProcessor.Action.HELP) && config.difficulty.hasClubInfo())
            showClubInfo = !showClubInfo;
        if (inputProcessor.isActionJustPressed(GameInputProcessor.Action.RESET_BALL) && ball != null)
            levelLifecycle.resetBallToLastShot(ball);
        if (inputProcessor.isActionJustPressed(GameInputProcessor.Action.NEW_LEVEL))
            handleNewLevelInput(inputProcessor);
        if (inputProcessor.isActionJustPressed(GameInputProcessor.Action.SPEED_UP))  config.adjustGameSpeed(true);
        if (inputProcessor.isActionJustPressed(GameInputProcessor.Action.SPEED_DOWN)) config.adjustGameSpeed(false);
        if (inputProcessor.isActionJustPressed(GameInputProcessor.Action.TRAILER_MODE) && !Platform.isAndroid()) {
            config.cinematicMode = !config.cinematicMode;
            if (cam != null) cam.setDetached(config.cinematicMode);
        }
        if (inputProcessor.isActionJustPressed(GameInputProcessor.Action.REPLAY_SHOT) && config.cinematicMode) {
            if (ball != null) ball.replayShot();
        }
        if (config.cinematicMode && cam != null && cam.isDetached()) {
            float fwd   = inputProcessor.isActionPressed(GameInputProcessor.Action.CLUB_UP)          ?  1f : 0f;
            float back  = inputProcessor.isActionPressed(GameInputProcessor.Action.CLUB_DOWN)         ?  1f : 0f;
            float right = inputProcessor.isActionPressed(GameInputProcessor.Action.TRAILER_PAN_RIGHT) ?  1f : 0f;
            float left  = inputProcessor.isActionPressed(GameInputProcessor.Action.TRAILER_PAN_LEFT)  ?  1f : 0f;
            float fwdInput   = fwd - back;
            float rightInput = right - left;
            if (fwdInput != 0 || rightInput != 0)
                cam.panFocalPoint(fwdInput, rightInput, Gdx.graphics.getDeltaTime());
        }
    }

    private void handlePauseInput(GameInputProcessor inputProcessor) {
        if (inputProcessor.isActionJustPressed(GameInputProcessor.Action.MAIN_MENU)) {
            exitToMainMenu();
        } else if (inputProcessor.isActionJustPressed(GameInputProcessor.Action.PAUSE)) {
            changeState(levelLifecycle.getGameplayState());
        } else if (inputProcessor.isActionJustPressed(GameInputProcessor.Action.OPEN_SOUND_SETTINGS)) {
            enterSoundSettings();
        } else if (inputProcessor.isActionJustPressed(GameInputProcessor.Action.HELP)) {
            enterInstructions();
        } else if (inputProcessor.isActionJustPressed(GameInputProcessor.Action.CAM_CONFIG)) {
            enterCameraConfig();
        }
    }

    private void handleOverlayInput(GameInputProcessor inputProcessor) {
        if (inputProcessor.isActionJustPressed(GameInputProcessor.Action.CANCEL_MENU)) {
            if (currentState == GameState.PROFILE_SCREEN && hud.handleProfileBack()) return;
            changeState(previousState);
        }

        if (Gdx.input.justTouched()) {
            tempV3.set(Gdx.input.getX(), Gdx.input.getY(), 0);
            hud.getStage().getViewport().unproject(tempV3);
            if (currentState == GameState.PROFILE_SCREEN) {
                if (!hud.handleProfileClick(tempV3.x, tempV3.y)) changeState(previousState);
            } else if (currentState == GameState.RANK_INFO) {
                if (!hud.isTouchInsideRankInfo(tempV3.x, tempV3.y)) changeState(previousState);
            } else if (Platform.isAndroid()) {
                if ((currentState == GameState.INSTRUCTIONS && !hud.isTouchInsideInstructions(tempV3.x, tempV3.y)) ||
                        (currentState == GameState.CAMERA_CONFIG  && !hud.isTouchInsideCameraConfig(tempV3.x, tempV3.y)) ||
                        (currentState == GameState.SOUND_SETTINGS && !hud.isTouchInsideSoundSettings(tempV3.x, tempV3.y))) {
                    changeState(previousState);
                }
            }
        }
    }

    private void handleNewLevelInput(GameInputProcessor inputProcessor) {
        if (isOverlayState(currentState) || currentState == GameState.LOGIN
                || currentState == GameState.START || currentState == GameState.PAUSED) return;

        if (levelLifecycle.getGameplayState() == GameState.COMPETITIVE) {
            GameSession active = sessionManager.getActive();
            if (isVictory && active != null && !active.isFinished()) {
                sessionManager.saveActive();
                levelLifecycle.startLoadingLevel(GameState.COMPETITIVE, -1);
            }
        } else {
            levelLifecycle.startLoadingLevel(levelLifecycle.getGameplayState(), -1);
        }
    }

    private void handleVictoryInput(GameInputProcessor inputProcessor) {
        if (mpCoordinator.isActive() && mpCoordinator.isScoreboardVisible()) return;
        if (tutorialBridge.handleVictoryInput(inputProcessor)) return;
        if (isVictoryCourseComplete()) {
            if (sessionManager.isDailyActive()
                    && inputProcessor.isActionJustPressed(GameInputProcessor.Action.SUBMIT_SCORE)) {
                processScoreSubmission();
            } else if (!standard18UploadDone && !standard18UploadInProgress
                    && inputProcessor.isActionJustPressed(GameInputProcessor.Action.UPLOAD_SCORE)) {
                processStandard18Upload();
            } else if (inputProcessor.isActionJustPressed(GameInputProcessor.Action.MAIN_MENU)) {
                exitToMainMenu();
            }
        } else if (inputProcessor.isActionJustPressed(GameInputProcessor.Action.NEW_LEVEL)) {
            handleNewLevelInput(inputProcessor);
        }
    }

    // -------------------------------------------------------------------------
    // Enter-state helpers
    // -------------------------------------------------------------------------

    public void enterGauntletRunOver() { changeState(GameState.ROGUE_RUN_OVER); }

    public void enterInstructions() {
        hud.resetInstructionScroll();
        changeState(GameState.INSTRUCTIONS);
    }

    public void enterCameraConfig() {
        hud.resetCameraConfigScroll();
        changeState(GameState.CAMERA_CONFIG);
    }

    public void enterSoundSettings() {
        changeState(GameState.SOUND_SETTINGS);
    }

    public void enterProfileScreen() {
        hud.resetProfileScreen();
        if (authService != null && userSession.isIdTokenExpired()) {
            authService.refreshToken(userSession.getRefreshToken(), new AuthService.AuthCallback() {
                @Override public void onSuccess(AuthService.AuthResult r) {
                    userSession.updateIdToken(r.idToken, r.refreshToken);
                    changeState(GameState.PROFILE_SCREEN);
                }
                @Override public void onFailure(String msg) {
                    Gdx.app.log("GameFlowController", "Token refresh failed before profile open: " + msg);
                    changeState(GameState.PROFILE_SCREEN);
                }
            });
        } else {
            changeState(GameState.PROFILE_SCREEN);
        }
    }

    // -------------------------------------------------------------------------
    // Exit to menu / logout
    // -------------------------------------------------------------------------

    public void exitToMainMenu() {
        shotController.reset();
        hud.resetShots();
        isVictory              = false;
        standard18UploadDone   = false;
        standard18UploadInProgress = false;
        mpCoordinator.clearForMenu();
        sessionManager.clearActive();
        menuManager.setMenuState(com.gearygolf.golf.hud.renderer.MainMenuRenderer.MenuState.MAIN);
        menuManager.setMenuSelection(0);
        host.onCameraSetNull();
        if (tutorialBridge.hasSession()) {
            tutorialBridge.resetForMenuExit(config);
            levelLifecycle.setSelectedArchetype(null);
        }
        changeState(GameState.START);
    }

    // -------------------------------------------------------------------------
    // Score submission
    // -------------------------------------------------------------------------

    private void processScoreSubmission() {
        Gdx.app.log("GameFlowController", "Starting Score Submission Process");
        submissionCoordinator.submitEndOfRound(sessionManager.getActive());
        host.onSetupInputProcessor();
    }

    private void processStandard18Upload() {
        GameSession active = sessionManager.getActive();
        if (active == null || active.getMode() != GameSession.GameMode.STANDARD_18) return;
        standard18UploadInProgress = true;
        submissionCoordinator.saveStandard18Round(active, new RoundHistoryService.SaveCallback() {
            @Override public void onSuccess() {
                standard18UploadDone       = true;
                standard18UploadInProgress = false;
                Gdx.app.log("GameFlowController", "Standard 18 round uploaded to history");
            }
            @Override public void onFailure(String reason) {
                standard18UploadInProgress = false;
                Gdx.app.error("GameFlowController", "Standard 18 upload failed: " + reason);
            }
        });
    }

    public void uploadPendingStandard18IfPresent() {
        GameSession pending = sessionManager.drainPendingStandard18Upload();
        if (pending == null) return;
        Gdx.app.log("GameFlowController", "Uploading abandoned Standard 18 round from previous session");
        submissionCoordinator.saveStandard18Round(pending, new RoundHistoryService.SaveCallback() {
            @Override public void onSuccess() {
                Gdx.app.log("GameFlowController", "Abandoned Standard 18 round uploaded OK");
            }
            @Override public void onFailure(String reason) {
                Gdx.app.error("GameFlowController", "Abandoned Standard 18 upload failed: " + reason);
            }
        });
    }

    public void tryAutoRetryPending() {
        submissionCoordinator.tryAutoRetryAll();
    }

    // -------------------------------------------------------------------------
    // Misc helpers
    // -------------------------------------------------------------------------

    public void refreshSkillRatingDisplay() {
        hud.setSkillRating(SkillRatingStore.load(userSession.getUid()));
    }

    /** Resets victory and upload flags when a new level is loaded. */
    public void resetForNewLevel() {
        isVictory = false;
        standard18UploadDone = false;
        standard18UploadInProgress = false;
    }

    public void setShowClubInfo(boolean v) { showClubInfo = v; }

    private boolean isVictoryCourseComplete() {
        GameSession active = sessionManager.getActive();
        return isVictory && levelLifecycle.getGameplayState() == GameState.COMPETITIVE
                && active != null && active.isFinished();
    }

    public static boolean isGameplayState(GameState state) {
        return state == GameState.PLAYING      || state == GameState.COMPETITIVE
            || state == GameState.PRACTICE_RANGE || state == GameState.PUTTING_GREEN
            || state == GameState.DETERM_TEST  || state == GameState.SHOT_REPLAY
            || state == GameState.ROGUE_GAUNTLET;
    }

    public static boolean isOverlayState(GameState state) {
        return state == GameState.INSTRUCTIONS || state == GameState.CAMERA_CONFIG
            || state == GameState.SOUND_SETTINGS || state == GameState.PROFILE_SCREEN
            || state == GameState.RANK_INFO;
    }
}
