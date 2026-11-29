package com.gearygolf.golf.ball;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.math.MathUtils;
import com.badlogic.gdx.math.Vector3;
import com.gearygolf.golf.terrain.Terrain;

import java.util.Random;

import static com.gearygolf.golf.ball.Ball.BALL_RADIUS;
import static com.gearygolf.golf.ball.Ball.q;

public class BallPhysics {

    private static final Vector3 temp = new Vector3();
    private static final Vector3 temp2 = new Vector3();
    private static final Vector3 relativeVelocity = new Vector3();
    private static final Vector3 vTangent = new Vector3();
    private static final Vector3 vNormalBounce = new Vector3();

    private static final Vector3 outGravity = new Vector3();
    private static final Vector3 outWind = new Vector3();
    private static final Vector3 outDrag = new Vector3();
    private static final Vector3 outMagnus = new Vector3();
    private static final Vector3 outFriction = new Vector3();
    private static final Vector3 outSlope = new Vector3();
    private static final Vector3 outBounce = new Vector3();

    // Bounce / landing constants
    private static final float VERTICAL_STOP_THRESHOLD = 0.20f;    // m/s — kill vertical bounce below this to prevent micro-bouncing
    private static final float SOFTNESS_ABSORPTION_FACTOR = 0.2f;  // fraction of restitution lost per unit terrain softness
    private static final float MIN_RESTITUTION = 0.85f;            // minimum bounce coefficient — ball always retains some vertical energy
    // Fraction of grip impulse applied to tangential velocity (coupled to spin kill).
    // Low value → spin is preserved through early bounces; later bounces convert that
    // retained spin to backward velocity, allowing full reversal on landing.
    // Sand/mud are further suppressed via the stickinessInverse scale.
    // Exaggerated low value — user will tune upward once rollback is confirmed working.
    private static final float SPIN_BRAKE_RATIO = 0.75f;      // how much backspin brakes tangential velocity on bounce (high = more grab)
    private static final float SPIN_CONSUME_RATIO = 0.42f;     // how much spin is consumed on bounce (low = spin preserved for rolling)
    private static final float FRICTION_SOFTNESS_BOOST = 0.3f;     // extra grip per unit softness — soft terrain bites more on landing
    // Grip scaler: 10 m/s impact * 0.012 = 0.12 grip, then clamped to [MIN, MAX]
    private static final float NORMAL_GRIP_SCALER = 0.012f;
    private static final float NORMAL_GRIP_MIN = 0.5f;             // prevents near-zero grip on glancing hits
    private static final float NORMAL_GRIP_MAX = 2.5f;             // prevents physics explosion on steep impacts
    // Tangential energy retained after bounce: lerped from MAX (hard) to MIN (soft) by terrain softness
    private static final float MAX_ENERGY_RETAINED = 0.99f;
    private static final float MIN_ENERGY_RETAINED = 0.85f;
    // Friction impulse cap: limits grip to friction × absVDotN × scale (Coulomb: impulse ≤ μN).
    // Applied universally — prevents a high-spin shallow ball from instantly reversing on first bounce.
    private static final float GRIP_LIMIT_SCALE = 1.2f;
    // Pitch-mark grip scale: calibrated so GREEN (soft=0.275, rr=0.02) gives ~0.85× pitchMarkBase,
    // matching legacy feel. Sand/mud are naturally suppressed by their high rollingResistance
    // via the 1/(1+rr) stickiness term — no hardcoded softness thresholds needed.
    private static final float PITCH_MARK_SCALE = 3.15f;

    public static Vector3 getGravityForce(float gravity) {
        return outGravity.set(0, gravity, 0);
    }

    public static Vector3 getWindAtHeight(Vector3 baseWind, float height) {
        float heightFactor = MathUtils.clamp(height / 20f, 0.2f, 1.0f);
        return outWind.set(baseWind).scl(heightFactor);
    }

