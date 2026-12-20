// -------------------  build.gradle.kts (корневой)  -------------------
plugins {
    // Плагины, которые могут быть применены к проекту/модулям
    //  • id – уникальный идентификатор плагина
    //  • version – требуемая версия
    //  • apply – true / false (применять сразу или только объявлять)
    id("org.jetbrains.kotlin.android") version "1.9.10" apply false
    id("com.android.application") version "8.1.4" apply false
    // ←  именно этот идентификатор нужен
    id("org.jetbrains.kotlin.parcelize") version "1.9.10" apply false
}

// Репозитории, где Gradle будет искать плагины и зависимости
allprojects {
    repositories {
        google()
        mavenCentral()
    }
}

// Задача очистки
task clean(type: Delete) {
    delete(rootProject.buildDir)
}
