package com.gearygolf.golf.flow;

/**
 * Top-level enum for the game's major UI/play states.
 * Extracted from GolfGame so that coordinator classes in other packages can reference it.
 */
public enum GameState {
    LOGIN, START, LOADING,
    PLAYING, COMPETITIVE, PRACTICE_RANGE, PUTTING_GREEN,
    PAUSED, INSTRUCTIONS, CAMERA_CONFIG,
    DETERM_TEST, MULTIPLAYER_LOBBY,
    SOUND_SETTINGS, PROFILE_SCREEN, RANK_INFO,
    SHOT_REPLAY,
    ROGUE_GAUNTLET,
    ROGUE_RUN_OVER
}
