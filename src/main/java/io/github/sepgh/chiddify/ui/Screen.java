package io.github.sepgh.chiddify.ui;

import dev.tamboui.layout.Rect;
import java.util.List;

/** One of the numbered screens. */
interface Screen {
    String title();

    /** A shorter title for a narrow terminal. */
    default String brief() {
        return title();
    }

    void render(Canvas canvas, Rect area);

    List<Action> actions();

    /** The user came here. */
    default void shown() {}

    /** Moving in a list, and typing a search. Asked before the actions. */
    default boolean key(String key) {
        return false;
    }

    /** @return whether text goes into a search field now, so that letters are not commands */
    default boolean typing() {
        return false;
    }

    default void paste(String text) {}

    default void scroll(int by) {}
}
