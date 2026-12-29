plugins {
  alias(libs.plugins.kotlin.jvm)
  alias(libs.plugins.kotlin.serialization)
}

kotlin { jvmToolchain(17) }

dependencies {
  api(libs.kotlinx.serialization.json)
  api(libs.kotlinx.coroutines.core)
  testImplementation(libs.junit)
}

tasks.test { maxParallelForks = 4 }

// Bot games that measure how balanced the rules are: ./gradlew :core:balance --args="variants 2400"
tasks.register<JavaExec>("balance") {
  classpath = sourceSets.test.get().runtimeClasspath
  mainClass = "com.ichi.core.Balance"
}
