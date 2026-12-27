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

// Mod diagnostic: capture compiler error lines for the annotation above.
val capturedErrors = mutableListOf<String>()
val captureLine: (CharSequence) -> Unit = { text ->
    text.toString().lineSequence()
        .filter { it.contains("e: ") || it.contains("error:") || it.contains(".kt:") }
        .forEach { if (capturedErrors.size < 40) capturedErrors.add(it) }
}
allprojects {
    logging.addStandardErrorListener(captureLine)
    logging.addStandardOutputListener(captureLine)
}
gradle.buildFinished {
    if (failure != null && capturedErrors.isNotEmpty()) {
        val text = capturedErrors.joinToString("\n")
            .replace("%", "%25").replace("\n", "%0A").replace("\r", "%0D")
            .take(4000)
        println("::error::COMPILER ERRORS: $text")
    }
}

// Mod diagnostic: report each failed task immediately.
gradle.taskGraph.whenReady {
    allTasks.forEach { task ->
        task.doLast { }
    }
}
gradle.addListener(object : org.gradle.api.execution.TaskExecutionListener {
    override fun beforeExecute(task: org.gradle.api.Task) {}
    override fun afterExecute(task: org.gradle.api.Task, state: org.gradle.api.tasks.TaskState) {
        state.failure?.let { f ->
            var cause: Throwable? = f
            val messages = mutableListOf<String>()
            while (cause != null) {
                cause.message?.let { messages.add(it) }
                cause = cause.cause
            }
            val text = messages.joinToString(" | ")
                .replace("%", "%25").replace("\n", "%0A").replace("\r", "%0D")
                .take(4000)
            println("::error::TASK FAILED ${task.path}: $text")
            System.out.flush()
        }
    }
})

// Mod diagnostic: always report executed task tail + failure presence.
val executedTasks = mutableListOf<String>()
gradle.addListener(object : org.gradle.api.execution.TaskExecutionListener {
    override fun beforeExecute(task: org.gradle.api.Task) {
        executedTasks.add(task.path)
    }
    override fun afterExecute(task: org.gradle.api.Task, state: org.gradle.api.tasks.TaskState) {}
})
gradle.buildFinished {
    val tail = executedTasks.takeLast(15).joinToString(",")
    println("::error::DIAG failure=${failure?.message} tasks=$tail")
    System.out.flush()
}
