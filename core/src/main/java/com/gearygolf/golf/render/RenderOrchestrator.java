package com.gearygolf.golf.render;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.PerspectiveCamera;
import com.badlogic.gdx.graphics.VertexAttributes;
import com.badlogic.gdx.graphics.g3d.Environment;
import com.badlogic.gdx.graphics.g3d.Material;
import com.badlogic.gdx.graphics.g3d.Model;
import com.badlogic.gdx.graphics.g3d.ModelBatch;
import com.badlogic.gdx.graphics.g3d.ModelInstance;
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute;
import com.badlogic.gdx.graphics.g3d.utils.ModelBuilder;
import com.badlogic.gdx.math.Vector3;
import com.badlogic.gdx.scenes.scene2d.Stage;
import com.gearygolf.golf.Club;
import com.gearygolf.golf.GameConfig;
import com.gearygolf.golf.ball.Ball;
import com.gearygolf.golf.ball.ShotController;
import com.gearygolf.golf.camera.CameraController;
import com.gearygolf.golf.flow.GameFlowController;
import com.gearygolf.golf.flow.GameState;
import com.gearygolf.golf.flow.LevelLifecycleManager;
import com.gearygolf.golf.gameManagers.GhostManager;
import com.gearygolf.golf.gameManagers.LevelManager;
import com.gearygolf.golf.glamour.ParticleManager;
import com.gearygolf.golf.glamour.SoundManager;
import com.gearygolf.golf.glamour.WindManager;
import com.gearygolf.golf.hud.HUD;
import com.gearygolf.golf.hud.SwingUIController;
import com.gearygolf.golf.input.GameInputProcessor;
import com.gearygolf.golf.multiplayer.MultiplayerCoordinator;
import com.gearygolf.golf.scoreBoard.SubmissionCoordinator;
import com.gearygolf.golf.session.GameSession;
import com.gearygolf.golf.session.SessionManager;
import com.gearygolf.golf.terrain.Terrain;
import com.gearygolf.golf.terrain.level.LevelData;
import com.gearygolf.golf.terrain.objects.Tree;
import com.gearygolf.golf.tutorial.TutorialBridge;

import java.util.List;

/**
 * Owns all rendering: 3-D scene, HUD overlays, and the ambient sound position cache
 * that feeds spatial audio each frame.  GolfGame.render() delegates to this class
 * after all game-logic updates have run.
 */
public class RenderOrchestrator {

    private final ModelBatch modelBatch;
    private final Environment environment;
    private final PerspectiveCamera camera;
    private final HUD hud;
    private final SwingUIController swingUI;
    private final LevelManager levelManager;
    private final ShotController shotController;
    private final ParticleManager particleManager;
    private final GhostManager ghostManager;
    private final WindManager windManager;
    private final SoundManager soundManager;
    private final MultiplayerCoordinator mpCoordinator;
    private final TutorialBridge tutorialBridge;
    private final SessionManager sessionManager;
    private final SubmissionCoordinator submissionCoordinator;
    private final GameFlowController gameFlow;
    private final LevelLifecycleManager levelLifecycle;
    private final GameConfig config;

    // Overhead-view highlight sphere
    private Model highlightModel;
    private ModelInstance highlightInstance;

    // Ambient sound position cache — refreshed on a timer to avoid per-frame tree traversal
    private final Vector3 cachedWaterPos   = new Vector3();
    private final Vector3 cachedFoliagePos = new Vector3();
    private boolean waterPosValid   = false;
    private boolean foliagePosValid = false;
    private float ambientPosTimer   = 0f;
    private static final float AMBIENT_POS_INTERVAL = 0.5f;
    private static final float AMBIENT_TREE_RADIUS  = 80f;
    private static final float AMBIENT_WATER_RADIUS = 80f;