    public static Vector3 getAirDrag(Vector3 velocity, Vector3 wind, float dragCoeff) {
        relativeVelocity.set(velocity).sub(wind);
        float speed = q(relativeVelocity.len());
        if (speed < 0.01f) return outDrag.setZero();
        outDrag.set(relativeVelocity).nor();
        outDrag.set(q(outDrag.x), q(outDrag.y), q(outDrag.z));
        return outDrag.scl(-dragCoeff * speed * speed);
    }

    public static Vector3 getMagnusForce(Vector3 velocity, Vector3 wind, Vector3 spin, float liftCoeff, float sideCoeff) {
        relativeVelocity.set(velocity).sub(wind);
        float airspeed = q(relativeVelocity.len());
        // Below 2.5 m/s airspeed or negligible spin, Magnus effect is imperceptible
        if (airspeed < 2.5f || q(spin.len()) < 0.1f) return outMagnus.setZero();

        float surfaceSpeed = spin.len() * 0.02f; // 0.02 ≈ ball radius in metres (converts spin rad/s to surface m/s)
        float spinRatio = surfaceSpeed / airspeed;
        float cappedSpinRatio = Math.min(spinRatio, 3.0f); // cap prevents unrealistic lift at very low airspeed
        // Empirical lift coefficient curve: CL approaches 1 asymptotically; -0.9 controls rise rate
        float CL = q(1.0f - (float) Math.exp(-0.9f * cappedSpinRatio));
        float airFoilEfficiency = MathUtils.clamp(airspeed / 15.0f, 0.0f, 1.0f);
        float speedRef = airspeed / 20.0f;
        // F-032: airFoilEfficiency is no longer squared — v^4 dependence has no physical basis.
        // Revert to (airFoilEfficiency * airFoilEfficiency) to restore original behaviour.
        float dynamicLift = q((speedRef * speedRef) * CL * airFoilEfficiency);

        temp.set(relativeVelocity).crs(spin).nor();
        temp.set(q(temp.x), q(temp.y), q(temp.z));
        return outMagnus.set(temp).scl(-dynamicLift * (liftCoeff + sideCoeff));
    }

    public static boolean checkWaterTransition(Vector3 position, Vector3 velocity, float waterLevel) {
        float previousY = position.y - (velocity.y * 0.016f);
        return previousY >= waterLevel && position.y < waterLevel;
    }

    public static void applyWaterPhysics(Vector3 position, Vector3 velocity, Vector3 spin, float waterLevel, float delta) {
        float depth = waterLevel - position.y;
        float immersion = MathUtils.clamp((depth + BALL_RADIUS) / (BALL_RADIUS * 2f), 0f, 1f);
        float previousY = position.y - (velocity.y * delta);

        if (previousY >= waterLevel && position.y < waterLevel && velocity.y < 0) {
            float speed = q(velocity.len());
            if (speed > 5.0f) {
                // Shallow-angle skip: ball travelling fast and nearly horizontally bounces off the surface
                float angleRad = q((float) Math.asin(Math.abs(velocity.y) / speed));
                float efficiency = q((float) Math.cos(angleRad * 3.0f)); // peaks at 0° (flat entry), zero at 30°
                efficiency = MathUtils.clamp(efficiency, 0, 1) * efficiency;
                velocity.y += (speed * speed) * 0.005f * efficiency; // upward kick proportional to kinetic energy
                velocity.scl(0.85f); // energy lost on surface contact
                if (velocity.y > 0) return;
            }
        }

        if (immersion <= 0) return;

        float speed = q(velocity.len());
        float surfaceSpeed = spin.len() * 0.02f;
        float CL = q(1.0f - (float) Math.exp(-0.9f * (surfaceSpeed / (speed + 0.1f))));
        float dynamicLift = ((speed / 20.0f) * (speed / 20.0f)) * CL;

        temp.set(velocity).crs(Vector3.Y).nor();
        temp.set(q(temp.x), q(temp.y), q(temp.z));
        temp2.set(velocity).crs(temp).nor();
        temp2.set(q(temp2.x), q(temp2.y), q(temp2.z));
        temp2.scl(spin.dot(temp) * dynamicLift * 0.8f * immersion);
        velocity.add(temp2.scl(delta));
        velocity.y += 6.5f * immersion * delta;  // buoyancy: upward force scaled by how submerged the ball is
        velocity.scl(MathUtils.clamp(1.0f - (2.4f * immersion * (1.0f + speed * 0.12f) * delta), 0.05f, 1.0f)); // water drag: stronger at higher speed
        spin.scl(MathUtils.clamp(1.0f - (12.0f * immersion * delta), 0f, 1.0f)); // water kills spin quickly
    }

