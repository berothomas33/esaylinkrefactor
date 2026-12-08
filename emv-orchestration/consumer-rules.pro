# Consumer rules for the in-process orchestration AAR.
#
# The PAX SDK is large and does a lot of reflection/JNI (GreenDAO, XML parameter parsing, EMV
# kernel service loading). Keep it whole so R8 in the host app cannot strip a class that is only
# reached from native code or a generated DAO.

-keep class com.emvenhance.orchestration.** { *; }
-keep class com.emvenhance.core.** { *; }
-keep class com.emvenhance.vendor.** { *; }
-keep class com.emvenhance.sdk.** { *; }
-keep class com.pax.** { *; }

# GreenDAO / SQLCipher reflect on generated DAOs and entities.
-keep class org.greenrobot.greendao.** { *; }
-keepclassmembers class * extends org.greenrobot.greendao.AbstractDao { *; }
-keep class net.sqlcipher.** { *; }
-dontwarn net.sqlcipher.**
# greendao.rx is GreenDAO's optional RxJava 1 helper; nothing here uses it and RxJava 1 is not on
# the classpath, so the keep rule above would otherwise fail R8 with missing rx.* classes.
-dontwarn rx.**

# JNI entry points and serialized models.
-keepclasseswithmembernames class * {
    native <methods>;
}
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod

# RxJava / Java 8 backport noise when the host enables full-mode shrinking.
-dontwarn java.lang.invoke.**
-dontwarn sun.misc.**
-dontwarn org.codehaus.**
-dontwarn okio.**
-dontwarn retrofit2.**
-dontwarn javax.annotation.**
