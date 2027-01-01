# The names in a crash report are the ones in the source.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod

# Called by name from native code: java-engine/bridge/jni.c, falcon/bridge.cpp, the engine and GameActivity.
-keep class com.wanderstest3.pojarush.javaedition.JavaBridge { *; }
-keep class com.wanderstest3.pojarush.falcon.FalconBridge { *; }
-keep class com.wanderstest3.pojarush.horizon.HorizonBridge { *; }
-keep class com.google.androidgamesdk.** { *; }
-keep class com.wanderstest3.pojarush.discord.DiscordNative { *; }
-dontwarn com.discord.**

-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn com.google.re2j.**
-dontwarn javax.annotation.**
