plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android { namespace="org.familycontrol.tablet"; compileSdk=36
 defaultConfig { applicationId="org.familycontrol.legacy"; minSdk=21; targetSdk=36; versionCode=1; versionName="0.2.0-legacy" }
 compileOptions { isCoreLibraryDesugaringEnabled=true; sourceCompatibility=JavaVersion.VERSION_17; targetCompatibility=JavaVersion.VERSION_17 }
 kotlinOptions { jvmTarget="17" }
}
dependencies { implementation("androidx.core:core:1.12.0"); implementation("com.journeyapps:zxing-android-embedded:4.3.0"); coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5") }
