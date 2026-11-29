package com.gearygolf.golf.multiplayer;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Camera;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.VertexAttributes;
import com.badlogic.gdx.graphics.g3d.Environment;
import com.badlogic.gdx.graphics.g3d.Material;
import com.badlogic.gdx.graphics.g3d.Model;
import com.badlogic.gdx.graphics.g3d.ModelBatch;
import com.badlogic.gdx.graphics.g3d.ModelInstance;
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute;
import com.badlogic.gdx.graphics.g3d.utils.ModelBuilder;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector3;
import com.badlogic.gdx.scenes.scene2d.Stage;
import com.gearygolf.golf.GameConfig;
import com.gearygolf.golf.auth.UserSession;
import com.gearygolf.golf.ball.Ball;
import com.gearygolf.golf.glamour.ParticleManager;
import com.gearygolf.golf.glamour.SoundManager;
import com.gearygolf.golf.hud.HUD;
import com.gearygolf.golf.session.GameSession;
import com.gearygolf.golf.session.SessionManager;
import com.gearygolf.golf.terrain.Terrain;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Owns all multiplayer state and network logic: remote ball management, shot
 * broadcast/poll, rest-position sync, scoreboard, and hole progression.
 *
 * GolfGame creates one instance and delegates every multiplayer concern here.
 */
public class MultiplayerCoordinator {

    // -------------------------------------------------------------------------
    // Host interface — callbacks into GolfGame for actions that need game-level
    // state (level loading, input processor rebuild, menu exit).
    // -------------------------------------------------------------------------

    public interface Host {
        /** The local (or remote) player has advanced to the next hole; load the next level. */
        void onStartLoadingNextHole();
        /** Scoreboard visibility has changed; rebuild the input multiplexer. */
        void onScoreboardStateChanged();
        /** The "Exit" button was pressed on the final scoreboard. */
        void onExitToMainMenu();
    }

    // -------------------------------------------------------------------------
    // Fields
    // -------------------------------------------------------------------------

    private final RoomService    roomService;
    private final UserSession    userSession;
    private final SessionManager sessionManager;
    private final HUD            hud;
    private final ParticleManager particleManager;
    private final Camera          camera;
    private final SoundManager    soundManager;
    private final Host            host;

    private boolean              active = false;
    private RoomService.RoomState room   = null;

    private int                              localStrokeNum       = 0;
    private final Map<String, Integer>       consumedStrokes      = new LinkedHashMap<>();
    private final Map<String, RemoteBall>    remoteBalls          = new LinkedHashMap<>();
    private final Map<String, Ball.State>    remoteBallLastStates = new HashMap<>();
    private float                            shotPollTimer        = 0f;
    private static final float               SHOT_POLL_INTERVAL   = 0.5f;

    private Model remoteBallModel = null;
    private final Map<String, List<ModelInstance>> remoteBallInstances = new LinkedHashMap<>();

    private boolean scoreboardVisible      = false;
    private boolean allPlayersFinishedHole = false;
    private boolean finalScoreboard        = false;
    private float   scoreboardPollTimer    = 0f;
    private final Map<String, int[]>  holeScores         = new LinkedHashMap<>();
    private final Map<String, String> playerDifficulties = new LinkedHashMap<>();

    private final MultiplayerScoreboardOverlay scoreboardOverlay;

    // Pending upload retry queues — populated on network failure, flushed each poll tick.
    // Shots and rest positions use idempotent PUTs so retrying is always safe.
    private static class PendingShot { ShotPacket packet; int holeIndex; }
    private final List<PendingShot>   pendingShotUploads  = new ArrayList<>();
    private RoomService.RestPacket    pendingBallRest     = null;
    private int                       pendingBallRestHole = -1;
    private RoomService.RestPacket    pendingHoleRest     = null;
    private int                       pendingHoleRestHole = -1;
    private int                       pendingScoreHoleIdx = -1;
    private int                       pendingScoreStrokes = -1;

