package com.gearygolf.golf.gameManagers;

import com.gearygolf.golf.GameConfig;
import com.gearygolf.golf.hud.renderer.MainMenuRenderer.MenuState;
import com.gearygolf.golf.input.GameInputProcessor;
import com.gearygolf.golf.scoreBoard.CourseType;
import com.gearygolf.golf.scoreBoard.DailyStatusResolver;
import com.gearygolf.golf.scoreBoard.DailySubmissionCache;
import com.gearygolf.golf.session.CompetitiveSessions;
import com.gearygolf.golf.session.GameSession;
import com.gearygolf.golf.terrain.level.LevelData;
import com.gearygolf.golf.tutorial.TutorialPrefs;

public class MenuManager {
    private MenuState currentMenuState = MenuState.MAIN;
    private int menuSelection = 0;

    private com.gearygolf.golf.glamour.SoundManager soundManager;
    public void setSoundManager(com.gearygolf.golf.glamour.SoundManager sm) { this.soundManager = sm; }
    private int pendingMatchMode = 0;
    private LevelData.Archetype selectedArchetype = null;
    private int mapScrollOffset = 0;

    private static final int SCROLL_WINDOW = 8;
    private static final int MAP_SELECT_TOTAL = LevelData.Archetype.values().length + 1; // archetypes + BACK

    public void handleInput(GameInputProcessor input, MenuHandler callback, CompetitiveSessions sessions, DailySubmissionCache dailyCache) {
        int maxSelection = getMaxSelection();
        int oldSelection = menuSelection;

        if (input.isActionJustPressed(GameInputProcessor.Action.MENU_UP)) {
            do {
                menuSelection = (menuSelection - 1 + maxSelection) % maxSelection;
            } while (isSelectionLocked(sessions, dailyCache) && menuSelection != oldSelection);
            if (currentMenuState == MenuState.MAP_SELECT) adjustScrollOffset();
            if (menuSelection != oldSelection && soundManager != null) soundManager.playButtonDown();
        }

        if (input.isActionJustPressed(GameInputProcessor.Action.MENU_DOWN)) {
            do {
                menuSelection = (menuSelection + 1) % maxSelection;
            } while (isSelectionLocked(sessions, dailyCache) && menuSelection != oldSelection);
            if (currentMenuState == MenuState.MAP_SELECT) adjustScrollOffset();
            if (menuSelection != oldSelection && soundManager != null) soundManager.playButtonDown();
        }

        if (input.isActionJustPressed(GameInputProcessor.Action.CANCEL_MENU) && currentMenuState != MenuState.MAIN) {
            if (soundManager != null) soundManager.playButtonDown();
            handleBackNavigation();
            return;
        }

        if (input.isActionJustPressed(GameInputProcessor.Action.MENU_SELECT)) {
            processSelection(callback, sessions, dailyCache);
        }
    }

    private void adjustScrollOffset() {
        if (menuSelection < mapScrollOffset) {
            mapScrollOffset = menuSelection;
        } else if (menuSelection >= mapScrollOffset + SCROLL_WINDOW) {
            mapScrollOffset = menuSelection - SCROLL_WINDOW + 1;
        }
        mapScrollOffset = Math.max(0, Math.min(mapScrollOffset, MAP_SELECT_TOTAL - SCROLL_WINDOW));
    }

    public void handleExternalSelection(int index, MenuHandler callback, CompetitiveSessions sessions, DailySubmissionCache dailyCache) {
        this.menuSelection = index;
        processSelection(callback, sessions, dailyCache);
    }

    private void processSelection(MenuHandler callback, CompetitiveSessions sessions, DailySubmissionCache dailyCache) {
        if (isSelectionLocked(sessions, dailyCache)) return;
        if (soundManager != null) soundManager.playButtonUp();

        switch (currentMenuState) {
            case MAIN -> handleMain(callback);
            case PLAY_OPTIONS -> handlePlayOptions(callback);
            case MAP_SELECT -> handleMapSelect(callback);
            case EIGHTEEN_HOLES -> handleEighteen(callback, sessions);
            case DIFFICULTY_SELECT -> handleDifficulty(callback);
            case PRACTICE -> handlePractice(callback);
            case SETTINGS -> handleSettings(callback);
        }
    }

    private boolean isSelectionLocked(CompetitiveSessions sessions, DailySubmissionCache dailyCache) {
        if (currentMenuState == MenuState.EIGHTEEN_HOLES) {
            // 0=ROGUE GAUNTLET, 1=PLAY 18, 2=DAILY GAUNTLET (not locked yet), 3–7=daily modes, 8=BACK
            if (menuSelection == 3) return DailyStatusResolver.isEffectivelySubmitted(CourseType.HOLES_18,      sessions.daily18,   dailyCache);
            if (menuSelection == 4) return DailyStatusResolver.isEffectivelySubmitted(CourseType.HOLES_9,       sessions.daily9,    dailyCache);
            if (menuSelection == 5) return DailyStatusResolver.isEffectivelySubmitted(CourseType.HOLES_1_PAR3,  sessions.dailyPar3, dailyCache);
            if (menuSelection == 6) return DailyStatusResolver.isEffectivelySubmitted(CourseType.HOLES_1_PAR4,  sessions.dailyPar4, dailyCache);
            if (menuSelection == 7) return DailyStatusResolver.isEffectivelySubmitted(CourseType.HOLES_1_PAR5,  sessions.dailyPar5, dailyCache);
        }
        return false;
    }

