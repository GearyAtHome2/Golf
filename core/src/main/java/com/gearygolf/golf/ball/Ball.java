package com.gearygolf.golf.ball;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g3d.Environment;
import com.badlogic.gdx.graphics.g3d.ModelBatch;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector2;
import com.badlogic.gdx.math.Vector3;
import com.gearygolf.golf.GameConfig;
import com.gearygolf.golf.glamour.ParticleManager;
import com.gearygolf.golf.performance.PhysicsProfiler;
import com.gearygolf.golf.terrain.Terrain;
import com.gearygolf.golf.terrain.objects.Monolith;
import com.gearygolf.golf.terrain.objects.Tree;

import java.util.Random;
import com.gearygolf.golf.multiplayer.DeterminismRecorder;

public class Ball {

    public enum State {AIR, CONTACT, ROLLING, STATIONARY}
    public enum Interaction {NONE, LEAVES, WATER, TERRAIN, STONE_OBJECT, WOOD_OBJECT}

    public static final float BALL_RADIUS = 0.15f;
    private static final float GRAVITY = -9.81f;
    private static final float AIR_DRAG_COEFF = 0.0042f;      // reduced from 0.0048 — base drag offset; see SPIN_DRAG_COEFF
    private static final float SPIN_DRAG_COEFF = 0.0003f;     // spin thickens the boundary layer, raising effective drag coefficient
    private static final float LIFT_COEFF = 10.0f;
    private static final float SIDE_COEFF = 5.0f;
    private static final float STOP_SPEED = 0.15f;
    private static final float MIN_BOUNCE_VY = 0.5f;
    private static final float BOUNCE_RESTITUTION = 0.35f;
    private static final float FOLIAGE_DRAG_SQU = 0.04f;
    private static final float FOLIAGE_DRAG_LIN = 0.04f;
    private static final float DEFLECTION_CHANCE_PER_METER = 0.6f;
    private static final float DEFLECTION_MAGNITUDE = 10f;
    private static final float MAX_STEP_UP = 1.0f;
    /** Fixed physics step — identical to RemoteBall.FIXED_STEP for deterministic parity. */
    private static final float FIXED_STEP = 1f / 240f;
    /** F-032: Speed-dependent spin decay multiplier. Lower = spin survives longer into flight.
     *  Revert to 0.00008f to restore original behaviour. */
    private static final float SPIN_DECAY_SPEED_SENSITIVITY = 0.000065f;
    private static final float SPIN_SELF_DECAY_COEFF = 4.6e-7f; // aerodynamic braking on spin; magnitude-CUBED term — calibrated so neutral (~219 spin) decays same as before, stingers (~438) decay ~2× faster
    private static final float SPIN_BASE_DECAY = 0.03f;
    private static final float SPIN_LOG_INTERVAL = 0.1f;

    private final Vector3 position = new Vector3();
    private final Vector3 velocity = new Vector3();
    private final Vector3 spin = new Vector3();
    private final Vector3 lastStationaryPosition = new Vector3();
    private final Vector3 lastShotPosition = new Vector3();
    private final Vector3 lastTrailPos = new Vector3();
    private final Vector3 lastFramePosition = new Vector3();

    private final BallRenderer renderer;
    private final ParticleManager particleManager;
    private final GameConfig config;
    private final long initialSeed;
    private Random random;
    /** Seeded RNG used exclusively for foliage deflection — reset per shot so RemoteBall can replicate it. */
    private Random physicsRandom;

    private DeterminismRecorder recorder = null;
    private int physicsStepCount = 0;
    private boolean detLandLogged = false;

    private float accumulator = 0f;
    private float pendingBounceImpact = 0f;     // set on bounce, consumed by GolfGame for sound
    private float pendingFoliageRustleSpeed = 0f; // max speed while in foliage this frame
    private float pendingTwigSnapSpeed = 0f;      // speed at deflection moment (0 = no snap this frame)
    private boolean isGoodShot = false;
    private State state = State.STATIONARY;

    // Trailer-mode shot replay — snapshot taken immediately after spin is applied
    private final Vector3 shotSnapPosition = new Vector3();
    private final Vector3 shotSnapVelocity = new Vector3();
    private final Vector3 shotSnapSpin     = new Vector3();
    private boolean hasShotSnapshot = false;
    private Interaction lastInteraction = Interaction.NONE;
    private float hitCooldown = 0f;
    private final Vector3 tempV1 = new Vector3();
    private final Vector3 tempV2 = new Vector3();
    private final Vector3 vNormal = new Vector3();
    private final Vector3 vTangent = new Vector3();
    private float timeElapsed = 0;
    private boolean isInitialFlight = false;
    private MinigameResult.Rating shotRating = MinigameResult.Rating.POOR;

    /** Notified once on the ball's first landing (carry = horizontal distance from launch). */
    public interface LandListener { void onFirstLand(float carryYards); }
    private LandListener landListener = null;
    public void setLandListener(LandListener l) { this.landListener = l; }

    // Spin diagnostic logging — enabled when in PRACTICE_RANGE
    private boolean spinLoggingEnabled = false;
    private int spinLogShotId = 0;
    private float spinLogElapsed = 0f;
    private float spinLogTimer = 0f;
    private float stopDiagTimer = 0f;  // throttles STOP_DIAG logs to 0.5s intervals
    private final Vector3 spinLogLaunchPos = new Vector3();

    // Micro-undulation: slowly-varying friction boost that lets the ball settle on gentle slopes.
    // Activates only after ONSET seconds of sustained slow rolling — normal roll-outs are unaffected.
    private static final float UNDULATION_ONSET_S        = 4.0f;   // seconds of rolling before boost can activate
    private static final float UNDULATION_SPEED_THRESHOLD = 0.8f;  // m/s — only applies when rolling slowly
    private static final float UNDULATION_AMPLITUDE      = 0.8f;   // peak extra rf multiplier (80% boost at max)
    private static final float UNDULATION_FREQ           = 0.6f;   // rad/s — period ≈ 10.5s (slow, terrain-like)
    private float rollingTimeSeconds = 0f;
    private float undulationPhase    = 0f;

