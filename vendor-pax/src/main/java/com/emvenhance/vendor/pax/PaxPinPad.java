package com.emvenhance.vendor.pax;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.os.ConditionVariable;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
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
import com.pax.emvservice.export.pin.PinInputCallback;
import java.util.LinkedHashMap;

final class PaxPinPad extends AbstractPinPadBehavior
        implements IPinTask.PinCallback, PinInputCallback.NormalCallback {

    private final String title;
    @Nullable
    private Dialog dialog;
    @Nullable
    private TextView dots;

    private static final String TAG = "PaxPinPad";

    PaxPinPad(String title) {
        this.title = title;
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

    private void showAndWait() {
        ConditionVariable cv = new ConditionVariable();
        BaseApplication.getAppContext().runOnUiThread(() -> show(cv::open));
        if (!cv.block(SHOW_TIMEOUT_MS)) {
            LogUtils.w(TAG, "PIN pad not shown within " + SHOW_TIMEOUT_MS + " ms");
        }
    }

    private static final long SHOW_TIMEOUT_MS = 5_000L;

    /** UI thread. {@code ready} runs once the pad is up (custom: after the PED took its keys). */
    private void show(Runnable ready) {
        Activity activity = ActivityStack.getInstance().top();
        if (activity == null || activity.isFinishing()) {
            ready.run();
            return;
        }
        int layout = PinPadLayout.get();
        if (layout != 0 && showCustom(activity, layout, ready)) {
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
     * The app's layout (core's {@link PinPadLayout}), full screen. After the first layout pass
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
            custom.show();
        } catch (RuntimeException e) {
            LogUtils.e(TAG, "custom PIN pad layout not shown — the PED's own keyboard instead", e);
            return false;
        }
        dialog = custom;
        pad.post(() -> {
            try {
                LinkedHashMap<View, String> keys = CustomPinPadLayout.parse(pad);
                byte[] answer = PedHelper.getPed().setKeyBoardLayout(false, keys);
                LogUtils.i(TAG, "custom PIN pad: " + keys.size() + " keys handed to the PED, it answered "
                        + (answer == null ? 0 : answer.length) + " bytes");
            } catch (PedDevException | RuntimeException e) {
                LogUtils.e(TAG, "custom PIN pad refused — the PED's own keyboard instead", e);
                custom.dismiss();
                showSimple(activity);
            }
            ready.run();
        });
        return true;
    }

    /** The prompt, the dots in dialogContainer; the amount lines are hidden (no amount here yet). */
    private void fillCustom(Activity activity, View pad) {
        TextView prompt = find(activity, pad, "pin_prompt");
        if (prompt != null) {
            prompt.setText(title);
        }
        hide(find(activity, pad, "dialog_title"));
        hide(find(activity, pad, "dialog_description"));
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

    private static void hide(@Nullable View view) {
        if (view != null) {
            view.setVisibility(View.GONE);
        }
    }

    @Override
    public void dismiss() {
        BaseApplication.getAppContext().runOnUiThread(() -> {
            if (dialog != null) {
                dialog.dismiss();
                dialog = null;
            }
        });
    }

    @Override
    protected void onDigitCountChanged(int count) {
        BaseApplication.getAppContext().runOnUiThread(() -> {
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
        onDigitCountChanged(inputLen);
    }

    @Override
    public void onFinish() {
        onFinished();
    }

    @Override
    public void onCancel() {
        onCancelled();
    }

    @Override
    public void onTimeout() {
        onTimedOut();
    }
}
