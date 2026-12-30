plugins {
    `maven-publish`
}

version = property("mch_viewer_standalone_version") as String

repositories {
    mavenLocal()
    mavenCentral()
}

dependencies {
    api(project(":mch"))
    implementation("org.slf4j:slf4j-api:${property("slf4j_version")}")
    implementation("org.json:json:${property("org_json_version")}")
    compileOnly("org.jetbrains:annotations:${property("jetbrains_annotations_version")}")
}

publishing {
    publications.create<MavenPublication>("maven") {
        from(components["java"])
    }

    repositories {
        maven {
            val isSnapshot = version.toString().endsWith("-SNAPSHOT")
            url = uri(
                if (isSnapshot) {
                    "https://maven.bkaw.ca/repository/maven-snapshots/"
                } else {
                    "https://maven.bkaw.ca/repository/maven-releases/"
                }
            )
            credentials {
                username = System.getenv("MAVEN_USERNAME")
                password = System.getenv("MAVEN_PASSWORD")
            }
        }
    }
}
