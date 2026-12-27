// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    val agpVersion = "9.2.1"
    id("com.android.application") version agpVersion apply false
    id("com.android.built-in-kotlin") version agpVersion apply false
	id("com.android.library") version agpVersion apply false
	id("com.android.test") version agpVersion apply false
	id("androidx.baselineprofile") version "1.5.0-alpha07" apply false
    val kotlinVersion = "2.3.0"
	kotlin("android") version kotlinVersion apply false
    kotlin("plugin.parcelize") version kotlinVersion apply false
    kotlin("plugin.compose") version kotlinVersion apply false
    val aboutLibsVersion = "14.0.0-b02"
    id("com.mikepenz.aboutlibraries.plugin") version aboutLibsVersion apply false
    id("com.mikepenz.aboutlibraries.plugin.android") version aboutLibsVersion apply false
    id("com.osacky.doctor") version "0.12.1"
    id("pt.jcosta.resourceplaceholders") version "0.11.2" apply false
}

doctor {
    javaHome {
        ensureJavaHomeMatches.set(false)
        ensureJavaHomeIsSet.set(false)
    }
}

tasks.withType(JavaCompile::class.java) {
    options.compilerArgs.add("-Xlint:all")
}

// Mod diagnostic: surface build failure causes as CI annotations
// (job logs are not visible without sign-in on this fork).
gradle.buildFinished {
    failure?.let { f ->
        var cause: Throwable? = f
        val messages = mutableListOf<String>()
        while (cause != null) {
            cause.message?.let { messages.add(it) }
            cause = cause.cause
        }
        val text = messages.joinToString(" | ")
            .replace("%", "%25").replace("\n", "%0A").replace("\r", "%0D")
            .take(4000)
        println("::error::BUILD FAILURE: $text")
    }
}