    public void navigateBack() {
        if (currentMenuState != MenuState.MAIN) handleBackNavigation();
    }

    private void handleBackNavigation() {
        switch (currentMenuState) {
            case MAP_SELECT -> { currentMenuState = MenuState.PLAY_OPTIONS; menuSelection = 1; mapScrollOffset = 0; }
            case PLAY_OPTIONS -> { currentMenuState = MenuState.MAIN; menuSelection = 0; }
            case DIFFICULTY_SELECT -> { currentMenuState = MenuState.EIGHTEEN_HOLES; menuSelection = pendingMatchMode; }
            case SETTINGS -> { currentMenuState = MenuState.MAIN; menuSelection = 2; } // restore to SETTINGS position in main menu
            default -> { currentMenuState = MenuState.MAIN; menuSelection = 0; }
        }
    }

    private void handleMain(MenuHandler callback) {
        if (!TutorialPrefs.isComplete()) {
            // TUTORIAL(0) PLAY(1) COMPETITIVE(2) SETTINGS(3) PRACTICE(4) MULTIPLAYER(5) LOG OUT(6)
            switch (menuSelection) {
                case 0 -> callback.onStartTutorial();
                case 1 -> { currentMenuState = MenuState.PLAY_OPTIONS; menuSelection = 0; }
                case 2 -> { currentMenuState = MenuState.EIGHTEEN_HOLES; menuSelection = 0; }
                case 3 -> { currentMenuState = MenuState.SETTINGS; menuSelection = 0; }
                case 4 -> { currentMenuState = MenuState.PRACTICE; menuSelection = 0; }
                case 5 -> callback.onOpenMultiplayerLobby();
                case 6 -> callback.onLogout();
            }
        } else {
            // PLAY(0) COMPETITIVE(1) SETTINGS(2) PRACTICE(3) MULTIPLAYER(4) LOG OUT(5)
            switch (menuSelection) {
                case 0 -> { currentMenuState = MenuState.PLAY_OPTIONS; menuSelection = 0; }
                case 1 -> { currentMenuState = MenuState.EIGHTEEN_HOLES; menuSelection = 0; }
                case 2 -> { currentMenuState = MenuState.SETTINGS; menuSelection = 0; }
                case 3 -> { currentMenuState = MenuState.PRACTICE; menuSelection = 0; }
                case 4 -> callback.onOpenMultiplayerLobby();
                case 5 -> callback.onLogout();
            }
        }
    }

    private void handleSettings(MenuHandler callback) {
        // SOUND(0) INSTRUCTIONS(1) PROFILE(2) BACK(3)
        switch (menuSelection) {
            case 0 -> callback.onShowSoundSettings();
            case 1 -> callback.onShowInstructions();
            case 2 -> callback.onShowProfile();
            case 3 -> { currentMenuState = MenuState.MAIN; menuSelection = 2; }
        }
    }

    private void handlePlayOptions(MenuHandler callback) {
        switch (menuSelection) {
            case 0 -> callback.onStartQuickPlay();
            case 1 -> { currentMenuState = MenuState.MAP_SELECT; menuSelection = 0; mapScrollOffset = 0; }
            case 2 -> callback.onStartWithClipboardSeed();
            case 3 -> { currentMenuState = MenuState.MAIN; menuSelection = 0; }
        }
    }

    private void handleMapSelect(MenuHandler callback) {
        LevelData.Archetype[] archetypes = LevelData.Archetype.values();
        if (menuSelection < archetypes.length) {
            callback.onStartWithArchetype(archetypes[menuSelection]);
        } else {
            currentMenuState = MenuState.PLAY_OPTIONS;
            menuSelection = 1;
            mapScrollOffset = 0;
        }
    }

