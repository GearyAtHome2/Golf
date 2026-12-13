package com.gearygolf.golf.gameManagers;

import com.badlogic.gdx.Gdx;
import com.badlogic.gdx.math.Vector3;
import com.gearygolf.golf.Club;
import com.gearygolf.golf.ball.Ball;

/**
 * Debug tool: fires a perfect shot at natural attack angle for every non-putter club
 * and logs carry distances. Triggered by holding MAX for 2 seconds in PRACTICE_RANGE.
 *
 * Usage: hold MAX button for 2s → test runs automatically → read CARRY_TEST tag in logcat.
 * A formatted summary table is printed at the end under the CARRY_TEST tag.
 */
public class CarryTestRunner {

    public interface Host {
        void setClub(Club club);
        void requestShot();
    }

    private static final Club[] TEST_CLUBS;
    static {
        Club[] all = Club.values();
        int n = 0;
        for (Club c : all) if (c != Club.PUTTER) n++;
        TEST_CLUBS = new Club[n];
        int i = 0;
        for (Club c : all) if (c != Club.PUTTER) TEST_CLUBS[i++] = c;
    }

    private enum Phase { IDLE, AWAITING_RESET, PREPARE, FIRING, IN_FLIGHT }

    private Phase phase = Phase.IDLE;
    private final Host host;
    private int clubIdx = 0;
    private float timer = 0f;
    private boolean wasInFlight = false;

    // Summary tracking
    private final float[] carryResults = new float[TEST_CLUBS.length];
    private float peakDist = 0f;
    private Vector3 teePos = new Vector3();

    public CarryTestRunner(Host host) {
        this.host = host;
    }

    public boolean isRunning() { return phase != Phase.IDLE; }

    /** Call when long-press MAX detected in PRACTICE_RANGE. ball must be stationary at tee. */
    public void start(Ball ball) {
        if (phase != Phase.IDLE) return;
        teePos.set(ball.getPosition());
        Gdx.app.log("CARRY_TEST", "=== CARRY TEST STARTED — waiting for current shot to land ===");
        clubIdx = 0;
        wasInFlight = false;
        timer = 1.0f; // brief settle after shotController.reset() before firing first club
        phase = Phase.AWAITING_RESET;
    }

    /**
     * Call every frame from GolfGame when in PRACTICE_RANGE.
     * ball is the CURRENT ball reference (may change after practice-range reset).
     */
    public void update(float delta, Ball ball) {
        if (phase == Phase.IDLE) return;

        boolean stationary = ball.getState() == Ball.State.STATIONARY;
        boolean inFlight   = !stationary;

        switch (phase) {
            case AWAITING_RESET:
                timer -= delta;
                if (timer <= 0f && stationary) {
                    // Ball is at rest (reset at tee). Set up next club and prepare to fire.
                    host.setClub(TEST_CLUBS[clubIdx]);
                    Gdx.app.log("CARRY_TEST", String.format(
                        "[%d/%d] Preparing %s ...", clubIdx + 1, TEST_CLUBS.length, TEST_CLUBS[clubIdx].name));
                    peakDist = 0f;
                    timer = 1.5f; // let camera finish lerping to rest before firing
                    phase = Phase.PREPARE;
                }
                break;

            case PREPARE:
                timer -= delta;
                if (timer <= 0f) {
                    phase = Phase.FIRING;
                }
                break;

            case FIRING:
                wasInFlight = false;
                peakDist = 0f;
                host.requestShot();
                phase = Phase.IN_FLIGHT;
                break;

            case IN_FLIGHT:
                if (inFlight) {
                    wasInFlight = true;
                    float dx = ball.getPosition().x - teePos.x;
                    float dz = ball.getPosition().z - teePos.z;
                    float dist = (float) Math.sqrt(dx * dx + dz * dz);
                    if (dist > peakDist) peakDist = dist;
                }
                if (wasInFlight && stationary) {
                    // Ball landed. Record carry and advance.
                    carryResults[clubIdx] = peakDist;
                    Gdx.app.log("CARRY_TEST", String.format(
                        "[%d/%d] %s — carry ~%.1f yd (see TRAJ LAND carry= for precise value)",
                        clubIdx + 1, TEST_CLUBS.length, TEST_CLUBS[clubIdx].name, peakDist));
                    clubIdx++;
                    if (clubIdx >= TEST_CLUBS.length) {
                        logSummary();
                        phase = Phase.IDLE;
                    } else {
                        // Wait for practice-range auto-reset AND camera lerp to settle
                        timer = 4.0f;
                        phase = Phase.AWAITING_RESET;
                    }
                }
                break;
        }
    }

    private void logSummary() {
        Gdx.app.log("CARRY_TEST", "=== CARRY TEST COMPLETE ===");
        Gdx.app.log("CARRY_TEST", String.format("%-18s  %6s", "Club", "Carry"));
        Gdx.app.log("CARRY_TEST", "---------------------------");
        for (int i = 0; i < TEST_CLUBS.length; i++) {
            Gdx.app.log("CARRY_TEST", String.format("%-18s  %5.1f yd",
                TEST_CLUBS[i].name, carryResults[i]));
        }
        Gdx.app.log("CARRY_TEST", "=== END (use TRAJ LAND logs for precise carry values) ===");
    }
}