    // ROLLOUT logging — single filterable tag for bounce/roll diagnostics
    private int rolloutBounceCount = 0;
    private final Vector3 rolloutLandPos = new Vector3();
    private static final float ROLLOUT_LOG_INTERVAL = 0.5f;
    // Normal impulse (per unit mass) from the most recent bounce, stored for the landing impulse
    // that fires on the first ROLLING frame. J_n = absVDotN × (1 + restitution). Reset at shot start.
    private float lastLandingNormalImpulse = 0f;

    // Trajectory state (launch data used for apex/land calculations)
    private float flightLaunchSpeed = 0f;
    private float flightLaunchSpinMag = 0f;
    private final Vector3 flightLaunchPos = new Vector3();
    private float flightPrevVY = 0f;
    private boolean flightApexLogged = false;
    private float flightApexHDist = 0f;
    private float flightApexHeight = 0f;
    private float flightApexSpinFrac = 0f;
    private float flightTime = 0f;

    public Ball(Vector3 startPosition, ParticleManager particleManager, GameConfig config, long seed) {
        this.renderer = new BallRenderer(BALL_RADIUS);
        this.particleManager = particleManager;
        this.config = config;
        this.position.set(startPosition);
        this.lastStationaryPosition.set(startPosition);
        this.lastShotPosition.set(startPosition);
        this.lastTrailPos.set(startPosition);
        this.lastFramePosition.set(startPosition);
        this.velocity.setZero();
        this.initialSeed = seed;
        this.random = new Random(seed);
        this.physicsRandom = new Random(seed);
        renderer.updateVisuals(position, state, new Vector3(), false);
    }

    public void update(float delta, Terrain terrain, Vector3 baseWind) {
        timeElapsed += delta;
        PhysicsProfiler.startFrame();

        PhysicsProfiler.startSection("TrailUpdate");
        float agingScale = (shotRating == MinigameResult.Rating.PERFECTION) ? 0.65f : 1.0f;
        float speedMult = (config.animSpeed == GameConfig.AnimSpeed.NONE) ? 1.0f : config.animSpeed.mult;
        renderer.updateTrail(delta * agingScale * speedMult);
        PhysicsProfiler.endSection("TrailUpdate");

        if (state == State.STATIONARY && !renderer.hasVisibleTrail()) return;
        if (hitCooldown > 0) hitCooldown -= delta;

        accumulator = Math.min(accumulator + delta, FIXED_STEP * 60);

        PhysicsProfiler.startSection("PhysicsSubstepsTotal");
        while (accumulator >= FIXED_STEP && state != State.STATIONARY) {
            processPhysicsStep(FIXED_STEP, terrain, baseWind);
            PhysicsProfiler.startSection("ParticlesFlight");
            spawnFlightParticles(FIXED_STEP);
            PhysicsProfiler.endSection("ParticlesFlight");
            accumulator -= FIXED_STEP;

            PhysicsProfiler.startSection("TrailRecording");
            float dynamicStep = MathUtils.clamp(velocity.len() * 0.06f, 0.05f, 2.0f);
            if (position.dst2(lastTrailPos) > (dynamicStep * dynamicStep)) {
                renderer.recordTrailPoint(position, 1.0f);
                lastTrailPos.set(position);
            }
            PhysicsProfiler.endSection("TrailRecording");
        }
        PhysicsProfiler.endSection("PhysicsSubstepsTotal");

        PhysicsProfiler.startSection("VisualSync");
        renderer.updateVisuals(position, state, spin, isInitialFlight);
        lastFramePosition.set(position);
        PhysicsProfiler.endSection("VisualSync");
    }

    private void spawnFlightParticles(float subDelta) {
        if (state == State.AIR && isInitialFlight && config.particlesEnabled) {
            float velMag = velocity.len();
            Color trailColor = renderer.getActiveTrailColor();
            float chanceMultiplier = subDelta / 0.0166f;

            tempV1.set(lastFramePosition).lerp(position, random.nextFloat());

            if (shotRating == MinigameResult.Rating.PERFECTION) {
                float throb = MathUtils.sin(timeElapsed * 10f);
                float force = MathUtils.clamp(velMag / 20f, 0.4f, 1.2f) * (1.0f + (throb * 0.7f));
                particleManager.spawnRatingBurst(tempV1, trailColor, (throb > 0.4f) ? 4 : (velMag > 15f ? 2 : 1), force);
            } else {
                float threshold = (shotRating == MinigameResult.Rating.SUPER) ? 0.9f : (shotRating == MinigameResult.Rating.GREAT ? 0.35f : 0f);
                if (random.nextFloat() < threshold * chanceMultiplier) {
                    particleManager.spawnRatingBurst(tempV1, trailColor, 1, shotRating == MinigameResult.Rating.SUPER ? 0.4f : 0.3f);
                }
            }
        }
    }

    private void processPhysicsStep(float delta, Terrain terrain, Vector3 baseWind) {
        float preStepY = position.y;
        handleWaterTransition(terrain);

        PhysicsProfiler.startSection("EnvForces");
        handleEnvironmentPhysics(delta, terrain, baseWind);
        PhysicsProfiler.endSection("EnvForces");

        PhysicsProfiler.startSection("TreeCollision");
        handleTreeCollisions(terrain, delta);
        PhysicsProfiler.endSection("TreeCollision");

        PhysicsProfiler.startSection("MonolithCollision");
        handleMonolithCollisions(terrain);
        PhysicsProfiler.endSection("MonolithCollision");

        PhysicsProfiler.startSection("FlagPoleCollision");
        handleFlagPoleCollision(terrain);
        PhysicsProfiler.endSection("FlagPoleCollision");

        float stepYDelta = position.y - preStepY;
        if (Math.abs(stepYDelta) > 2.0f && hitCooldown <= 0f) {
            position.y = preStepY + MathUtils.clamp(stepYDelta, -1f, 1f);
        }

        quantizeState();
    }

