plugins {
    java
    alias(libs.plugins.shadow)
}

group = "me.sisko"
version = "2.0.0"
description = "Lobby behaviour, donations and cosmetics for the Left4Craft hub"

java {
    // Paper's API class files are major version 69 (Java 25), so the
    // compiler has to be at least 25 to read them.
    toolchain.languageVersion = JavaLanguageVersion.of(25)
}

dependencies {
    compileOnly(libs.paper.api)
    compileOnly(libs.luckperms.api)

    // LiteBans publishes no public Maven artifact, so this is the litebans.api
    // package lifted out of LiteBans.jar 2.19.0. Regenerate after an upgrade:
    //   unzip -q LiteBans.jar 'litebans/api/*' -d /tmp/lb
    //   (cd /tmp/lb && jar cf litebans-api-<ver>.jar litebans)
    compileOnly(files("libs/litebans-api-2.19.0.jar"))

    // ProCosmetics is Premium and publishes no Maven artifact either, so this is
    // its se.filledev.procosmetics.api package lifted out of ProCosmetics.jar
    // 2.0.6. Regenerate after an upgrade:
    //   unzip -q ProCosmetics.jar 'se/filledev/procosmetics/api/*' -d /tmp/pc
    //   (cd /tmp/pc && jar cf procosmetics-api-<ver>.jar se)
    compileOnly(files("libs/procosmetics-api-2.0.6.jar"))

    // Only to read the BooleanIntPair in ProCosmetics' async database
    // signatures. ProCosmetics does not bundle fastutil either -- both plugins
    // use the copy Paper ships with the server.
    compileOnly(libs.fastutil.core)

    implementation(libs.jedis)
    implementation(libs.hikaricp)
    implementation(libs.postgresql)

    // AWS SDK v2. The old plugin used v1, which reached end of support in
    // December 2025 and no longer receives security fixes. url-connection-client
    // is the smallest HTTP implementation the SDK ships; without it the SDK
    // drags in the whole of Netty for what amounts to one polling GET.
    implementation(libs.aws.sqs) {
        // The SDK ships three HTTP implementations and depends on two of them
        // by default. Netty and Apache HttpClient 5 together are about 7 MB of
        // jar for what amounts to one polling request every twenty seconds.
        exclude(group = "software.amazon.awssdk", module = "netty-nio-client")
        exclude(group = "software.amazon.awssdk", module = "apache-client")
        exclude(group = "software.amazon.awssdk", module = "apache5-client")
    }
    implementation(libs.aws.url.connection.client)
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release = 25
    // -auxiliaryclass: LiteBans ships its API without an InnerClasses
    // attribute, so Events$Listener has to be referenced as a top-level class.
    options.compilerArgs.addAll(listOf("-Xlint:all,-auxiliaryclass", "-parameters"))
}

tasks.processResources {
    val props = mapOf("version" to version)
    inputs.properties(props)
    filesMatching("paper-plugin.yml") { expand(props) }
}

tasks.shadowJar {
    archiveClassifier = ""

    listOf(
        "redis.clients",
        "org.apache.commons.pool2",
        "org.json",
        "io.github.resilience4j",
        "io.vavr",
        "com.zaxxer.hikari",
        "org.postgresql",
        "software.amazon.awssdk",
        "software.amazon.eventstream",
        "org.reactivestreams",
    ).forEach { relocate(it, "me.sisko.left4hub.lib.$it") }

    dependencies {
        // Provided by Paper.
        exclude(dependency("org.slf4j:.*"))
        exclude(dependency("com.google.code.gson:.*"))
        // Compile-time-only annotation stubs pulled in transitively.
        exclude(dependency("com.google.errorprone:.*"))
        exclude(dependency("org.checkerframework:.*"))
    }

    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "META-INF/maven/**")
    exclude("com/google/errorprone/**")

    // The service-file transformer has to see every copy of
    // META-INF/services/java.sql.Driver before it can merge them. Of everything
    // else one copy is enough, and with two the jar comes out different every time.
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    filesMatching("META-INF/services/**") { duplicatesStrategy = DuplicatesStrategy.INCLUDE }
    mergeServiceFiles()
}

tasks.build {
    dependsOn(tasks.shadowJar)
}

tasks.jar {
    archiveClassifier = "thin"
}
