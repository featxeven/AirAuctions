package com.ftxeven.airauctions.core.gui.config;

// the client's dialog screen, in its pixels
public final class DialogMetrics {

    public static final int MAX_WIDTH = 1024; // of a body entry, an input or a button
    public static final int MAX_ITEM_SIZE = 256;
    public static final int MAX_INPUT_HEIGHT = 512;
    public static final int MAX_STACK = 99;

    public static final int LINE = 9; // of text, and so a hitbox glyph's height
    public static final int SLOT = 16; // an item body
    public static final int TEXT_PADDING = 4; // around a body's text
    public static final int BODY_SPACING = 10;
    public static final int OBJECT_WIDTH = 8; // <head:...> and <sprite:...>

    // the room a canvas body has past its canvas, which keeps the client from wrapping a line
    public static final int WRAP_SLACK = 18;
    public static final int MAX_CANVAS_WIDTH = MAX_WIDTH - WRAP_SLACK;

    private DialogMetrics() {
    }
}