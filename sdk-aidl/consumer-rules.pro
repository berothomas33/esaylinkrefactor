# Keep the public API and its Parcelable DTOs intact: the host app calls them by name.
-keep class com.emvenhance.sdk.dto.** { *; }
-keep class com.emvenhance.sdk.model.** { *; }
-keep class com.emvenhance.sdk.callback.** { *; }
-keep class com.emvenhance.sdk.EmvTerminalClient { *; }
-keep class com.emvenhance.sdk.EmvTerminalClientInterface { *; }
-keep class com.emvenhance.sdk.EmvSdkConstants { *; }
-keep class com.emvenhance.sdk.SdkLog { *; }
