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

# Keep DTOs and domain models serialized/deserialized via Gson (field names are JSON keys)
-keep class eu.frigo.farmafacile.data.remote.drive.** { *; }
-keep class eu.frigo.farmafacile.domain.model.UserMedicine { *; }
-keep class eu.frigo.farmafacile.domain.model.DosageSchedule { *; }
