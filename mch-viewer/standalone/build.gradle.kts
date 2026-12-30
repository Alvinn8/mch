plugins {
    application
    id("com.gradleup.shadow") version "9.3.0"
}

version = property("mch_viewer_standalone_version") as String

application {
    mainClass.set("ca.bkaw.mch.viewer.standalone.MchViewerStandalone")
}

repositories {
    mavenLocal()
    mavenCentral()
}

dependencies {
    implementation(project(":mch"))
    implementation("org.slf4j:slf4j-api:${property("slf4j_version")}")
    implementation("org.json:json:${property("org_json_version")}")
    compileOnly("org.jetbrains:annotations:${property("jetbrains_annotations_version")}")
}


tasks.shadowJar {
    archiveFileName = "mch-viewer-standalone-all-${version}.jar"
}
