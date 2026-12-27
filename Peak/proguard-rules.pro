-keep class net.pl.peak.** { *; }
-keepclasseswithmembernames class * { native <methods>; }
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keep class net.pl.peak.horizon.HorizonBridge { *; }
-keep class net.pl.peak.horizon.HorizonActivity { *; }
-keep class com.google.androidgamesdk.** { *; }
-dontwarn org.brotli.dec.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.objectweb.asm.**
-dontwarn org.tukaani.xz.**
-dontwarn org.apache.commons.compress.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn com.google.re2j.**
-dontwarn javax.annotation.**

# The shipped native engine exports these upstream JNI names.
-keep class com.wanderstest3.pojarush.horizon.HorizonBridge { *; }
