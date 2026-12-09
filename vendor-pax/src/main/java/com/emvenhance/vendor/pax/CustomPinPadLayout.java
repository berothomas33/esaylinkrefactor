package com.emvenhance.vendor.pax;

import android.view.View;
import android.view.ViewGroup;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Parses the custom PIN pad layout (vendor-pax: res/layout/general_input_dialog.xml): every view whose
 * android:tag names a key becomes one entry of the map that
 * {@code IPed.setKeyBoardLayout(landscape, LinkedHashMap<View, String>)} takes.
 *
 * <p>Values as in PAX's NeptuneLite demo V4.26 (modules/ped/ViewActivity): every digit key is
 * {@code "NUM"} — the PED decides which digit each one is, by its place in the map, and answers
 * the digits as ASCII in that order for the app to draw — then {@code "ENTER"}, {@code "CLEAR"},
 * {@code "CANCEL"}. The PED has no backspace key; its CLEAR removes one digit. Digit presses
 * come back to the key listener as KEY_STAR.
 */
final class CustomPinPadLayout {

    /** The PED's value for every digit key (PAX demo). */
    static final String NUM = "NUM";

    /** Function keys as they are tagged in the XML → the PED's value, in the demo's order. */
    static final Map<String, String> FUNCTION_KEYS = new LinkedHashMap<>();

    static {
        FUNCTION_KEYS.put("ENTER", "ENTER");
        FUNCTION_KEYS.put("CLEAR", "CLEAR");
        FUNCTION_KEYS.put("CANCEL", "CANCEL");
    }

    /**
     * The order the keys are handed to the PED in, as in the demo: digits 1–9 then 0, then the
     * function keys in {@link #FUNCTION_KEYS} order. Set by tag, not by where the key sits in
     * the XML, so the layout can move keys around on any screen without changing what the PED
     * gets — and the PED's answer (one digit per digit key, in this order) labels the right key.
     */
    private static final java.util.List<String> PED_ORDER = new java.util.ArrayList<>(Arrays.asList(
            "1", "2", "3", "4", "5", "6", "7", "8", "9", "0"));

    static {
        PED_ORDER.addAll(FUNCTION_KEYS.keySet());
    }

    private static final Set<String> DIGITS =
            new HashSet<>(Arrays.asList("0", "1", "2", "3", "4", "5", "6", "7", "8", "9"));

    private CustomPinPadLayout() {
    }

    /**
     * Walks the inflated layout and maps every tagged key to its PED value, returned in
     * {@link #PED_ORDER} (not XML order).
     * Fails closed: an unknown tag, a duplicate key, a missing digit / ENTER, or a key that
     * has no size yet (call it after layout, e.g. in {@code View.post}) throws, so a broken
     * pad never reaches the PED.
     */
    static LinkedHashMap<View, String> parse(View root) {
        LinkedHashMap<View, String> found = new LinkedHashMap<>();
        Set<String> seen = new HashSet<>();
        collect(root, found, seen);

        for (String digit : DIGITS) {
            if (!seen.contains(digit)) {
                throw new IllegalStateException("PIN pad layout has no key \"" + digit + "\"");
            }
        }
        if (!seen.contains("ENTER")) {
            throw new IllegalStateException("PIN pad layout has no ENTER key");
        }
        return inPedOrder(found);
    }

    /** The same entries, reordered to {@link #PED_ORDER}; keys the layout has not got are skipped. */
    private static LinkedHashMap<View, String> inPedOrder(LinkedHashMap<View, String> found) {
        LinkedHashMap<View, String> ordered = new LinkedHashMap<>();
        for (String name : PED_ORDER) {
            for (Map.Entry<View, String> key : found.entrySet()) {
                if (key.getValue().equals(name)) {
                    ordered.put(key.getKey(), DIGITS.contains(name) ? NUM : FUNCTION_KEYS.get(name));
                }
            }
        }
        return ordered;
    }

    private static void collect(View view, LinkedHashMap<View, String> keys, Set<String> seen) {
        Object tag = view.getTag();
        if (tag instanceof String) {
            String name = (String) tag;
            if (!DIGITS.contains(name) && !FUNCTION_KEYS.containsKey(name)) {
                throw new IllegalStateException("Unknown PIN pad key tag \"" + name + "\"");
            }
            if (!seen.add(name)) {
                throw new IllegalStateException("PIN pad key \"" + name + "\" appears twice");
            }
            if (view.getWidth() == 0 || view.getHeight() == 0) {
                throw new IllegalStateException("PIN pad key \"" + name + "\" has no size yet — parse after layout");
            }
            keys.put(view, name);   // the tag; inPedOrder turns it into the PED's value
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collect(group.getChildAt(i), keys, seen);
            }
        }
    }
}
