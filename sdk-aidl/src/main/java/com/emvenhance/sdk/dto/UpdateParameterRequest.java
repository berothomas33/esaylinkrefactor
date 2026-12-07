package com.emvenhance.sdk.dto;

import android.os.Parcel;
import android.os.ParcelFileDescriptor;
import android.os.Parcelable;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Request payload for applying EMV/CLSS parameter files to the terminal service.
 * Supports EasyLink's local folder path (e.g. {@code /sdcard/Easylink/param/}) as well as an
 * optional {@link ParcelFileDescriptor} pointing to a parameter zip (Android 11+ Scoped Storage).
 */
public final class UpdateParameterRequest implements Parcelable {

    @Nullable
    private String parameterFolderPath;
    @Nullable
    private ParcelFileDescriptor zipFileDescriptor;

    public UpdateParameterRequest() {
    }

    public UpdateParameterRequest(@Nullable String parameterFolderPath) {
        this.parameterFolderPath = parameterFolderPath;
    }

    private UpdateParameterRequest(Parcel in) {
        this.parameterFolderPath = in.readString();
        if (in.readByte() != 0) {
            this.zipFileDescriptor = ParcelFileDescriptor.CREATOR.createFromParcel(in);
        }
    }

    @Nullable
    public String getParameterFolderPath() {
        return parameterFolderPath;
    }

    public void setParameterFolderPath(@Nullable String parameterFolderPath) {
        this.parameterFolderPath = parameterFolderPath;
    }

    @Nullable
    public ParcelFileDescriptor getZipFileDescriptor() {
        return zipFileDescriptor;
    }

    public void setZipFileDescriptor(@Nullable ParcelFileDescriptor zipFileDescriptor) {
        this.zipFileDescriptor = zipFileDescriptor;
    }

    @Override
    public int describeContents() {
        return zipFileDescriptor != null ? CONTENTS_FILE_DESCRIPTOR : 0;
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        dest.writeString(parameterFolderPath);
        if (zipFileDescriptor != null) {
            dest.writeByte((byte) 1);
            zipFileDescriptor.writeToParcel(dest, flags);
        } else {
            dest.writeByte((byte) 0);
        }
    }

    public static final Creator<UpdateParameterRequest> CREATOR = new Creator<UpdateParameterRequest>() {
        @Override
        public UpdateParameterRequest createFromParcel(Parcel in) {
            return new UpdateParameterRequest(in);
        }

        @Override
        public UpdateParameterRequest[] newArray(int size) {
            return new UpdateParameterRequest[size];
        }
    };
}
