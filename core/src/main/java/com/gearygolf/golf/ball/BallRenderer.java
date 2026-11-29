package com.gearygolf.golf.ball;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.GL20;
import com.badlogic.gdx.graphics.VertexAttributes;
import com.badlogic.gdx.graphics.g3d.*;
import com.badlogic.gdx.graphics.g3d.attributes.BlendingAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute;
import com.badlogic.gdx.graphics.g3d.attributes.IntAttribute;
import com.badlogic.gdx.graphics.g3d.utils.MeshPartBuilder;
import com.badlogic.gdx.graphics.g3d.utils.ModelBuilder;
import com.badlogic.gdx.math.CatmullRomSpline;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector3;
import com.badlogic.gdx.utils.Array;

public class BallRenderer {

    private final Model ballModel;
    private final ModelInstance ballInstance;
    private final Array<TrailPoint> trail = new Array<>();
    private final Color activeTrailColor = new Color(Color.WHITE);
    private final Color tempColor = new Color();

    private final CatmullRomSpline<Vector3> spline = new CatmullRomSpline<>(new Vector3[]{new Vector3(), new Vector3(), new Vector3(), new Vector3()}, false);
    private final Vector3 tempV1 = new Vector3();
    private final Vector3 tempV2 = new Vector3();
    private final Vector3 direction = new Vector3();
    private final Vector3 camDir = new Vector3();
    private final Vector3 perpendicular = new Vector3();
    private final Vector3 leftPos = new Vector3();
    private final Vector3 rightPos = new Vector3();
    private final Vector3 currentBallPos = new Vector3();

    private Model trailMeshModel;
    private ModelInstance trailMeshInstance;

    private boolean trailDirty = true;
    private float timeElapsed = 0;
    private boolean isPerfection = false;

    private static final float TRAIL_MAX_LIFE = 2.0f;
    private static final float BASE_WIDTH = 0.12f;
    private static final int MAX_TRAIL_POINTS = 120;

    /** Spin magnitude (rad/s) at which the ball reaches full red. Calibrated to ~max 2-iron spin. */
    private static final float MAX_SPIN_COLOR  = 550f;
    private static final Color STATIONARY_COLOR = new Color(0.68f, 0.68f, 0.68f, 1f);
    private final Color spinColor = new Color();

    // ── Spin ring ─────────────────────────────────────────────────────────────
    /** Radius of the swoosh arc centreline from ball centre. */
    private static final float RING_ARC_RADIUS  = Ball.BALL_RADIUS * 2.0f;
    /** Peak half-width of the ribbon at arc midpoint (tapers to 0 at tips). */
    private static final float RING_ARC_WIDTH   = Ball.BALL_RADIUS * 0.5f;
    /** Base visual arc rotation speed (rad/s) at zero spin — ring always shows some motion. */
    private static final float RING_MIN_ROTATION  = 0.942f;  // 0.15 rps
    /** Max visual arc rotation speed (rad/s) — approached asymptotically at extreme spin. */
    private static final float RING_MAX_ROTATION  = 40.84f;  // 6.5 rps
    /** Hill-function knee (rad/s of spin) — spin value at 50% of the visual range.
     *  Biggest visual change is in the 100–250 range; above ~300 the ring barely gets faster. */
    private static final float SPIN_HILL_KNEE     = 175f;
    private static final int   RING_SEGMENTS    = 24;   // per arc

    private Model         spinRingModel;
    private ModelInstance spinRingInstance;
    private final Vector3 cachedSpin = new Vector3();
    private Ball.State    ringState  = Ball.State.STATIONARY;
    private int           spinLogFrame = 0;
    private boolean       ringWasActive = false;
    // Shot-local timer — reset to 0 each time ring activates, so every shot starts from phase 0
    private float         ringTimer = 0f;
    // Arc-tip tracking: ball-local unit vector for true angular velocity measurement
    private final Vector3 ringPrevLocalTip = new Vector3();
    private boolean       ringPrevLocalTipValid = false;
    private float         ringPrevSampleRingTimer = -1f;
    // Scratch vectors reused in ring rebuild
    private final Vector3 ringTangent = new Vector3();
    private final Vector3 ringWidthDir = new Vector3();
    private final Vector3 ringNorm = new Vector3();

    private static class TrailPoint {
        Vector3 pos = new Vector3();
        float life = TRAIL_MAX_LIFE;
        Color color = new Color();
    }

