package com.emvenhance.vendor.pax;

import android.view.View;
import android.view.ViewGroup;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Parses the custom PIN pad layout (app: res/layout/general_input_dialog.xml): every view whose
 * android:tag is a PED key value becomes one entry of the map that
 * {@code IPed.setKeyBoardLayout(landscape, LinkedHashMap<View, String>)} takes.
 *
 * <p>NOT CONFIRMED by PAX docs: the exact key value names the PED accepts for the function
 * keys. They are in one place ({@link #FUNCTION_KEYS}) so the PAX doc / demo fixes them in one
 * line. Digits are "0"–"9".
 */
final class CustomPinPadLayout {

    /** Function keys as they are tagged in the XML → the value the PED expects (TO CONFIRM). */
    static final Map<String, String> FUNCTION_KEYS = new LinkedHashMap<>();

    static {
        // Also the order they are handed to the PED in, after the digits (ENTER last).
        FUNCTION_KEYS.put("CANCEL", "CANCEL");  // TO CONFIRM with the NeptuneLite doc
        FUNCTION_KEYS.put("CLEAR", "CLEAR");    // TO CONFIRM
        FUNCTION_KEYS.put("BACKSPACE", "BACKSPACE"); // TO CONFIRM — may not exist on the PED (then: untag the key)
        FUNCTION_KEYS.put("ENTER", "ENTER");    // TO CONFIRM
    }

    /**
     * The order the keys are handed to the PED in: digits 1–9 then 0, then the function keys
     * in {@link #FUNCTION_KEYS} order. Set by key value, not by where the key sits in the XML,
     * so the layout can move keys around on any screen without changing what the PED gets.
     * Whether the PED reads the map by position is NOT CONFIRMED — the order is a device test.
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
            String pedValue = DIGITS.contains(name) ? name : FUNCTION_KEYS.get(name);
            for (Map.Entry<View, String> key : found.entrySet()) {
                if (key.getValue().equals(pedValue)) {
                    ordered.put(key.getKey(), key.getValue());
                }
            }
        }
        return ordered;
    }

    private static void collect(View view, LinkedHashMap<View, String> keys, Set<String> seen) {
        Object tag = view.getTag();
        if (tag instanceof String) {
            String name = (String) tag;
            String pedValue = DIGITS.contains(name) ? name : FUNCTION_KEYS.get(name);
            if (pedValue == null) {
                throw new IllegalStateException("Unknown PIN pad key tag \"" + name + "\"");
            }
            if (!seen.add(name)) {
                throw new IllegalStateException("PIN pad key \"" + name + "\" appears twice");
            }
            if (view.getWidth() == 0 || view.getHeight() == 0) {
                throw new IllegalStateException("PIN pad key \"" + name + "\" has no size yet — parse after layout");
            }
            keys.put(view, pedValue);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collect(group.getChildAt(i), keys, seen);
            }
        }
    }
}