    public static boolean handleTrunkCollision(Vector3 pos, Vector3 vel, Vector3 spin, float dx, float dz) {
        temp.set(dx, 0, dz).nor();
        temp.set(q(temp.x), q(temp.y), q(temp.z));
        float dot = vel.dot(temp);
        if (dot < 0) {
            vel.mulAdd(temp, -dot * 1.6f).scl(0.85f);
            spin.scl(0.3f);
            pos.add(temp.scl(0.1f));
            return true;
        }
        return false;
    }

    public static Vector3 getRollingFriction(Vector3 velocity, Vector3 normal, Terrain.TerrainType type, float gravity) {
        float speed = q(velocity.len());
        if (speed < 0.01f) return outFriction.setZero();
        // rollingFriction is the terrain-specific rolling resistance coefficient (separate from kineticFriction,
        // which governs skid/slip grip in bounce and resolveRollingSpin). Real greens ≈ 0.05 (~0.46 m/s²).
        float frictionMag = (type.rollingFriction * Math.abs(normal.y * gravity)) + (type.rollingResistance * speed);
        outFriction.set(velocity).nor();
        outFriction.set(q(outFriction.x), q(outFriction.y), q(outFriction.z));
        return outFriction.scl(-frictionMag);
    }

    public static Vector3 getSlopeForce(Vector3 gravityForce, Vector3 normal) {
        return outSlope.set(gravityForce).sub(temp.set(normal).scl(gravityForce.dot(normal)));
    }

    /**
     * @param rollingResistance  terrain.rollingResistance — drives stickiness: high rr (sand, mud) absorbs spin
     *                           rather than transferring it, and suppresses pitch-mark grip (ball plugs).
     * @param contactAbsorption  terrain.contactAbsorption — fraction of horizontal energy retained per bounce.
     *                           1.0 = firm surface; lower = material absorbs horizontal energy on contact
     *                           (grass drag, sand collapse). Pass 1.0f for non-terrain surfaces.
     * @param label              log tag prefix, e.g. "FAIRWAY", "WALL", "MONOLITH" — used in logcat filtering.
     */
    public static Vector3 calculateBounceWithSpin(Vector3 velocity, Vector3 normal, Vector3 spin,
                                                   float restitution, float friction, float softness,
                                                   float rollingResistance, float contactAbsorption, String label) {
        float vDotN = velocity.dot(normal);
        float absVDotN = Math.abs(vDotN);
        temp.set(normal).scl(vDotN);
        vTangent.set(velocity).sub(temp);

        float preSpd = velocity.len();
        float preTanSpd = vTangent.len();
        float preSpinMag = spin.len();
        float angleDeg = (preSpd > 0.001f)
            ? (float)(Math.asin(Math.min(absVDotN / preSpd, 1.0)) * MathUtils.radiansToDegrees)
            : 0f;

        Gdx.app.log("BOUNCE/" + label, String.format(
            "PRE  vel=(%.2f,%+.2f,%.2f) spd=%.2f angle=%.1f° | spin=(%.1f,%.1f,%.1f) mag=%.1f",
            velocity.x, velocity.y, velocity.z, preSpd, angleDeg,
            spin.x, spin.y, spin.z, preSpinMag));
        Gdx.app.log("BOUNCE/" + label, String.format(
            "SURF soft=%.3f rr=%.2f rest=%.3f kf=%.3f | absVDotN=%.2f tanSpd=%.2f",
            softness, rollingResistance, restitution, friction, absVDotN, preTanSpd));

        resolveVerticalBounce(vNormalBounce, temp, absVDotN, restitution, softness, label);
        if (preTanSpd > 0.05f || preSpinMag > 0.05f) {
            resolveTangentialBounce(vTangent, spin, normal, absVDotN, friction, softness, rollingResistance, contactAbsorption, label);
        }

        Vector3 result = outBounce.set(vTangent).add(vNormalBounce);
        Gdx.app.log("BOUNCE/" + label, String.format(
            "POST vel=(%.2f,%+.2f,%.2f) spd=%.2f | spin=(%.1f,%.1f,%.1f) mag=%.1f | tanΔ=%+.2f spinΔ=%+.1f",
            result.x, result.y, result.z, result.len(),
            spin.x, spin.y, spin.z, spin.len(),
            vTangent.len() - preTanSpd, spin.len() - preSpinMag));
        return result;
    }

