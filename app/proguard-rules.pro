# Oasis Corp ProGuard / R8 release rules

# Preserve Kotlin metadata and coroutines internals
-keep class kotlin.Metadata { *; }
-keepclassmembers class kotlinx.coroutines.** { *; }
-dontwarn kotlinx.coroutines.**

# Preserve Room generated database and DAO implementations
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-keepclassmembers class * {
    @androidx.room.* <methods>;
}

# Preserve JGit, SLF4J, and OkHttp networking internals
-dontwarn org.eclipse.jgit.**
-dontwarn org.slf4j.**
-dontwarn okhttp3.**
-dontwarn okio.**
-keepattributes Signature,InnerClasses,EnclosingMethod
