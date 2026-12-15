// Repositories as a cloud container reaches them, passed to Gradle with -I by tools/deploy/cloud-exe.sh: Maven Central
// through Google's mirror (Central itself answers bursts with HTTP 429 there), and JetBrains Space's Compose repository,
// which answers 502 and fails the build, left out.
val mirror = "https://maven-central.storage-download.googleapis.com/maven2/"
val unreachable = "maven.pkg.jetbrains.space"
val central = setOf("repo.maven.apache.org", "repo1.maven.org")

fun fix(repositories: RepositoryHandler) {
    repositories.removeIf { (it as? MavenArtifactRepository)?.url?.host == unreachable }
    repositories.whenObjectAdded {
        val maven = this as? MavenArtifactRepository ?: return@whenObjectAdded
        if (maven.url.host == unreachable) repositories.remove(this)
    }
    repositories.all {
        val maven = this as? MavenArtifactRepository ?: return@all
        if (maven.url.host in central) maven.setUrl(mirror)
    }
}

beforeSettings {
    pluginManagement.repositories.maven(mirror)
    pluginManagement.repositories.gradlePluginPortal {
        content {
            includeGroup("org.gradle.kotlin.kotlin-dsl")
            includeGroup("org.gradle.kotlin")
        }
    }
    fix(pluginManagement.repositories)
    fix(dependencyResolutionManagement.repositories)
}
allprojects {
    fix(repositories)
    buildscript { fix(repositories) }
}