    // -------------------------------------------------------------------------
    // Construction
    // -------------------------------------------------------------------------

    public MultiplayerCoordinator(RoomService roomService, UserSession userSession,
                                   SessionManager sessionManager, HUD hud,
                                   ParticleManager particleManager,
                                   Camera camera, SoundManager soundManager,
                                   Host host) {
        this.roomService    = roomService;
        this.userSession    = userSession;
        this.sessionManager = sessionManager;
        this.hud            = hud;
        this.particleManager = particleManager;
        this.camera         = camera;
        this.soundManager   = soundManager;
        this.host           = host;
        this.scoreboardOverlay = new MultiplayerScoreboardOverlay(
                hud.getSkin(), this::onMpNextHole, host::onExitToMainMenu);
    }

    /** Called from GolfGame.setupHighlight() to build the remote ball model. */
    public void initModels(ModelBuilder modelBuilder) {
        float d = Ball.BALL_RADIUS * 2f;
        remoteBallModel = modelBuilder.createSphere(d, d, d, 12, 12,
                new Material(ColorAttribute.createDiffuse(new Color(1f, 0.2f, 0.2f, 1f)),
                             new BlendingAttribute(1f)),
                VertexAttributes.Usage.Position | VertexAttributes.Usage.Normal);
    }

    // -------------------------------------------------------------------------
    // Match lifecycle
    // -------------------------------------------------------------------------

    /** Starts a multiplayer match from the lobby's onStartGame callback. */
    public void startMatch(RoomService.RoomState newRoom, GameConfig.Difficulty diff) {
        playerDifficulties.clear();
        for (Map.Entry<String, RoomService.PlayerMeta> e : newRoom.playerMeta.entrySet()) {
            if (e.getValue() != null && e.getValue().difficulty != null) {
                playerDifficulties.put(e.getKey(), e.getValue().difficulty);
            }
        }
        active           = true;
        room             = newRoom;
        holeScores.clear();
        scoreboardVisible = false;
    }

    /** Clears all multiplayer state when returning to the main menu. */
    public void clearForMenu() {
        active                 = false;
        room                   = null;
        scoreboardVisible      = false;
        allPlayersFinishedHole = false;
        finalScoreboard        = false;
        holeScores.clear();
        playerDifficulties.clear();
        pendingHoleRest     = null; pendingHoleRestHole = -1;
        pendingScoreHoleIdx = -1;  pendingScoreStrokes = -1;
        resetForNewHole();
    }

    /**
     * Resets per-hole replay state (called from GolfGame.clearCurrentLevelState()).
     * If a match is active, also pre-creates RemoteBall and ModelInstance objects for
     * each remote player ready for the new hole.
     */
    public void resetForNewHole() {
        localStrokeNum = 0;
        shotPollTimer  = 0f;
        consumedStrokes.clear();
        pendingShotUploads.clear();
        pendingBallRest = null; pendingBallRestHole = -1;
        remoteBalls.clear();
        remoteBallLastStates.clear();
        remoteBallInstances.clear();
        if (active && room != null && remoteBallModel != null) {
            String myUid = userSession.getUid();
            int instancesNeeded = 1 + RemoteBall.TRAIL_LENGTH;
            for (Map.Entry<String, String> e : room.players.entrySet()) {
                if (e.getKey().equals(myUid)) continue;
                remoteBalls.put(e.getKey(), new RemoteBall(e.getKey(), e.getValue(), particleManager));
                List<ModelInstance> instances = new ArrayList<>();
                for (int i = 0; i < instancesNeeded; i++) instances.add(new ModelInstance(remoteBallModel));
                remoteBallInstances.put(e.getKey(), instances);
            }
        }
    }

    /** Propagates the new level seed to all remote balls after a level is built. */
    public void setLevelSeed(long seed) {
        for (RemoteBall rb : remoteBalls.values()) rb.setLevelSeed(seed);
    }