    // Zeroes the lowest 5 mantissa bits of a float, giving ~1.5e-5 relative precision.
    // This is ~32× coarser than ARM/ART ULP differences, so both devices always
    // produce the same quantized value regardless of FP rounding mode or JIT output.
    // Small values (decaying spin, weak Magnus) are preserved because precision is
    // relative, not absolute.
    public static float q(float v) {
        return Float.intBitsToFloat(Float.floatToRawIntBits(v) & 0xFFFFFFE0);
    }

    private void quantizeState() {
        position.set(q(position.x), q(position.y), q(position.z));
        velocity.set(q(velocity.x), q(velocity.y), q(velocity.z));
        spin.set(q(spin.x), q(spin.y), q(spin.z));
        if (recorder != null) {
            recorder.onStep(physicsStepCount,
                position.x, position.y, position.z,
                velocity.x, velocity.y, velocity.z,
                spin.x, spin.y, spin.z);
        }
        physicsStepCount++;
    }

    /** Attach a recorder to capture per-step physics state for determinism testing. */
    public void setRecorder(DeterminismRecorder recorder) {
        this.recorder = recorder;
        this.physicsStepCount = 0;
    }

    /**
     * Resets the ball's random state to the original seed.
     * Call before a replay shot so foliage/deflection RNG matches the first shot exactly.
     */
    public void resetRandom() {
        this.random = new Random(initialSeed);
        this.physicsRandom = new Random(initialSeed);
    }

    /** Detach the recorder and return the completed recording. */
    public DeterminismRecorder.Recording detachRecorder() {
        DeterminismRecorder r = this.recorder;
        this.recorder = null;
        return (r != null) ? r.finish() : new DeterminismRecorder.Recording();
    }

    private void handleWaterTransition(Terrain terrain) {
        if (BallPhysics.checkWaterTransition(position, velocity, terrain.getWaterLevel())) {
            lastInteraction = Interaction.WATER;
            renderer.getActiveTrailColor().set(Color.CYAN);
            particleManager.spawnRatingBurst(position, Color.CYAN, 5, 1.5f);
        }
    }

    private void handleEnvironmentPhysics(float delta, Terrain terrain, Vector3 baseWind) {
        if (state == State.STATIONARY) return;

        float waterLevel = terrain.getWaterLevel();
        if (position.y < waterLevel + BALL_RADIUS) {
            lastInteraction = Interaction.WATER;
            BallPhysics.applyWaterPhysics(position, velocity, spin, waterLevel, delta);
        }

        float buildingTopY = getBuildingTopY(terrain);
        if (!Float.isNaN(buildingTopY)) {
            float bTopH = buildingTopY + BALL_RADIUS;
            if ((state == State.ROLLING && position.y <= bTopH + 0.05f) || position.y < bTopH) {
                handleTerrainPhysics(delta, terrain, bTopH);
                position.add(tempV1.set(velocity).scl(delta));
                return;
            }
        }

        float terrainHeight = q(terrain.getHeightAt(position.x, position.z) + BALL_RADIUS / 3f);
        if ((state == State.ROLLING && position.y <= terrainHeight + 0.05f) || (position.y < terrainHeight)) {
            handleTerrainPhysics(delta, terrain, terrainHeight);
            position.add(tempV1.set(velocity).scl(delta));
        } else {
            state = State.AIR;
            Vector3 windAtHeight = BallPhysics.getWindAtHeight(baseWind, position.y);
            velocity.add(tempV1.setZero()
                    .add(BallPhysics.getGravityForce(GRAVITY))
                    .add(BallPhysics.getAirDrag(velocity, windAtHeight, AIR_DRAG_COEFF * (1f + SPIN_DRAG_COEFF * q(spin.len()))))
                    .add(BallPhysics.getMagnusForce(velocity, windAtHeight, spin, LIFT_COEFF, SIDE_COEFF))
                    .scl(delta));

            if (!handleAirCollisions(terrain)) applyAirMovement(delta, terrain);
            if (q(velocity.len()) > 0.1f) spin.scl(Math.max(0f, q(1.0f - ((SPIN_BASE_DECAY + (velocity.len2() * SPIN_DECAY_SPEED_SENSITIVITY) + (spin.len() * q(spin.len()) * SPIN_SELF_DECAY_COEFF)) * delta))));

            // Trajectory logging: track flight time and detect apex (vy sign change + → −)
            flightTime += delta;
            if (!flightApexLogged && flightPrevVY > 0f && velocity.y <= 0f) {
                flightApexLogged = true;
                flightApexHDist = Vector2.dst(position.x, position.z, flightLaunchPos.x, flightLaunchPos.z);
                flightApexHeight = position.y - flightLaunchPos.y;
                flightApexSpinFrac = (flightLaunchSpinMag > 0.01f) ? spin.len() / flightLaunchSpinMag : 0f;
                Gdx.app.log("TRAJ", String.format(
                        "APEX    t=%.2fs  height=+%.1f  hDist=%.1f  |spin|=%.1f (%.0f%% of launch spin)",
                        flightTime, flightApexHeight, flightApexHDist, spin.len(), flightApexSpinFrac * 100f));
            }
            flightPrevVY = velocity.y;

            if (spinLoggingEnabled) {
                spinLogElapsed += delta;
                spinLogTimer += delta;
                if (spinLogTimer >= SPIN_LOG_INTERVAL) {
                    spinLogTimer -= SPIN_LOG_INTERVAL;
                    float hDist = Vector2.dst(position.x, position.z, spinLogLaunchPos.x, spinLogLaunchPos.z);
                    Gdx.app.log("SPIN_LOG", String.format(
                            "  #%d  t=%.2fs  |spin|=%.3f  spin=(%.3f,%.3f,%.3f)  vy=%+.2f  h=%+.2f  dist=%.1f",
                            spinLogShotId, spinLogElapsed, spin.len(),
                            spin.x, spin.y, spin.z, velocity.y,
                            position.y - spinLogLaunchPos.y, hDist));
                }
            }
        }
    }

