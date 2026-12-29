package com.emvenhance.vendor.pax;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.os.ConditionVariable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.TextView;
import androidx.annotation.Nullable;
import com.emvenhance.core.cardholder.AbstractPinPadBehavior;
import com.emvenhance.core.cardholder.PinKey;
import com.emvenhance.core.cardholder.PinPadLayout;
import com.emvenhance.emvflow.pin.IPinTask;
import com.pax.commonlib.application.ActivityStack;
import com.pax.commonlib.application.BaseApplication;
import com.pax.bizlib.ped.PedHelper;
import com.pax.commonlib.utils.LogUtils;
import com.pax.dal.exceptions.PedDevException;
import com.pax.emvservice.emv.pin.PinService;
import com.pax.emvservice.export.pin.PinInputCallback;
import java.util.LinkedHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

final class PaxPinPad extends AbstractPinPadBehavior
        implements IPinTask.PinCallback, PinInputCallback.NormalCallback {

    private final String title;
    /** The transaction amount in minor units; ≤ 0 hides the amount lines. */
    private final long amountMinor;
    @Nullable
    private Dialog dialog;
    @Nullable
    private TextView dots;

    private static final String TAG = "PaxPinPad";

    PaxPinPad(String title, long amountMinor) {
        this.title = title;
        this.amountMinor = amountMinor;
    }

    /**
     * Shows the pad and returns once it is up — and, with the custom layout, once its keys are
     * handed to the PED — so the PIN entry that follows (getPinBlock / the kernel's
     * verifyPlainPin) finds them. Called on the kernel's thread, never the UI thread.
     */
    @Override
    public void showForOnlinePin() {
        showAndWait();
    }

    @Override
    public void showForOfflinePin() {
        showAndWait();
    }

    /**
     * Blocks the kernel's thread — so nothing calls the PED (getPinBlock / verifyPlainPin) —
     * until the pad is fully drawn and, with the custom layout, its keys are with the PED. On a
     * timeout the custom hand-off is abandoned: a late setKeyBoardLayout must not race the PIN
     * entry the kernel starts next; the pad falls back to the PED's own keyboard.
     */
    private void showAndWait() {
        ConditionVariable cv = new ConditionVariable();
        BaseApplication.postOnUiThread(() -> show(cv::open));
        if (!cv.block(SHOW_TIMEOUT_MS)) {
            abandoned.set(true);
            LogUtils.w(TAG, "PIN pad not ready within " + SHOW_TIMEOUT_MS
                    + " ms — custom keys abandoned, the PED's own keyboard");
        }
    }

    /** Set when the kernel stopped waiting: the custom keys are no longer handed to the PED. */
    private final AtomicBoolean abandoned = new AtomicBoolean();

    private static final long SHOW_TIMEOUT_MS = 5_000L;

    /** UI thread. {@code ready} runs once the pad is up (custom: after the PED took its keys). */
    private void show(Runnable ready) {
        Activity activity = ActivityStack.getInstance().top();
        if (activity == null || activity.isFinishing()) {
            ready.run();
            return;
        }
        int layout = PinPadLayout.get();
        if (layout == 0) {
            layout = R.layout.general_input_dialog; // the pad shipped with this module
        }
        if (showCustom(activity, layout, ready)) {
            return;
        }
        showSimple(activity);
        ready.run();
    }

    /** Today's pad: a dialog with the dots; the PED draws its own keyboard. */
    private void showSimple(Activity activity) {
        dots = new TextView(activity);
        dots.setTextSize(28);
        dots.setPadding(64, 48, 64, 48);
        dialog = new AlertDialog.Builder(activity)
                .setTitle(title)
                .setView(dots)
                .setCancelable(false)
                .create();
        dialog.show();
    }

    /**
     * The PIN pad layout (vendor-pax's own, or the app's override via core's
     * {@link PinPadLayout}), full screen. After the first layout pass
     * its tagged keys go to the PED ({@code setKeyBoardLayout}); the PED then reads the touches
     * on them, no digit reaches the app. Any failure falls back to {@link #showSimple}.
     *
     * <p>NOT CONFIRMED by PAX docs: the key value names ({@link CustomPinPadLayout}), the
     * meaning of the bytes setKeyBoardLayout returns, and that it must come before getPinBlock.
     *
     * @return false when the layout could not even be shown (the caller shows the simple pad)
     */
    private boolean showCustom(Activity activity, int layout, Runnable ready) {
        Dialog custom;
        View pad;
        try {
            pad = LayoutInflater.from(activity).inflate(layout, null);
            custom = new Dialog(activity, android.R.style.Theme_DeviceDefault_Light_NoActionBar_Fullscreen);
            custom.setContentView(pad);
            custom.setCancelable(false);
            fillCustom(activity, pad);
            pad.setOnTouchListener((v, event) -> {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    LogUtils.i(TAG, "custom PIN pad: the app got a touch — the PED is not taking it");
                }
                return false;
            });
            custom.show();
        } catch (RuntimeException e) {
            LogUtils.e(TAG, "custom PIN pad layout not shown — the PED's own keyboard instead", e);
            return false;
        }
        dialog = custom;
        long shownAt = SystemClock.elapsedRealtime();
        whenFullyDrawn(pad, () -> handKeysToPed(activity, custom, pad, ready, shownAt));
        return true;
    }

    /**
     * UI thread, once the pad is fully drawn: its keys to the PED, then the kernel may go on.
     * Falls back to the simple pad (the PED's own keyboard) on any failure, or when the kernel
     * already stopped waiting.
     */
    private void handKeysToPed(Activity activity, Dialog custom, View pad, Runnable ready, long shownAt) {
        if (dialog != custom) {
            return;     // dismissed (PIN entry over) before it was drawn: nothing to hand over
        }
        if (abandoned.get()) {
            LogUtils.w(TAG, "custom PIN pad drawn after the kernel stopped waiting — not handed to the PED");
            custom.dismiss();
            showSimple(activity);
            return;
        }
        try {
            LinkedHashMap<View, String> keys = CustomPinPadLayout.parse(pad);
            logKeyGeometry(custom, pad, keys);
            // Fixed digits, as drawn: the PED was shuffling them on its own (it was never asked to).
            PedHelper.getPed().setKeyboardRandom(false);
            byte[] answer = PedHelper.getPed().setKeyBoardLayout(false, keys);
            PinService.useCustomKeyboard(true);
            LogUtils.i(TAG, "custom PIN pad drawn in " + (SystemClock.elapsedRealtime() - shownAt)
                    + " ms; " + keys.size() + " keys handed to the PED, it answered "
                    + (answer == null ? 0 : answer.length) + " bytes: " + hex(answer));
            labelDigitKeys(keys, answer);
        } catch (PedDevException | RuntimeException e) {
            LogUtils.e(TAG, "custom PIN pad refused — the PED's own keyboard instead", e);
            custom.dismiss();
            showSimple(activity);
        }
        ready.run();
    }

    /**
     * Diagnostic: what the PED is handed, in map order — each key's value and where it is on the
     * screen, plus the screen, the dialog window and the status bar. All read from the device at
     * run time (no fixed size assumed), so it shows on any screen height whether the PED's touch
     * areas line up with the keys drawn. Only the layout is logged, never a touch or a PIN digit.
     */
    private static void logKeyGeometry(Dialog custom, View pad, LinkedHashMap<View, String> keys) {
        android.util.DisplayMetrics screen = pad.getResources().getDisplayMetrics();
        android.graphics.Rect frame = new android.graphics.Rect();
        pad.getWindowVisibleDisplayFrame(frame);
        int statusBar = 0;
        int id = pad.getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (id > 0) {
            statusBar = pad.getResources().getDimensionPixelSize(id);
        }
        int[] at = new int[2];
        pad.getLocationOnScreen(at);
        View decor = custom.getWindow() == null ? null : custom.getWindow().getDecorView();
        int[] window = new int[2];
        if (decor != null) {
            decor.getLocationOnScreen(window);
        }
        StringBuilder out = new StringBuilder("PIN pad geometry: screen ")
                .append(screen.widthPixels).append('x').append(screen.heightPixels)
                .append(" density ").append(screen.density)
                .append(", status bar ").append(statusBar)
                .append(", visible frame ").append(frame.toShortString())
                .append(", dialog window at ").append(window[0]).append(',').append(window[1])
                .append(decor == null ? "" : " size " + decor.getWidth() + 'x' + decor.getHeight())
                .append(", pad at ").append(at[0]).append(',').append(at[1])
                .append(" size ").append(pad.getWidth()).append('x').append(pad.getHeight())
                .append("; keys in map order:");
        int i = 0;
        for (java.util.Map.Entry<View, String> key : keys.entrySet()) {
            View v = key.getKey();
            v.getLocationOnScreen(at);
            out.append("\n  #").append(i++).append(' ').append(key.getValue())
                    .append(" (tag ").append(v.getTag()).append(')')
                    .append(" at ").append(at[0]).append(',').append(at[1])
                    .append(" size ").append(v.getWidth()).append('x').append(v.getHeight())
                    .append(v.isShown() ? "" : " (not shown)");
        }
        LogUtils.i(TAG, out.toString());
    }

    /**
     * The PED's answer to setKeyBoardLayout looks like one value per digit key (10 bytes for 10
     * digit keys): taken here as the digit the PED gave each digit key, in the map's order — a
     * random keyboard the app must draw. Inference, not from a PAX document. The digits the
     * keys show are rewritten with them; with the plain order (1 2 3 … 0) nothing changes.
     * Only the key labels are logged, never a touch or a PIN digit.
     */
    private static void labelDigitKeys(LinkedHashMap<View, String> keys, @Nullable byte[] answer) {
        java.util.List<View> digitKeys = new java.util.ArrayList<>();
        for (java.util.Map.Entry<View, String> key : keys.entrySet()) {
            if (CustomPinPadLayout.NUM.equals(key.getValue())) {
                digitKeys.add(key.getKey());
            }
        }
        if (answer == null || answer.length != digitKeys.size()) {
            LogUtils.i(TAG, "PED answer is not one value per digit key — key labels left as drawn");
            return;
        }
        StringBuilder labels = new StringBuilder();
        for (byte b : answer) {
            int v = b & 0xFF;
            int digit = v >= '0' && v <= '9' ? v - '0' : v <= 9 ? v : -1;
            if (digit < 0) {
                LogUtils.i(TAG, "PED answer is not digits — key labels left as drawn");
                return;
            }
            labels.append(digit);
        }
        for (int i = 0; i < digitKeys.size(); i++) {
            TextView label = firstTextView(digitKeys.get(i));
            if (label != null) {
                label.setText(String.valueOf(labels.charAt(i)));
            }
        }
        LogUtils.i(TAG, "digit keys labelled from the PED's answer, in layout order: " + labels);
    }

    @Nullable
    private static TextView firstTextView(View view) {
        if (view instanceof TextView) {
            return (TextView) view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = firstTextView(group.getChildAt(i));
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static String hex(@Nullable byte[] bytes) {
        if (bytes == null) {
            return "null";
        }
        StringBuilder out = new StringBuilder();
        for (byte b : bytes) {
            out.append(String.format(java.util.Locale.US, "%02X", b & 0xFF));
        }
        return out.toString();
    }

    /**
     * Runs {@code action} once {@code root} is laid out with a size AND has drawn a frame:
     * OnGlobalLayoutListener (sizes and positions final) → OnDrawListener (the frame is being
     * drawn) → post (after that frame). The draw listener is removed in the post: removing it
     * inside onDraw is not allowed.
     */
    private static void whenFullyDrawn(View root, Runnable action) {
        root.getViewTreeObserver().addOnGlobalLayoutListener(new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                if (root.getWidth() == 0 || root.getHeight() == 0) {
                    return;
                }
                root.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                root.getViewTreeObserver().addOnDrawListener(new ViewTreeObserver.OnDrawListener() {
                    private boolean drawn;

                    @Override
                    public void onDraw() {
                        if (drawn) {
                            return;
                        }
                        drawn = true;
                        ViewTreeObserver.OnDrawListener self = this;
                        root.post(() -> {
                            root.getViewTreeObserver().removeOnDrawListener(self);
                            action.run();
                        });
                    }
                });
                root.invalidate();
            }
        });
    }

    /**
     * The prompt, the amount ("Base Amount" / "255.00", hidden when there is none) and the dots
     * in dialogContainer.
     */
    private void fillCustom(Activity activity, View pad) {
        TextView prompt = find(activity, pad, "pin_prompt");
        if (prompt != null) {
            prompt.setText(title);
        }
        TextView amountLabel = find(activity, pad, "dialog_title");
        TextView amount = find(activity, pad, "dialog_description");
        if (amountMinor > 0 && amount != null) {
            amount.setText(formatAmount(amountMinor));     // the label keeps the layout's text
        } else {
            hide(amountLabel);
            hide(amount);
        }
        View container = find(activity, pad, "dialogContainer");
        if (container instanceof ViewGroup) {
            dots = new TextView(activity);
            dots.setTextSize(28);
            dots.setGravity(Gravity.CENTER);
            ((ViewGroup) container).addView(dots, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
    }

    /** The layout's ids are the app's (its R is not visible here): looked up by name. */
    @Nullable
    @SuppressWarnings("unchecked")
    private static <T extends View> T find(Activity activity, View root, String idName) {
        int id = activity.getResources().getIdentifier(idName, "id", activity.getPackageName());
        return id == 0 ? null : (T) root.findViewById(id);
    }

    /** As the app's card screen (SearchCardFragment): 2 decimals, US grouping — 1,255.00. */
    static String formatAmount(long amountMinor) {
        java.text.NumberFormat format = java.text.NumberFormat.getNumberInstance(java.util.Locale.US);
        format.setMinimumFractionDigits(2);
        format.setMaximumFractionDigits(2);
        return format.format(amountMinor / 100.0);
    }

    private static void hide(@Nullable View view) {
        if (view != null) {
            view.setVisibility(View.GONE);
        }
    }

    @Override
    public void dismiss() {
        PinService.useCustomKeyboard(false);
        BaseApplication.postOnUiThread(() -> {
            Dialog shown = dialog;
            dialog = null;
            if (shown != null) {
                dismissSafely(shown::dismiss);
            }
        });
    }

    /**
     * Runs a dialog's dismiss and never lets it end the app. When the activity the pad was shown
     * over has already closed, Android has removed the window ("leaked window") and
     * Dialog.dismiss throws IllegalArgumentException (not attached to window manager) on the
     * main thread, which kills the host app's process.
     *
     * @return false when the window was already gone
     */
    static boolean dismissSafely(Runnable dismiss) {
        try {
            dismiss.run();
            return true;
        } catch (IllegalArgumentException e) {
            LogUtils.w(TAG, "PIN pad already gone with its activity: " + e.getMessage());
            return false;
        }
    }

    @Override
    protected void onDigitCountChanged(int count) {
        BaseApplication.postOnUiThread(() -> {
            if (dots == null) {
                return;
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < count; i++) {
                sb.append('●');
            }
            dots.setText(sb.toString());
        });
    }

    @Override
    public void onNoPinPad() {
        dismiss();
    }

    @Override
    public void onError(String reason) {
        LogUtils.w(TAG, "PIN entry error: " + reason);
        dismiss();
    }

    @Override
    public void onFinished() {
        dismiss();
    }

    @Override
    public void onCancelled() {
        dismiss();
    }

    @Override
    public void onTimedOut() {
        dismiss();
    }

    @Override
    public void keyEvent(PinInputCallback.EKeyCode key) {
        LogUtils.i(TAG, "key pressed: " + PinService.keyKind(key.name()));
        if (key == PinInputCallback.EKeyCode.KEY_CLEAR) {
            onKeyPressed(PinKey.CLEAR);
        } else if (key == PinInputCallback.EKeyCode.KEY_ENTER) {
            onKeyPressed(PinKey.ENTER);
        } else if (key == PinInputCallback.EKeyCode.KEY_CANCEL) {
            onKeyPressed(PinKey.CANCEL);
        } else {
            onKeyPressed(PinKey.INPUT);
        }
    }

    @Override
    public void onInput(int inputLen) {
        LogUtils.i(TAG, "PIN digits entered: " + inputLen);
        onDigitCountChanged(inputLen);
    }

    @Override
    public void onFinish() {
        LogUtils.i(TAG, "PIN entry finished (ENTER)");
        onFinished();
    }

    @Override
    public void onCancel() {
        LogUtils.i(TAG, "PIN entry cancelled");
        onCancelled();
    }

    @Override
    public void onTimeout() {
        LogUtils.i(TAG, "PIN entry timed out");
        onTimedOut();
    }
}