    // -------------------------------------------------------------------------
    // State queries
    // -------------------------------------------------------------------------

    public boolean isActive()             { return active; }
    public boolean isScoreboardVisible()  { return scoreboardVisible; }

    /**
     * Resizes the scoreboard overlay to the current screen dimensions and returns
     * its Stage for addition to the input multiplexer. Only call when isScoreboardVisible().
     */
    public Stage resizeAndGetScoreboardStage(int width, int height) {
        scoreboardOverlay.resize(width, height);
        return scoreboardOverlay.getStage();
    }

    // -------------------------------------------------------------------------
    // Per-frame update
    // -------------------------------------------------------------------------

    /**
     * Advances remote ball physics, spatial audio, network polling, and live
     * scoreboard. Call once per frame from updateGameplaySystems() when active.
     *
     * @param wind resolved level wind (pass zeroWind if no level data)
     */
    public void update(float delta, Terrain terrain, Vector3 wind) {
        if (!active) return;

        if (!remoteBalls.isEmpty()) {
            for (RemoteBall rb : remoteBalls.values()) rb.update(delta, terrain, wind);
            updateRemoteAudio(delta, terrain);
            shotPollTimer += delta;
            if (shotPollTimer >= SHOT_POLL_INTERVAL) {
                shotPollTimer = 0f;
                pollRemoteShots();
            }
        }

        if (room != null) {
            hud.updateLiveScoreboard(buildLiveScoreEntries());
        }

        if (scoreboardVisible) {
            scoreboardPollTimer += delta;
            if (scoreboardPollTimer >= SHOT_POLL_INTERVAL) {
                scoreboardPollTimer = 0f;
                pollMultiplayerScoreboard();
            }
        }
    }

    private void updateRemoteAudio(float delta, Terrain terrain) {
        if (soundManager == null) return;
        for (Map.Entry<String, RemoteBall> entry : remoteBalls.entrySet()) {
            String uid    = entry.getKey();
            RemoteBall rb = entry.getValue();
            if (!rb.hasRestPosition() || rb.isHoledOut()) {
                soundManager.stopRemoteWhoosh(uid);
                soundManager.stopRemoteRoll(uid);
                continue;
            }
            Ball.State prev = remoteBallLastStates.getOrDefault(uid, Ball.State.STATIONARY);
            Ball.State cur  = rb.getState();
            remoteBallLastStates.put(uid, cur);

            Vector3 ballPos = rb.isInFlight() ? rb.getPosition() : rb.getLastRestPosition();
            float pan = calcRemotePan(ballPos);

            if (cur == Ball.State.AIR) {
                if (prev != Ball.State.AIR) soundManager.startRemoteWhoosh(uid);
                soundManager.updateRemoteWhoosh(uid, rb.getVelocity().len(), camera.position, ballPos, pan);
            } else if (prev == Ball.State.AIR) {
                soundManager.stopRemoteWhoosh(uid);
            }

            if (rb.consumeBounceEvent()) {
                soundManager.playRemoteBounce(camera.position, ballPos,
                        rb.getVelocity().len(), rb.getLastBounceSurface(), pan);
            }

            if (cur == Ball.State.ROLLING || cur == Ball.State.CONTACT) {
                Terrain.TerrainType surface = terrain.getTerrainTypeAt(ballPos.x, ballPos.z);
                soundManager.updateRemoteRoll(uid, delta, rb.getVelocity().len(),
                        camera.position, ballPos, pan, surface);
            } else if (prev == Ball.State.ROLLING || prev == Ball.State.CONTACT) {
                soundManager.stopRemoteRoll(uid);
            }
        }
    }

    private float calcRemotePan(Vector3 ballPos) {
        Vector3 right = camera.direction.cpy().crs(camera.up).nor();
        Vector3 diff  = ballPos.cpy().sub(camera.position);
        return MathUtils.clamp(right.dot(diff) / 20f, -1f, 1f);
    }

