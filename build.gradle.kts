import java.net.HttpURLConnection
import java.net.URI
import java.util.Base64

plugins {
    java
    id("xyz.jpenilla.run-paper") version "2.3.1"
}


group = "ca.bkaw.mch"
version = property("mch_version") as String

tasks {
    runServer {
        minecraftVersion("1.21.11")
    }
}

subprojects {
    apply(plugin = "java-library")

    group = "ca.bkaw.mch"
    version = rootProject.version

    java {
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(25))
        }
    }

    tasks.withType<JavaCompile>() {
        options.encoding = "UTF-8"
        options.release = 25
    }

    tasks.withType<Javadoc>() {
        options.encoding = "UTF-8"
    }

    tasks.withType<PublishToMavenRepository>().configureEach {
        onlyIf("the release version is not already published") {
            val isSnapshot = publication.version.endsWith("-SNAPSHOT")
            val alreadyPublished = !isSnapshot && isPublished(repository, publication)
            if (alreadyPublished) {
                logger.lifecycle("Skipping ${publication.artifactId} ${publication.version}, it is already published.")
            }
            !alreadyPublished
        }
    }
}

fun isPublished(repository: MavenArtifactRepository, publication: MavenPublication): Boolean {
    val group = publication.groupId.replace('.', '/')
    val name = publication.artifactId
    val version = publication.version
    val url = URI("${repository.url.toString().removeSuffix("/")}/$group/$name/$version/$name-$version.pom")

    val connection = url.toURL().openConnection() as HttpURLConnection
    connection.requestMethod = "HEAD"
    connection.connectTimeout = 30_000
    connection.readTimeout = 30_000
    val username = repository.credentials.username
    val password = repository.credentials.password
    if (username != null && password != null) {
        val credentials = Base64.getEncoder().encodeToString("$username:$password".toByteArray())
        connection.setRequestProperty("Authorization", "Basic $credentials")
    }
    return when (val status = connection.responseCode) {
        200 -> true
        404 -> false
        else -> throw GradleException("Failed to check if $name $version is published: HTTP $status from $url")
    }
}
