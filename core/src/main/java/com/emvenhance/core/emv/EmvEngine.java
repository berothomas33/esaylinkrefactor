package com.emvenhance.core.emv;
import com.emvenhance.core.util.EasyLog;
import com.emvenhance.core.util.EmvLog;

import androidx.annotation.Nullable;
import io.reactivex.rxjava3.core.Observable;
import io.reactivex.rxjava3.subjects.PublishSubject;

public final class EmvEngine {

    private final PublishSubject<EmvStepEvent> emvSteps = PublishSubject.create();

    private final ApduTrace apduTrace = new ApduTrace();

    public Observable<EmvStepEvent> emvSteps() {
        return emvSteps.hide();
    }

    public void begin() {
        apduTrace.beginTransaction();
    }

    public ApduTrace apduTrace() {
        return apduTrace;
    }

    public void notifyEmvStep(EmvStep step, @Nullable String detail) {
        EmvStepEvent event = new EmvStepEvent(step, detail);
        EmvLog.d("EmvStep: " + event);
        EasyLog.i("4.1", "CORE", "EMV stage " + event);
        apduTrace.kernelStep(event.toString());
        emvSteps.onNext(event);
    }

    public void notifyEmvStep(EmvStep step) {
        notifyEmvStep(step, null);
    }
}
