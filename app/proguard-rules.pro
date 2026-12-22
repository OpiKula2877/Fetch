# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class com.fetch.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.fetch.**$$serializer { *; }
-keepclassmembers class com.fetch.** { *** Companion; }
# SQLCipher JNI
-keep class net.zetetic.database.** { *; }
# Bouncy Castle is used by reflection-free API only, but keep the providers we touch.
-keep class org.bouncycastle.crypto.** { *; }
-keep class org.bouncycastle.math.ec.** { *; }
-dontwarn org.bouncycastle.**
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