    private void handleEighteen(MenuHandler callback, CompetitiveSessions sessions) {
        // 0=ROGUE GAUNTLET, 1=PLAY/CONTINUE 18, 2=DAILY GAUNTLET, 3–7=existing dailies, 8=BACK
        switch (menuSelection) {
            case 0 -> callback.onSelectRogueGauntlet();
            case 1 -> callback.onSelectStandard18();
            case 2 -> callback.onSelectDailyGauntlet();
            case 3 -> handleDailySelect(callback, sessions != null ? sessions.daily18   : null, CourseType.HOLES_18,     callback::onSelectDaily18);
            case 4 -> handleDailySelect(callback, sessions != null ? sessions.daily9    : null, CourseType.HOLES_9,      callback::onSelectDaily9);
            case 5 -> handleDailySelect(callback, sessions != null ? sessions.dailyPar3 : null, CourseType.HOLES_1_PAR3, callback::onSelectDailyPar3);
            case 6 -> handleDailySelect(callback, sessions != null ? sessions.dailyPar4 : null, CourseType.HOLES_1_PAR4, callback::onSelectDailyPar4);
            case 7 -> handleDailySelect(callback, sessions != null ? sessions.dailyPar5 : null, CourseType.HOLES_1_PAR5, callback::onSelectDailyPar5);
            case 8 -> { currentMenuState = MenuState.MAIN; menuSelection = 1; }
        }
    }

    private void handleDailySelect(MenuHandler callback, GameSession session, CourseType type, Runnable normalStart) {
        if (session != null && session.isFinished() && !session.isSubmitted()) {
            callback.onResubmitDaily(type);
        } else {
            normalStart.run();
        }
    }

    private void handleDifficulty(MenuHandler callback) {
        int backIndex = GameConfig.Difficulty.values().length;
        if (menuSelection == backIndex) {
            handleBackNavigation();
        } else {
            callback.onDifficultyFinalized(GameConfig.Difficulty.values()[menuSelection], pendingMatchMode);
        }
    }

    private void handlePractice(MenuHandler callback) {
        if (TutorialPrefs.isComplete()) {
            // DRIVING RANGE(0) PUTTING GREEN(1) TUTORIAL(2) IMPORT SHOT(3) BACK(4)
            switch (menuSelection) {
                case 0 -> callback.onStartPracticeRange();
                case 1 -> callback.onStartPuttingGreen();
                case 2 -> callback.onStartTutorial();
                case 3 -> callback.onImportShot();
                case 4 -> { currentMenuState = MenuState.MAIN; menuSelection = 3; }
            }
        } else {
            // DRIVING RANGE(0) PUTTING GREEN(1) IMPORT SHOT(2) BACK(3)
            switch (menuSelection) {
                case 0 -> callback.onStartPracticeRange();
                case 1 -> callback.onStartPuttingGreen();
                case 2 -> callback.onImportShot();
                case 3 -> { currentMenuState = MenuState.MAIN; menuSelection = 4; }
            }
        }
    }

    private int getMaxSelection() {
        return switch (currentMenuState) {
            case MAIN -> TutorialPrefs.isComplete() ? 6 : 7;
            case PLAY_OPTIONS -> 4;
            case MAP_SELECT -> MAP_SELECT_TOTAL;
            case EIGHTEEN_HOLES -> 9;
            case PRACTICE -> TutorialPrefs.isComplete() ? 5 : 4;
            case DIFFICULTY_SELECT -> GameConfig.Difficulty.values().length + 1;
            case SETTINGS -> 4;
        };
    }

    public MenuState getCurrentMenuState() { return currentMenuState; }
    public int getMenuSelection() { return menuSelection; }
    public int getMapScrollOffset() { return mapScrollOffset; }
    public LevelData.Archetype getSelectedArchetype() { return selectedArchetype; }
    public void setSelectedArchetype(LevelData.Archetype arch) { this.selectedArchetype = arch; }
    public void setPendingMatchMode(int mode) { this.pendingMatchMode = mode; }
    public void setMenuState(MenuState state) { this.currentMenuState = state; }
    public void setMenuSelection(int selection) { this.menuSelection = selection; }

    public interface MenuHandler {
        void onStartQuickPlay();
        void onShowInstructions();
        void onStartWithClipboardSeed();
        void onStartWithArchetype(LevelData.Archetype archetype);
        void onSelectStandard18();
        void onSelectDaily18();
        void onSelectDaily9();
        void onSelectDailyPar3();
        void onSelectDailyPar4();
        void onSelectDailyPar5();
        void onDifficultyFinalized(GameConfig.Difficulty difficulty, int mode);
        void onStartPracticeRange();
        void onStartPuttingGreen();
        void onLogout();
        /** Launch the determinism self-test (auto-fires a shot twice and compares). */
        default void onStartDetermTest() {}
        /** Open the multiplayer lobby screen. */
        default void onOpenMultiplayerLobby() {}
        /** Called when a completed but unsubmitted daily session is selected from the menu. */
        default void onResubmitDaily(CourseType type) {}
        /** Launch the tutorial. */
        default void onStartTutorial() {}
        /** Open the sound settings overlay. */
        default void onShowSoundSettings() {}
        /** Open the player profile screen. */
        default void onShowProfile() {}
        /** Attempt to import a shot from the clipboard (from Practice submenu). */
        default void onImportShot() {}
        /** Start or resume a free Rogue Gauntlet run. */
        default void onSelectRogueGauntlet() {}
        /** Start or resume today's Daily Gauntlet run. */
        default void onSelectDailyGauntlet() {}
    }
}
