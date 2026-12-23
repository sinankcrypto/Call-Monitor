import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.example.callmonitor"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.callmonitor"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            val localProperties = Properties().apply {
                val file = rootProject.file("local.properties")
                if (file.exists()) {
                    file.inputStream().use(::load)
                }
            }
            val apiBaseUrl = localProperties.getProperty("api.base.url")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: "http://10.0.2.2:8000/"
            val escapedApiBaseUrl = apiBaseUrl
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
            buildConfigField("String", "API_BASE_URL", "\"$escapedApiBaseUrl\"")
        }
        release {
            // Placeholder — replace with your production API base URL before releasing.
            buildConfigField("String", "API_BASE_URL", "\"https://your-production-domain.com/\"")
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        viewBinding = true
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.gson)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.material)
    implementation(libs.okhttp)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}