    private boolean handleAirCollisions(Terrain terrain) {
        tempV1.set(velocity).scl(FIXED_STEP);
        for (float t = 0.33f; t <= 1.0f; t += 0.33f) {
            float cx = position.x + (tempV1.x * t), cz = position.z + (tempV1.z * t), cy = position.y + (tempV1.y * t);
            float h = q(terrain.getHeightAt(cx, cz) + BALL_RADIUS / 3f);
            if (cy < h) {
                Vector3 n = terrain.getNormalAt(cx, cz);
                if (BallPhysics.isWallCollision(n, 45f) || (h - cy) > MAX_STEP_UP) {
                    if (hitCooldown <= 0f) {
                        // Bounce off the full surface normal so steep-but-not-vertical walls
                        // impart an upward impulse. Using only the horizontal component meant
                        // the ball kept falling along the cliff and re-hit every hitCooldown
                        // frame, producing a stuck ball with constant wall-bounce particles.
                        tempV2.set(q(n.x), q(n.y), q(n.z));
                        float impactDot = -velocity.dot(tempV2);
                        pendingBounceImpact = Math.max(0f, impactDot);
                        Gdx.app.log("BOUNCE", String.format(
                                "wallBounce pos=(%.2f,%.2f,%.2f) normal=(%.2f,%.2f,%.2f) impactDot=%.3f pendingBounceImpact=%.3f state=%s",
                                position.x, position.y, position.z, n.x, n.y, n.z, impactDot, pendingBounceImpact, state));
                        velocity.set(BallPhysics.calculateBounceWithSpin(velocity, tempV2, spin, BOUNCE_RESTITUTION, 0.4f, 0f, 0f, 1.0f, "WALL"));
                        // Push position horizontally to clear wall geometry
                        vNormal.set(n.x, 0, n.z).nor();
                        vNormal.set(q(vNormal.x), 0f, q(vNormal.z));
                        if (vNormal.len() > 0.05f) position.add(tempV1.set(vNormal).scl(0.15f));
                        hitCooldown = 0.05f;
                        lastInteraction = Interaction.TERRAIN;
                        if (!isGoodShot) renderer.lerpTrailColor(Color.GRAY, 0.4f);
                        particleManager.spawnRatingBurst(position, Color.LIGHT_GRAY, 3, 0.8f);
                    }
                    return true;
                }
            }
        }
        return false;
    }

    private void applyAirMovement(float delta, Terrain terrain) {
        float nextH = q(terrain.getHeightAt(position.x + velocity.x * delta, position.z + velocity.z * delta) + BALL_RADIUS / 3f);
        if (position.y + velocity.y * delta < nextH && hitCooldown <= 0f) {
            handleTerrainPhysics(delta, terrain, nextH);
            position.add(tempV1.set(velocity).scl(delta));
        } else {
            position.add(velocity.x * delta, velocity.y * delta, velocity.z * delta);
        }
    }