    public BallRenderer(float radius) {
        ModelBuilder builder = new ModelBuilder();
        ballModel = builder.createSphere(radius, radius, radius, 16, 16,
                new Material(ColorAttribute.createDiffuse(Color.WHITE)),
                VertexAttributes.Usage.Position | VertexAttributes.Usage.Normal);
        ballInstance = new ModelInstance(ballModel);
    }

    public void updateVisuals(Vector3 position, Ball.State state, Vector3 spin, boolean showSpinRing) {
        if (!currentBallPos.equals(position)) {
            currentBallPos.set(position);
            trailDirty = true;
        }

        cachedSpin.set(spin);
        // Ring only shows during initial flight — disappears on first bounce
        ringState = showSpinRing ? state : Ball.State.STATIONARY;

        ballInstance.transform.setToTranslation(position);
        Color color;
        if (state == Ball.State.STATIONARY) {
            color = STATIONARY_COLOR;
        } else {
            float t = MathUtils.clamp(spin.len() / MAX_SPIN_COLOR, 0f, 1f);
            color = spinColor.set(Color.WHITE).lerp(Color.RED, t);
        }
        ((ColorAttribute) ballInstance.materials.get(0).get(ColorAttribute.Diffuse)).color.set(color);
    }

    public void updateTrail(float delta) {
        timeElapsed += delta;
        if (ringState == Ball.State.AIR && cachedSpin.len() > 5f) {
            ringTimer += delta;
        }

        if (trail.size > 0) {
            for (int i = trail.size - 1; i >= 0; i--) {
                TrailPoint p = trail.get(i);
                p.life -= delta;
                if (p.life <= 0) trail.removeIndex(i);
            }
            trailDirty = true;
        }
    }

    public void recordTrailPoint(Vector3 position, float ignoredScale) {
        if (trail.size > 0 && trail.peek().pos.dst2(position) < 0.0001f) return;

        TrailPoint p = new TrailPoint();
        p.pos.set(position.cpy());
        p.color.set(activeTrailColor);
        trail.add(p);

        trailDirty = true;
        if (trail.size > MAX_TRAIL_POINTS) trail.removeIndex(0);
    }

    /**
     * Rating bursts are now handled by ParticleManager.
     * We only record a single point here to ensure the spline has a starting anchor.
     */
    public void spawnBurst(Vector3 position, int count, float scale) {
        recordTrailPoint(position, scale);
    }

    public void lerpTrailColor(Color target, float alpha) {
        activeTrailColor.lerp(target, alpha);
        trailDirty = true;
    }

    public void setShotRatingColor(MinigameResult.Rating rating) {
        isPerfection = (rating == MinigameResult.Rating.PERFECTION);
        switch (rating) {
            case PERFECTION -> activeTrailColor.set(Color.PURPLE);
            case SUPER -> activeTrailColor.set(Color.PINK);
            case GREAT -> activeTrailColor.set(Color.GOLD);
            case GOOD -> activeTrailColor.set(Color.GREEN);
            case POOR -> activeTrailColor.set(Color.GRAY);
            case TERRIBLE -> activeTrailColor.set(Color.ORANGE);
            case ABYSMAL -> activeTrailColor.set(Color.BROWN);
            default -> activeTrailColor.set(Color.WHITE);
        }
        trailDirty = true;
    }

    public void resetTrail(Color color) {
        trail.clear();
        activeTrailColor.set(color);
        trailDirty = true;
    }

    public Color getActiveTrailColor() {
        return activeTrailColor;
    }

    public void render(ModelBatch batch, Environment env) {
        batch.render(ballInstance, env);
    }

    public void renderTrail(ModelBatch batch, Environment env) {
        if (trail.size >= 3) {
            if (trailDirty || trailMeshInstance == null) {
                rebuildMesh(batch.getCamera().direction);
                trailDirty = false;
            }
            if (trailMeshInstance != null) batch.render(trailMeshInstance, env);
        }

        // Spin swoosh arcs — two billboard ribbon arcs around the ball's spin axis
        boolean ringActive = ringState == Ball.State.AIR && cachedSpin.len() > 5f;
        if (!ringActive && ringWasActive) {
            // Ring just deactivated — reset so next shot fires a fresh START log
            ringWasActive = false;
            ringTimer = 0f;
            ringPrevLocalTipValid = false;
            ringPrevSampleRingTimer = -1f;
        }
        if (ringActive) {
            rebuildSpinRing(batch.getCamera().direction);
            if (spinRingInstance != null) batch.render(spinRingInstance, env);
        }
    }

