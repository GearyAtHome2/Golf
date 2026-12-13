package com.gearygolf.golf.flow;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.PerspectiveCamera;
import com.badlogic.gdx.math.Vector3;
import com.gearygolf.golf.Club;
import com.gearygolf.golf.GameConfig;
import com.gearygolf.golf.ball.Ball;
import com.gearygolf.golf.camera.CameraController;
import com.gearygolf.golf.gameManagers.GhostManager;
import com.gearygolf.golf.gameManagers.HazardManager;
import com.gearygolf.golf.gameManagers.LevelManager;
import com.gearygolf.golf.glamour.ParticleManager;
import com.gearygolf.golf.glamour.SoundManager;
import com.gearygolf.golf.hud.HUD;
import com.gearygolf.golf.input.GameInputProcessor;
import com.gearygolf.golf.multiplayer.MultiplayerCoordinator;
import com.gearygolf.golf.session.GameSession;
import com.gearygolf.golf.session.SessionManager;
import com.gearygolf.golf.shot.ShotExportPacket;
import com.gearygolf.golf.terrain.ITerrainGenerator;
import com.gearygolf.golf.terrain.TerrainGenVersion;
import com.gearygolf.golf.terrain.level.LevelData;
import com.gearygolf.golf.terrain.level.LevelDataGenerator;
import com.gearygolf.golf.terrain.level.LevelFactory;
import com.gearygolf.golf.tutorial.TutorialBridge;

/**
 * Owns the level-loading lifecycle: startLoadingLevel → initLevel → setupSpawnAndPins,
 * plus supporting operations (resetBallToLastShot, captureLastShot, shot import/export).
 * Also holds gameplayState (the "which play mode are we in" sub-state) so that all code
 * reading it can be co-located here.
 */
public class LevelLifecycleManager {

    // -------------------------------------------------------------------------
    // Listener — callbacks into GolfGame for state that remains there for now
    // -------------------------------------------------------------------------

    public interface Listener {
        /** Invoked before postRunnable: call changeState(LOADING) in GolfGame. */
        void onStartLoading(GameState targetState);
        /** Dispose and null GolfGame.ball before building the new level (on GL thread). */
        void onClearBall();
        /**
         * Invoked (on GL thread, inside postRunnable) when the new ball and camera are ready.
         * GolfGame must update its ball/cameraController fields and reset prevBallState fields.
         */
        void onBallReady(Ball ball, CameraController cam, Ball.State toastState);
        /**
         * Invoked (on GL thread, inside postRunnable) after ball+cam are set.
         * GolfGame must set currentLevelData/currentClub, reset upload flags, then changeState(targetState).
         */
        void onLevelReady(GameState targetState, LevelData levelData, Club defaultClub);
        /** Ball was reset to last shot: GolfGame should clear isVictory and update camera. */
        void onBallReset(Ball ball);
    }

    // -------------------------------------------------------------------------
    // Constructor deps
    // -------------------------------------------------------------------------

    private final LevelManager levelManager;
    private final LevelFactory levelFactory;
    private final ParticleManager particleManager;
    private final SessionManager sessionManager;
    private final HazardManager hazardManager;
    private final GhostManager ghostManager;
    private final com.gearygolf.golf.ball.ShotController shotController;
    private final HUD hud;
    private final TutorialBridge tutorialBridge;
    private final MultiplayerCoordinator mpCoordinator;
    private final GameConfig config;
    private final PerspectiveCamera camera;
    private final SoundManager soundManager;
    private final GameInputProcessor inputProcessor;
    private final Listener listener;

    // -------------------------------------------------------------------------
    // Owned fields (moved from GolfGame)
    // -------------------------------------------------------------------------

    private GameState gameplayState          = GameState.PLAYING;
    private LevelData.Archetype selectedArchetype = null;
    private int nextForcedPar                = 0;
    private ShotExportPacket.ShotReplayData pendingShotReplay = null;
    private boolean shotReplayReady          = false;
    private boolean showImportRetryPrompt    = false;
    private String  lastShotExport           = null;

    // -------------------------------------------------------------------------
    // Construction
    // -------------------------------------------------------------------------