    private void handleTerrainPhysics(float delta, Terrain terrain, float terrainHeight) {
        Vector3 normal = terrain.getNormalAt(position.x, position.z); // already normalised and quantised
        Terrain.TerrainType type = terrain.getTerrainTypeAt(position.x, position.z);

        // Ball is inside the hole depression (outerBoundary = rimRadius * 1.2 = holeSize * 0.6).
        // Inside this zone the physics normal comes from the flat green surface, so slope forces
        // are small and GREEN friction could otherwise stop the ball short of the cup.
        // Suppress friction and the STATIONARY transition here so the ball always rolls through.
        Vector3 holePos = terrain.getHolePosition();
        float flatDistToHole = Vector2.dst(position.x, position.z, holePos.x, holePos.z);
        boolean insideHoleArea = flatDistToHole < terrain.getHoleSize() * 0.6f;

        if (terrainHeight - position.y > MAX_STEP_UP) {
            tempV1.set(normal.x, 0, normal.z).nor();
            tempV1.set(q(tempV1.x), 0f, q(tempV1.z));
            if (tempV1.len() < 0.1f) position.y = terrainHeight;
            else {
                position.add(tempV1.scl(0.4f));
                velocity.set(BallPhysics.calculateBounceWithSpin(velocity, tempV1, spin, 0.3f, type.kineticFriction, type.softness, type.rollingResistance, type.contactAbsorption, type.name() + "_CLIFF"));
                particleManager.spawnRatingBurst(position, Color.BROWN, 2, 0.5f);
            }
            return;
        }

        if (state == State.ROLLING && velocity.dot(normal) > 1.5f) {
            Gdx.app.log("PUTT", String.format("s=%d ROLLING→AIR vDotN=%.3f spd=%.3f", physicsStepCount, velocity.dot(normal), velocity.len()));
            state = State.AIR; return;
        }
        if (position.y < terrainHeight && !BallPhysics.isWallCollision(normal, 45f)) position.y = terrainHeight;

        if (state == State.AIR && velocity.dot(normal) < -MIN_BOUNCE_VY) {
            float absVDotN = -velocity.dot(normal); // capture before velocity is changed
            pendingBounceImpact = absVDotN;
            // J_n = absVDotN × (1 + restitution): the total normal impulse this bounce delivers.
            // Stored so the landing impulse on the first ROLLING frame can use the actual impact budget.
            lastLandingNormalImpulse = absVDotN * (1f + type.restitution);
            // Trajectory landing log — always active, fires once on first landing
            if (flightApexLogged) {
                float totalHDist = Vector2.dst(position.x, position.z, flightLaunchPos.x, flightLaunchPos.z);
                float apexFraction = (totalHDist > 0.5f) ? flightApexHDist / totalHDist : 0f;
                float hSpeed = (float) Math.sqrt(velocity.x * velocity.x + velocity.z * velocity.z);
                float landingAngleDeg = (float)(Math.atan2(Math.abs(velocity.y), hSpeed) * MathUtils.radiansToDegrees);
                float spinRetention = (flightLaunchSpinMag > 0.01f) ? spin.len() / flightLaunchSpinMag : 0f;
                Gdx.app.log("TRAJ", String.format(
                        "LAND    t=%.2fs  carry=%.1f  landAngle=%.1f°  apexH=+%.1f  apexAt=%.0f%%carry  |spin|=%.1f (%.0f%% retained)",
                        flightTime, totalHDist, landingAngleDeg, flightApexHeight, apexFraction * 100f,
                        spin.len(), spinRetention * 100f));
                if (isInitialFlight && landListener != null) landListener.onFirstLand(totalHDist);
            }
            if (spinLoggingEnabled) {
                float hDist = Vector2.dst(position.x, position.z, spinLogLaunchPos.x, spinLogLaunchPos.z);
                Gdx.app.log("SPIN_LOG", String.format(
                        "  #%d  LAND  t=%.2fs  |spin|=%.3f  spin=(%.3f,%.3f,%.3f)  vy=%+.2f  h=%+.2f  dist=%.1f  terrain=%s",
                        spinLogShotId, spinLogElapsed, spin.len(),
                        spin.x, spin.y, spin.z, velocity.y,
                        position.y - spinLogLaunchPos.y, hDist, type.name()));
            }
            if (!detLandLogged) {
                detLandLogged = true;
                Gdx.app.log("DET", String.format("L LAND  s=%04d %-5s p=%08x,%08x,%08x v=%08x,%08x,%08x",
                        physicsStepCount, type.name(),
                        Float.floatToRawIntBits(position.x), Float.floatToRawIntBits(position.y), Float.floatToRawIntBits(position.z),
                        Float.floatToRawIntBits(velocity.x), Float.floatToRawIntBits(velocity.y), Float.floatToRawIntBits(velocity.z)));
            }
            if (isInitialFlight) particleManager.spawnRatingBurst(position, renderer.getActiveTrailColor(), switch (shotRating) { case PERFECTION -> 8; case SUPER -> 5; case GREAT -> 3; default -> 1; }, 1.2f);
            isInitialFlight = false;
            float preBounceSpd = velocity.len();
            float preBounceSpinMag = spin.len();
            float preBounceHSpd = (float) Math.sqrt(velocity.x * velocity.x + velocity.z * velocity.z);
            float landAngleDeg = (preBounceHSpd > 0.01f)
                    ? (float)(Math.atan2(Math.abs(velocity.y), preBounceHSpd) * MathUtils.radiansToDegrees) : 90f;
            velocity.set(BallPhysics.calculateBounceWithSpin(velocity, normal, spin, type.restitution, type.kineticFriction, type.softness, type.rollingResistance, type.contactAbsorption, type.name()));
            rolloutBounceCount++;
            if (rolloutBounceCount == 1) rolloutLandPos.set(position);
            float rolloutTotalDist = Vector2.dst(position.x, position.z, flightLaunchPos.x, flightLaunchPos.z);
            Gdx.app.log("ROLLOUT", String.format("BOUNCE#%d  terrain=%-9s  angle=%4.1f°  land_spd=%5.1f→%5.1f  spin=%5.1f→%5.1f  dist=%5.1f",
                    rolloutBounceCount, type.name(), landAngleDeg,
                    preBounceSpd, velocity.len(), preBounceSpinMag, spin.len(), rolloutTotalDist));
            state = State.CONTACT;
            lastInteraction = Interaction.TERRAIN;
        } else {
            boolean wasNotRolling = (state != State.ROLLING);
            State preRollingState = state;
            state = State.ROLLING;
            if (wasNotRolling) {
                rollingTimeSeconds = 0f; undulationPhase = 0f;
                // Landing impulse: apply the spin↔velocity transfer that the large impact normal force
                // makes possible. CONTACT means we just bounced and have the stored J_n; AIR means a
                // gentle approach below MIN_BOUNCE_VY so we estimate from the current vertical speed.
                float impactNormalImpulse = (preRollingState == State.CONTACT)
                    ? lastLandingNormalImpulse
                    : Math.abs(velocity.dot(normal)) * (1f + type.restitution);
                BallPhysics.applyLandingImpulse(velocity, spin, normal, impactNormalImpulse,
                    type.kineticFriction, type.softness, type.rollingResistance, type.name());
            }
            rollingTimeSeconds += delta;
            vTangent.set(velocity).sub(tempV1.set(normal).scl(velocity.dot(normal)));
            if (wasNotRolling) {
                float hSpd = vTangent.len();
                float spinSurfaceSpd = spin.len() * BALL_RADIUS;
                // (spin × normal) gives the contact-point surface velocity direction.
                // Dot with forward direction: positive = contact moves forward = BACKSPIN (braking).
                // Negative = contact moves backward = TOPSPIN (pushing).
                tempV1.set(spin).crs(normal);
                float contactFwdDot = (hSpd > 0.01f) ? tempV1.dot(vTangent) / hSpd : 0f;
            }
            float preRollSpd = vTangent.len();
            float preRollSpin = spin.len();
            BallPhysics.resolveRollingSpin(vTangent, spin, normal, type, delta);
            float postSpinSpd = vTangent.len();
            vTangent.add(BallPhysics.getSlopeForce(BallPhysics.getGravityForce(GRAVITY), normal).scl(delta));
            if (!insideHoleArea) {
                vTangent.add(BallPhysics.getRollingFriction(vTangent, normal, type, GRAVITY).scl(delta));
                // Decay spin in sync with the rolling friction applied to velocity.
                // Without this, velocity slows but spin doesn't, creating a motor effect
                // that halves effective green friction for topspin putts.
                float rrSM = q(spin.len());
                if (rrSM > 0.0001f) {
                    float rrA = (type.kineticFriction * Math.abs(normal.y * GRAVITY)) + (type.rollingResistance * q(vTangent.len()));
                    spin.scl(Math.max(0f, rrSM - (rrA / BALL_RADIUS) * delta) / rrSM);
                }

                // Micro-undulation: after ONSET seconds of sustained slow rolling, apply a slowly
                // oscillating friction boost modelling real-world terrain micro-undulations.
                // This allows the ball to settle on gentle slopes without raising base rolling friction.
                // Excluded on GREEN (putting) and near the hole (already guarded by !insideHoleArea).
                if (type != Terrain.TerrainType.GREEN && rollingTimeSeconds > UNDULATION_ONSET_S) {
                    float undulSpeed = q(vTangent.len());
                    if (undulSpeed < UNDULATION_SPEED_THRESHOLD) {
                        undulationPhase += UNDULATION_FREQ * delta;
                        // Ramp in over 2s after onset so the boost doesn't snap on abruptly
                        float rampIn    = Math.min((rollingTimeSeconds - UNDULATION_ONSET_S) / 2.0f, 1.0f);
                        // Boost peaks at UNDULATION_AMPLITUDE, troughs at 0 (sin maps [-1,1] → [0,1])
                        float boost     = UNDULATION_AMPLITUDE * ((MathUtils.sin(undulationPhase) + 1f) / 2f) * rampIn;
                        float extraDv   = type.rollingFriction * boost * Math.abs(normal.y * GRAVITY) * delta;
                        if (extraDv >= undulSpeed) {
                            vTangent.setZero(); // friction exceeds remaining speed — full stop
                        } else if (undulSpeed > 0.001f) {
                            vTangent.mulAdd(tempV1.set(vTangent).nor().scl(-1f), extraDv);
                        }
                    }
                }
            }
            velocity.set(vTangent);
            if (wasNotRolling || physicsStepCount % 120 == 0) {
                com.badlogic.gdx.math.Vector3 spinCrossN = new com.badlogic.gdx.math.Vector3(spin).crs(normal);
                float slipSpd = new com.badlogic.gdx.math.Vector3(vTangent).sub(spinCrossN.scl(BALL_RADIUS)).len();
                float hDist = com.badlogic.gdx.math.Vector2.dst(position.x, position.z, flightLaunchPos.x, flightLaunchPos.z);
                Gdx.app.log("PUTT", String.format(
                    "s=%d %s spd=%.3f spin=%.2f slip=%.4f dist=%.1f %s",
                    physicsStepCount, wasNotRolling ? "FIRST" : "roll",
                    vTangent.len(), spin.len(), slipSpd, hDist, type.name()));
                float rollDist = Vector2.dst(position.x, position.z, rolloutLandPos.x, rolloutLandPos.z);
                if (wasNotRolling) {
                    Gdx.app.log("ROLLOUT", String.format("ROLL    terrain=%-9s  spd=%5.2f  spin=%5.1f  dist=%5.1f  roll=%4.1f",
                            type.name(), vTangent.len(), spin.len(), hDist, rollDist));
                } else {
                    Gdx.app.log("ROLLOUT", String.format("ROLLING terrain=%-9s  spd=%5.2f  spin=%5.1f  dist=%5.1f  roll=%4.1f",
                            type.name(), vTangent.len(), spin.len(), hDist, rollDist));
                }
            }
        }

        float slopeMag = q(BallPhysics.getSlopeForce(BallPhysics.getGravityForce(GRAVITY), normal).len());
        float velMagNow = q(velocity.len());

        // Diagnostic: log every 0.5s when ball is visually still but not entering STATIONARY.
        if (velMagNow < STOP_SPEED * 4f) {
            stopDiagTimer -= FIXED_STEP;
            if (stopDiagTimer <= 0f) {
                stopDiagTimer = 0.5f;
                float staticFrictionThreshold = type.kineticFriction * Math.abs(normal.y * GRAVITY) * type.staticMultiplier;
                boolean velGate   = velMagNow < STOP_SPEED;
                boolean forceGate = slopeMag  < staticFrictionThreshold;
                Gdx.app.log("STOP_DIAG", String.format(
                    "vel=%.4f(<%s%.3f) slope=%.4f(<%s%.4f staticFric) hole=%b terrain=%s normal=(%.3f,%.3f,%.3f)",
                    velMagNow,   velGate   ? "✓" : "✗", STOP_SPEED,
                    slopeMag,    forceGate ? "✓" : "✗", staticFrictionThreshold,
                    insideHoleArea, type.name(),
                    normal.x, normal.y, normal.z));
            }
        } else {
            stopDiagTimer = 0f;
        }

        // STATIONARY gate: velocity is negligible AND slope force is below static friction.
        // The spin check that was here previously was removed — it blocked STATIONARY when spin
        // was non-zero (e.g. ball momentarily at rest mid-slope), causing the ball to get stuck.
        // The slope/static-friction gate correctly handles whether the ball should roll on.
        if (!insideHoleArea && velMagNow < STOP_SPEED && slopeMag < (type.kineticFriction * Math.abs(normal.y * GRAVITY) * type.staticMultiplier)) {
            velocity.setZero(); spin.setZero(); state = State.STATIONARY; lastStationaryPosition.set(position);
            float rolloutFinalDist = Vector2.dst(position.x, position.z, flightLaunchPos.x, flightLaunchPos.z);
            float rolloutRollDist  = Vector2.dst(position.x, position.z, rolloutLandPos.x, rolloutLandPos.z);
            Gdx.app.log("ROLLOUT", String.format("STOP    terrain=%-9s  total=%5.1f  roll=%4.1f",
                    type.name(), rolloutFinalDist, rolloutRollDist));
            if (flightApexLogged) {
                float carryDist = Vector2.dst(rolloutLandPos.x, rolloutLandPos.z, flightLaunchPos.x, flightLaunchPos.z);
                float signedRoll = rolloutFinalDist - carryDist;
                Gdx.app.log("TRAJ", String.format(
                        "TOTAL   carry=%.1f  roll=%+.1f  total=%.1f",
                        carryDist, signedRoll, rolloutFinalDist));
            }
            Gdx.app.log("DET", String.format("L REST   s=%04d %-5s p=%08x,%08x,%08x (%.3f,%.3f,%.3f)",
                    physicsStepCount, type.name(),
                    Float.floatToRawIntBits(position.x), Float.floatToRawIntBits(position.y), Float.floatToRawIntBits(position.z),
                    position.x, position.y, position.z));
        }
    }

