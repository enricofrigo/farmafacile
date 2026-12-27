# Keep source file and line numbers for readable crash stack traces with mapping.txt
-keepattributes SourceFile,LineNumberTable

# ---------------- Gson ----------------
# Gson uses generic type information stored in a class file when working with fields.
-keepattributes Signature
-keepattributes *Annotation*
-keepattributes EnclosingMethod
-keepattributes InnerClasses

-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken

# Keep classes/fields annotated with @SerializedName
-keepclassmembers,allowobfuscation class * {
  @com.google.gson.annotations.SerializedName <fields>;
}

# Keep domain models serialized/deserialized via Gson (field names are JSON keys)
-keep class eu.frigo.farmafacile.domain.model.UserMedicine { *; }
-keep class eu.frigo.farmafacile.domain.model.DosageSchedule { *; }

# ---------------- EdDSA (net.i2p.crypto:eddsa) ----------------
# Optional desktop JDK internal class checked in EdDSAEngine.engineInitVerify
-dontwarn sun.security.x509.X509Key

# ---------------- Dual-Flavor (fdroid vs play) ----------------
# Suppress R8 warnings for play-only classes when minifying fdroidRelease
-dontwarn com.google.android.gms.**
-dontwarn com.google.mlkit.**