    private static void resolveVerticalBounce(Vector3 outNormal, Vector3 normalVector, float absVDotN,
                                               float restitution, float softness, String label) {
        float softnessAbsorb = softness * SOFTNESS_ABSORPTION_FACTOR;
        float restitutionMult = Math.max(MIN_RESTITUTION, 1.0f - softnessAbsorb);
        float finalRestitution = restitution * restitutionMult;
        float outVY = absVDotN * finalRestitution;
        boolean suppressed = outVY < VERTICAL_STOP_THRESHOLD;
        Gdx.app.log("BOUNCE/" + label, String.format(
            "VERT rawRest=%.3f softAbsorb=%.3f → restMult=%.3f finalRest=%.3f outVY=%.3f%s",
            restitution, softnessAbsorb, restitutionMult, finalRestitution, outVY,
            suppressed ? " [SUPPRESSED — under threshold]" : " [bouncing]"));
        if (suppressed) outNormal.setZero();
        else outNormal.set(normalVector).scl(-finalRestitution);
    }

    private static void resolveTangentialBounce(Vector3 tangent, Vector3 spin, Vector3 normal,
                                                 float absVDotN, float friction, float softness,
                                                 float rollingResistance, float contactAbsorption, String label) {
        float preBounceSpinMag = spin.len();
        float preBounceVel = tangent.len();
        Vector3 tanDir = temp.set(tangent).nor();
        tanDir.set(q(tanDir.x), q(tanDir.y), q(tanDir.z));
        if (tangent.len() < 0.01f && spin.len() > 0.1f) {
            tanDir.set(normal).crs(spin).nor().scl(-1);
            tanDir.set(q(tanDir.x), q(tanDir.y), q(tanDir.z));
        }

        Vector3 sideDir = temp2.set(normal).crs(tanDir).nor();
        sideDir.set(q(sideDir.x), q(sideDir.y), q(sideDir.z));
        float tanLen = q(tangent.len()); // capture before any modification
        float surfaceVel = tanLen - (spin.dot(sideDir) * BALL_RADIUS);

        // Stickiness: high rr surfaces (sand rr=12, mud rr=16) cause the ball to plug —
        // spin is absorbed rather than transferred, and pitch-mark grab is suppressed.
        // Green (rr=0.02) → 0.980, Fairway (rr=0.12) → 0.893, Sand (rr=12) → 0.077, Mud (rr=16) → 0.059
        float stickinessInverse = 1.0f / (1.0f + rollingResistance);

        // Pitch-mark grip: turf deformation grabs the ball on soft surfaces.
        // Scaled by softness (how much the surface deforms) and stickinessInverse (thick/sticky
        // surfaces plug the ball instead of grabbing it — no hardcoded softness threshold needed).
        // Calibrated so GREEN gives ~0.85× pitchMarkBase, matching prior feel.
        float pitchMarkBase = Math.min(absVDotN / 18f, 1.0f) * MathUtils.clamp(Math.abs(surfaceVel) / 10f, 0.2f, 1.0f);
        float pitchMarkGrip = pitchMarkBase * softness * stickinessInverse * PITCH_MARK_SCALE;

        float normalGrip = MathUtils.clamp(absVDotN * NORMAL_GRIP_SCALER * MathUtils.lerp(0.35f, 1.0f, softness), NORMAL_GRIP_MIN, NORMAL_GRIP_MAX);
        float effectiveFriction = friction + (softness * FRICTION_SOFTNESS_BOOST) + pitchMarkGrip;
        float gripImpulse = surfaceVel * effectiveFriction * normalGrip;

        // Decoupled spin interactions:
        // effectiveSpinBrake  — how hard backspin grabs and slows the tangential velocity on bounce
        // effectiveSpinConsume — how much spin is consumed in the process (kept low to preserve backspin for rolling)
        // Both are suppressed on sticky surfaces (sand/mud) via stickinessInverse.
        float effectiveSpinBrake   = SPIN_BRAKE_RATIO   * stickinessInverse;
        float effectiveSpinConsume = SPIN_CONSUME_RATIO * stickinessInverse;

        // Coulomb cap: friction impulse ≤ μ × normal_impulse. Prevents high-spin shallow shots
        // from grabbing too hard — the normal force (proportional to absVDotN) limits grip.
        float gripLimit = effectiveFriction * absVDotN * GRIP_LIMIT_SCALE;

        float gripImpulseRaw = gripImpulse;
        boolean coulombCapped = gripImpulse > gripLimit;
        gripImpulse = Math.min(gripImpulse, gripLimit);

        float preSpinMag = spin.len();
        tangent.mulAdd(tanDir, -gripImpulse * effectiveSpinBrake);    // spin brakes ball strongly
        spin.mulAdd(sideDir, gripImpulse * effectiveSpinConsume / BALL_RADIUS); // but consumes little spin

        float energyRetention = MathUtils.lerp(MAX_ENERGY_RETAINED, MIN_ENERGY_RETAINED, softness) * contactAbsorption;
        // Spin is additionally killed on sticky surfaces: ball sinks in and spin is eaten.
        // Green: 0.932, Fairway: 0.894, Sand: 0.067, Mud: 0.051
        float spinRetention = energyRetention * stickinessInverse;

        String capNote = coulombCapped ? " [COULOMB-CAP]" : "";
        Gdx.app.log("BOUNCE/" + label, String.format(
            "TAN  surfVel=%+.2f stickInv=%.3f | pitchBase=%.3f pitchGrip=%.3f | effFric=%.3f normalGrip=%.3f",
            surfaceVel, stickinessInverse, pitchMarkBase, pitchMarkGrip, effectiveFriction, normalGrip));
        Gdx.app.log("BOUNCE/" + label, String.format(
            "TAN  gripRaw=%.3f coulombLim=%.3f → used=%.3f%s | spinBrake=%.3f spinConsume=%.3f tanRet=%.3f spinRet=%.3f preSpinMag=%.1f",
            gripImpulseRaw, gripLimit, gripImpulse, capNote,
            effectiveSpinBrake, effectiveSpinConsume, energyRetention, spinRetention, preSpinMag));

        tangent.scl(energyRetention);
        spin.scl(spinRetention);
    }