    private void handleTreeCollisions(Terrain terrain, float delta) {
        for (Tree tree : terrain.getTreesAt(position.x, position.z)) {
            if (tree.checkTrunkCollision(position, BALL_RADIUS)) {
                float preImpactSpeed = velocity.len();
                if (BallPhysics.handleTrunkCollision(position, velocity, spin, position.x - tree.getPosition().x, position.z - tree.getPosition().z)) {
                    pendingBounceImpact = preImpactSpeed;
                    lastInteraction = Interaction.WOOD_OBJECT; isGoodShot = false; hitCooldown = 0.1f;
                    particleManager.spawnRatingBurst(position, Color.BROWN, 4, 1.0f);
                }
                continue;
            }
            if (tree.isInsideFoliage(position, BALL_RADIUS)) {
                lastInteraction = Interaction.LEAVES;
                float snapSpeed = BallPhysics.applyFoliagePhysics(velocity, spin, delta, FOLIAGE_DRAG_LIN, FOLIAGE_DRAG_SQU, DEFLECTION_CHANCE_PER_METER, DEFLECTION_MAGNITUDE, physicsRandom);
                pendingFoliageRustleSpeed = Math.max(pendingFoliageRustleSpeed, velocity.len());
                if (snapSpeed > 0) pendingTwigSnapSpeed = Math.max(pendingTwigSnapSpeed, snapSpeed);
                if (random.nextFloat() < 0.1f) particleManager.spawnRatingBurst(position, Color.FOREST, 1, 0.3f);
            }
        }
    }

