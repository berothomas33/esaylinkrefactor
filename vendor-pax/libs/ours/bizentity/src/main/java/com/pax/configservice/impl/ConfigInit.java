package com.pax.configservice.impl;

import com.alibaba.fastjson.TypeReference;
import com.pax.bizentity.entity.Acquirer;
import com.pax.bizentity.entity.CapkParamBean;
import com.pax.bizentity.entity.CardRange;
import com.pax.bizentity.entity.EmvAid;
import com.pax.bizentity.entity.Issuer;
import com.pax.bizentity.entity.clss.amex.AmexParamBean;
import com.pax.bizentity.entity.clss.dpas.DpasParamBean;
import com.pax.bizentity.entity.clss.eft.EFTParamBean;
import com.pax.bizentity.entity.clss.jcb.JcbParamBean;
import com.pax.bizentity.entity.clss.mir.MirParamBean;
import com.pax.bizentity.entity.clss.paypass.PayPassParamBean;
import com.pax.bizentity.entity.clss.paywave.PayWaveParamBean;
import com.pax.bizentity.entity.clss.pboc.PBOCParamBean;
import com.pax.bizentity.entity.clss.pure.PureParamBean;
import com.pax.bizentity.entity.clss.rupay.RupayParamBean;
import com.emvenhance.core.util.EasyLog;
import com.pax.commonlib.application.BaseApplication;
import com.pax.commonlib.json.JsonProxy;
import com.pax.commonlib.sp.SharedPrefUtil;
import com.pax.commonlib.utils.LogUtils;
import com.pax.poslib.model.ModelInfo;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class ConfigInit {

    private static final String TAG = "ConfigInit";

    /** Set once the defaults are in the database; the same key PaxSetup always used. */
    private static final String KEY_INITIALIZED = "emv_config_initialized";

    /**
     * One gate for the first-time defaults and for EMV parameter updates: whoever comes first
     * runs the defaults, the other waits for them. Without it, the defaults (started in the
     * background when the terminal is created) and the host app's first parameter update wrote
     * the same tables at once: the update failed ("contact AID insert failed", 5016 in
     * momkn_card_acceptance), or the defaults landed on top of the update.
     */
    private static final Object GATE = new Object();

    public static boolean isInitialized() {
        return prefs().getBoolean(KEY_INITIALIZED);
    }

    /**
     * Puts the default parameters in the database if this install never did; returns at once
     * when it already has. Blocks while another thread runs them. Every later write of EMV
     * parameters calls this first, so the defaults never land on top of it.
     */
    public static void ensureInitialized(String reason) {
        if (isInitialized()) {
            return;
        }
        long waitStart = System.currentTimeMillis();
        synchronized (GATE) {
            if (isInitialized()) {
                EasyLog.i("0.5", "PAX", "default parameters: waited "
                        + (System.currentTimeMillis() - waitStart) + " ms for them (" + reason + ")");
                return;
            }
            long start = System.currentTimeMillis();
            EasyLog.i("0.5", "PAX", "default parameters: first time on this install, loading ("
                    + reason + ")");
            new ConfigInit().init();
            prefs().putBoolean(KEY_INITIALIZED, true);
            EasyLog.i("0.5", "PAX", "default parameters: done in "
                    + (System.currentTimeMillis() - start) + " ms");
        }
    }

    private static SharedPrefUtil prefs() {
        return new SharedPrefUtil(BaseApplication.getAppContext());
    }

    public void init() {
        EmvParamService.beginBatch();
        try {
            try {
                loadConfigParams();
                loadAcquirerData();
            } catch (Exception e) {
                LogUtils.e(TAG, "Config/acquirer/terminal config init failed", e);
                EasyLog.e("0.5", "PAX", "default config / acquirers not loaded", e);
            }

            try {
                loadEmvParams();
            } catch (Exception e) {
                LogUtils.e(TAG, "EMV param init failed", e);
                EasyLog.e("0.5", "PAX", "default EMV parameters not loaded", e);
            }
        } finally {
            EmvParamService.endBatch();
        }
    }

    private void loadConfigParams() {
        HashMap<String, String> paramMap = JsonProxy.getInstance().readObjFromAsset("config.json");
        ConfigParamService configParamService = new ConfigParamService();
        for (Map.Entry<String, String> entry : paramMap.entrySet()) {
            configParamService.putString(entry.getKey(), entry.getValue());
        }
    }

    private void loadAcquirerData() {
        List<Acquirer> acquirers = JsonProxy.getInstance().readObjFromAsset("acquirer.json", new TypeReference<List<Acquirer>>(){}.getType());
        List<Issuer> issuers = JsonProxy.getInstance().readObjFromAsset("issuer.json", new TypeReference<List<Issuer>>(){}.getType());
        List<CardRange> cardRanges = JsonProxy.getInstance().readObjFromAsset("card_range.json", new TypeReference<List<CardRange>>(){}.getType());
        AcquirerIssuerService acquirerIssuerService = new AcquirerIssuerService();
        acquirerIssuerService.insertIssuer(issuers);
        if (!(ModelInfo.getInstance().isSupportCamera() || ModelInfo.getInstance()
                .isSupportScannerHw())) {
            for (Acquirer acquirer : acquirers) {
                acquirer.setEnableQR(false);
            }
        }
        if (!acquirerIssuerService.insertAcquirer(acquirers)) {
            throw new IllegalStateException("insertAcquirer failed");
        }
        for (Issuer issuer : issuers) {
            for (CardRange cardRange : cardRanges) {
                if (cardRange.getName().equals(issuer.getName())) {
                    cardRange.setIssuerId(issuer.getId());
                    cardRange.setIssuerName(issuer.getName());
                }
            }
        }
        acquirerIssuerService.insertCardRange(cardRanges);
    }

    private void loadEmvParams() {
        CapkParamBean capkParamBean = JsonProxy.getInstance().readObjFromAsset("capk.json", new TypeReference<CapkParamBean>(){}.getType());
        List<EmvAid> emvAids = JsonProxy.getInstance().readObjFromAsset("contactAid.json", new TypeReference<List<EmvAid>>(){}.getType());
        AmexParamBean amexParamBean = JsonProxy.getInstance().readObjFromAsset("amex.json", new TypeReference<AmexParamBean>(){}.getType());
        PayPassParamBean payPassParamBean = JsonProxy.getInstance().readObjFromAsset("paypass.json", new TypeReference<PayPassParamBean>(){}.getType());
        PayWaveParamBean payWaveParamBean = JsonProxy.getInstance().readObjFromAsset("paywave.json", new TypeReference<PayWaveParamBean>(){}.getType());
        DpasParamBean dpasParamBean = JsonProxy.getInstance().readObjFromAsset("dpas.json", new TypeReference<DpasParamBean>(){}.getType());
        EFTParamBean eftParamBean = JsonProxy.getInstance().readObjFromAsset("eft.json", new TypeReference<EFTParamBean>(){}.getType());
        JcbParamBean jcbParamBean = JsonProxy.getInstance().readObjFromAsset("jcb.json", new TypeReference<JcbParamBean>(){}.getType());
        MirParamBean mirParamBean = JsonProxy.getInstance().readObjFromAsset("mir.json", new TypeReference<MirParamBean>(){}.getType());
        PBOCParamBean pbocParamBean = JsonProxy.getInstance().readObjFromAsset("pboc.json", new TypeReference<PBOCParamBean>(){}.getType());
        PureParamBean pureParamBean = JsonProxy.getInstance().readObjFromAsset("pure.json", new TypeReference<PureParamBean>(){}.getType());
        RupayParamBean rupayParamBean = JsonProxy.getInstance().readObjFromAsset("rupay.json", new TypeReference<RupayParamBean>(){}.getType());

        EmvParamService emvParamService = new EmvParamService();
        emvParamService.insertEmvAid(emvAids);
        emvParamService.insertEmvCapk(capkParamBean);
        emvParamService.insertAmexParam(amexParamBean);
        emvParamService.insertPaypassParam(payPassParamBean);
        emvParamService.insertPaywaveParam(payWaveParamBean);
        emvParamService.insertDpasParam(dpasParamBean);
        emvParamService.insertEFTParam(eftParamBean);
        emvParamService.insertJcbParam(jcbParamBean);
        emvParamService.insertMirParam(mirParamBean);
        emvParamService.insertPBOCParam(pbocParamBean);
        emvParamService.insertPureParam(pureParamBean);
        emvParamService.insertRupayParam(rupayParamBean);
    }

}