    public static void resolveRollingSpin(Vector3 velocity, Vector3 spin, Vector3 normal, Terrain.TerrainType type, float delta) {
        // --- Contact-point slip ---
        // v_contact = v_tan + ω × (-normal·R) = v_tan - (spin × normal)·R
        // (normal component of velocity cancels at contact, so use full velocity here)
        //
        // temp  = spin × normal
        temp.set(spin).crs(normal);
        // slip vector (scalar components to avoid aliasing temp/temp2)
        float slipX = velocity.x - temp.x * BALL_RADIUS;
        float slipY = velocity.y - temp.y * BALL_RADIUS;
        float slipZ = velocity.z - temp.z * BALL_RADIUS;
        // Remove normal component from slip so we only act tangentially
        float slipDotN = slipX * normal.x + slipY * normal.y + slipZ * normal.z;
        slipX -= slipDotN * normal.x;
        slipY -= slipDotN * normal.y;
        slipZ -= slipDotN * normal.z;
        float slipLen = q((float) Math.sqrt(slipX * slipX + slipY * slipY + slipZ * slipZ));

        if (slipLen < 0.001f) {
            // Pure rolling: no slip to correct. Spin decay is handled in Ball.java alongside
            // getRollingFriction so both velocity and spin always decay together.
            return;
        }

        // Friction rate: how strongly the surface corrects the slip per frame
        float frictionRate = MathUtils.clamp(type.kineticFriction * 8.0f * delta, 0f, 1f);

        // "Dynamo" model: spin drives velocity strongly but is barely consumed doing so.
        // velocityCoupling — how hard spin pushes the ball (high = strong reversal force)
        // spinDecayFraction — what fraction of the normal angular correction actually eats the spin
        //                     (near-zero = spin acts like a flywheel, persists through rolling)
        float velocityCoupling = 0.5f;   // how hard spin drives velocity during rolling; keep low to avoid spin dominating roll-out
        float spinDecayFraction = 3.0f;  // how fast spin is consumed during rolling

        float preVelLen = q(velocity.len());
        float preSpinMag = q(spin.len());

        velocity.x -= slipX * frictionRate * velocityCoupling;
        velocity.y -= slipY * frictionRate * velocityCoupling;
        velocity.z -= slipZ * frictionRate * velocityCoupling;

        // Angular correction: normal × slip drives spin toward pure rolling, but only at spinDecayFraction rate
        temp.set(normal.x, normal.y, normal.z);
        temp2.set(slipX, slipY, slipZ);
        temp.crs(temp2); // normal × slip
        spin.mulAdd(temp, frictionRate * spinDecayFraction / BALL_RADIUS);

        Gdx.app.log("ROLL/" + type.name(), String.format(
            "slip=%.3f frRate=%.4f | velΔ=%+.3f spinΔ=%+.2f | vel=%.3f spin=%.2f",
            slipLen, frictionRate, q(velocity.len()) - preVelLen, q(spin.len()) - preSpinMag,
            q(velocity.len()), q(spin.len())));
    }

