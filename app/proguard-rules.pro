# Bondhu Assistant R8 / ProGuard rules (v4.0.0-release)

# Keep Android entry points referenced by manifest / framework
-keep public class com.bondhu.assistant.BondhuApp
-keep public class com.bondhu.assistant.MainActivity
-keep public class com.bondhu.assistant.overlay.FloatingBondhuService
-keep public class com.bondhu.assistant.accessibility.BondhuAccessibilityService
-keep public class com.bondhu.assistant.notifications.BondhuNotificationListener
-keep public class com.bondhu.assistant.reminders.ReminderReceiver
-keep public class com.bondhu.assistant.reminders.BootReceiver

# Keep model classes & enums intact (safe for JSON serialization & Compose state)
-keep class com.bondhu.assistant.model.** { *; }

# Keep AndroidX Biometric internals
-keep class androidx.biometric.** { *; }
-dontwarn androidx.biometric.**

# Keep coroutines runtime
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-dontwarn kotlinx.coroutines.**

# Preserve source file & line numbers in stack traces for cleaner diagnostics
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*

# org.json (JVM test only; Android provides runtime org.json)
-dontwarn org.json.**
