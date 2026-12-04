// Build logic of Talaria's own: the open-source licences page's data. Only Gradle's API is used here,
// so that the Android plugin keeps the version the version catalog gives it.
plugins {
    `kotlin-dsl`
}

repositories {
    mavenCentral()
}