    /**
     * Landing impulse: consumes contact-point slip in one physically-correct shot at the
     * bounce→roll transition, using the actual impact normal impulse as the Coulomb budget.
     *
     * During a bounce the normal force is orders of magnitude larger than body weight, giving
     * a correspondingly large friction budget. This is what allows a well-struck backspin shot
     * to reverse direction on landing — the grip budget from the impact is enormous compared to
     * what rolling friction could ever provide. By applying this impulse here, resolveRollingSpin
     * inherits only the residual slip and can proceed smoothly rather than jerking the ball.
     *
     * Solid-sphere coupling (non-negotiable from angular impulse-momentum):
     *   Δv_tan = -J_t            (oppose the slip)
     *   Δω     = (5/2) × J_t / r (same impulse, rigid-body ratio)
     * This means spin and velocity changes are proportional — there is no independent tuning.
     *
     * Terrain softness matters here: a soft green deforms on impact (pitch mark), giving more
     * grab than a firmer fairway. Sand/mud are suppressed by stickinessInverse (ball plugs).
     *
     * @param normalImpulse  J_n per unit mass = absVDotN × (1 + restitution), stored at bounce
     */
    public static void applyLandingImpulse(Vector3 velocity, Vector3 spin, Vector3 normal,
                                            float normalImpulse, float kineticFriction,
                                            float softness, float rollingResistance, String label) {
        // Contact-point slip — identical derivation to resolveRollingSpin
        temp.set(spin).crs(normal);
        float slipX = velocity.x - temp.x * BALL_RADIUS;
        float slipY = velocity.y - temp.y * BALL_RADIUS;
        float slipZ = velocity.z - temp.z * BALL_RADIUS;
        // Remove normal component: act tangentially only
        float slipDotN = slipX * normal.x + slipY * normal.y + slipZ * normal.z;
        slipX -= slipDotN * normal.x;
        slipY -= slipDotN * normal.y;
        slipZ -= slipDotN * normal.z;
        float slipLen = q((float) Math.sqrt(slipX * slipX + slipY * slipY + slipZ * slipZ));

        if (slipLen < 0.001f) {
            Gdx.app.log("LAND_IMP/" + label, "skip — already at pure rolling");
            return;
        }

        float invSlip = 1f / slipLen;
        float sdX = q(slipX * invSlip), sdY = q(slipY * invSlip), sdZ = q(slipZ * invSlip);

        // Impulse to reach pure rolling for a solid sphere: J_t_pure = (2/7) × |slip|
        // Derived from: v - ωr = 0 after impulse J, with Δv = J/m and Δω = (5/2)J/(mr).
        float jPure = (2f / 7f) * slipLen;

        // Effective friction: same as resolveTangentialBounce — kinetic base + softness boost
        // + pitch-mark grab (soft terrain deforms on impact, gripping the ball harder).
        // stickinessInverse suppresses this on sand/mud where the ball plugs rather than grabs.
        float stickinessInverse = 1f / (1f + rollingResistance);
        float pitchMarkBase = Math.min(normalImpulse / 18f, 1.0f)
                            * MathUtils.clamp(slipLen / 10f, 0.2f, 1.0f);
        float pitchMarkGrip = pitchMarkBase * softness * stickinessInverse * PITCH_MARK_SCALE;
        float effectiveFriction = kineticFriction + (softness * FRICTION_SOFTNESS_BOOST) + pitchMarkGrip;

        // Coulomb cap: tangential impulse ≤ μ × normal impulse
        float jMax = effectiveFriction * normalImpulse;
        float jT = Math.min(jPure, jMax);
        boolean coulombCapped = jPure > jMax;

        float preVelLen = q(velocity.len());
        float preSpinMag = q(spin.len());

        // Apply to velocity: impulse opposes the slip direction
        velocity.x -= jT * sdX;
        velocity.y -= jT * sdY;
        velocity.z -= jT * sdZ;

        // Apply to spin: (5/2) × jT / r  in direction (normal × slipDir)
        // This is the rigid-body coupling from angular impulse-momentum — not independently tunable.
        float spinScale = q((5f / 2f) * jT / BALL_RADIUS);
        float nxsdX = q(normal.y * sdZ - normal.z * sdY);
        float nxsdY = q(normal.z * sdX - normal.x * sdZ);
        float nxsdZ = q(normal.x * sdY - normal.y * sdX);
        spin.x += spinScale * nxsdX;
        spin.y += spinScale * nxsdY;
        spin.z += spinScale * nxsdZ;

        float postVelLen = q(velocity.len());
        float postSpinMag = q(spin.len());

        Gdx.app.log("LAND_IMP/" + label, String.format(
            "normalImp=%.3f slip=%.3f | jPure=%.3f jMax=%.3f → jT=%.3f%s | effFric=%.3f pitchGrip=%.3f",
            normalImpulse, slipLen, jPure, jMax, jT, coulombCapped ? " [COULOMB]" : "",
            effectiveFriction, pitchMarkGrip));
        Gdx.app.log("LAND_IMP/" + label, String.format(
            "vel %.3f→%.3f (Δ%+.3f)  spin %.2f→%.2f (Δ%+.2f)",
            preVelLen, postVelLen, postVelLen - preVelLen,
            preSpinMag, postSpinMag, postSpinMag - preSpinMag));
    }

