package com.emvenhance.sdk.dto;

import android.os.Parcel;
import android.os.Parcelable;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.emvenhance.sdk.model.ResultCode;

/**
 * Base IPC response carrying a result code and human-readable message.
 */
public class BaseResponse implements Parcelable {

    @Nullable
    private String resultCode;
    @Nullable
    private String resultMessage;

    public BaseResponse() {
    }

    public BaseResponse(@Nullable String resultCode, @Nullable String resultMessage) {
        this.resultCode = resultCode;
        this.resultMessage = resultMessage;
    }

    protected BaseResponse(Parcel in) {
        this.resultCode = in.readString();
        this.resultMessage = in.readString();
    }

    public static BaseResponse success(@Nullable String message) {
        return new BaseResponse(ResultCode.SUCCESS, message != null ? message : "Success");
    }

    public static BaseResponse failure(@NonNull String resultCode, @Nullable String message) {
        return new BaseResponse(resultCode, message != null ? message : "Failed");
    }

    public boolean isSuccess() {
        return ResultCode.SUCCESS.equals(resultCode);
    }

    @Nullable
    public String getResultCode() {
        return resultCode;
    }

    public void setResultCode(@Nullable String resultCode) {
        this.resultCode = resultCode;
    }

    @Nullable
    public String getResultMessage() {
        return resultMessage;
    }

    public void setResultMessage(@Nullable String resultMessage) {
        this.resultMessage = resultMessage;
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        dest.writeString(resultCode);
        dest.writeString(resultMessage);
    }

    public static final Creator<BaseResponse> CREATOR = new Creator<BaseResponse>() {
        @Override
        public BaseResponse createFromParcel(Parcel in) {
            return new BaseResponse(in);
        }

        @Override
        public BaseResponse[] newArray(int size) {
            return new BaseResponse[size];
        }
    };
}
