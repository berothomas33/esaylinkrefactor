package com.emvenhance.vendor.pax;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.emvenhance.core.host.AuthResult;
import com.pax.emvbase.process.entity.EOnlineResult;
import com.pax.emvbase.process.entity.IssuerRspData;
import com.pax.emvbase.process.entity.OnlineResultWrapper;
import com.pax.emvbase.process.enums.TransResultEnum;
import java.nio.charset.StandardCharsets;

final class PaxHostAnswer {

    private PaxHostAnswer() { }

    /**
     * The bank's answer in PAX's shape, for the 2nd GENERATE AC. Failed: nothing for the card.
     * Declined: the response code only. Approved: the response code, the auth code, the ARPC
     * and the scripts. A field left unset stays PAX's empty default.
     */
    @NonNull
    static OnlineResultWrapper toOnlineResult(@Nullable AuthResult auth) {
        IssuerRspData rsp = new IssuerRspData();
        if (auth == null || auth.isFailed()) {
            return wrap(EOnlineResult.FAILED, TransResultEnum.RESULT_ONLINE_FAILED, rsp);
        }
        if (auth.getResponseCode() != null) {
            rsp.setRespCode(auth.getResponseCode().getBytes(StandardCharsets.US_ASCII));
        }
        if (!auth.isApproved()) {
            return wrap(EOnlineResult.DENIAL, TransResultEnum.RESULT_ONLINE_DENIED, rsp);
        }
        if (auth.getAuthCode() != null) {
            rsp.setAuthCode(auth.getAuthCode().getBytes(StandardCharsets.US_ASCII));
        }
        if (auth.getArpc() != null) {
            rsp.setAuthData(auth.getArpc());
        }
        if (auth.getIssuerScript() != null) {
            rsp.setScript(auth.getIssuerScript());
        }
        return wrap(EOnlineResult.APPROVE, TransResultEnum.RESULT_ONLINE_APPROVED, rsp);
    }

    private static OnlineResultWrapper wrap(EOnlineResult result, TransResultEnum outcome,
            IssuerRspData rsp) {
        rsp.setOnlineResult(result.getEmvOnlineResult());
        OnlineResultWrapper wrapper = new OnlineResultWrapper();
        wrapper.setResultCode(result.getResultCode());
        wrapper.setTransResultEnum(outcome);
        wrapper.setIssuerRspData(rsp);
        return wrapper;
    }
}
