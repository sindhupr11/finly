plugins { id("org.jetbrains.kotlin.jvm") }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    compileOnly("org.json:json:20240303") // Android already has org.json
    testImplementation("org.json:json:20240303")
    testImplementation(kotlin("test-junit"))
}
val privateTests = rootDir.resolve("../bank-setup/private")
tasks.test {
    systemProperty("finnly.private", privateTests.path)
    inputs.files(privateTests.resolve("app-setup.json"), privateTests.resolve("app-tests.json")).optional()
    testLogging { events("passed", "failed", "skipped"); showStandardStreams = true }
}