    // -------------------------------------------------------------------------
    // Game events
    // -------------------------------------------------------------------------

    /**
     * Broadcasts the local player's shot and triggers an immediate poll for remote shots.
     * Call from updateShotLogic() after ball.hit() succeeds.
     */
    public void onBallHit(Ball ball) {
        if (!active || room == null) return;
        broadcastShot(ball);
        pollRemoteShots();
    }

    /**
     * Broadcasts the local ball's rest position after it stops moving.
     * Call from updateGameplaySystems() on the STATIONARY transition.
     */
    public void onBallRested(Ball ball, int holeIdx) {
        if (!active || localStrokeNum <= 0 || room == null) return;
        RoomService.RestPacket rp = new RoomService.RestPacket();
        Vector3 pos = ball.getPosition();
        rp.x = pos.x; rp.y = pos.y; rp.z = pos.z;
        rp.strokeNum = localStrokeNum;
        roomService.broadcastRest(
                userSession.getIdToken(), room.roomCode, holeIdx, userSession.getUid(), rp,
                new RoomService.SimpleCallback() {
                    @Override public void onSuccess() {}
                    @Override public void onFailure(String msg) {
                        Gdx.app.error("Multiplayer", "broadcastRest failed — queuing for retry: " + msg);
                        pendingBallRest     = rp;
                        pendingBallRestHole = holeIdx;
                    }
                });
    }

    /**
     * Handles the local player holing out: submits score, broadcasts hole-out rest packet,
     * and shows the scoreboard.
     * Call from triggerVictory() in the COMPETITIVE game mode.
     */
    public void onVictory(Terrain terrain, int holeIdx, int strokes) {
        if (!active || room == null) return;

        holeScores.computeIfAbsent(userSession.getUid(), k -> new int[9])[holeIdx] = strokes;
        roomService.submitScore(
                userSession.getIdToken(), room.roomCode, userSession.getUid(), holeIdx, strokes,
                new RoomService.SimpleCallback() {
                    @Override public void onSuccess() {}
                    @Override public void onFailure(String msg) {
                        Gdx.app.error("Multiplayer", "Score submit failed — queuing for retry: " + msg);
                        pendingScoreHoleIdx = holeIdx;
                        pendingScoreStrokes = strokes;
                    }
                });

        Vector3 holePos = terrain.getHolePosition();
        RoomService.RestPacket holeRest = new RoomService.RestPacket();
        holeRest.x = holePos.x; holeRest.y = holePos.y; holeRest.z = holePos.z;
        holeRest.strokeNum = localStrokeNum;
        holeRest.holed     = true;
        roomService.broadcastRest(
                userSession.getIdToken(), room.roomCode, holeIdx, userSession.getUid(), holeRest,
                new RoomService.SimpleCallback() {
                    @Override public void onSuccess() {}
                    @Override public void onFailure(String msg) {
                        Gdx.app.error("Multiplayer", "broadcastRest (hole) failed — queuing for retry: " + msg);
                        pendingHoleRest     = holeRest;
                        pendingHoleRestHole = holeIdx;
                    }
                });

        scoreboardVisible      = true;
        allPlayersFinishedHole = false;
        finalScoreboard        = false;
        scoreboardPollTimer    = 0f;
        scoreboardOverlay.resetHidden();
        refreshMpScoreboard();
        host.onScoreboardStateChanged();
    }

    // -------------------------------------------------------------------------
    // Rendering
    // -------------------------------------------------------------------------

