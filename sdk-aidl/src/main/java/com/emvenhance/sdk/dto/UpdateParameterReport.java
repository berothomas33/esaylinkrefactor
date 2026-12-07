package com.emvenhance.sdk.dto;

import android.os.Parcel;
import android.os.Parcelable;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/**
 * Report returned after {@code updateParameterFiles} finishes.
 */
public final class UpdateParameterReport extends BaseResponse {

    @NonNull
    private final List<FileReport> fileFailureReportList;

    public UpdateParameterReport() {
        this.fileFailureReportList = new ArrayList<>();
    }

    public UpdateParameterReport(@Nullable String resultCode, @Nullable String resultMessage) {
        super(resultCode, resultMessage);
        this.fileFailureReportList = new ArrayList<>();
    }

    private UpdateParameterReport(Parcel in) {
        super(in);
        List<FileReport> list = in.createTypedArrayList(FileReport.CREATOR);
        this.fileFailureReportList = list != null ? list : new ArrayList<>();
    }

    @NonNull
    public List<FileReport> getFileFailureReportList() {
        return fileFailureReportList;
    }

    public void addFileFailureReport(@NonNull FileReport report) {
        fileFailureReportList.add(report);
    }

    @Override
    public void writeToParcel(@NonNull Parcel dest, int flags) {
        super.writeToParcel(dest, flags);
        dest.writeTypedList(fileFailureReportList);
    }

    public static final Creator<UpdateParameterReport> CREATOR = new Creator<UpdateParameterReport>() {
        @Override
        public UpdateParameterReport createFromParcel(Parcel in) {
            return new UpdateParameterReport(in);
        }

        @Override
        public UpdateParameterReport[] newArray(int size) {
            return new UpdateParameterReport[size];
        }
    };

    public static final class FileReport implements Parcelable {

        @Nullable
        private String fileName;
        @Nullable
        private String resultCode;
        @Nullable
        private String resultMessage;

        public FileReport() {
        }

        public FileReport(@Nullable String fileName, @Nullable String resultCode,
                @Nullable String resultMessage) {
            this.fileName = fileName;
            this.resultCode = resultCode;
            this.resultMessage = resultMessage;
        }

        private FileReport(Parcel in) {
            this.fileName = in.readString();
            this.resultCode = in.readString();
            this.resultMessage = in.readString();
        }

        @Nullable
        public String getFileName() {
            return fileName;
        }

        public void setFileName(@Nullable String fileName) {
            this.fileName = fileName;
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
            dest.writeString(fileName);
            dest.writeString(resultCode);
            dest.writeString(resultMessage);
        }

        public static final Creator<FileReport> CREATOR = new Creator<FileReport>() {
            @Override
            public FileReport createFromParcel(Parcel in) {
                return new FileReport(in);
            }

            @Override
            public FileReport[] newArray(int size) {
                return new FileReport[size];
            }
        };
    }
}