    public RenderOrchestrator(
            ModelBatch modelBatch, Environment environment, PerspectiveCamera camera,
            HUD hud, SwingUIController swingUI, LevelManager levelManager,
            ShotController shotController, ParticleManager particleManager,
            GhostManager ghostManager, WindManager windManager,
            SoundManager soundManager,
            MultiplayerCoordinator mpCoordinator, TutorialBridge tutorialBridge,
            SessionManager sessionManager, SubmissionCoordinator submissionCoordinator,
            GameFlowController gameFlow, LevelLifecycleManager levelLifecycle,
            GameConfig config) {
        this.modelBatch           = modelBatch;
        this.environment          = environment;
        this.camera               = camera;
        this.hud                  = hud;
        this.swingUI              = swingUI;
        this.levelManager         = levelManager;
        this.shotController       = shotController;
        this.particleManager      = particleManager;
        this.ghostManager         = ghostManager;
        this.windManager          = windManager;
        this.soundManager         = soundManager;
        this.mpCoordinator        = mpCoordinator;
        this.tutorialBridge       = tutorialBridge;
        this.sessionManager       = sessionManager;
        this.submissionCoordinator = submissionCoordinator;
        this.gameFlow             = gameFlow;
        this.levelLifecycle       = levelLifecycle;
        this.config               = config;
    }

    /** Resets the ambient position cache timer so positions refresh on the next frame. */
    public void resetAmbientTimer() {
        ambientPosTimer = 0f;
    }

    /** Builds the overhead-view highlight sphere. Called once from GolfGame.setupHighlight(). */
    public void initHighlight(ModelBuilder mb) {
        highlightModel = mb.createSphere(8f, 8f, 8f, 24, 24,
                new Material(ColorAttribute.createDiffuse(Color.WHITE), new BlendingAttribute(0.4f)),
                VertexAttributes.Usage.Position | VertexAttributes.Usage.Normal);
        highlightInstance = new ModelInstance(highlightModel);
    }

    /**
     * Refreshes cached water and foliage world-positions on a 0.5-second timer and
     * feeds them to the spatial ambient sound system. Called every frame from
     * GolfGame.updateGameplaySystems() inside the {@code if (soundManager != null)} block.
     */
    public void updateAmbientPositions(float delta, Terrain terrain) {
        ambientPosTimer -= delta;
        if (ambientPosTimer > 0f) {
            soundManager.updateSpatialAmbient(
                    camera.position,
                    waterPosValid   ? cachedWaterPos   : null,
                    foliagePosValid ? cachedFoliagePos : null,
                    null);
            return;
        }
        ambientPosTimer = AMBIENT_POS_INTERVAL;

        float cx = camera.position.x;
        float cz = camera.position.z;

        // Water: find nearest terrain point (on an 8-unit grid) where height < waterLevel.
        // Search regardless of water level sign — archetypes use negative levels.
        // Skip the Terrain sentinel (-1f from non-ClassicGenerator maps with no water system).
        float waterLevel  = terrain.getWaterLevel();
        float bestDistSq  = Float.MAX_VALUE;
        waterPosValid     = false;
        float terrainHalfX = terrain.getMaxDistanceX();
        float terrainHalfZ = terrain.getMaxDistanceZ();
        int steps = (int) (AMBIENT_WATER_RADIUS / 8f);
        for (int dx = -steps; dx <= steps; dx++) {
            for (int dz = -steps; dz <= steps; dz++) {
                float wx = cx + dx * 8f;
                float wz = cz + dz * 8f;
                // Skip out-of-bounds — getSurfaceHeightAt clamps to edge, which can falsely
                // match water if the terrain edge happens to be low.
                if (Math.abs(wx) >= terrainHalfX || Math.abs(wz) >= terrainHalfZ) continue;
                if (terrain.getHeightAt(wx, wz) < waterLevel) {
                    float distSq = dx * dx * 64f + dz * dz * 64f;
                    if (distSq < bestDistSq) {
                        bestDistSq = distSq;
                        cachedWaterPos.set(wx, waterLevel, wz);
                        waterPosValid = true;
                    }
                }
            }
        }

        // Trees: weighted centroid of nearby trees — weight = fR / (1 + dist)
        List<Tree> allTrees = terrain.getTrees();
        float totalWeight = 0f;
        float sumX = 0f, sumY = 0f, sumZ = 0f;
        for (Tree tree : allTrees) {
            Vector3 tp   = tree.getPosition();
            float dist = (float) Math.sqrt((tp.x - cx) * (tp.x - cx) + (tp.z - cz) * (tp.z - cz));
            if (dist <= AMBIENT_TREE_RADIUS) {
                float weight = tree.fR / (1f + dist);
                totalWeight += weight;
                sumX += tp.x * weight;
                sumY += (tp.y + tree.getTrunkHeight() + tree.fR * 0.5f) * weight;
                sumZ += tp.z * weight;
            }
        }
        if (totalWeight > 0f) {
            cachedFoliagePos.set(sumX / totalWeight, sumY / totalWeight, sumZ / totalWeight);
            foliagePosValid = true;
        } else {
            foliagePosValid = false;
        }

        soundManager.updateSpatialAmbient(
                camera.position,
                waterPosValid   ? cachedWaterPos   : null,
                foliagePosValid ? cachedFoliagePos : null,
                null);
    }

