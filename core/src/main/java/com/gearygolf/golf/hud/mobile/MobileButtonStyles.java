package com.gearygolf.golf.hud.mobile;

import com.badlogic.gdx.graphics.Color;
import com.badlogic.gdx.graphics.g2d.BitmapFont;
import com.badlogic.gdx.scenes.scene2d.ui.*;
import com.badlogic.gdx.scenes.scene2d.utils.Drawable;
import com.gearygolf.golf.hud.UIUtils;

import static com.gearygolf.golf.hud.UIUtils.createRoundedRectDrawable;
import static com.gearygolf.golf.hud.mobile.MobileUIValues.*;

/** Pure style and skin factory — no listeners, no layout assembly. */
public final class MobileButtonStyles {

    private MobileButtonStyles() {}

    public static Skin buildSkin(BitmapFont font) {
        Skin skin = new Skin();
        skin.add("default", font);
        skin.add("white", createRoundedRectDrawable(Color.WHITE, 2), Drawable.class);
        skin.add("btnUp",    createRoundedRectDrawable(COLOR_BTN_UP,  RADIUS_STD), Drawable.class);
        skin.add("btnDown",  createRoundedRectDrawable(COLOR_BTN_DOWN, RADIUS_STD), Drawable.class);
        skin.add("hitUp",    createRoundedRectDrawable(COLOR_HIT_UP,  RADIUS_HIT), Drawable.class);
        skin.add("hitDown",  createRoundedRectDrawable(COLOR_HIT_DOWN, RADIUS_HIT), Drawable.class);
        skin.add("maxHitUp", createRoundedRectDrawable(COLOR_MAX_UP,  RADIUS_HIT), Drawable.class);
        skin.add("maxHitDown", createRoundedRectDrawable(COLOR_MAX_DOWN, RADIUS_HIT), Drawable.class);

        TextField.TextFieldStyle tfs = new TextField.TextFieldStyle();
        tfs.font = font;
        tfs.fontColor = Color.WHITE;
        tfs.background = createRoundedRectDrawable(new Color(0.15f, 0.15f, 0.15f, 0.9f), RADIUS_STD);
        tfs.cursor = skin.newDrawable("white", Color.GOLD);
        tfs.cursor.setMinWidth(2f);
        tfs.selection = skin.newDrawable("white", new Color(0.3f, 0.3f, 0.8f, 0.5f));
        skin.add("default", tfs);

        Window.WindowStyle ws = new Window.WindowStyle();
        ws.titleFont = font;
        ws.titleFontColor = Color.GOLD;
        ws.background = createRoundedRectDrawable(new Color(0.05f, 0.05f, 0.05f, 0.95f), RADIUS_STD);
        skin.add("default", ws);

        TextButton.TextButtonStyle defaultBtnStyle = new TextButton.TextButtonStyle();
        defaultBtnStyle.font = font;
        defaultBtnStyle.fontColor = Color.WHITE;
        defaultBtnStyle.up   = skin.getDrawable("btnUp");
        defaultBtnStyle.down = skin.getDrawable("btnDown");
        skin.add("default", defaultBtnStyle);

        Label.LabelStyle defaultLabelStyle = new Label.LabelStyle();
        defaultLabelStyle.font = font;
        defaultLabelStyle.fontColor = Color.WHITE;
        skin.add("default", defaultLabelStyle);

        skin.add("default", new ScrollPane.ScrollPaneStyle());
        return skin;
    }

    public static TextButton.TextButtonStyle baseStyle(BitmapFont font, Skin skin) {
        TextButton.TextButtonStyle style = new TextButton.TextButtonStyle();
        style.font = font;
        style.up = skin.getDrawable("btnUp");
        style.down = skin.getDrawable("btnDown");
        style.fontColor = Color.WHITE;
        return style;
    }

    public static TextButton.TextButtonStyle menuStyle(BitmapFont font) {
        TextButton.TextButtonStyle style = new TextButton.TextButtonStyle();
        style.font = font;
        style.fontColor = Color.WHITE;
        Color base = new Color(0.38f, 0.26f, 0.14f, 0.95f);
        style.up   = UIUtils.createRaisedButtonDrawable(base, RADIUS_STD, 5);
        style.down = createRoundedRectDrawable(new Color(0.20f, 0.14f, 0.07f, 1f), RADIUS_STD);
        return style;
    }
}