    /**
     * Builds two ~150° billboard ribbon arcs (swoosh lines) around the spin axis —
     * like the cartoon basketball spin effect. Each arc is a tapered ribbon that faces
     * the camera at every point, widest at its midpoint and pinched to zero at both tips.
     * The arc plane precesses in a cone around the spin axis; cone angle and speed both
     * scale with spin magnitude.
     */
    private void rebuildSpinRing(Vector3 cameraDirection) {
        if (spinRingModel != null) spinRingModel.dispose();

        float spinMag = cachedSpin.len();
        float t = MathUtils.clamp(spinMag / MAX_SPIN_COLOR, 0f, 1f);

        // ── Spin axis ─────────────────────────────────────────────────────────
        float ax = cachedSpin.x/spinMag, ay = cachedSpin.y/spinMag, az = cachedSpin.z/spinMag;

        // ── Precession cone ───────────────────────────────────────────────────
        float bx, by, bz;
        if (Math.abs(ay) < 0.9f) { bx = az; by = 0f; bz = -ax; }
        else                      { bx = 0f; by = az; bz = -ay; }
        float bLen = (float) Math.sqrt(bx*bx + by*by + bz*bz);
        bx /= bLen; by /= bLen; bz /= bLen;
        float cx = ay*bz - az*by, cy2 = az*bx - ax*bz, cz3 = ax*by - ay*bx;

        float wobbleMag = t * 0.28f;
        float precAngle = ringTimer * (4f + t * 18f);
        float cosP = MathUtils.cos(precAngle), sinP = MathUtils.sin(precAngle);
        float perpX = bx*cosP + cx*sinP, perpY = by*cosP + cy2*sinP, perpZ = bz*cosP + cz3*sinP;
        float cosW = MathUtils.cos(wobbleMag), sinW = MathUtils.sin(wobbleMag);
        float nx = ax*cosW + perpX*sinW, ny = ay*cosW + perpY*sinW, nz = az*cosW + perpZ*sinW;
        float nLen = (float) Math.sqrt(nx*nx + ny*ny + nz*nz);
        nx /= nLen; ny /= nLen; nz /= nLen;

        // ── Arc plane basis ───────────────────────────────────────────────────
        float r1x, r1y, r1z;
        if (Math.abs(ny) < 0.9f) { r1x = nz; r1y = 0f; r1z = -nx; }
        else                      { r1x = 0f; r1y = nz; r1z = -ny; }
        float r1Len = (float) Math.sqrt(r1x*r1x + r1y*r1y + r1z*r1z);
        r1x /= r1Len; r1y /= r1Len; r1z /= r1Len;
        float r2x = ny*r1z - nz*r1y, r2y = nz*r1x - nx*r1z, r2z = nx*r1y - ny*r1x;

        float red = 1f, green = 1f - t, blue = 1f - t;
        float arcR = RING_ARC_RADIUS, maxW = RING_ARC_WIDTH;
        float p0x = currentBallPos.x, p0y = currentBallPos.y, p0z = currentBallPos.z;

        // Use camera direction as billboard normal (culling disabled so winding irrelevant)
        ringNorm.set(cameraDirection);

        ModelBuilder mb = new ModelBuilder();
        mb.begin();
        MeshPartBuilder mpb = mb.part("ring", GL20.GL_TRIANGLES,
                VertexAttributes.Usage.Position | VertexAttributes.Usage.ColorUnpacked,
                new Material(new BlendingAttribute(1f), IntAttribute.createCullFace(GL20.GL_NONE)));

        // Hill-function speed curve: steepest slope in the 100–250 spin range,
        // base floor at 0 spin, asymptotes toward MAX above ~300.
        // hillFrac = spinMag² / (spinMag² + KNEE²)  →  0 at zero spin, 1 at infinity.
        float spinSq    = spinMag * spinMag;
        float hillFrac  = spinSq / (spinSq + SPIN_HILL_KNEE * SPIN_HILL_KNEE);
        float rotSpeed  = RING_MIN_ROTATION + (RING_MAX_ROTATION - RING_MIN_ROTATION) * hillFrac;
        float rotOffset = ringTimer * rotSpeed;

        // ── Arc tip: ball-local unit vector at start of arc-1 (angle = 15° + rotOffset) ──
        float tipAngle  = 15f * MathUtils.degreesToRadians + rotOffset;
        float tipCosA   = MathUtils.cos(tipAngle), tipSinA = MathUtils.sin(tipAngle);
        float localTipX = tipCosA*r1x + tipSinA*r2x;   // unit vector in arc plane
        float localTipY = tipCosA*r1y + tipSinA*r2y;
        float localTipZ = tipCosA*r1z + tipSinA*r2z;

        // ── Ring-start log: fired once when ring first activates ──────────────
        if (!ringWasActive) {
            ringWasActive = true;
            ringPrevLocalTip.set(localTipX, localTipY, localTipZ);
            ringPrevLocalTipValid = true;
            ringPrevSampleRingTimer = ringTimer;
            Gdx.app.log("SpinRing",
                String.format("RING START  spinVec=(%.1f,%.1f,%.1f) spinMag=%.1f t=%.3f" +
                    "  trueAxis=(%.2f,%.2f,%.2f)  rotSpeed=%.2f rad/s (%.1f°/s)" +
                    "  precRate=%.2f rad/s  r1=(%.2f,%.2f,%.2f)",
                    cachedSpin.x, cachedSpin.y, cachedSpin.z, spinMag, t,
                    ax, ay, az,
                    rotSpeed, rotSpeed * MathUtils.radiansToDegrees,
                    4f + t * 18f,
                    r1x, r1y, r1z));
        }

        // ── Periodic log every 20 frames ──────────────────────────────────────
        if (++spinLogFrame % 20 == 0) {
            // True arc-tip angular velocity: angle between previous and current ball-local tip vectors
            String tipVelStr = "n/a";
            if (ringPrevLocalTipValid) {
                float px = ringPrevLocalTip.x, py = ringPrevLocalTip.y, pz = ringPrevLocalTip.z;
                float dot = MathUtils.clamp(px*localTipX + py*localTipY + pz*localTipZ, -1f, 1f);
                float angChange = (float) Math.acos(dot);
                // Sign: cross(prev, curr) · wobbledAxis → positive = same direction as spin axis (CCW from +n)
                float crossX = py*localTipZ - pz*localTipY;
                float crossY = pz*localTipX - px*localTipZ;
                float crossZ = px*localTipY - py*localTipX;
                float signDot = crossX*nx + crossY*ny + crossZ*nz;
                float dtSample = ringTimer - ringPrevSampleRingTimer;
                if (dtSample > 0.001f) {
                    float signedAngVel = (signDot >= 0 ? angChange : -angChange) / dtSample;
                    tipVelStr = String.format("%.2f rad/s (%.0f°/s) %s",
                        Math.abs(signedAngVel), Math.abs(signedAngVel) * MathUtils.radiansToDegrees,
                        signedAngVel >= 0 ? "+n" : "-n");
                }
            }
            ringPrevLocalTip.set(localTipX, localTipY, localTipZ);
            ringPrevLocalTipValid = true;
            ringPrevSampleRingTimer = ringTimer;

            Gdx.app.log("SpinRing",
                String.format("ringT=%.2f  spinMag=%.1f t=%.3f  trueAxis=(%.2f,%.2f,%.2f)  wobbledAxis=(%.2f,%.2f,%.2f)" +
                    "  r1=(%.2f,%.2f,%.2f)  rotOffset=%.2frad  precAngle=%.2frad" +
                    "  rotSpeed=%.2f(%.0f°/s)  tipVel=%s",
                    ringTimer,
                    spinMag, t, ax, ay, az, nx, ny, nz,
                    r1x, r1y, r1z,
                    rotOffset % MathUtils.PI2, precAngle % MathUtils.PI2,
                    rotSpeed, rotSpeed * MathUtils.radiansToDegrees,
                    tipVelStr));
        }

        // Two ribbon arcs: 15°→165° and 195°→345°, offset by rotOffset so they rotate
        float[][] arcDefs = { {15f, 165f}, {195f, 345f} };
        for (float[] arc : arcDefs) {
            float aStart = arc[0] * MathUtils.degreesToRadians + rotOffset;
            float aEnd   = arc[1] * MathUtils.degreesToRadians + rotOffset;

            Vector3 prevL = new Vector3(), prevR = new Vector3();
            boolean first = true;

            for (int i = 0; i <= RING_SEGMENTS; i++) {
                float frac = (float) i / RING_SEGMENTS;
                float a    = MathUtils.lerp(aStart, aEnd, frac);
                float cosA = MathUtils.cos(a), sinA = MathUtils.sin(a);

                // Centre of ribbon at this point
                float cx2 = p0x + (cosA*r1x + sinA*r2x) * arcR;
                float cy3 = p0y + (cosA*r1y + sinA*r2y) * arcR;
                float cz4 = p0z + (cosA*r1z + sinA*r2z) * arcR;

                // Arc tangent (derivative of circle, not yet normalised)
                ringTangent.set(-sinA*r1x + cosA*r2x, -sinA*r1y + cosA*r2y, -sinA*r1z + cosA*r2z).nor();

                // Billboard width direction: tangent × cameraDir
                ringWidthDir.set(ringTangent).crs(cameraDirection).nor();

                // Ribbon tapers from zero at both tips via a sin curve
                float taper = MathUtils.sin(frac * MathUtils.PI);
                float w     = maxW * taper;
                float alpha = t * 0.85f * taper;

                Vector3 curL = new Vector3(cx2 + ringWidthDir.x*w, cy3 + ringWidthDir.y*w, cz4 + ringWidthDir.z*w);
                Vector3 curR = new Vector3(cx2 - ringWidthDir.x*w, cy3 - ringWidthDir.y*w, cz4 - ringWidthDir.z*w);

                if (!first) {
                    mpb.setColor(red, green, blue, alpha);
                    mpb.rect(prevL, curL, curR, prevR, ringNorm);
                }
                prevL.set(curL);
                prevR.set(curR);
                first = false;
            }
        }

        spinRingModel    = mb.end();
        spinRingInstance = new ModelInstance(spinRingModel);
    }