    /** Renders all remote balls and their trails into the model batch. */
    public void renderRemoteBalls(ModelBatch modelBatch, Environment environment) {
        for (Map.Entry<String, RemoteBall> entry : remoteBalls.entrySet()) {
            RemoteBall rb = entry.getValue();
            if (!rb.hasRestPosition() || rb.isHoledOut()) continue;
            List<ModelInstance> instances = remoteBallInstances.get(entry.getKey());
            if (instances == null || instances.isEmpty()) continue;

            // Ball body (index 0): scale up and fade alpha with distance for visibility.
            ModelInstance ballInst = instances.get(0);
            Vector3 ballPos = rb.isInFlight() ? rb.getPosition() : rb.getLastRestPosition();
            float rbDist  = camera.position.dst(ballPos);
            float rbT     = Math.max(0f, Math.min(1f, (rbDist - 10f) / 140f));
            float rbScale = 1f + rbT * 4f;
            float rbAlpha = 1f - rbT * 0.4f;
            ballInst.transform.setToTranslation(ballPos).scale(rbScale, rbScale, rbScale);
            ColorAttribute rbColor = (ColorAttribute) ballInst.materials.get(0).get(ColorAttribute.Diffuse);
            if (rbColor != null) rbColor.color.a = rbAlpha;
            modelBatch.render(ballInst, environment);

            // Trail (indices 1..trailSize): only while in flight.
            if (rb.isInFlight()) {
                int trailSize = rb.getTrailSize();
                for (int i = 0; i < trailSize && (i + 1) < instances.size(); i++) {
                    ModelInstance trailInst = instances.get(i + 1);
                    float frac  = (float)(i + 1) / trailSize;
                    float scale = 0.2f + 0.6f * frac;
                    Vector3 tp  = rb.getTrailPoint(i);
                    trailInst.transform.setToTranslation(tp).scale(scale, scale, scale);
                    modelBatch.render(trailInst, environment);
                }
            }
        }
    }

    /** Acts and draws the scoreboard overlay stage this frame. */
    public void renderScoreboardOverlay(float delta) {
        if (!scoreboardVisible) return;
        scoreboardOverlay.act(delta);
        scoreboardOverlay.draw();
    }

    /** Draws remote player name tags above their balls via the HUD. */
    public void renderNameTags(boolean isOverhead) {
        if (!active || remoteBalls.isEmpty()) return;
        hud.drawRemoteNameTags(remoteBalls.values(), camera, isOverhead);
    }

    // -------------------------------------------------------------------------
    // Scoreboard + hole progression
    // -------------------------------------------------------------------------

    private void refreshMpScoreboard() {
        GameSession active = sessionManager.getActive();
        int holeIdx = active != null ? active.getCurrentHoleIndex() : 0;
        if (active != null && !active.getCourseLayout().isEmpty()) {
            holeIdx = Math.min(holeIdx, active.getCourseLayout().size() - 1);
        }
        boolean isHost = userSession.getUid().equals(room.hostUid);
        scoreboardOverlay.update(room.players, playerDifficulties, holeScores,
                holeIdx, allPlayersFinishedHole, finalScoreboard, isHost);
    }

