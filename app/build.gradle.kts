plugins {
    id("com.android.application")
}

android {
    namespace = "com.touchless.studio.smartlive876a19"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.touchless.studio.smartlive876a19"
        minSdk = 26
        targetSdk = 35
        versionCode = 13
        versionName = "1.01.02"
        testInstrumentationRunner = "com.touchless.studio.smartlive876a19.test.StudioTestRunner"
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
