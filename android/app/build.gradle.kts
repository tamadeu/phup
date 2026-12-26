plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val apiUrl = providers.gradleProperty("phup.apiUrl").get().trimEnd('/')

// Baixado do console do Firebase. Sem ele, o app compila, mas não recebe notificações.
val firebase: Map<String, String> = file("google-services.json").takeIf { it.exists() }?.let { file ->
    val json = groovy.json.JsonSlurper().parse(file) as Map<*, *>
    val project = json["project_info"] as Map<*, *>
    val client = (json["client"] as List<*>).map { it as Map<*, *> }.first {
        val info = (it["client_info"] as Map<*, *>)["android_client_info"] as Map<*, *>
        info["package_name"] == "br.com.kobbo.phup"
    }
    mapOf(
        "FIREBASE_PROJECT" to project["project_id"].toString(),
        "FIREBASE_SENDER" to project["project_number"].toString(),
        "FIREBASE_APP" to (client["client_info"] as Map<*, *>)["mobilesdk_app_id"].toString(),
        "FIREBASE_KEY" to ((client["api_key"] as List<*>).first() as Map<*, *>)["current_key"].toString(),
    )
}.orEmpty()

// O núcleo de criptografia, em Rust: uma biblioteca para cada processador e a ponte em Kotlin.
val cryptoDir = rootDir.resolve("../crypto")
val nativeLibs = layout.buildDirectory.dir("rust/jniLibs")
val bindings = layout.buildDirectory.dir("rust/kotlin")

val cargoHost by tasks.registering(Exec::class) {
    description = "Compila a criptografia para este computador (testes e geração da ponte)."
    workingDir = cryptoDir
    commandLine("cargo", "build", "--locked", "--lib")
}

val cargoBindings by tasks.registering(Exec::class) {
    description = "Gera a ponte em Kotlin."
    dependsOn(cargoHost)
    workingDir = cryptoDir
    commandLine(
        "cargo", "run", "--locked", "--quiet", "--features", "bindgen", "--bin", "uniffi-bindgen", "--",
        "generate", "--library", "target/debug/" + System.mapLibraryName("phup_crypto"),
        "--language", "kotlin", "--no-format", "--out-dir", bindings.get().asFile.path,
    )
}

val cargoAndroid by tasks.registering(Exec::class) {
    description = "Compila a criptografia para Android."
    workingDir = cryptoDir
    commandLine(
        "cargo", "ndk", "-t", "arm64-v8a", "-t", "armeabi-v7a", "-t", "x86_64", "--platform", "26",
        "-o", nativeLibs.get().asFile.path, "build", "--locked", "--release", "--lib",
    )
}

tasks.named("preBuild") { dependsOn(cargoBindings, cargoAndroid) }

tasks.withType<Test>().configureEach {
    systemProperty("jna.library.path", cryptoDir.resolve("target/debug").path)
}

android {
    namespace = "br.com.kobbo.phup"
    compileSdk = 36

    defaultConfig {
        applicationId = "br.com.kobbo.phup"
        minSdk = 26
        targetSdk = 36
        // No GitHub, o número sobe sozinho a cada execução.
        versionCode = System.getenv("PHUP_VERSION_CODE")?.toInt() ?: 23
        versionName = "1.4.0"
        // Os mesmos processadores da criptografia.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
        buildConfigField("String", "API_URL", "\"$apiUrl\"")
        for (name in listOf("FIREBASE_PROJECT", "FIREBASE_SENDER", "FIREBASE_APP", "FIREBASE_KEY")) {
            buildConfigField("String", name, "\"${firebase[name].orEmpty()}\"")
        }
    }

    sourceSets["main"].apply {
        jniLibs.srcDir(nativeLibs)
    }

    // Uma chave fixa permite instalar uma versão por cima da outra sem perder as conversas.
    // A mesma vale para teste e para a loja. Sem ela, a versão da loja sai sem assinatura.
    System.getenv("PHUP_KEYSTORE")?.takeIf { it.isNotEmpty() }?.let { path ->
        val fixed = signingConfigs.getByName("debug") {
            storeFile = file(path)
            storePassword = System.getenv("PHUP_KEYSTORE_PASSWORD")
            keyAlias = "phup"
            keyPassword = System.getenv("PHUP_KEYSTORE_PASSWORD")
        }
        buildTypes.getByName("release") { signingConfig = fixed }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

// O que é igual nos dois celulares fica em src/commonMain. O que só existe no Android continua em
// src/main, e o que só existe no iPhone fica em src/iosMain e em ../ios.
kotlin {
    androidTarget {
        compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
    }
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "PhupApp"
            isStatic = true
        }
        // O SQLite que já vem no iPhone.
        target.compilations.getByName("main").cinterops.create("sqlite") {
            definitionFile.set(file("src/nativeInterop/cinterop/sqlite.def"))
        }
    }
    compilerOptions { freeCompilerArgs.add("-Xexpect-actual-classes") }

    sourceSets {
        commonMain.dependencies {
            implementation(libs.shared.runtime)
            implementation(libs.shared.ui)
            implementation(libs.shared.foundation)
            implementation(libs.shared.backhandler)
            implementation(libs.shared.resources)
            implementation(libs.shared.material3)
            implementation(libs.shared.lifecycle)
            implementation(libs.shared.navigation)
            implementation(libs.coroutines.core)
            implementation(libs.serialization.json)
            implementation(libs.datetime)
            implementation(libs.kotlinx.io)
            implementation(libs.qrcode)
        }
        androidMain {
            kotlin.srcDir("src/main/java")
            kotlin.srcDir(cargoBindings.map { bindings.get() })
        }
        androidUnitTest { kotlin.srcDir("src/test/java") }
        commonTest.dependencies { implementation(kotlin("test")) }
    }
}

// Sem isto, o Kotlin multiplataforma procura os manifestos em src/androidMain e src/androidDebug.
android.sourceSets["main"].manifest.srcFile("src/main/AndroidManifest.xml")
android.sourceSets["debug"].manifest.srcFile("src/debug/AndroidManifest.xml")

compose.resources {
    packageOfResClass = "br.com.kobbo.phup.res"
    generateResClass = always
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.process)
    implementation(libs.navigation.compose)
    implementation(libs.okhttp)
    implementation(libs.serialization.json)
    implementation(libs.firebase.messaging)
    implementation(libs.core.ktx)
    implementation(libs.webrtc)
    implementation(libs.maplibre)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    implementation(libs.zxing)
    // O Firebase pede uma versão antiga, que não convive com as perguntas de permissão.
    constraints { implementation("androidx.fragment:fragment:1.8.9") }

    implementation(variantOf(libs.jna) { artifactType("aar") })

    testImplementation(libs.jna)
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.coroutines.test)
}
