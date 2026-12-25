import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    // ۲.۲۸: Room (کارهای زمان‌بندی‌شده)
    id("com.google.devtools.ksp")
}

// امضا: از keystore.properties محلی یا متغیرهای محیطی (GitHub Actions) خوانده می‌شود.
val ksProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun prop(key: String, env: String): String? = ksProps.getProperty(key) ?: System.getenv(env)

/** ۲.۳۲.۱۸: ABI اضافه فقط برای APK آزمون شبیه‌ساز (CI)؛ بی این متغیرها APK همان arm64/armv7 همیشگی است */
object EmuAbi {
    val extra: List<String> = (System.getenv("VELORA_EXTRA_ABIS") ?: "").split(',').map { it.trim() }.filter { it == "x86_64" }
    val jniDir: String? = System.getenv("VELORA_EXTRA_JNI")?.takeIf { extra.isNotEmpty() && it.isNotBlank() }
}

/**
 * ۲.۳۲.۴۰ §131: توکن گزارش خودکار مشکلات (fine-grained، فقط Contents: Read and write روی veloratrade/hamzad-reports) از secret
 * DASTYAR_REPORTS_TOKEN که build.yml فقط به بیلد ریلیزِ push/اجرای دستیِ feat/execution-core می‌دهد. هرگز در کد نیست؛ چیزی جز یک
 * توکن ساده نادیده گرفته می‌شود. خالی ⇒ گزارش خاموش (debug، PR، بیلد محلی).
 */
val reportsToken: String = (System.getenv("DASTYAR_REPORTS_TOKEN") ?: "").trim().let { if (Regex("[A-Za-z0-9_]{20,255}").matches(it)) it else "" }

android {
    namespace = "ir.dastyar.agent"
    compileSdk = 34

    defaultConfig {
        applicationId = "ir.dastyar.agent"
        minSdk = 26
        targetSdk = 34
        versionCode = (System.getenv("VERSION_CODE") ?: "136").toInt()
        versionName = System.getenv("VERSION_NAME") ?: "2.32.46"
        // ۲.۳۲.۱۸: APK تحویلی فقط arm64-v8a/armeabi-v7a. VELORA_EXTRA_ABIS=x86_64 فقط در CI یک APK دوم برای شبیه‌ساز x86_64 می‌سازد
        // (همان کد/dex/منابع، فقط lib/x86_64 اضافه): Vosk و sherpa-onnx بازو زیر مترجم ARM→x86 شبیه‌ساز کرش می‌کنند
        // (SIGILL vosk-load، SIGSEGV sherpa-onnx-jni؛ اجراهای 50834188818، 50848120630، 50860978009). راهنما: docs/HANDOFF-2.32.18.md
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") + EmuAbi.extra }
    }

    signingConfigs {
        create("release") {
            val path = prop("storeFile", "KEYSTORE_PATH")
            if (path != null) {
                storeFile = file(path)
                storePassword = prop("storePassword", "KEYSTORE_PASSWORD")
                keyAlias = prop("keyAlias", "KEY_ALIAS")
                keyPassword = prop("keyPassword", "KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            buildConfigField("String", "REPORTS_TOKEN", "\"\"")
        }
        release {
            buildConfigField("String", "REPORTS_TOKEN", "\"$reportsToken\"")
            isMinifyEnabled = false
            val rel = signingConfigs.getByName("release")
            signingConfig = if (rel.storeFile != null) rel else signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { buildConfig = true }
    // ۲.۳۲.۱۸: sherpa-onnx x86_64 (از sherpa-onnx-static-link-onnxruntime-2.0.4.aar رسمی، sha256 ثابت در build.yml) فقط برای APK شبیه‌ساز
    EmuAbi.jniDir?.let { sourceSets["main"].jniLibs.srcDir(it) }
    // تست‌های واحد JVM (منطق خالص: SafetyGuard، بله/نه، کلمه‌های توقف، دامنه‌ی تأیید، تطبیق اپ، تشخیص موزیک محلی…)
    testOptions {
        unitTests.isReturnDefaultValues = true
        // ۲.۲۹.۱: نمای صفحه‌ها با Robolectric (گرافیک بومی) — فقط با VELORA_SHOT=1 اجرا می‌شود (ScreenRenderTest)
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.environment("VELORA_SHOT", System.getenv("VELORA_SHOT") ?: "")
            it.maxHeapSize = "2g"
            // بی VELORA_SHOT=1 کلاس نما اصلاً بارگذاری نمی‌شود (Robolectric چیزی دانلود نمی‌کند؛ تست‌های CI مثل قبل)
            if (System.getenv("VELORA_SHOT") != "1") it.exclude("**/ScreenRenderTest*")
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.6.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // تشخیص آفلاین کلمه‌ی بیدارباش
    implementation("com.alphacephei:vosk-android:0.3.75")
    implementation("net.java.dev.jna:jna:5.18.1@aar")
    // ۲.۳۲: بردار صدای صاحب گوشی (CAM++) با sherpa-onnx 2.0.4 (Apache-2.0)، فقط arm64-v8a، onnxruntime ایستا؛
    // از sherpa-onnx-static-link-onnxruntime-2.0.4.aar انتشار رسمی، بقیه‌ی معماری‌ها حذف شد (docs/specs/voice-lock-2.32.0.md)
    implementation(files("libs/sherpa-onnx-static-2.0.4-arm64.aar"))
    // ۲.۲۸: پایگاه کارهای زمان‌بندی‌شده (ستون‌های حساس با کلید Keystore رمزگذاری می‌شوند؛ SQLCipher نه)
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    // ۲.۳۲.۴۰ §131: ارسال گزارش خودکار مشکلات با شرط شبکه و backoff (بی معافیت باتری)
    implementation("androidx.work:work-runtime-ktx:2.9.1")
    ksp("androidx.room:room-compiler:2.6.1")

    testImplementation("junit:junit:4.13.2")
    // org.json واقعی برای تست خواندن نتیجه‌ی Vosk (نسخه‌ی اندروید در تست JVM فقط stub است)
    testImplementation("org.json:json:20231013")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
}
