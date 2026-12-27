package io.github.sepgh.chiddify.ui;

/**
 * Something the user can do now. The bottom line, the help, the palette and the keyboard all use the same list, so
 * they cannot disagree.
 *
 * @param key the key as the user reads it, such as "Enter" or "t", or "" for the palette only
 * @param hint the short text for the bottom line, or "" to leave it out there
 */
record Action(String key, String hint, String name, Runnable run) {}