    public LevelLifecycleManager(
            LevelManager levelManager,
            LevelFactory levelFactory,
            ParticleManager particleManager,
            SessionManager sessionManager,
            HazardManager hazards,
            GhostManager ghosts,
            com.gearygolf.golf.ball.ShotController shotController,
            HUD hud,
            TutorialBridge tutorialBridge,
            MultiplayerCoordinator mpCoordinator,
            GameConfig config,
            PerspectiveCamera camera,
            SoundManager soundManager,
            GameInputProcessor inputProcessor,
            Listener listener) {
        this.levelManager    = levelManager;
        this.levelFactory    = levelFactory;
        this.particleManager = particleManager;
        this.sessionManager  = sessionManager;
        this.hazardManager   = hazards;
        this.ghostManager    = ghosts;
        this.shotController  = shotController;
        this.hud             = hud;
        this.tutorialBridge  = tutorialBridge;
        this.mpCoordinator   = mpCoordinator;
        this.config          = config;
        this.camera          = camera;
        this.soundManager    = soundManager;
        this.inputProcessor  = inputProcessor;
        this.listener        = listener;
    }

    // -------------------------------------------------------------------------
    // gameplayState accessors
    // -------------------------------------------------------------------------

    public GameState getGameplayState() { return gameplayState; }

    /** Called by GolfGame.changeState() when the new state is a gameplay state. */
    public void setGameplayState(GameState state) { this.gameplayState = state; }

    // -------------------------------------------------------------------------
    // Field accessors (for GolfGame reads in methods that stay there)
    // -------------------------------------------------------------------------

    public boolean isShowImportRetryPrompt()               { return showImportRetryPrompt; }
    public String  getLastShotExport()                     { return lastShotExport; }
    public boolean isShotReplayReady()                     { return shotReplayReady; }
    public ShotExportPacket.ShotReplayData getPendingShotReplay() { return pendingShotReplay; }
    public void    setShotReplayReady(boolean v)           { shotReplayReady = v; }
    public void    setSelectedArchetype(LevelData.Archetype a) { selectedArchetype = a; }
    /** Forces a specific par on the next variable-par archetype load. Resets to 0 after one use. */
    public void    setNextForcedPar(int par)                   { nextForcedPar = par; }

    // -------------------------------------------------------------------------
    // Level loading entry points
    // -------------------------------------------------------------------------

    /**
     * Begins loading a level asynchronously. Calls listener.onStartLoading() on the current
     * thread (to trigger changeState(LOADING)), then posts the actual init work to the GL thread.
     */
    public void startLoadingLevel(GameState targetState, long seed) {
        if (isGameplayState(targetState)) gameplayState = targetState;
        listener.onStartLoading(targetState);
        final long s = seed;
        final GameState ts = targetState;
        Gdx.app.postRunnable(() -> {
            initLevel(s, ts);
        });
    }

    // -------------------------------------------------------------------------
    // Level init — runs inside postRunnable on GL thread
    // -------------------------------------------------------------------------

    private void initLevel(long manualSeed, GameState targetState) {
        clearCurrentLevelState();
        LevelFactory.LevelCreationResult result = generateLevelResult(manualSeed);

        long levelSeed = result.data != null ? result.data.getSeed() : 0L;
        mpCoordinator.setLevelSeed(levelSeed);

        int rawWidth = result.data != null ? result.data.getMapWidth() : 0;
        // -1 means "match the hole distance"; 0 means unset — fall back to 160.
        int mapWidth = rawWidth == -1 ? result.distance : (rawWidth > 0 ? rawWidth : 160);
        levelManager.buildLevel(result.generator, result.waterLevel, result.distance, mapWidth);
        setupSpawnAndPins(result, targetState);

        hazardManager.resetTimer();
        particleManager.clear();

        // Tell GolfGame the level data is ready (triggers changeState → setupInputProcessor).
        listener.onLevelReady(targetState, result.data, result.defaultClub);
    }

    private void clearCurrentLevelState() {
        listener.onClearBall(); // GolfGame disposes and nulls its ball field
        ghostManager.clear();
        shotController.reset();
        hud.reset();
        mpCoordinator.resetForNewHole();
    }

