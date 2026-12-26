plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val admobAppId = (project.findProperty("OCEAN_ADMOB_APP_ID") as? String)
    ?.takeIf { it.isNotBlank() }
    ?: "ca-app-pub-3940256099942544~3347511713"
val admobBannerId = (project.findProperty("OCEAN_ADMOB_BANNER_ID") as? String)
    ?.takeIf { it.isNotBlank() }
    ?: "ca-app-pub-3940256099942544/6300978111"
val admobRewardedId = (project.findProperty("OCEAN_ADMOB_REWARDED_ID") as? String)
    ?.takeIf { it.isNotBlank() }
    ?: "ca-app-pub-3940256099942544/5224354917"

android {
    namespace = "com.ahmed.qcysealbooster"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.ahmed.qcysealbooster"
        minSdk = 28
        targetSdk = 36
        versionCode = 14
        versionName = "6.0.0"
        buildConfigField(
            "String",
            "PRIVACY_POLICY_URL",
            "\"https://github.com/ahmed121030/qcy-seal-booster/blob/main/PRIVACY_POLICY.md\""
        )
    }

    flavorDimensions += "distribution"
    productFlavors {
        create("playstore") {
            dimension = "distribution"
            isDefault = true
            applicationId = "com.ahmed.oceanbassstudio"
            buildConfigField("boolean", "ENABLE_ADS", "true")
            buildConfigField("boolean", "IS_PLAY_STORE", "true")
            buildConfigField("String", "ADMOB_BANNER_UNIT_ID", "\"$admobBannerId\"")
            buildConfigField("String", "ADMOB_REWARDED_UNIT_ID", "\"$admobRewardedId\"")
            manifestPlaceholders["admobAppId"] = admobAppId
            resValue("string", "app_name", "Ocean Bass Studio")
            resValue("string", "header_brand_title", "Ocean Bass Studio")
            resValue("string", "now_playing_service_label", "Ocean Studio Now-Playing Detector")
            resValue("string", "diagnostics_card_title", "Live Audio Engine & System Tools")
            resValue("string", "boost_channel_name", "Ocean Bass Studio DSP")
            resValue("string", "boost_standby_subtitle", "Tap Enable to resume Ocean Bass Studio DSP")
        }
        create("personal") {
            dimension = "distribution"
            applicationId = "com.ahmed.qcysealbooster"
            buildConfigField("boolean", "ENABLE_ADS", "false")
            buildConfigField("boolean", "IS_PLAY_STORE", "false")
            buildConfigField("String", "ADMOB_BANNER_UNIT_ID", "\"\"")
            buildConfigField("String", "ADMOB_REWARDED_UNIT_ID", "\"\"")
            manifestPlaceholders["admobAppId"] = "ca-app-pub-3940256099942544~3347511713"
            resValue("string", "app_name", "QCY Seal Booster")
            resValue("string", "header_brand_title", "QCY Seal")
            resValue("string", "now_playing_service_label", "QCY Seal Now-Playing Detector")
            resValue("string", "diagnostics_card_title", "Live Audio Diagnostics & QCY Tools")
            resValue("string", "boost_channel_name", "QCY Seal Booster DSP")
            resValue("string", "boost_standby_subtitle", "Tap Enable to resume Ocean Seal DSP")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.github.QWEA0:liquidglass:v2.0.11")
    "playstoreImplementation"("com.google.android.gms:play-services-ads:25.6.0")
    "playstoreImplementation"("com.google.android.ump:user-messaging-platform:4.0.0")
    testImplementation("junit:junit:4.13.2")
}
