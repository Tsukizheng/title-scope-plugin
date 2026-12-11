import java.io.File

plugins {
    java
}

val sdk = providers.gradleProperty("amppSdk").orElse("lib/ampp-plugin-api-v1.jar")

fun resolveAndroidSdkDir(): File {
    val configured = providers.gradleProperty("androidSdk")
        .orElse(providers.environmentVariable("ANDROID_HOME"))
        .orElse(providers.environmentVariable("ANDROID_SDK_ROOT"))
        .orNull
    if (!configured.isNullOrBlank()) {
        val dir = file(configured)
        if (dir.isDirectory) return dir
    }
    val localAppData = System.getenv("LOCALAPPDATA")
    if (!localAppData.isNullOrBlank()) {
        val defaultWindowsSdk = File(localAppData, "Android/Sdk")
        if (defaultWindowsSdk.isDirectory) return defaultWindowsSdk
    }
    val home = System.getProperty("user.home")
    listOf(
        File(home, "Android/Sdk"),
        File(home, "Library/Android/sdk"),
    ).firstOrNull { it.isDirectory }?.let { return it }
    error("Android SDK not found. Pass -PandroidSdk=<path> or set ANDROID_HOME.")
}

val androidSdkDir by lazy { resolveAndroidSdkDir() }

val androidJarFile by lazy {
    val platformsDir = File(androidSdkDir, "platforms")
    val preferred = listOf("android-37.0", "android-37", "android-36", "android-35", "android-34", "android-33")
    preferred
        .map { File(platformsDir, "$it/android.jar") }
        .firstOrNull { it.isFile }
        ?: platformsDir.listFiles()
            ?.filter { it.isDirectory && File(it, "android.jar").isFile }
            ?.sortedByDescending { it.name }
            ?.firstOrNull()
            ?.let { File(it, "android.jar") }
        ?: error("No android.jar found under ${platformsDir.absolutePath}")
}

val d8JarFile by lazy {
    val buildToolsDir = File(androidSdkDir, "build-tools")
    val preferred = File(buildToolsDir, "37.0.0/lib/d8.jar")
    if (preferred.isFile) {
        preferred
    } else {
        buildToolsDir.listFiles()
            ?.filter { it.isDirectory && File(it, "lib/d8.jar").isFile }
            ?.sortedByDescending { it.name }
            ?.firstOrNull()
            ?.let { File(it, "lib/d8.jar") }
            ?: error("No d8.jar found under ${buildToolsDir.absolutePath}")
    }
}

dependencies {
    compileOnly(files(sdk.get()))
    compileOnly(files({ androidJarFile }))
}

java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
}

val dexDir = layout.buildDirectory.dir("dex")

val dex = tasks.register<JavaExec>("dex") {
    dependsOn(tasks.jar)
    classpath = files({ d8JarFile })
    mainClass = "com.android.tools.r8.D8"
    doFirst {
        dexDir.get().asFile.mkdirs()
        args(
            "--release",
            "--min-api", "26",
            "--lib", androidJarFile.absolutePath,
            "--classpath", file(sdk.get()).absolutePath,
            "--output", dexDir.get().asFile.absolutePath,
            tasks.jar.get().archiveFile.get().asFile.absolutePath,
        )
    }
}

val codeJar = tasks.register<Zip>("codeJar") {
    dependsOn(dex)
    from(dexDir) { include("classes*.dex") }
    archiveFileName = "code.jar"
    destinationDirectory = layout.buildDirectory.dir("plugin-code")
}

tasks.register<Zip>("pluginZip") {
    dependsOn(codeJar)
    from(codeJar.flatMap { it.archiveFile })
    from("plugin.json")
    archiveFileName = "title-scope-plugin.zip"
    destinationDirectory = layout.buildDirectory.dir("dist")
}
