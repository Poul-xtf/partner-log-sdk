plugins {
    id("com.android.library") version "8.10.1" apply false
    id("com.android.application") version "8.10.1" apply false
    id("org.jetbrains.kotlin.android") version "2.1.20" apply false
}

// JitPack publishes each module as com.github.<owner>.<repo>:<module>:<tag>.
// Its build environment supplies GROUP, ARTIFACT and VERSION.
val jitpackGroup = System.getenv("GROUP") ?: "com.github.local"
val jitpackArtifact = System.getenv("ARTIFACT") ?: rootProject.name
group = "$jitpackGroup.$jitpackArtifact"
version = System.getenv("VERSION") ?: "0.1.0-SNAPSHOT"

subprojects {
    group = rootProject.group
    version = rootProject.version
}
