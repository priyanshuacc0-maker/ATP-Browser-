# GeckoView reflection, JNI, and runtime internals
-keep class org.mozilla.geckoview.** { *; }
-dontwarn org.mozilla.geckoview.**

# Horizon Browser JS/native bridge and reflection-safe classes
-keep class com.horizon.browser.** { *; }
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keepclassmembers class com.horizon.browser.** {
    @android.webkit.JavascriptInterface <methods>;
    @androidx.annotation.Keep <methods>;
    @androidx.annotation.Keep <fields>;
}
