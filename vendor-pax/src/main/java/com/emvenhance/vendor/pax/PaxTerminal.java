package com.emvenhance.vendor.pax;

import androidx.annotation.Nullable;
import com.emvenhance.core.host.CommunicationBehavior;
import com.emvenhance.core.host.MasterKey;
import com.emvenhance.core.host.PrinterBehavior;
import com.emvenhance.core.host.TerminalKeys;
import com.emvenhance.core.param.EmvParams;
import com.emvenhance.core.terminal.PosTerminal;
import com.emvenhance.core.util.EasyLog;
import com.emvenhance.core.settings.PinBypassSettings;
import com.pax.commonlib.application.BaseApplication;
import com.pax.commonlib.utils.LogUtils;
import com.pax.configservice.impl.EmvParamService;
import com.pax.emvbase.param.EmvProcessParam;
import com.pax.poslib.model.ModelInfo;
import java.util.List;

public class PaxTerminal extends PosTerminal {

    private static final String TAG = "PaxTerminal";

    public PaxTerminal() {
        // No bank connection of its own: each SDK transaction brings one (see
        // UnsupportedHostCommunication for why this must not build a :network client).
        this(new PaxKernel(), new UnsupportedHostCommunication(), new PaxPrinter());
    }

    private PaxTerminal(PaxKernel kernel,
            CommunicationBehavior communication,
            PrinterBehavior printer) {
        super(new PaxEmvBehavior(kernel, pinEntry()), communication, printer);
    }

    private static PaxPinEntry pinEntry() {
        return new PaxPinEntry(new PinBypassSettings(BaseApplication.getAppContext()));
    }

    @Nullable
    EmvProcessParam kernelParams() {
        return EmvParamService.loaded();
    }

    @Override
    public String serialNumber() {
        return ModelInfo.getInstance().getSN();
    }

    @Override
    public String[] requiredPermissions() {
        return PaxHardwarePermissions.all();
    }

    @Override
    public List<String> countries() {
        return PaxSetup.countries();
    }

    @Override
    public String setCountry(String country) {
        return PaxSetup.setCountry(country);
    }

    @Override
    public EmvParams emvParams() {
        return new PaxEmvParams(this);
    }

    @Override
    public MasterKey masterKey() {
        try {
            PaxMasterKey.generatePOSMasterKey(BaseApplication.getAppContext());
            EasyLog.i("0.4", "PAX", "POS master key ready");
        } catch (Exception e) {
            LogUtils.e(TAG, "POS master key not written: " + e.getClass().getSimpleName());
            EasyLog.w("0.4", "PAX", "POS master key not written: " + e.getClass().getSimpleName()
                    + " " + e.getMessage());
        }
        return new PaxMasterKey();
    }

    @Override
    public TerminalKeys terminalKeys() {
        return new PaxTerminalKeys();
    }

    @Override
    protected void initializeVendor() {
        long start = System.currentTimeMillis();
        PaxHardwarePermissions.logGrantState();
        PaxSetup.ensureEmvConfigInitialized();
        LogUtils.i(TAG, "PAX terminal initialized");
        EasyLog.i("0.5", "PAX", "EMV configuration ready in "
                + (System.currentTimeMillis() - start) + " ms");
    }
}