    public static boolean handleMonolithCollision(Vector3 pos, Vector3 vel, Vector3 spin, Vector3 mPos, float mW, float mH, float mD, float mRot) {
        temp.set(pos).sub(mPos);
        if (mRot != 0) temp.rotate(Vector3.Y, -mRot);
        float closestX = MathUtils.clamp(temp.x, -mW / 2f, mW / 2f);
        float closestY = MathUtils.clamp(temp.y, 0, mH);
        float closestZ = MathUtils.clamp(temp.z, -mD / 2f, mD / 2f);
        float distSq = temp.dst2(closestX, closestY, closestZ);

        if (distSq < BALL_RADIUS * BALL_RADIUS) {
            temp2.set(temp.x - closestX, temp.y - closestY, temp.z - closestZ).nor();
            temp2.set(q(temp2.x), q(temp2.y), q(temp2.z));
            if (temp2.len() < 0.01f) temp2.set(vel).rotate(Vector3.Y, -mRot).scl(-1).nor();
            if (mRot != 0) temp2.rotate(Vector3.Y, mRot);
            // Top surface — getBuildingTopY() + handleTerrainPhysics() owns this contact.
            if (temp2.y > 0.9f) return false;
            if (vel.dot(temp2) < 0) {
                vel.set(calculateBounceWithSpin(vel, temp2, spin, 0.45f, 0.3f, 0.05f, 0f, 1.0f, "MONOLITH"));
            }
            pos.add(temp.set(temp2).scl(BALL_RADIUS - q((float) Math.sqrt(distSq)) + 0.01f));
            return true;
        }
        return false;
    }