    private void pollMultiplayerScoreboard() {
        if (room == null) return;
        roomService.pollRoom(userSession.getIdToken(), room.roomCode,
                new RoomService.RoomCallback() {
                    @Override public void onSuccess(RoomService.RoomState newRoom) {
                        // Merge incoming scores into local cache.
                        for (Map.Entry<String, Map<Integer, Integer>> e : newRoom.scores.entrySet()) {
                            int[] arr = holeScores.computeIfAbsent(e.getKey(), k -> new int[9]);
                            for (Map.Entry<Integer, Integer> h : e.getValue().entrySet()) arr[h.getKey()] = h.getValue();
                        }
                        // Check if all players have submitted for the current hole.
                        GameSession active = sessionManager.getActive();
                        int holeIdx = active != null ? active.getCurrentHoleIndex() : 0;
                        boolean allDone = true;
                        for (String uid : room.players.keySet()) {
                            Map<Integer, Integer> s = newRoom.scores.get(uid);
                            if (s == null || !s.containsKey(holeIdx)) { allDone = false; break; }
                        }
                        allPlayersFinishedHole = allDone;

                        // Retry score submission if it failed at hole-out time.
                        if (pendingScoreHoleIdx >= 0) {
                            final int rh = pendingScoreHoleIdx, rs = pendingScoreStrokes;
                            pendingScoreHoleIdx = -1; pendingScoreStrokes = -1;
                            roomService.submitScore(userSession.getIdToken(), room.roomCode,
                                    userSession.getUid(), rh, rs,
                                    new RoomService.SimpleCallback() {
                                        @Override public void onSuccess() {}
                                        @Override public void onFailure(String msg) {
                                            Gdx.app.error("Multiplayer", "Score retry failed — re-queuing: " + msg);
                                            pendingScoreHoleIdx = rh; pendingScoreStrokes = rs;
                                        }
                                    });
                        }

                        // Retry hole-out rest broadcast.
                        if (pendingHoleRest != null && pendingHoleRestHole == holeIdx) {
                            final RoomService.RestPacket r = pendingHoleRest;
                            final int rh = pendingHoleRestHole;
                            pendingHoleRest = null; pendingHoleRestHole = -1;
                            roomService.broadcastRest(userSession.getIdToken(), room.roomCode,
                                    rh, userSession.getUid(), r,
                                    new RoomService.SimpleCallback() {
                                        @Override public void onSuccess() {}
                                        @Override public void onFailure(String msg) {
                                            Gdx.app.error("Multiplayer", "Hole rest retry failed — re-queuing: " + msg);
                                            pendingHoleRest = r; pendingHoleRestHole = rh;
                                        }
                                    });
                        }

                        boolean isHost = userSession.getUid().equals(room.hostUid);
                        if (!isHost) {
                            if ("finished".equals(newRoom.state)) {
                                finalScoreboard = true;
                            } else if (newRoom.currentHole > holeIdx) {
                                advanceMultiplayerHole();
                                return;
                            }
                        }
                        refreshMpScoreboard();
                    }
                    @Override public void onFailure(String msg) {
                        Gdx.app.error("Multiplayer", "Scoreboard poll failed: " + msg);
                    }
                });
    }

    /** Called by the host's "Next Hole" / "End Match" button on the scoreboard overlay. */
    private void onMpNextHole() {
        GameSession active = sessionManager.getActive();
        int nextHole  = (active != null ? active.getCurrentHoleIndex() : 0) + 1;
        boolean isFinalHole = (active != null && active.getMode().holeCount() == nextHole);

        scoreboardOverlay.setNextHoleInFlight(true);
        refreshMpScoreboard();

        if (isFinalHole) {
            roomService.setFinished(userSession.getIdToken(), room.roomCode,
                    new RoomService.SimpleCallback() {
                        @Override public void onSuccess() { advanceMultiplayerHole(); }
                        @Override public void onFailure(String msg) {
                            Gdx.app.error("Multiplayer", "setFinished failed: " + msg);
                            scoreboardOverlay.setNextHoleInFlight(false);
                            refreshMpScoreboard();
                        }
                    });
        } else {
            roomService.advanceHole(userSession.getIdToken(), room.roomCode, nextHole,
                    new RoomService.SimpleCallback() {
                        @Override public void onSuccess() { advanceMultiplayerHole(); }
                        @Override public void onFailure(String msg) {
                            Gdx.app.error("Multiplayer", "advanceHole failed: " + msg);
                            scoreboardOverlay.setNextHoleInFlight(false);
                            refreshMpScoreboard();
                        }
                    });
        }
    }

    /** Advances the local session to the next hole, or shows the final scoreboard. */
    private void advanceMultiplayerHole() {
        GameSession active = sessionManager.getActive();
        if (active != null) active.advanceHole();
        localStrokeNum = 0;
        consumedStrokes.clear();
        resetForNewHole();

        if (active != null && active.isFinished()) {
            scoreboardVisible      = true;
            finalScoreboard        = true;
            allPlayersFinishedHole = true;
            refreshMpScoreboard();
            host.onScoreboardStateChanged();
        } else {
            scoreboardVisible      = false;
            allPlayersFinishedHole = false;
            finalScoreboard        = false;
            host.onScoreboardStateChanged();
            host.onStartLoadingNextHole();
        }
    }