    private void handleFlagPoleCollision(Terrain terrain) {
        if (hitCooldown > 0) return;
        Vector3 holePos = terrain.getHolePosition();
        float dx = position.x - holePos.x;
        float dz = position.z - holePos.z;
        if (dx * dx + dz * dz > 9f) return; // Cull: more than 3 units away
        float speed = velocity.len();
        Vector3 poleBase = terrain.getFlagPoleBase(position);
        if (BallPhysics.handleFlagPoleCollision(position, velocity, spin, poleBase, 0.1f, 5f)) {
            Gdx.app.log("FlagCollision", String.format("impact=%.2f m/s  post=%.2f m/s", speed, velocity.len()));
            hitCooldown = 0.05f;
            lastInteraction = Interaction.TERRAIN;
            isGoodShot = false;
            particleManager.spawnRatingBurst(position, Color.WHITE, 3, 0.8f);
            terrain.triggerFlagWobble(speed);
        }
    }

    private void handleMonolithCollisions(Terrain terrain) {
        for (Monolith m : terrain.getMonolithsAt(position.x, position.z)) {
            float preImpactSpeed = velocity.len();
            if (BallPhysics.handleMonolithCollision(position, velocity, spin,
                    m.getPosition(), m.getWidth(), m.getHeight(), m.getDepth(), m.getRotationY())) {
                pendingBounceImpact = preImpactSpeed;
                hitCooldown = 0.05f; lastInteraction = Interaction.STONE_OBJECT; isGoodShot = false;
                particleManager.spawnRatingBurst(position, Color.GRAY, 5, 1.1f);
                break;
            }
        }
    }

    private float getBuildingTopY(Terrain terrain) {
        for (Monolith m : terrain.getMonolithsAt(position.x, position.z)) {
            float topWorldY = m.getPosition().y + m.getHeight();
            float dx = position.x - m.getPosition().x;
            float dz = position.z - m.getPosition().z;
            float rot = m.getRotationY();
            float localX = rot != 0 ? dx * MathUtils.cosDeg(-rot) - dz * MathUtils.sinDeg(-rot) : dx;
            float localZ = rot != 0 ? dx * MathUtils.sinDeg(-rot) + dz * MathUtils.cosDeg(-rot) : dz;
            if (Math.abs(localX) <= m.getWidth() / 2f && Math.abs(localZ) <= m.getDepth() / 2f) return topWorldY;
        }
        return Float.NaN;
    }

    public void hit(Vector3 shootDir, float power, float loft, float powerMult, MinigameResult.Rating rating) {
        if (state != State.STATIONARY) return;
        physicsStepCount = 0;
        detLandLogged = false;
        physicsRandom = new Random(initialSeed);
        capturePosition();
        this.shotRating = rating;
        this.isGoodShot = (rating != MinigameResult.Rating.POOR);
        this.isInitialFlight = true;
        renderer.setShotRatingColor(rating);
        particleManager.spawnRatingBurst(position, renderer.getActiveTrailColor(), switch (rating) { case PERFECTION -> 15; case SUPER -> 10; case GREAT -> 5; default -> 2; }, (power / 50f) * 2.0f);
        velocity.set(shootDir).scl(power * powerMult);
        // Trajectory logging reset (spin not yet set — captured in snapshotShotStart)
        flightLaunchSpeed = velocity.len();
        flightLaunchSpinMag = 0f;
        flightLaunchPos.set(position);
        flightPrevVY = velocity.y;
        flightApexLogged = false;
        flightTime = 0f;
        state = State.AIR;
        position.y += 0.05f;
        hitCooldown = 0.1f;
        accumulator = 0f;
        renderer.resetTrail(renderer.getActiveTrailColor());
        lastTrailPos.set(position);
        Gdx.app.log("DET", String.format("L SHOT_START p=%08x,%08x,%08x v=%08x,%08x,%08x",
                Float.floatToRawIntBits(position.x), Float.floatToRawIntBits(position.y), Float.floatToRawIntBits(position.z),
                Float.floatToRawIntBits(velocity.x), Float.floatToRawIntBits(velocity.y), Float.floatToRawIntBits(velocity.z)));
        rolloutBounceCount = 0;
        rolloutLandPos.set(position);
        lastLandingNormalImpulse = 0f;
        rollingTimeSeconds = 0f;
        undulationPhase    = 0f;
        if (spinLoggingEnabled) {
            spinLogShotId++;
            spinLogElapsed = 0f;
            spinLogTimer = 0f;
            spinLogLaunchPos.set(position);
            Gdx.app.log("SPIN_LOG", String.format(
                    "=== SHOT #%d  vel=(%.1f,%.1f,%.1f) speed=%.1fm/s  spin=(%.3f,%.3f,%.3f) |spin|=%.3f",
                    spinLogShotId, velocity.x, velocity.y, velocity.z, velocity.len(),
                    spin.x, spin.y, spin.z, spin.len()));
        }
    }

