# Release hardening rules for AmoreChat Android.
# Keep only runtime-loaded components that R8 cannot infer.

-renamesourcefileattribute SourceFile
-keepattributes Signature,InnerClasses,EnclosingMethod,MethodParameters

# PDFBox loads font/resource helpers by class name.
-keep class com.tom_roush.pdfbox.** { *; }
-dontwarn com.tom_roush.pdfbox.**
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**

# Kotlin enum valueOf/values and serialization-shaped accessors.
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Strip debug-level logs from the release DEX.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
}

# R8 may warn about optional PDFBox/BouncyCastle integrations.
-dontwarn javax.**
-dontwarn java.awt.**
