plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android { namespace="org.familycontrol.tablet"; compileSdk=36
 defaultConfig { applicationId="org.familycontrol.tablet"; minSdk=31; targetSdk=36; versionCode=1; versionName="0.1.0" }
 compileOptions { sourceCompatibility=JavaVersion.VERSION_17; targetCompatibility=JavaVersion.VERSION_17 }
 kotlinOptions { jvmTarget="17" }
}
dependencies { implementation("com.journeyapps:zxing-android-embedded:4.3.0"); implementation("androidx.work:work-runtime-ktx:2.10.1") }
