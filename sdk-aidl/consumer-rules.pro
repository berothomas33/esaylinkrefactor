# Keep AIDL interfaces, stubs, and Parcelable DTOs intact for IPC across APKs
-keep class com.emvenhance.sdk.aidl.** { *; }
-keep class com.emvenhance.sdk.dto.** { *; }
-keep class com.emvenhance.sdk.model.** { *; }
-keep class com.emvenhance.sdk.callback.** { *; }
-keep class com.emvenhance.sdk.EmvTerminalClient { *; }
-keep class com.emvenhance.sdk.EmvTerminalClientInterface { *; }
-keep class com.emvenhance.sdk.EmvSdkConstants { *; }
-keep class com.emvenhance.sdk.SdkLog { *; }