    // -------------------------------------------------------------------------
    // Shot broadcast + poll
    // -------------------------------------------------------------------------

    private void broadcastShot(Ball ball) {
        localStrokeNum++;
        ShotPacket packet = new ShotPacket();
        Vector3 pos = ball.getPosition(), vel = ball.getVelocity(), sp = ball.getSpin();
        packet.sx = pos.x; packet.sy = pos.y; packet.sz = pos.z;
        packet.vx = vel.x; packet.vy = vel.y; packet.vz = vel.z;
        packet.wx = sp.x;  packet.wy = sp.y;  packet.wz = sp.z;
        packet.strokeNum = localStrokeNum;
        int holeIndex = sessionManager.getActive() != null
                ? sessionManager.getActive().getCurrentHoleIndex() : 0;
        roomService.broadcastShot(
                userSession.getIdToken(), room.roomCode, holeIndex, userSession.getUid(), packet,
                new RoomService.SimpleCallback() {
                    @Override public void onSuccess() {}
                    @Override public void onFailure(String msg) {
                        Gdx.app.error("Multiplayer", "Shot broadcast failed — queuing for retry: " + msg);
                        PendingShot ps = new PendingShot();
                        ps.packet = packet; ps.holeIndex = holeIndex;
                        pendingShotUploads.add(ps);
                    }
                });
    }

    private void pollRemoteShots() {
        if (room == null) return;
        int holeIndex = sessionManager.getActive() != null
                ? sessionManager.getActive().getCurrentHoleIndex() : 0;
        String myUid = userSession.getUid();

        // Retry failed shot uploads (idempotent PUT, safe to resend; discard if hole advanced).
        if (!pendingShotUploads.isEmpty()) {
            List<PendingShot> toRetry = new ArrayList<>(pendingShotUploads);
            pendingShotUploads.clear();
            for (PendingShot ps : toRetry) {
                if (ps.holeIndex != holeIndex) continue;
                final PendingShot fPs = ps;
                roomService.broadcastShot(
                        userSession.getIdToken(), room.roomCode, ps.holeIndex, myUid, ps.packet,
                        new RoomService.SimpleCallback() {
                            @Override public void onSuccess() {}
                            @Override public void onFailure(String msg) {
                                Gdx.app.error("Multiplayer", "Shot retry failed — re-queuing: " + msg);
                                pendingShotUploads.add(fPs);
                            }
                        });
            }
        }

        // Retry failed ball-at-rest upload (discard if hole advanced).
        if (pendingBallRest != null) {
            if (pendingBallRestHole == holeIndex) {
                final RoomService.RestPacket r = pendingBallRest;
                final int rh = pendingBallRestHole;
                pendingBallRest = null; pendingBallRestHole = -1;
                roomService.broadcastRest(
                        userSession.getIdToken(), room.roomCode, rh, myUid, r,
                        new RoomService.SimpleCallback() {
                            @Override public void onSuccess() {}
                            @Override public void onFailure(String msg) {
                                Gdx.app.error("Multiplayer", "Ball rest retry failed — re-queuing: " + msg);
                                pendingBallRest = r; pendingBallRestHole = rh;
                            }
                        });
            } else {
                pendingBallRest = null; pendingBallRestHole = -1; // stale
            }
        }

        // Fetch shots from all remote players for this hole.
        roomService.fetchShotsForHole(
                userSession.getIdToken(), room.roomCode, holeIndex,
                new RoomService.ShotsCallback() {
                    @Override public void onSuccess(List<ShotPacket> packets) {
                        // Discard if the hole advanced while the request was in-flight.
                        GameSession g = sessionManager.getActive();
                        if (g != null && g.getCurrentHoleIndex() != holeIndex) return;
                        for (ShotPacket p : packets) {
                            if (p.uid.equals(myUid)) continue;
                            int consumed = consumedStrokes.getOrDefault(p.uid, 0);
                            if (p.strokeNum > consumed) {
                                consumedStrokes.put(p.uid, p.strokeNum);
                                RemoteBall rb = remoteBalls.get(p.uid);
                                if (rb != null) {
                                    boolean wasStationary = rb.getState() == Ball.State.STATIONARY;
                                    rb.offerPacket(p);
                                    if (wasStationary && soundManager != null) {
                                        Vector3 shotPos = new Vector3(p.sx, p.sy, p.sz);
                                        float speed = new Vector3(p.vx, p.vy, p.vz).len();
                                        float power = MathUtils.clamp(speed / 50f, 0f, 1f);
                                        soundManager.playRemoteBallStrike("iron", power,
                                                camera.position, shotPos, calcRemotePan(shotPos));
                                    }
                                }
                            }
                        }
                    }
                    @Override public void onFailure(String msg) {
                        Gdx.app.error("Multiplayer", "Shot poll failed: " + msg);
                    }
                });

        // Fetch rest positions from all remote players.
        roomService.fetchRestsForHole(
                userSession.getIdToken(), room.roomCode, holeIndex,
                new RoomService.RestCallback() {
                    @Override public void onSuccess(List<RoomService.RestPacket> packets) {
                        GameSession g = sessionManager.getActive();
                        if (g != null && g.getCurrentHoleIndex() != holeIndex) return;
                        for (RoomService.RestPacket p : packets) {
                            if (p.uid.equals(myUid)) continue;
                            RemoteBall rb = remoteBalls.get(p.uid);
                            if (rb != null) rb.offerRestPacket(p);
                        }
                    }
                    @Override public void onFailure(String msg) {
                        Gdx.app.error("Multiplayer", "Rest poll failed: " + msg);
                    }
                });
    }

