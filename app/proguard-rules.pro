# Room
-keep class com.shopkeeper.mobileshop.data.db.entity.** { *; }
-keepclassmembers class * extends androidx.room.RoomDatabase { *; }

# Firebase & Google Sign-In
-keep class com.google.firebase.auth.** { *; }
-keep class com.google.firebase.firestore.** { *; }
-keep class com.google.firebase.analytics.** { *; }
-keep class com.google.android.gms.auth.** { *; }
-keep class androidx.security.crypto.** { *; }
-dontwarn com.google.errorprone.annotations.**

# ZXing Barcode Scanner
-keep class com.journeyapps.barcodescanner.** { *; }

# MPAndroidChart
-keep class com.github.mikephil.charting.** { *; }

# Coroutines (keep only service loader & exception handler metadata)
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
