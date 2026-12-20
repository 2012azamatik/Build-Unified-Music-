// -------------------  build.gradle.kts (корневой)  -------------------
plugins {
    // Плагины, которые нужны всем модулям проекта
    id("org.jetbrains.kotlin.android") version "1.9.10" apply false
    id("com.android.application") version "8.1.4" apply false   // будет применяться в app‑module
    id("com.android.library") version "8.1.4" apply false
    id("kotlin-parcelize") version "1.9.10" apply false
    id("org.jlleitschuh.gradle.ktlint") version "11.5.1" apply false
}

allprojects {
    repositories {
        google()
        mavenCentral()
    }
}

// -------------------  build.gradle.kts (корневой)  -------------------
buildscript {
    repositories {
        google()
        mavenCentral()
    }
    dependencies {
        // Плагин Android Gradle
        classpath("com.android.tools.build:gradle:8.1.4")
        // Плагин Kotlin
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:1.9.10")
    }
}

// -------------------  clean task  -------------------
task clean(type: Delete) {
    delete(rootProject.buildDir)
}