    private LevelFactory.LevelCreationResult generateLevelResult(long manualSeed) {
        LevelFactory.LevelCreationResult tutorialResult = tutorialBridge.consumePendingLevelRequest();
        if (tutorialResult != null) return tutorialResult;

        if (gameplayState == GameState.SHOT_REPLAY && pendingShotReplay != null) {
            LevelData data = LevelDataGenerator.createFixedLevelData(pendingShotReplay.holeSeed, pendingShotReplay.archetype);
            ITerrainGenerator generator = LevelFactory.createGeneratorForData(data);
            hud.resetShots();
            return new LevelFactory.LevelCreationResult(generator, data, Club.DRIVER, data.getWaterLevel(), data.getDistance());
        }

        LevelFactory.GameMode mode = switch (gameplayState) {
            case START          -> LevelFactory.GameMode.START;
            case PRACTICE_RANGE -> LevelFactory.GameMode.PRACTICE_RANGE;
            case PUTTING_GREEN  -> LevelFactory.GameMode.PUTTING_GREEN;
            default             -> LevelFactory.GameMode.PLAYING;
        };

        GameSession active = sessionManager.getActive();
        if (gameplayState == GameState.COMPETITIVE && active != null) {
            hud.setActiveSession(active);
            LevelData data = active.getCourseLayout().get(active.getCurrentHoleIndex());
            ITerrainGenerator generator = LevelFactory.createGeneratorForData(data);
            return new LevelFactory.LevelCreationResult(generator, data, Club.DRIVER, data.getWaterLevel(), data.getDistance());
        } else if (mode == LevelFactory.GameMode.PLAYING && selectedArchetype != null) {
            long seed = (manualSeed == -1) ? System.nanoTime() : manualSeed;
            int forcedPar = nextForcedPar;
            nextForcedPar = 0;
            LevelData data = LevelDataGenerator.createFixedLevelData(seed, selectedArchetype, forcedPar);
            ITerrainGenerator generator = LevelFactory.createGeneratorForData(data);
            hud.resetShots();
            return new LevelFactory.LevelCreationResult(generator, data, Club.DRIVER, data.getWaterLevel(), data.getDistance());
        } else {
            LevelFactory.LevelCreationResult res = levelFactory.createLevel(mode, manualSeed);
            hud.resetShots();
            return res;
        }
    }

    private void setupSpawnAndPins(LevelFactory.LevelCreationResult result, GameState targetState) {
        com.gearygolf.golf.terrain.Terrain terrain = levelManager.getTerrain();
        Vector3 tee  = terrain.getTeePosition();
        Vector3 hole = terrain.getHolePosition();
        if (soundManager != null) soundManager.setWindGroundLevel((tee.y + hole.y) * 0.5f);

        Ball ball;
        boolean isTeeShot = false;
        if (gameplayState == GameState.SHOT_REPLAY && pendingShotReplay != null) {
            ball = new Ball(new Vector3(pendingShotReplay.sx, pendingShotReplay.sy, pendingShotReplay.sz),
                    particleManager, config, pendingShotReplay.holeSeed);
        } else if (gameplayState == GameState.PUTTING_GREEN) {
            terrain.setTeePosition(new Vector3(tee.x, terrain.getHeightAt(tee.x, tee.z), tee.z));
            terrain.setHolePosition(new Vector3(hole.x, terrain.getHeightAt(hole.x, hole.z), hole.z));
            ball = new Ball(new Vector3(tee.x, tee.y + 0.5f, tee.z), particleManager, config, 100L);
            ball.setState(Ball.State.AIR);
            isTeeShot = true;
        } else {
            long seed = result.data != null ? result.data.getSeed() : 100L;
            Vector3 spawnPos = new Vector3(tee.x, tee.y + 0.17f, tee.z);
            boolean spawnedAtTee = true;
            if (gameplayState == GameState.COMPETITIVE) {
                GameSession active = sessionManager.getActive();
                if (active != null) {
                    float[] rest = active.getBallRestPosition();
                    if (rest != null) {
                        spawnPos.set(rest[0], rest[1], rest[2]);
                        spawnedAtTee = false;
                    }
                }
            }
            ball = new Ball(spawnPos, particleManager, config, seed);
            isTeeShot = spawnedAtTee;
        }
        ball.setSpinLogging(gameplayState == GameState.PRACTICE_RANGE);

        // toastState: STATIONARY in replay (no tee toast); AIR in all other modes (shows tee toast)
        Ball.State toastState = (gameplayState == GameState.SHOT_REPLAY)
                ? Ball.State.STATIONARY : Ball.State.AIR;

        hazardManager.setBallHit(false);

        CameraController cam = new CameraController(camera, 12f, ball.getPosition(), config.cameraSettings);
        if (isTeeShot) {
            cam.setOrientationPlusZ();
        } else {
            cam.setOrientation(hole);
        }
        cam.update(ball.getPosition(), inputProcessor);

        // Give GolfGame the new ball + camera so its render/update paths work correctly.
        listener.onBallReady(ball, cam, toastState);
    }

