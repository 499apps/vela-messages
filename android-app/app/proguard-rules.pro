# Keep JNA classes used by UniFFI 0.28 bindings
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.Structure { public *; }
-dontwarn java.awt.**

# Keep UniFFI generated package & foreign callback interfaces
-keep class uniffi.vela_core.** { *; }
-keep interface uniffi.vela_core.** { *; }

# Keep Vela data models and platform entrypoints (WorkManager workers, receivers, services)
-keep class org.velamessages.app.data.** { *; }
-keep class org.velamessages.app.platform.background.** { *; }
-keep class org.velamessages.app.platform.telephony.** { *; }
-keep class org.velamessages.app.platform.notifications.** { *; }
-keep class org.velamessages.app.platform.lansync.** { *; }
-keep class org.velamessages.app.platform.rcs.** { *; }
-keep class org.velamessages.app.platform.translation.** { *; }
