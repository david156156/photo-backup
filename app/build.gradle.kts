plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.photobackup.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.photobackup.app"
        minSdk = 26
        targetSdk = 36
        // בבנייה בענן: מספר עולה עם כל גרסה (חובה כדי שאנדרואיד יאפשר לעדכן)
        versionCode = (System.getenv("APP_VERSION_CODE") ?: "1").toInt()
        versionName = System.getenv("APP_VERSION_NAME") ?: "dev"
        ndk {
            // TDLib נבנתה רק ל-64 ביט (docs/telegram.md)
            abiFilters += "arm64-v8a"
        }
    }

    // מפתח החתימה מגיע מסודות GitHub בזמן הבנייה בענן.
    // חשוב: כל הגרסאות חייבות להיחתם באותו מפתח, אחרת אי אפשר לעדכן מעל הגרסה הקודמת.
    signingConfigs {
        create("release") {
            val path = System.getenv("KEYSTORE_PATH")
            if (path != null) {
                storeFile = file(path)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = "photobackup"
                keyPassword = System.getenv("KEYSTORE_PASSWORD")
                storeType = "pkcs12"
            }
        }
    }

    buildTypes {
        release {
            if (System.getenv("KEYSTORE_PATH") != null) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // TdApi.java, Client.java ו-libtdjni.so מגיעים מה-Release של TDLib בזמן הבנייה (לא נשמרים במאגר)
    sourceSets {
        getByName("main") {
            java.srcDir("../tdlib/java")
            jniLibs.srcDir("../tdlib/libs")
        }
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    // TdApi.java משתמש ב-@Nullable וב-@IntDef
    implementation("androidx.annotation:annotation:1.9.1")
    implementation("androidx.activity:activity-ktx:1.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    // קריאת תאריך הצילום מתוך התמונה (EXIF)
    implementation("androidx.exifinterface:exifinterface:1.4.1")
    // הגיבוי האוטומטי היומי
    implementation("androidx.work:work-runtime-ktx:2.10.5")

    testImplementation("junit:junit:4.13.2")
}