    // -------------------------------------------------------------------------
    // Ball reset
    // -------------------------------------------------------------------------

    /**
     * Resets the ball to its last saved position. GolfGame must hold the ball reference;
     * the Listener.onBallReset() callback signals when the reset is complete.
     */
    public void resetBallToLastShot(Ball ball) {
        if (ball != null) {
            ball.resetToLastPosition();
            ball.setState(Ball.State.STATIONARY);
            shotController.reset();
            hud.cancelMinigame();
            hazardManager.setBallHit(false);
            hazardManager.resetTimer();
            listener.onBallReset(ball);
        }
    }

    // -------------------------------------------------------------------------
    // Shot capture / import
    // -------------------------------------------------------------------------

    /**
     * Encodes the current ball + level into a shareable shot-replay string.
     * Call from updateShotLogic() when the ball is hit.
     */
    public void captureLastShot(Ball ball, LevelData levelData) {
        if (ball == null || levelData == null) return;
        LevelData.Archetype archetype = levelData.getArchetype();
        GameSession active = sessionManager.getActive();
        int holeIndex = (active != null) ? active.getCurrentHoleIndex() : 0;
        lastShotExport = ShotExportPacket.encode(
            TerrainGenVersion.CURRENT, archetype,
            levelData.getSeed(), holeIndex,
            ball.getPosition().x, ball.getPosition().y, ball.getPosition().z,
            ball.getVelocity().x, ball.getVelocity().y, ball.getVelocity().z,
            ball.getSpin().x, ball.getSpin().y, ball.getSpin().z
        );
    }

    /**
     * Reads the clipboard, decodes a shot-replay string, and starts loading the replay level.
     * If the clipboard contents are invalid the retry overlay is shown instead.
     *
     * @param retryCallback  Runnable to call when the user taps "try again" in the overlay —
     *                       should point back to GolfGame.onImportShot().
     * @param cancelCallback Runnable to call when the user dismisses the overlay.
     */
    public void handleImportShot(Runnable retryCallback, Runnable cancelCallback) {
        String clip = Gdx.app.getClipboard().getContents();
        ShotExportPacket.ShotReplayData data = ShotExportPacket.decode(clip != null ? clip.trim() : null);
        if (data == null) {
            showImportRetryPrompt = true;
            hud.showImportRetryOverlay(retryCallback, cancelCallback);
            return;
        }
        dismissImportOverlay();
        pendingShotReplay = data;
        shotReplayReady   = true;
        startLoadingLevel(GameState.SHOT_REPLAY, -1);
    }

    /** Hides the import retry overlay and clears the flag. */
    public void dismissImportOverlay() {
        showImportRetryPrompt = false;
        hud.hideImportRetryOverlay();
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static boolean isGameplayState(GameState state) {
        return state == GameState.PLAYING      || state == GameState.COMPETITIVE
            || state == GameState.PRACTICE_RANGE || state == GameState.PUTTING_GREEN
            || state == GameState.DETERM_TEST  || state == GameState.SHOT_REPLAY
            || state == GameState.ROGUE_GAUNTLET;
    }
}