    public void capturePosition() {
        lastShotPosition.set(this.position);
    }

    /** Call once after spin has been applied (i.e. after ShotController.executeShot completes). */
    public void snapshotShotStart(String clubName) {
        shotSnapPosition.set(position);
        shotSnapVelocity.set(velocity);
        shotSnapSpin.set(spin);
        hasShotSnapshot = true;
        flightLaunchSpinMag = spin.len();
        Gdx.app.log("ROLLOUT", String.format("LAUNCH  spd=%5.1f  spin=%5.1f",
                velocity.len(), spin.len()));
        float launchSpd = velocity.len();
        float launchAngle = launchSpd > 0.001f
                ? (float)(Math.asin(Math.min(velocity.y / launchSpd, 1f)) * MathUtils.radiansToDegrees)
                : 0f;
        float launchHSpd = (float) Math.sqrt(velocity.x * velocity.x + velocity.z * velocity.z);
        Gdx.app.log("TRAJ", String.format(
                "LAUNCH  [%s]  spd=%.1f  hSpd=%.1f  vSpd=%+.1f  launchAngle=%.1f°  |spin|=%.1f",
                clubName, launchSpd, launchHSpd, velocity.y, launchAngle, spin.len()));
    }

    /** Reset to the snapshotted shot start and re-enter flight. No-op if no shot has been fired yet. */
    public boolean replayShot() {
        if (!hasShotSnapshot) return false;
        position.set(shotSnapPosition);
        velocity.set(shotSnapVelocity);
        spin.set(shotSnapSpin);
        state = State.AIR;
        physicsStepCount = 0;
        detLandLogged = false;
        physicsRandom = new Random(initialSeed);
        isInitialFlight = true;
        hitCooldown = 0.1f;
        accumulator = 0f;
        renderer.resetTrail(renderer.getActiveTrailColor());
        lastTrailPos.set(position);
        return true;
    }

    /**
     * Applies the stored velocity/spin and enters AIR state — used to fire a shot replay.
     * Ball position must already be set (done at spawn time in SHOT_REPLAY mode).
     */
    public void launchReplay(float vx, float vy, float vz, float wx, float wy, float wz) {
        capturePosition(); // record launch position so OOB/water resets come back here
        velocity.set(vx, vy, vz);
        spin.set(wx, wy, wz);
        state = State.AIR;
        physicsStepCount = 0;
        detLandLogged = false;
        physicsRandom = new Random(initialSeed);
        isInitialFlight = true;
        hitCooldown = 0.1f;
        accumulator = 0f;
        renderer.resetTrail(renderer.getActiveTrailColor());
        lastTrailPos.set(position);
    }

    public void resetToLastPosition() {
        this.position.set(lastShotPosition);
        this.lastStationaryPosition.set(lastShotPosition);
        velocity.setZero(); spin.setZero(); this.state = State.STATIONARY;
        renderer.updateVisuals(position, state, new Vector3(), false);
    }

    public boolean isInWater(Terrain terrain) {
        return position.y < terrain.getWaterLevel();
    }

    public boolean checkVictory(Terrain terrain) {
        Vector3 hp = terrain.getHolePosition();
        // Use flat 2D distance: the ball sits ~0.4 units below holePos.y on the floor, so a 3D
        // distance check would wrongly fail near the rim edge. Y depth is checked separately.
        float flatDist = getFlatDistanceToHole(terrain);
        return flatDist < (terrain.getHoleSize() / 2f) * 1.5f && position.y < hp.y - 0.3f;
    }

    public float getFlatDistanceToHole(Terrain terrain) {
        if (terrain == null) return 0;
        return Vector2.dst(position.x, position.z, terrain.getHolePosition().x, terrain.getHolePosition().z);
    }

    public float getShotDistance() {
        return Vector2.dst(lastStationaryPosition.x, lastStationaryPosition.z, position.x, position.z);
    }

    public Vector3 getPosition() { return position; }
    public Vector3 getVelocity() { return velocity; }

    /** Returns the impact speed of the most recent bounce, then resets it to 0. Returns 0 if no bounce occurred since last call. */
    public float consumeBounceImpact() { float v = pendingBounceImpact; pendingBounceImpact = 0f; return v; }
    /** Returns the max ball speed during foliage contact this frame, then resets. Returns 0 if no foliage contact. */
    public float consumeFoliageRustleSpeed() { float v = pendingFoliageRustleSpeed; pendingFoliageRustleSpeed = 0f; return v; }
    /** Returns the ball speed at the moment of a foliage deflection this frame, then resets. Returns 0 if no deflection. */
    public float consumeTwigSnapSpeed() { float v = pendingTwigSnapSpeed; pendingTwigSnapSpeed = 0f; return v; }
    public Vector3 getSpin() { return spin; }
    public State getState() { return state; }
    public void setState(State state) { this.state = state; }
    public void setSpinLogging(boolean enabled) { this.spinLoggingEnabled = enabled; }
    public Interaction getLastInteraction() { return lastInteraction; }
    public void clearInteraction() { lastInteraction = Interaction.NONE; }
    public void render(ModelBatch batch, Environment env) { renderer.render(batch, env); }
    public void renderTrail(ModelBatch batch, Environment env) { renderer.renderTrail(batch, env); }
    public void dispose() { renderer.dispose(); }
}