    public static boolean handleFlagPoleCollision(Vector3 pos, Vector3 vel, Vector3 spin,
                                                   Vector3 poleBase, float poleRadius, float poleHeight) {
        float dx = pos.x - poleBase.x;
        float dz = pos.z - poleBase.z;
        float combinedRadius = BALL_RADIUS + poleRadius;
        if (dx * dx + dz * dz >= combinedRadius * combinedRadius) return false;
        if (pos.y < poleBase.y || pos.y > poleBase.y + poleHeight) return false;

        temp.set(dx, 0, dz).nor();
        temp.set(q(temp.x), q(temp.y), q(temp.z));
        if (vel.dot(temp) >= 0) return false; // Already separating

        float overlap = combinedRadius - q((float) Math.sqrt(dx * dx + dz * dz));
        vel.set(calculateBounceWithSpin(vel, temp, spin, 0.28f, 0.15f, 0.0f, 0f, 1.0f, "FLAGPOLE"));
        pos.add(temp.scl(overlap + 0.01f));
        return true;
    }

    /**
     * Applies drag and probabilistic deflection while the ball is inside foliage.
     * @return the ball speed at the moment of deflection (for twig-snap volume scaling), or 0 if no deflection fired.
     */
    public static float applyFoliagePhysics(Vector3 vel, Vector3 spin, float delta,
                                           float dragLin, float dragSqu, float deflectChance, float deflectMag, Random deterministicRandom) {
        float speed = vel.len();
        if (speed < 0.1f) return 0f;
        vel.scl(Math.max(0, 1 - (dragLin + dragSqu * speed) * delta));
        spin.scl(0.8f);

        float chance = 1.0f - (float) Math.pow(1.0f - deflectChance, speed * delta);
        if (deterministicRandom.nextFloat() < chance) {
            float rx = (deterministicRandom.nextFloat() * 2 - 1) * deflectMag;
            float ry = (deterministicRandom.nextFloat() * 2 - 1) * deflectMag;
            float rz = (deterministicRandom.nextFloat() * 2 - 1) * deflectMag;
            vel.rotate(Vector3.X, rx).rotate(Vector3.Y, ry).rotate(Vector3.Z, rz).scl(0.95f);
            return speed;
        }
        return 0f;
    }

    public static boolean isWallCollision(Vector3 normal, float steepnessThreshold) {
        return (q((float) Math.acos(normal.y)) * MathUtils.radiansToDegrees) > steepnessThreshold;
    }
}