    private void rebuildMesh(Vector3 cameraDirection) {
        if (trailMeshModel != null) trailMeshModel.dispose();

        ModelBuilder modelBuilder = new ModelBuilder();
        modelBuilder.begin();

        MeshPartBuilder builder = modelBuilder.part("trail", GL20.GL_TRIANGLES,
                VertexAttributes.Usage.Position | VertexAttributes.Usage.ColorUnpacked,
                new Material(new BlendingAttribute(0.6f), IntAttribute.createCullFace(GL20.GL_NONE)));

        Vector3[] controlPoints = new Vector3[trail.size + 1];
        for (int i = 0; i < trail.size; i++) controlPoints[i] = trail.get(i).pos;
        controlPoints[trail.size] = currentBallPos;
        spline.set(controlPoints, false);

        camDir.set(cameraDirection).scl(-1);

        // Dynamic segments based on trail size for performance
        int segments = MathUtils.clamp(trail.size * 3, 40, 300);

        Vector3 prevLeft = new Vector3(), prevRight = new Vector3();

        for (int i = 0; i <= segments; i++) {
            float t = (float) i / segments;
            spline.valueAt(tempV1, t);

            float tAhead = Math.min(t + 0.001f, 1.0f);
            spline.valueAt(tempV2, tAhead);
            direction.set(tempV2).sub(tempV1).nor();
            perpendicular.set(direction).crs(camDir).nor();

            float floatIdx = t * (trail.size);
            int idx1 = MathUtils.clamp(MathUtils.floor(floatIdx), 0, trail.size - 1);
            int idx2 = MathUtils.clamp(MathUtils.ceil(floatIdx), 0, trail.size - 1);
            float lerp = floatIdx - idx1;

            Color c1 = trail.get(idx1).color;
            Color c2 = (idx2 >= trail.size) ? activeTrailColor : trail.get(idx2).color;
            tempColor.set(c1).lerp(c2, lerp);

            float lifeFactor = MathUtils.clamp(trail.get(idx1).life / TRAIL_MAX_LIFE, 0f, 1f);

            float ballTaper = MathUtils.clamp((1.0f - t) * 15.0f, 0f, 1f);
            float tailTaper = MathUtils.clamp(t * 5.0f, 0f, 1f);
            float pulse = isPerfection ? 1.0f + (MathUtils.sin(timeElapsed * 10f - t * 5f) * 0.2f) : 1.0f;
            float width = BASE_WIDTH * lifeFactor * ballTaper * tailTaper * pulse;

            leftPos.set(tempV1).mulAdd(perpendicular, width);
            rightPos.set(tempV1).mulAdd(perpendicular, -width);

            if (i > 0) {
                tempColor.a = (lifeFactor * 0.5f) * ballTaper;
                builder.setColor(tempColor);
                builder.rect(prevLeft, prevRight, rightPos, leftPos, camDir);
            }
            prevLeft.set(leftPos);
            prevRight.set(rightPos);
        }

        trailMeshModel = modelBuilder.end();
        trailMeshInstance = new ModelInstance(trailMeshModel);
    }

    public void dispose() {
        ballModel.dispose();
        if (trailMeshModel  != null) trailMeshModel.dispose();
        if (spinRingModel   != null) spinRingModel.dispose();
    }

    public boolean hasVisibleTrail() {
        return trail.size > 0;
    }
}