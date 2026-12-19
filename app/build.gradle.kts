plugins {
    id("com.android.application")
}

android {
    namespace = "com.stastyle.sidekick"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.stastyle.sidekick"
        minSdk = 26
        targetSdk = 35
        versionCode = 14
        versionName = "1.01.01"
        testInstrumentationRunner = "com.stastyle.sidekick.test.StudioTestRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
}

dependencies {
    implementation(fileTree("libs") { include("*.jar") })
    androidTestImplementation("junit:junit:4.13.2")
}