    /** Renders the 3-D scene: terrain, ball, particles, remote balls, wind arrow. */
    public void renderScene(Ball ball, CameraController cameraController, LevelData currentLevelData) {
        if (levelManager.getTerrain() == null) return;
        modelBatch.begin(camera);
        levelManager.render(modelBatch, environment);
        ball.render(modelBatch, environment);
        ball.renderTrail(modelBatch, environment);
        ghostManager.render(modelBatch, environment);
        if (cameraController != null && cameraController.isOverhead()) {
            highlightInstance.transform.setToTranslation(ball.getPosition());
            modelBatch.render(highlightInstance, environment);
        }
        shotController.render(modelBatch, environment, ball.getPosition(), camera.position);
        mpCoordinator.renderRemoteBalls(modelBatch, environment);
        particleManager.render(modelBatch, environment);
        modelBatch.end();
        if (currentLevelData != null && !gameFlow.isVictory()
                && levelLifecycle.getGameplayState() != GameState.PUTTING_GREEN) {
            windManager.render(camera, currentLevelData.getWind());
        }
    }

    /** Renders all HUD overlays for gameplay states. */
    public void renderUI(Ball ball, CameraController cameraController, LevelData currentLevelData,
                         Club currentClub, GameInputProcessor inputProcessor,
                         String determResultText, int determPhase) {
        boolean isPractice = levelLifecycle.getGameplayState() == GameState.PRACTICE_RANGE
                || levelLifecycle.getGameplayState() == GameState.PUTTING_GREEN;
        GameSession active = sessionManager.getActive();
        GameState cs    = gameFlow.getCurrentState();
        boolean victory = gameFlow.isVictory();

        if (cs == GameState.DETERM_TEST) {
            hud.showDetermTestOverlay(determResultText, determPhase);
        } else if (victory && !(mpCoordinator.isActive() && mpCoordinator.isScoreboardVisible())) {
            hud.renderVictory(hud.getShotCount(), currentLevelData, active,
                    gameFlow.isStandard18UploadDone() || gameFlow.isStandard18UploadInProgress(),
                    tutorialBridge.hasSession());
        } else if (cs == GameState.PAUSED) {
            hud.renderPauseMenu(currentLevelData, inputProcessor, active,
                    submissionCoordinator.isSubmissionInProgress(), levelLifecycle.getLastShotExport());
        } else if (cs == GameState.SHOT_REPLAY && levelLifecycle.isShotReplayReady()) {
            hud.renderShotReplayReadyHUD(levelLifecycle.getPendingShotReplay());
        } else {
            if (!config.difficulty.hasClubInfo()) gameFlow.setShowClubInfo(false);
            Terrain terrain = levelManager.getTerrain();
            boolean cinematicHide = config.cinematicMode && ball != null
                    && ball.getState() != Ball.State.STATIONARY;
            if (terrain != null && !cinematicHide) {
                hud.renderPlayingHUD(currentClub, ball, isPractice, currentLevelData, camera, terrain,
                        active, inputProcessor, gameFlow.isShowClubInfo(), shotController);
            }
            swingUI.render(camera, ball.getPosition());
            if (terrain != null) {
                hud.renderNotifications();
            }
        }

        Stage uiStage = (cs == GameState.START) ? hud.getStartMenuStage() : hud.getStage();

        tutorialBridge.applyButtonBlock();

        boolean cinematicHide = config.cinematicMode && ball != null
                && ball.getState() != Ball.State.STATIONARY;
        if (uiStage != null && cs != GameState.PAUSED) {
            uiStage.act(Gdx.graphics.getDeltaTime());
            if (!cinematicHide) uiStage.draw();
        }

        mpCoordinator.renderScoreboardOverlay(Gdx.graphics.getDeltaTime());
        tutorialBridge.renderOverlay(cameraController, currentLevelData);
        mpCoordinator.renderNameTags(cameraController != null && cameraController.isOverhead());
    }

    public void dispose() {
        if (highlightModel != null) highlightModel.dispose();
    }
}