    private List<LiveScoreboardActor.ScoreEntry> buildLiveScoreEntries() {
        List<LiveScoreboardActor.ScoreEntry> entries = new ArrayList<>();
        GameSession active = sessionManager.getActive();
        int holeIndex  = active != null ? active.getCurrentHoleIndex() : 0;
        String localUid = userSession.getUid();

        // Local player is always first.
        int  localHoleStrokes = active != null ? active.getCurrentHoleStrokes() : 0;
        int  localTotal       = active != null ? active.getTotalScore() : 0;
        boolean localHoledOut = scoreboardVisible;
        entries.add(new LiveScoreboardActor.ScoreEntry(
                userSession.getDisplayName(), localHoleStrokes, localTotal, localHoledOut, true));

        // Remote players in insertion order.
        for (Map.Entry<String, String> e : room.players.entrySet()) {
            String uid = e.getKey();
            if (uid.equals(localUid)) continue;
            String name       = e.getValue();
            int holeStrokes   = consumedStrokes.getOrDefault(uid, 0);
            int[] prevScores  = holeScores.get(uid);
            int prevTotal     = 0;
            if (prevScores != null) {
                for (int i = 0; i < holeIndex && i < prevScores.length; i++) prevTotal += prevScores[i];
            }
            RemoteBall rb  = remoteBalls.get(uid);
            boolean holedOut = rb != null && rb.isHoledOut();
            entries.add(new LiveScoreboardActor.ScoreEntry(name, holeStrokes, prevTotal + holeStrokes, holedOut, false));
        }
        return entries;
    }

    // -------------------------------------------------------------------------
    // Disposal
    // -------------------------------------------------------------------------

    public void dispose() {
        if (remoteBallModel != null) remoteBallModel.dispose();
        if (scoreboardOverlay != null) scoreboardOverlay.dispose();
    }
}
