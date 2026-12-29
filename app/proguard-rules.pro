# Room
-keep class com.shopkeeper.mobileshop.data.db.entity.** { *; }
-keepclassmembers class * extends androidx.room.RoomDatabase { *; }

# Firebase
-keep class com.google.firebase.auth.** { *; }
-keep class com.google.firebase.firestore.** { *; }
-keep class com.google.firebase.database.** { *; }

# ZXing Barcode Scanner
-keep class com.journeyapps.barcodescanner.** { *; }

# MPAndroidChart
-keep class com.github.mikephil.charting.** { *; }

# Coroutines (keep only service loader & exception handler metadata)
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
