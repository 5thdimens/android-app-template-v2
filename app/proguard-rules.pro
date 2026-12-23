# :app release rules — minification is enabled for :app only (libraries ship
# consumer rules). Verified on device (SM-A015F) with the E2E journey against
# the minified+shrunk+signed APK.

# --- kotlinx.serialization (Navigation3 @Serializable routes) ---
-keepattributes Signature, InnerClasses, EnclosingMethod, *Annotation*
-dontnote kotlinx.serialization.**
-keep,allowobfuscation,allowshrinking class kotlinx.serialization.**
# Serializer companions for @Serializable classes (reflection-driven)
-if @kotlinx.serialization.Serializable class ** {
    static **$Companion Companion;
}
-keepclassmembers class **$Companion {
    <init>(kotlin.reflect.KClass);
}
-keepclassmembers class **$$serializer {
    *;
}
-keepclasseswithmembers class * {
    @kotlinx.serialization.Serializable <fields>;
}
-keep class * implements kotlinx.serialization.Serializable {
    public static final Companion INSTANCE;
    <init>(kotlinx.serialization.json.Json);
}

# --- Enums are (de)serialized by name in places (MediaSource.valueOf) ---
# Enum constant NAMES persist in DataStore (LensFacing/FlashMode/ThemeMode/
# ThemeId decoded by name): keep the names explicitly (pass 63) — renaming
# the fields would silently fall back to defaults instead of crashing.
-keepnames enum *
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# --- Room: databaseBuilder + generated _Impl classes are reflective ---
# Members kept too (pass 63): generated DAO impls (MediaDao_Impl) are not
# covered by the constructor-only shape and previously relied entirely on
# Room's shipped consumer rules.
-keep class **_Impl {
    *;
}
-keep class **_Database_Impl {
    public <init>();
    *;
}
-dontwarn androidx.room.paging.**

# --- Koin: modules are lambdas, but viewModel DSL resolution uses KClass ---
-dontwarn org.koin.**
-keep class org.koin.** {
    public <init>();
}

# --- CameraX / DataStore ship their own consumer rules; be permissive ---
-dontwarn androidx.camera.**
-dontwarn androidx.datastore.**

# Object singletons reached via INSTANCE (LogcatLogger, Clock.SYSTEM, ...)
-keepclassmembers class * {
    public static final ** INSTANCE;
}
