plugins {
    id("org.jetbrains.kotlin.android") version "1.9.10" apply false
    id("com.android.application") version "8.1.4" apply false
}

allprojects {
    repositories {
        google()
        mavenCentral()
    }
}

task clean(type: Delete) {
    delete(rootProject.buildDir)
}
