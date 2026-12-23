// Root coordinator for the GTNH Flow multi-module workspace.
// Concrete module build logic lives inside each module's own build.gradle.kts
// to enforce strict physical isolation (specs/platform-core.md §6).

tasks.register("verifyModuleBoundaries") {
    group = "verification"
    description = "Verifies physical Gradle module dependency isolation and cycle-freedom (B01)."

    val expectedProjectDeps: Map<String, Set<String>> = mapOf(
        ":platform-api-public" to emptySet(),
        ":platform-api-internal" to setOf(":platform-api-public"),
        ":platform-runtime" to setOf(":platform-api-public", ":platform-api-internal"),
        ":platform-perception" to setOf(":platform-api-public", ":platform-api-internal"),
        ":platform-motor" to setOf(":platform-api-public", ":platform-api-internal"),
        ":platform-diagnostics" to setOf(":platform-api-public"),
        ":platform-ui" to setOf(":platform-api-public"),
        ":platform-mixins" to setOf(":platform-api-public", ":platform-api-internal"),
        ":feature-crafting" to setOf(":platform-api-public"),
    )

    val actualProjectDeps: Map<String, Set<String>> = subprojects.associate { sub ->
        val deps = sub.configurations
            .filter { it.name in setOf("api", "implementation", "compileOnly", "compileOnlyApi", "runtimeOnly") }
            .flatMap { it.dependencies.withType(ProjectDependency::class.java) }
            .map { it.path }
            .toSet()
        sub.path to deps
    }

    val actualExternalDepsForApi: Map<String, Set<String>> = listOf(":platform-api-public", ":platform-api-internal")
        .associateWith { path ->
            val sub = project(path)
            sub.configurations
                .filter { it.name in setOf("api", "implementation", "compileOnly", "compileOnlyApi", "runtimeOnly") }
                .flatMap { it.dependencies.filterNot { d -> d is ProjectDependency } }
                .map { "${it.group}:${it.name}" }
                .toSet()
        }

    doLast {
        expectedProjectDeps.forEach { (modulePath, allowed) ->
            val actual = actualProjectDeps[modulePath]
                ?: throw GradleException("Missing expected subproject: $modulePath")
            if (actual != allowed) {
                throw GradleException(
                    "Physical Gradle dependency violation in $modulePath: expected=$allowed, actual=$actual"
                )
            }
        }

        actualExternalDepsForApi.forEach { (apiModule, extDeps) ->
            if (extDeps.isNotEmpty()) {
                throw GradleException(
                    "API purity violation in $apiModule: external main dependencies are forbidden, found=$extDeps"
                )
            }
        }

        // Cycle check over the subproject DAG
        val visiting = mutableSetOf<String>()
        val visited = mutableSetOf<String>()
        fun dfs(node: String, trail: List<String>) {
            if (!visiting.add(node)) {
                throw GradleException("Dependency cycle detected: ${(trail + node).joinToString(" -> ")}")
            }
            for (next in actualProjectDeps[node].orEmpty()) {
                if (next !in visited) {
                    dfs(next, trail + node)
                }
            }
            visiting.remove(node)
            visited.add(node)
        }
        actualProjectDeps.keys.forEach { node ->
            if (node !in visited) {
                dfs(node, emptyList())
            }
        }

        logger.lifecycle("Verified physical Gradle boundaries for {} modules with zero cycles.", actualProjectDeps.size)
    }
}
